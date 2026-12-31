package com.example

import android.app.Application
import android.content.ComponentCallbacks2
import com.example.di.AppContainer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class AiAgentApplication : Application(), ComponentCallbacks2 {
    val appContainer: AppContainer by lazy { AppContainer(this) }
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        appScope.launch {
            appContainer.engineManager.handleSystemMemoryPressure(level, isLowMemory = false)
        }
    }

    override fun onLowMemory() {
        super.onLowMemory()
        appScope.launch {
            appContainer.engineManager.handleSystemMemoryPressure(
                level = ComponentCallbacks2.TRIM_MEMORY_COMPLETE,
                isLowMemory = true
            )
        }
    }
}
