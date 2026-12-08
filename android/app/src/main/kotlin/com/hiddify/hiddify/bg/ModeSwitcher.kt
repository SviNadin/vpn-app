package com.hiddify.hiddify.bg

import android.util.Log
import com.hiddify.hiddify.Application
import com.hiddify.hiddify.Settings
import com.hiddify.hiddify.constant.Status
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Switches between the proxy and the VPN service. The core is one per process, so the running
 * service is stopped first and the next one starts only after it reports Stopped. Runs in the
 * process scope: closing the quick settings panel does not cancel a switch in progress.
 */
object ModeSwitcher {
    private const val TAG = "ModeSwitcher"
    private const val STOP_TIMEOUT_MS = 15_000L

    @Volatile
    private var busy = false

    @OptIn(DelicateCoroutinesApi::class)
    fun switchTo(target: String) {
        if (busy) return
        busy = true
        GlobalScope.launch(Dispatchers.IO) {
            try {
                stopAndWait()
                Settings.serviceMode = target
                BoxService.start(startCore = true)
            } catch (e: Exception) {
                Log.e(TAG, "switch to $target failed", e)
            } finally {
                busy = false
            }
        }
    }

    private suspend fun stopAndWait() {
        val stopped = CompletableDeferred<Unit>()
        var first = true
        // Bound to the service of the current mode. The first callback is its current status.
        val connection = ServiceConnection(Application.application, object : ServiceConnection.Callback {
            override fun onServiceStatusChanged(status: Status) {
                if (status == Status.Stopped) {
                    first = false
                    stopped.complete(Unit)
                } else if (first) {
                    first = false
                    BoxService.stop()
                }
            }
        })
        connection.connect()
        try {
            if (withTimeoutOrNull(STOP_TIMEOUT_MS) { stopped.await() } == null) {
                Log.w(TAG, "the service did not stop in time")
            }
        } finally {
            connection.disconnect()
        }
        delay(300) // let the stopped service go away before the other one starts
    }
}
