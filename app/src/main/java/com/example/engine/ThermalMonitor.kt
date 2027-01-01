package com.example.engine

import android.content.Context
import android.os.Build
import android.os.PowerManager

data class ThermalSnapshot(
    val statusCode: Int,
    val arabicLabel: String,
    val isSevereOrHigher: Boolean
)

interface ThermalStatusProvider {
    fun currentStatusCode(): Int
    fun registerListener(onStatusChanged: (Int) -> Unit): () -> Unit
}

class AndroidThermalStatusProvider(context: Context) : ThermalStatusProvider {
    private val powerManager: PowerManager? =
        context.applicationContext.getSystemService(PowerManager::class.java)

    override fun currentStatusCode(): Int {
        val pm = powerManager ?: return ThermalMonitor.STATUS_NONE
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            return ThermalMonitor.STATUS_NONE
        }
        return runCatching { pm.currentThermalStatus }
            .getOrDefault(ThermalMonitor.STATUS_NONE)
    }

    override fun registerListener(onStatusChanged: (Int) -> Unit): () -> Unit {
        val pm = powerManager ?: return {}
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return {}
        val listener = PowerManager.OnThermalStatusChangedListener { status ->
            onStatusChanged(status)
        }
        val registered = runCatching {
            pm.addThermalStatusListener(listener)
            true
        }.getOrDefault(false)
        return {
            if (registered) {
                runCatching { pm.removeThermalStatusListener(listener) }
            }
        }
    }
}

class ThermalMonitor(
    private val provider: ThermalStatusProvider
) {
    constructor(context: Context) : this(AndroidThermalStatusProvider(context))

    fun currentSnapshot(): ThermalSnapshot = toSnapshot(provider.currentStatusCode())

    fun isSevereOrHigher(): Boolean = isSevereCode(provider.currentStatusCode())

    fun observeSevereStatus(onSevereReached: (ThermalSnapshot) -> Unit): () -> Unit {
        return provider.registerListener { statusCode ->
            val snap = toSnapshot(statusCode)
            if (snap.isSevereOrHigher) {
                onSevereReached(snap)
            }
        }
    }

    companion object {
        const val STATUS_NONE = 0
        const val STATUS_LIGHT = 1
        const val STATUS_MODERATE = 2
        const val STATUS_SEVERE = 3
        const val STATUS_CRITICAL = 4
        const val STATUS_EMERGENCY = 5
        const val STATUS_SHUTDOWN = 6

        fun isSevereCode(statusCode: Int): Boolean {
            return statusCode >= STATUS_SEVERE
        }

        fun toSnapshot(statusCode: Int): ThermalSnapshot {
            val label = when (statusCode) {
                STATUS_NONE -> "طبيعية"
                STATUS_LIGHT -> "دافئة (LIGHT)"
                STATUS_MODERATE -> "متوسطة (MODERATE)"
                STATUS_SEVERE -> "مرتفعة حرجة (SEVERE)"
                STATUS_CRITICAL -> "حرجة جداً (CRITICAL)"
                STATUS_EMERGENCY -> "طارئة (EMERGENCY)"
                STATUS_SHUTDOWN -> "إغلاق حراري (SHUTDOWN)"
                else -> "غير متاحة"
            }
            return ThermalSnapshot(
                statusCode = statusCode,
                arabicLabel = label,
                isSevereOrHigher = isSevereCode(statusCode)
            )
        }
    }
}
