package com.example.location

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.example.data.StorePreferencesRepository
import com.example.model.GpsCollectionMode
import com.example.sync.NotificationSyncWorker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Restores background GPS tracking & sync workers automatically after:
 * - Phone reboot (BOOT_COMPLETED / LOCKED_BOOT_COMPLETED)
 * - App update (MY_PACKAGE_REPLACED)
 * - Device Location/GPS provider toggled back ON
 *
 * Once the user has granted Location permission and the store is bound,
 * the app keeps its tracking service and app-level GPS toggle self-healed
 * for as long as the app remains installed.
 */
class GpsAutoRecoveryReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED &&
            action != Intent.ACTION_LOCKED_BOOT_COMPLETED &&
            action != Intent.ACTION_MY_PACKAGE_REPLACED &&
            action != android.location.LocationManager.PROVIDERS_CHANGED_ACTION
        ) {
            return
        }

        val pendingResult = goAsync()
        val appContext = context.applicationContext
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val repository = StorePreferencesRepository(appContext)
                var config = repository.getConfigSnapshot()
                if (!config.isCustomStoreBound) return@launch

                val remote = config.remoteControl
                val gpsRequiredByPanel = remote.gpsEnabled && remote.gpsMode != GpsCollectionMode.OFF
                val hasPermission = LocationPermissionHelper.hasForegroundLocationPermission(appContext)

                // Self-heal app-level GPS toggle if permission was already granted
                if (gpsRequiredByPanel && hasPermission && !config.gpsTrackingEnabled) {
                    config = config.copy(gpsTrackingEnabled = true)
                    repository.saveConfig(config)
                }

                // Re-arm periodic notification sync worker
                NotificationSyncWorker.schedulePeriodicSync(
                    context = appContext,
                    enabled = config.backgroundSyncEnabled && remote.backgroundSyncEnabled
                )

                // Re-start foreground GPS tracking service & periodic location worker
                if (gpsRequiredByPanel && hasPermission && config.gpsTrackingEnabled) {
                    repository.ensureAndGetGpsScheduleAnchorTime()
                    if (!LocationPermissionHelper.isDeviceLocationEnabled(appContext)) {
                        LocationPermissionHelper.trySilentGpsEnableIfPermitted(appContext)
                    }
                    if (remote.gpsBackgroundEnabled || remote.gpsMode == GpsCollectionMode.CONTINUOUS) {
                        LocationPermissionHelper.startTrackingService(appContext)
                    }
                    val intervalHours = (remote.gpsIntervalSeconds.coerceAtLeast(3600) / 3600L)
                        .coerceAtLeast(1L)
                    LocationSyncWorker.schedulePeriodicLocationSync(
                        context = appContext,
                        enabled = remote.gpsBackgroundEnabled,
                        intervalHours = intervalHours
                    )
                }
            } finally {
                pendingResult.finish()
            }
        }
    }
}
