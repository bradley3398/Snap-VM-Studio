package com.ruralerides.snapvm.service

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.ruralerides.snapvm.MainActivity
import com.ruralerides.snapvm.engine.QemuProcessState
import com.ruralerides.snapvm.engine.SnapVmRuntimeHost

/**
 * Android Quick Settings Tile ("SnapVM Active") showing active/paused VM state and letting users
 * pause or resume the running VM in 1 tap from the system shade (or open SnapVM Studio if idle).
 */
class SnapVmQuickSettingsTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        refreshTileVisuals()
    }

    override fun onClick() {
        super.onClick()
        val pm = SnapVmRuntimeHost.getProcessManager(applicationContext)
        when (pm.processState.value) {
            QemuProcessState.RUNNING -> {
                pm.pauseActiveVmViaQmp()
                refreshTileVisuals(overrideState = QemuProcessState.PAUSED)
            }
            QemuProcessState.PAUSED -> {
                pm.resumeActiveVmViaQmp()
                refreshTileVisuals(overrideState = QemuProcessState.RUNNING)
            }
            QemuProcessState.STARTING -> {
                openSnapVmStudio()
            }
            QemuProcessState.STOPPED, QemuProcessState.ERROR -> {
                openSnapVmStudio()
            }
        }
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    private fun openSnapVmStudio() {
        val intent = Intent(applicationContext, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val pendingIntent = PendingIntent.getActivity(
                    applicationContext,
                    4091,
                    intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                startActivityAndCollapse(pendingIntent)
            } else {
                @Suppress("DEPRECATION")
                startActivityAndCollapse(intent)
            }
        } catch (_: Exception) {
        }
    }

    private fun refreshTileVisuals(overrideState: QemuProcessState? = null) {
        val tile = qsTile ?: return
        val pm = SnapVmRuntimeHost.getProcessManager(applicationContext)
        val secondaryPm = SnapVmRuntimeHost.getSecondaryProcessManager(applicationContext)
        val primaryState = overrideState ?: pm.processState.value
        val activeManager = if (primaryState != QemuProcessState.STOPPED) pm else secondaryPm
        val effectiveState = overrideState ?: activeManager.processState.value
        val vmName = activeManager.activeVmName.value

        when (effectiveState) {
            QemuProcessState.RUNNING, QemuProcessState.STARTING -> {
                tile.state = Tile.STATE_ACTIVE
                tile.label = vmName ?: "SnapVM Active"
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    tile.subtitle = if (effectiveState == QemuProcessState.STARTING) {
                        "Booting • Tap to Open"
                    } else {
                        "Running • Tap to Pause"
                    }
                }
            }
            QemuProcessState.PAUSED -> {
                tile.state = Tile.STATE_INACTIVE
                tile.label = vmName ?: "SnapVM Paused"
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    tile.subtitle = "Paused • Tap to Resume"
                }
            }
            QemuProcessState.STOPPED, QemuProcessState.ERROR -> {
                tile.state = Tile.STATE_INACTIVE
                tile.label = "SnapVM Studio"
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    tile.subtitle = "Idle • Tap to Launch"
                }
            }
        }
        try {
            tile.updateTile()
        } catch (_: Exception) {
        }
    }

    companion object {
        fun requestTileUpdate(context: Context) {
            try {
                requestListeningState(
                    context.applicationContext,
                    ComponentName(context.applicationContext, SnapVmQuickSettingsTileService::class.java)
                )
            } catch (_: Exception) {
            }
        }
    }
}
