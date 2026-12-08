package com.hiddify.hiddify.bg

import android.annotation.SuppressLint
import android.app.KeyguardManager
import android.app.PendingIntent
import android.content.Context
import android.content.SharedPreferences
import android.net.VpnService
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.annotation.RequiresApi
import com.hiddify.hiddify.Application
import com.hiddify.hiddify.Settings
import com.hiddify.hiddify.constant.ServiceMode
import com.hiddify.hiddify.constant.Status

/**
 * One quick settings tile for one service mode. Two of them (proxy and VPN) share the logic:
 *
 *  - tap the tile of the idle mode: start it (stopping the other mode first if it runs);
 *  - tap the tile of the running mode: stop it; stopping the VPN falls back to the proxy.
 */
@RequiresApi(24)
abstract class ModeTileService(private val mode: String) : TileService(), ServiceConnection.Callback {

    private val connection = ServiceConnection(this, this)
    private var lastStatus = Status.Stopped
    private var modeWatch: SharedPreferences.OnSharedPreferenceChangeListener? = null

    override fun onCreate() {
        Application.initialize(this)
        super.onCreate()
    }

    override fun onStartListening() {
        super.onStartListening()
        connection.connect()
        // the mode changed (by the other tile or the app): follow the service of the new mode
        modeWatch = Settings.watchWidgetTap {
            connection.reconnect()
            refresh()
        }
        refresh()
    }

    override fun onStopListening() {
        modeWatch?.let { Settings.unwatch(it) }
        modeWatch = null
        connection.disconnect()
        super.onStopListening()
    }

    override fun onServiceStatusChanged(status: Status) {
        lastStatus = status
        refresh()
    }

    private fun refresh() {
        val mine = Settings.serviceMode == mode
        qsTile?.apply {
            state = when {
                !mine -> Tile.STATE_INACTIVE
                lastStatus == Status.Started -> Tile.STATE_ACTIVE
                lastStatus == Status.Starting || lastStatus == Status.Stopping -> Tile.STATE_UNAVAILABLE
                else -> Tile.STATE_INACTIVE
            }
            updateTile()
        }
    }

    override fun onClick() {
        val keyguardManager = getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        if (keyguardManager.isKeyguardLocked) {
            unlockAndRun { handleTap() }
        } else {
            handleTap()
        }
    }

    private fun handleTap() {
        val current = Settings.serviceMode
        val running = lastStatus == Status.Started || lastStatus == Status.Starting
        val stopsMine = running && current == mode

        if (stopsMine) {
            // with the kill switch on, the tile opens the app, where holding the button stops
            if (KillSwitch.holdToStop) {
                openApp()
                return
            }
            if (mode == ServiceMode.VPN) ModeSwitcher.switchTo(ServiceMode.NORMAL) else BoxService.stop()
            return
        }

        // the VPN permission dialog can only be shown by an activity
        if (mode == ServiceMode.VPN && VpnService.prepare(this) != null) {
            openApp()
            return
        }

        if (running) {
            // the other mode runs: stop it, then start this one
            if (KillSwitch.holdToStop) {
                openApp()
                return
            }
            ModeSwitcher.switchTo(mode)
        } else {
            if (current != mode) Settings.serviceMode = mode
            BoxService.start(startCore = true)
        }
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    @Suppress("DEPRECATION")
    private fun openApp() {
        val intent = KillSwitch.openAppIntent(this)
        // Android 14 takes only a pending intent here, and throws on a plain one
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startActivityAndCollapse(
                PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            )
        } else {
            startActivityAndCollapse(intent)
        }
    }
}
