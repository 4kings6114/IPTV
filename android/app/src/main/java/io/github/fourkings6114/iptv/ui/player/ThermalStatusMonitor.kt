package io.github.fourkings6114.iptv.ui.player

import android.content.Context
import android.os.Build
import android.os.PowerManager
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat

/** API 29+ thermal listener kept behind a small version-gated wrapper for the app's API 24 minimum. */
@RequiresApi(Build.VERSION_CODES.Q)
internal class ThermalStatusMonitor(
    context: Context,
    private val onStatusChanged: (Int) -> Unit,
) {
    private val powerManager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
    private val mainExecutor = ContextCompat.getMainExecutor(context.applicationContext)
    private val listener = PowerManager.OnThermalStatusChangedListener { status -> onStatusChanged(status) }
    private var registered = false

    fun start(): Int? {
        val manager = powerManager ?: return null
        if (!registered) {
            manager.addThermalStatusListener(mainExecutor, listener)
            registered = true
        }
        return manager.currentThermalStatus
    }

    fun stop() {
        val manager = powerManager ?: return
        if (!registered) return
        runCatching { manager.removeThermalStatusListener(listener) }
        registered = false
    }
}
