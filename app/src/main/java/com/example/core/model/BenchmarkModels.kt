package com.example.core.model

import com.example.core.database.BenchmarkResultEntity
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.util.Locale

enum class BenchmarkAccelerator(
    val id: String,
    val arabicLabel: String,
    val shortLabel: String
) {
    CPU(
        id = "CPU",
        arabicLabel = "معالج CPU (0 طبقات • 4 خيوط)",
        shortLabel = "CPU"
    ),
    GPU(
        id = "GPU",
        arabicLabel = "مسرّع GPU (Vulkan)",
        shortLabel = "GPU (Vulkan)"
    );

    companion object {
        fun fromId(raw: String): BenchmarkAccelerator =
            entries.firstOrNull { it.id.equals(raw, ignoreCase = true) } ?: CPU
    }
}

@Serializable
data class BenchmarkSingleRunResult(
    val runIndex: Int,
    val prefillTokens: Int,
    val decodeTokens: Int,
    val prefillDurationMs: Double,
    val decodeDurationMs: Double,
    val prefillTokensPerSec: Double,
    val decodeTokensPerSec: Double,
    val ttftMs: Double,
    val peakRamMb: Long
)

@Serializable
data class MetricSummaryStats(
    val average: Double,
    val min: Double,
    val max: Double
)

@Serializable
data class BenchmarkAggregateSummary(
    val prefillTps: MetricSummaryStats,
    val decodeTps: MetricSummaryStats,
    val ttftMs: MetricSummaryStats,
    val peakRamMb: MetricSummaryStats
)

data class BenchmarkComparisonPair(
    val cpuResult: BenchmarkResultEntity?,
    val gpuResult: BenchmarkResultEntity?
)

object BenchmarkStatsCalculator {
    private val json = Json { ignoreUnknownKeys = true }

    fun summarize(runs: List<BenchmarkSingleRunResult>): BenchmarkAggregateSummary {
        if (runs.isEmpty()) {
            val zero = MetricSummaryStats(0.0, 0.0, 0.0)
            return BenchmarkAggregateSummary(zero, zero, zero, zero)
        }
        fun stats(values: List<Double>): MetricSummaryStats {
            val avg = values.average()
            val min = values.minOrNull() ?: 0.0
            val max = values.maxOrNull() ?: 0.0
            return MetricSummaryStats(average = avg, min = min, max = max)
        }
        return BenchmarkAggregateSummary(
            prefillTps = stats(runs.map { it.prefillTokensPerSec }),
            decodeTps = stats(runs.map { it.decodeTokensPerSec }),
            ttftMs = stats(runs.map { it.ttftMs }),
            peakRamMb = stats(runs.map { it.peakRamMb.toDouble() })
        )
    }

    fun decodeRuns(runsJson: String): List<BenchmarkSingleRunResult> {
        return runCatching {
            json.decodeFromString<List<BenchmarkSingleRunResult>>(runsJson)
        }.getOrDefault(emptyList())
    }

    fun findComparisonPair(
        results: List<BenchmarkResultEntity>,
        modelId: String?,
        prefillTokens: Int,
        decodeTokens: Int
    ): BenchmarkComparisonPair {
        val modelPool = if (!modelId.isNullOrBlank()) {
            val matchingModel = results.filter { it.modelId == modelId }
            matchingModel.ifEmpty { results }
        } else {
            results
        }
        val exactMatch = modelPool.filter {
            it.prefillTokens == prefillTokens && it.decodeTokens == decodeTokens
        }
        val source = exactMatch.ifEmpty { modelPool }
        return BenchmarkComparisonPair(
            cpuResult = source.firstOrNull { it.accelerator == BenchmarkAccelerator.CPU.id },
            gpuResult = source.firstOrNull { it.accelerator == BenchmarkAccelerator.GPU.id }
        )
    }

    fun formatShareableReport(
        result: BenchmarkResultEntity,
        comparison: BenchmarkComparisonPair? = null
    ): String {
        val runs = decodeRuns(result.runsJson)
        val accelLabel = BenchmarkAccelerator.fromId(result.accelerator).arabicLabel
        fun f1(v: Double) = String.format(Locale.US, "%.1f", v)
        fun f2(v: Double) = String.format(Locale.US, "%.2f", v)

        return buildString {
            appendLine("=== تقرير قياس أداء النموذج ===")
            appendLine("النموذج: ${result.modelName}")
            appendLine("المسرّع: $accelLabel")
            appendLine("السياق (n_ctx): ${result.contextTokens} | Prefill: ${result.prefillTokens} | Decode: ${result.decodeTokens} | التكرارات: ${result.runCount}")
            appendLine("زمن تحميل النموذج: ${result.modelLoadTimeMs} ms")
            appendLine()
            appendLine("--- الملخص (المتوسط / الأدنى / الأعلى) ---")
            appendLine("Prefill (tok/s): متوسط ${f2(result.avgPrefillTps)} | أدنى ${f2(result.minPrefillTps)} | أعلى ${f2(result.maxPrefillTps)}")
            appendLine("Decode  (tok/s): متوسط ${f2(result.avgDecodeTps)} | أدنى ${f2(result.minDecodeTps)} | أعلى ${f2(result.maxDecodeTps)}")
            appendLine("زمن أول رمز (ms): متوسط ${f1(result.avgTtftMs)} | أدنى ${f1(result.minTtftMs)} | أعلى ${f1(result.maxTtftMs)}")
            appendLine("استهلاك الذاكرة (MB): متوسط ${f1(result.avgPeakRamMb)} | أدنى ${result.minPeakRamMb} | أعلى ${result.maxPeakRamMb}")

            if (runs.isNotEmpty()) {
                appendLine()
                appendLine("--- تفاصيل كل تشغيل ---")
                runs.forEach { run ->
                    appendLine(
                        "#${run.runIndex}: Prefill=${f2(run.prefillTokensPerSec)} tok/s | " +
                            "Decode=${f2(run.decodeTokensPerSec)} tok/s | " +
                            "TTFT=${f1(run.ttftMs)} ms | PeakRAM=${run.peakRamMb} MB"
                    )
                }
            }

            if (comparison?.cpuResult != null && comparison.gpuResult != null) {
                val cpu = comparison.cpuResult
                val gpu = comparison.gpuResult
                val decodeRatio = if (cpu.avgDecodeTps > 0.0) gpu.avgDecodeTps / cpu.avgDecodeTps else 0.0
                val prefillRatio = if (cpu.avgPrefillTps > 0.0) gpu.avgPrefillTps / cpu.avgPrefillTps else 0.0
                appendLine()
                appendLine("--- مقارنة GPU مع CPU ---")
                appendLine("Prefill: GPU ${f2(gpu.avgPrefillTps)} مقابل CPU ${f2(cpu.avgPrefillTps)} tok/s (${f2(prefillRatio)}x)")
                appendLine("Decode : GPU ${f2(gpu.avgDecodeTps)} مقابل CPU ${f2(cpu.avgDecodeTps)} tok/s (${f2(decodeRatio)}x)")
                appendLine("TTFT   : GPU ${f1(gpu.avgTtftMs)} مقابل CPU ${f1(cpu.avgTtftMs)} ms")
                appendLine("Load   : GPU ${gpu.modelLoadTimeMs} ms مقابل CPU ${cpu.modelLoadTimeMs} ms")
                appendLine("PeakRAM: GPU ${gpu.maxPeakRamMb} MB مقابل CPU ${cpu.maxPeakRamMb} MB")
            }
        }.trim()
    }
}
