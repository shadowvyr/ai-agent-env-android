package com.example.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.example.AiAgentApplication
import com.example.MainActivity
import com.example.R
import com.example.core.model.AgentTaskNotificationState
import com.example.core.model.EnginePhase
import com.example.core.model.EngineRuntimeState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

class ModelRuntimeService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var stateCollectorJob: Job? = null

    private val appContainer by lazy {
        (application as AiAgentApplication).appContainer
    }

    override fun onCreate() {
        super.onCreate()
        ensureNotificationChannel()
        appContainer.engineManager.setForegroundServiceActive(true)
        startForegroundSafely(
            buildNotification(
                appContainer.engineManager.runtimeState.value,
                appContainer.engineManager.taskNotificationState.value
            )
        )

        stateCollectorJob = serviceScope.launch {
            combine(
                appContainer.engineManager.runtimeState,
                appContainer.engineManager.taskNotificationState
            ) { runtime, task -> runtime to task }
                .collectLatest { (state, taskState) ->
                    val modelActive = (state.phase == EnginePhase.LOADING ||
                        state.phase == EnginePhase.READY ||
                        state.phase == EnginePhase.GENERATING ||
                        state.phase == EnginePhase.UNLOADING) && state.activeModelId != null
                    val taskActive = taskState?.isActive == true

                    if (modelActive || taskActive) {
                        val manager = getSystemService(NotificationManager::class.java)
                        manager?.notify(NOTIFICATION_ID, buildNotification(state, taskState))
                    } else {
                        stopServiceGracefully()
                    }
                }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PAUSE_TASK -> {
                appContainer.agentOrchestrator.requestPauseActiveTask()
                val runtime = appContainer.engineManager.runtimeState.value
                val task = appContainer.engineManager.taskNotificationState.value
                val manager = getSystemService(NotificationManager::class.java)
                manager?.notify(NOTIFICATION_ID, buildNotification(runtime, task))
            }
            ACTION_STOP_AND_UNLOAD -> {
                serviceScope.launch {
                    appContainer.engineManager.clearTaskNotificationState()
                    appContainer.engineManager.abortActiveGeneration()
                    appContainer.engineManager.unloadCurrentModel(
                        noticeMessage = "تم إيقاف النموذج وتحرير الذاكرة من إشعار التشغيل."
                    )
                    stopServiceGracefully()
                }
            }
            else -> {
                val state = appContainer.engineManager.runtimeState.value
                val taskState = appContainer.engineManager.taskNotificationState.value
                startForegroundSafely(buildNotification(state, taskState))
            }
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onTaskRemoved(rootIntent: Intent?) {
        val state = appContainer.engineManager.runtimeState.value
        val taskState = appContainer.engineManager.taskNotificationState.value
        if (state.phase != EnginePhase.GENERATING || taskState?.isActive == true) {
            val manager = getSystemService(NotificationManager::class.java)
            manager?.notify(NOTIFICATION_ID, buildNotification(state, taskState))
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        stateCollectorJob?.cancel()
        appContainer.engineManager.setForegroundServiceActive(false)
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun stopServiceGracefully() {
        appContainer.engineManager.setForegroundServiceActive(false)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun startForegroundSafely(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(NotificationManager::class.java) ?: return
            if (manager.getNotificationChannel(CHANNEL_ID) == null) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    "تشغيل النموذج ومهام الوكيل",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "إشعار دائم يعرض تقدم مهام الوكيل الطويلة وحالة النموذج المحلي واستهلاك الذاكرة."
                    setShowBadge(false)
                }
                manager.createNotificationChannel(channel)
            }
        }
    }

    internal fun buildNotification(
        state: EngineRuntimeState,
        taskState: AgentTaskNotificationState? = null
    ): Notification {
        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentPendingIntent = PendingIntent.getActivity(
            this,
            100,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, ModelRuntimeService::class.java).apply {
            action = ACTION_STOP_AND_UNLOAD
        }
        val stopPendingIntent = PendingIntent.getService(
            this,
            101,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(contentPendingIntent)

        if (taskState != null && taskState.isActive) {
            val pauseIntent = Intent(this, ModelRuntimeService::class.java).apply {
                action = ACTION_PAUSE_TASK
            }
            val pausePendingIntent = PendingIntent.getService(
                this,
                102,
                pauseIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val stepText = "الخطوة ${taskState.currentStep}/${taskState.maxSteps}"
            val toolSuffix = taskState.activeToolName?.let { " • $it" }.orEmpty()
            val title = "تنفيذ مهمة الوكيل ($stepText • ${taskState.progressPercent}%)"
            val text = "${taskState.statusLabel}$toolSuffix — ${taskState.goal.take(56)}"

            builder
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setProgress(100, taskState.progressPercent.coerceIn(0, 100), taskState.currentStep <= 0)

            if (!taskState.isPaused) {
                builder.addAction(
                    android.R.drawable.ic_media_pause,
                    "إيقاف مؤقت",
                    pausePendingIntent
                )
            }
            builder.addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                "إيقاف النموذج",
                stopPendingIntent
            )
            return builder.build()
        }

        val modelTitle = state.activeModelName ?: "المساعد المحلي (GGUF)"
        val phaseLabel = when (state.phase) {
            EnginePhase.LOADING -> "جاري تحميل النموذج في الذاكرة..."
            EnginePhase.READY -> "نشط وجاهز • السياق ${state.activeContextTokens}"
            EnginePhase.GENERATING -> {
                val tps = if (state.lastTokensPerSecond > 0f) {
                    " • ${"%.1f".format(state.lastTokensPerSecond)} tok/s"
                } else ""
                "جاري الاستدلال المحلي$tps"
            }
            EnginePhase.UNLOADING -> "جاري تفريغ الذاكرة..."
            EnginePhase.ERROR -> "حدث خطأ في المحرك"
            EnginePhase.IDLE -> "متوقف"
        }
        val ramDetail = if (state.processRamMb > 0L) " • RAM: ${state.processRamMb} MB" else ""

        return builder
            .setContentTitle(modelTitle)
            .setContentText("$phaseLabel$ramDetail")
            .setProgress(0, 0, false)
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                "إيقاف وتحرير الذاكرة",
                stopPendingIntent
            )
            .build()
    }

    companion object {
        const val CHANNEL_ID = "local_model_runtime_channel"
        const val NOTIFICATION_ID = 4201
        const val ACTION_STOP_AND_UNLOAD = "com.example.action.STOP_AND_UNLOAD_MODEL"
        const val ACTION_PAUSE_TASK = "com.example.action.PAUSE_AGENT_TASK"
        const val ACTION_UPDATE_TASK_PROGRESS = "com.example.action.UPDATE_TASK_PROGRESS"
    }
}
