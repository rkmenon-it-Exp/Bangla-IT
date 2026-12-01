package com.example.location

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.result.IntentSenderRequest
import androidx.core.content.ContextCompat
import com.google.android.gms.common.api.ResolvableApiException
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.LocationSettingsRequest
import com.google.android.gms.location.Priority

object LocationPermissionHelper {

    fun hasForegroundLocationPermission(context: Context): Boolean {
        val fine = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        return fine || coarse
    }

    fun hasBackgroundLocationPermission(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.ACCESS_BACKGROUND_LOCATION
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            hasForegroundLocationPermission(context)
        }
    }

    fun isDeviceLocationEnabled(context: Context): Boolean {
        val locationManager = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
            ?: return false
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching { locationManager.isLocationEnabled }.getOrDefault(false)
        } else {
            runCatching {
                locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER) ||
                    locationManager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
            }.getOrDefault(false)
        }
    }

    /**
     * On enterprise/MDM-managed devices where WRITE_SECURE_SETTINGS was granted by the device admin,
     * this silently re-enables system Location without prompting the user.
     * On standard Android devices, OS security forbids silent toggling, so this safely returns false
     * and the caller invokes [requestAutomaticGpsEnable] (Google Play Services 1-tap in-app dialog).
     */
    @Suppress("DEPRECATION")
    fun trySilentGpsEnableIfPermitted(context: Context): Boolean {
        if (isDeviceLocationEnabled(context)) return true
        val hasSecureWrite = ContextCompat.checkSelfPermission(
            context,
            "android.permission.WRITE_SECURE_SETTINGS"
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasSecureWrite) return false
        return runCatching {
            Settings.Secure.putInt(
                context.contentResolver,
                Settings.Secure.LOCATION_MODE,
                Settings.Secure.LOCATION_MODE_HIGH_ACCURACY
            )
            isDeviceLocationEnabled(context)
        }.getOrDefault(false)
    }

    /**
     * Triggers Google Play Services' native 1-tap "Turn on Device Location" in-app dialog
     * so users never have to leave the app to navigate system Settings when GPS is off.
     */
    fun requestAutomaticGpsEnable(
        context: Context,
        onAlreadyEnabled: () -> Unit,
        onResolutionRequired: (IntentSenderRequest) -> Unit,
        onFallbackToSettings: () -> Unit
    ) {
        if (trySilentGpsEnableIfPermitted(context)) {
            onAlreadyEnabled()
            return
        }

        val locationRequest = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 10_000L)
            .setMinUpdateIntervalMillis(5_000L)
            .build()

        val settingsRequest = LocationSettingsRequest.Builder()
            .addLocationRequest(locationRequest)
            .setAlwaysShow(true)
            .build()

        val settingsClient = LocationServices.getSettingsClient(context)
        settingsClient.checkLocationSettings(settingsRequest)
            .addOnSuccessListener {
                onAlreadyEnabled()
            }
            .addOnFailureListener { exception ->
                if (exception is ResolvableApiException) {
                    runCatching {
                        val intentSenderRequest = IntentSenderRequest.Builder(exception.resolution).build()
                        onResolutionRequired(intentSenderRequest)
                    }.onFailure {
                        onFallbackToSettings()
                    }
                } else {
                    onFallbackToSettings()
                }
            }
    }

    fun openLocationSettings(context: Context) {
        val intent = Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        runCatching { context.startActivity(intent) }
    }

    fun openAppDetailsSettings(context: Context) {
        val intent = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", context.packageName, null)
        ).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        runCatching { context.startActivity(intent) }
    }

    fun getBackgroundPermissionOptionLabel(context: Context): String {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching {
                context.packageManager.backgroundPermissionOptionLabel.toString()
            }.getOrDefault("Allow all the time")
        } else {
            "Allow all the time"
        }
    }

    fun startTrackingService(context: Context) {
        if (!hasForegroundLocationPermission(context)) return
        val intent = Intent(context, LocationTrackingService::class.java).apply {
            action = LocationTrackingService.ACTION_START
        }
        runCatching {
            ContextCompat.startForegroundService(context, intent)
        }
    }

    fun stopTrackingService(context: Context) {
        val intent = Intent(context, LocationTrackingService::class.java).apply {
            action = LocationTrackingService.ACTION_STOP
        }
        runCatching {
            context.stopService(intent)
        }
    }
}
