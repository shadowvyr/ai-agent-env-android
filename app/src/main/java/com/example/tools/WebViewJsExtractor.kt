package com.example.tools

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonPrimitive
import java.io.ByteArrayInputStream
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Safe Android WebView extractor for JS-rendered pages.
 * - Enforces the Internet kill-switch on every navigation and subresource request.
 * - Validates every URL to http/https only and blocks private/local IP ranges.
 * - Disables file/content access and never exposes addJavascriptInterface.
 * - Cleans up WebView immediately on completion, timeout, or cancellation.
 */
class WebViewJsExtractor(
    private val context: Context,
    private val isInternetEnabled: () -> Boolean
) {
    private val activeWebView = AtomicReference<WebView?>(null)

    fun stopActiveLoad() {
        val wv = activeWebView.getAndSet(null) ?: return
        wv.post {
            runCatching {
                wv.stopLoading()
                wv.loadUrl("about:blank")
                wv.destroy()
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    suspend fun fetchRenderedText(
        rawUrl: String,
        maxChars: Int = WebTools.DEFAULT_MAX_PAGE_CHARS,
        settleDelayMs: Long = 1_200L,
        timeoutMs: Long = 25_000L
    ): String {
        if (!isInternetEnabled()) {
            throw IllegalStateException("الاتصال بالإنترنت متوقف حالياً عبر زر الأمان.")
        }
        val validatedUri = WebUrlSafety.validateUrl(rawUrl, resolveDns = true).getOrThrow()
        val safeUrl = validatedUri.toString()
        val safeMax = maxChars.coerceIn(500, 30_000)

        return withTimeout(timeoutMs) {
            withContext(Dispatchers.Main) {
                var wvRef: WebView? = null
                try {
                    val extracted = suspendCancellableCoroutine<Pair<String, String>> { cont ->
                        val webView = WebView(context.applicationContext)
                        wvRef = webView
                        activeWebView.set(webView)

                        configureSafeWebViewSettings(webView.settings)

                        var finished = false
                        fun completeOnce(finalUrl: String, text: String) {
                            if (!finished && cont.isActive) {
                                finished = true
                                cont.resume(finalUrl to text)
                            }
                        }

                        fun failOnce(err: Throwable) {
                            if (!finished && cont.isActive) {
                                finished = true
                                cont.resumeWithException(err)
                            }
                        }

                        webView.webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(
                                view: WebView?,
                                request: WebResourceRequest?
                            ): Boolean {
                                val nextUrl = request?.url?.toString().orEmpty()
                                if (!isInternetEnabled()) {
                                    failOnce(IllegalStateException("الاتصال بالإنترنت متوقف حالياً عبر زر الأمان."))
                                    return true
                                }
                                val check = WebUrlSafety.validateUrl(nextUrl, resolveDns = false)
                                if (check.isFailure) {
                                    return true // Block unsafe redirects inside WebView
                                }
                                return false
                            }

                            override fun shouldInterceptRequest(
                                view: WebView?,
                                request: WebResourceRequest?
                            ): WebResourceResponse? {
                                val reqUrl = request?.url?.toString().orEmpty()
                                if (!isInternetEnabled()) {
                                    return blockedResponse("Internet disabled by user")
                                }
                                val check = WebUrlSafety.validateUrl(reqUrl, resolveDns = false)
                                if (check.isFailure) {
                                    return blockedResponse("Blocked unsafe URL")
                                }
                                return super.shouldInterceptRequest(view, request)
                            }

                            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                if (!isInternetEnabled()) {
                                    view?.stopLoading()
                                    failOnce(IllegalStateException("الاتصال بالإنترنت متوقف حالياً عبر زر الأمان."))
                                }
                            }

                            override fun onPageFinished(view: WebView?, url: String?) {
                                if (finished || view == null) return
                                val targetUrl = url ?: safeUrl
                                view.postDelayed({
                                    if (finished || !cont.isActive) return@postDelayed
                                    if (!isInternetEnabled()) {
                                        failOnce(IllegalStateException("الاتصال بالإنترنت متوقف حالياً عبر زر الأمان."))
                                        return@postDelayed
                                    }
                                    val js = "(function(){return (document.title ? document.title + '\\n\\n' : '') + (document.body ? document.body.innerText : '');})();"
                                    view.evaluateJavascript(js) { rawJsString ->
                                        val decoded = decodeJsStringResult(rawJsString)
                                        completeOnce(targetUrl, decoded)
                                    }
                                }, settleDelayMs)
                            }

                            override fun onReceivedError(
                                view: WebView?,
                                request: WebResourceRequest?,
                                error: WebResourceError?
                            ) {
                                if (request?.isForMainFrame == true) {
                                    val desc = error?.description?.toString() ?: "تعذر تحميل الصفحة"
                                    failOnce(IllegalStateException("فشل فتح الصفحة في WebView: $desc"))
                                }
                            }
                        }

                        cont.invokeOnCancellation {
                            webView.post {
                                runCatching {
                                    webView.stopLoading()
                                    webView.loadUrl("about:blank")
                                    webView.destroy()
                                }
                            }
                        }

                        webView.loadUrl(safeUrl)
                    }

                    delay(50)
                    val trimmed = extracted.second.trim()
                    val clipped = if (trimmed.length > safeMax) {
                        trimmed.take(safeMax) + "\n...(تم اقتطاع النص عند $safeMax حرف)"
                    } else if (trimmed.isBlank()) {
                        "(لم يُستخرج نص مرئي بعد تشغيل JavaScript.)"
                    } else {
                        trimmed
                    }
                    WebUrlSafety.wrapUntrustedWebData(source = extracted.first, content = clipped)
                } catch (ce: CancellationException) {
                    throw ce
                } finally {
                    val toDestroy = wvRef
                    if (toDestroy != null) {
                        activeWebView.compareAndSet(toDestroy, null)
                        runCatching {
                            toDestroy.stopLoading()
                            toDestroy.loadUrl("about:blank")
                            toDestroy.destroy()
                        }
                    }
                }
            }
        }
    }

    private fun decodeJsStringResult(raw: String?): String {
        if (raw.isNullOrBlank() || raw == "null") return ""
        return runCatching {
            Json.parseToJsonElement(raw).jsonPrimitive.content
        }.getOrElse {
            raw.trim('"')
        }
    }

    companion object {
        @SuppressLint("SetJavaScriptEnabled")
        fun configureSafeWebViewSettings(settings: WebSettings) {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            @Suppress("DEPRECATION")
            settings.allowFileAccessFromFileURLs = false
            @Suppress("DEPRECATION")
            settings.allowUniversalAccessFromFileURLs = false
            settings.javaScriptCanOpenWindowsAutomatically = false
            settings.setSupportMultipleWindows(false)
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            settings.cacheMode = WebSettings.LOAD_NO_CACHE
            settings.loadsImagesAutomatically = false
            settings.blockNetworkImage = true
        }

        fun blockedResponse(reason: String): WebResourceResponse {
            return WebResourceResponse(
                "text/plain",
                "utf-8",
                403,
                "Forbidden",
                emptyMap(),
                ByteArrayInputStream(reason.toByteArray(Charsets.UTF_8))
            )
        }
    }
}
