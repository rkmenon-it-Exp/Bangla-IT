package com.example.sync

import android.content.Context
import android.webkit.CookieManager
import com.example.data.StorePreferencesRepository
import com.example.model.EmergencyAlert
import com.example.model.PortalConfig
import com.example.model.RemoteRebootMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

data class RemoteRebootSignal(
    val rebootToken: String,
    val rebootMode: RemoteRebootMode,
    val message: String
)

/**
 * Coordinates panel-issued remote commands across both foreground ViewModel and background
 * WorkManager syncs:
 *  - Token-deduplicated Fleet Remote Reboot (zero reboot loops)
 *  - Remote WebView / Image Cache Clear
 *  - Emergency Alert Overlay state & Read-Receipt ACK upload to `api/device_ack.php`
 */
object DeviceCommandManager {

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    private val _rebootSignals = MutableSharedFlow<RemoteRebootSignal>(extraBufferCapacity = 4)
    val rebootSignals: SharedFlow<RemoteRebootSignal> = _rebootSignals.asSharedFlow()

    private val _cacheClearSignals = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val cacheClearSignals: SharedFlow<String> = _cacheClearSignals.asSharedFlow()

    private val _activeEmergencyAlert = MutableStateFlow<EmergencyAlert?>(null)
    val activeEmergencyAlert: StateFlow<EmergencyAlert?> = _activeEmergencyAlert.asStateFlow()

    fun emitRebootSignal(signal: RemoteRebootSignal) {
        _rebootSignals.tryEmit(signal)
    }

    fun emitCacheClearSignal(token: String) {
        _cacheClearSignals.tryEmit(token)
    }

    fun publishActiveEmergencyAlert(alert: EmergencyAlert?) {
        _activeEmergencyAlert.value = alert
    }

    suspend fun processRemoteCommandsIfNeeded(
        context: Context,
        repository: StorePreferencesRepository,
        config: PortalConfig,
        isBackground: Boolean
    ): Boolean {
        val remote = config.remoteControl
        var rebootTriggered = false

        // 1. Check for new remote clear_cache_token
        val cacheToken = remote.clearCacheToken.trim()
        if (cacheToken.isNotBlank()) {
            val lastCacheToken = repository.getLastAppliedCacheToken()
            if (cacheToken != lastCacheToken) {
                repository.setLastAppliedCacheToken(cacheToken)
                emitCacheClearSignal(cacheToken)
                sendAck(
                    context = context,
                    repository = repository,
                    config = config,
                    ackType = "cache_cleared",
                    extra = mapOf("clear_cache_token" to cacheToken)
                )
            }
        }

        // 2. Check for new remote reboot_token (zero reboot loop guarantee: mark applied BEFORE reboot!)
        val rebootToken = remote.rebootToken.trim()
        if (rebootToken.isNotBlank()) {
            val lastRebootToken = repository.getLastAppliedRebootToken()
            if (rebootToken != lastRebootToken) {
                if (remote.rebootMode == RemoteRebootMode.HARD_RELOGIN) {
                    repository.clearLoginSession()
                    runCatching {
                        val cm = CookieManager.getInstance()
                        cm.removeAllCookies(null)
                        cm.flush()
                    }
                }
                repository.setLastAppliedRebootToken(rebootToken)
                sendAck(
                    context = context,
                    repository = repository,
                    config = config,
                    ackType = "reboot_completed",
                    extra = mapOf(
                        "reboot_token" to rebootToken,
                        "reboot_mode" to remote.rebootMode.key,
                        "config_version" to remote.configVersion
                    )
                )
                if (!isBackground) {
                    val msg = remote.rebootMessage.trim().ifBlank {
                        "অ্যাডমিন প্যানেল থেকে নতুন কনফিগারেশন আপডেট ও রিবুট করা হচ্ছে..."
                    }
                    emitRebootSignal(
                        RemoteRebootSignal(
                            rebootToken = rebootToken,
                            rebootMode = remote.rebootMode,
                            message = msg
                        )
                    )
                    rebootTriggered = true
                }
            }
        }

        return rebootTriggered
    }

    suspend fun acknowledgeEmergencyAlert(
        context: Context,
        repository: StorePreferencesRepository,
        alert: EmergencyAlert
    ): Boolean {
        repository.markEmergencyAcknowledged(alert.id)
        repository.markRead(alert.id)
        if (_activeEmergencyAlert.value?.id == alert.id) {
            _activeEmergencyAlert.value = null
        }
        val config = repository.getConfigSnapshot()
        return sendAck(
            context = context,
            repository = repository,
            config = config,
            ackType = "emergency_acknowledged",
            extra = mapOf(
                "alert_id" to alert.id,
                "acknowledged_at" to System.currentTimeMillis()
            )
        )
    }

    suspend fun sendConfigAppliedAck(
        context: Context,
        repository: StorePreferencesRepository,
        config: PortalConfig
    ): Boolean {
        return sendAck(
            context = context,
            repository = repository,
            config = config,
            ackType = "config_applied",
            extra = mapOf(
                "config_version" to config.remoteControl.configVersion
            )
        )
    }

    suspend fun sendAck(
        context: Context,
        repository: StorePreferencesRepository,
        config: PortalConfig,
        ackType: String,
        extra: Map<String, Any> = emptyMap()
    ): Boolean = withContext(Dispatchers.IO) {
        if (!config.isCustomStoreBound) return@withContext false
        val ackUrl = config.deviceAckApiUrl.ifBlank {
            val root = config.boundStoreUrl.trim().trimEnd('/')
            if (root.isNotBlank()) "$root/api/device_ack.php" else ""
        }
        if (ackUrl.isBlank()) return@withContext false

        val deviceId = repository.getOrCreateUniqueDeviceId()
        val cookie = runCatching { CookieManager.getInstance().getCookie(config.baseUrl) }
            .getOrNull().orEmpty()
            .ifBlank { repository.getSessionCookie() }

        val payload = JSONObject().apply {
            put("ack_type", ackType)
            put("panel_id", config.panelId)
            put("store_code", config.storeCode)
            put("device_id", deviceId)
            put("user_id", config.userId)
            put("user_name", config.userName)
            put("role", config.userRole.key)
            put("config_version", config.remoteControl.configVersion)
            put("app_version", DeviceTelemetryHelper.getAppVersion())
            put("device_model", DeviceTelemetryHelper.getDeviceModel())
            put("os_version", DeviceTelemetryHelper.getOsVersion())
            put("battery_level", DeviceTelemetryHelper.getBatteryLevel(context))
            put("timestamp", System.currentTimeMillis())
            extra.forEach { (k, v) -> put(k, v) }
        }

        val reqBuilder = Request.Builder()
            .url(ackUrl)
            .post(payload.toString().toRequestBody(jsonMediaType))
            .header("Accept", "application/json")
            .header("Content-Type", "application/json")

        DeviceTelemetryHelper.buildRequestHeaders(
            context = context,
            deviceId = deviceId,
            configVersion = config.remoteControl.configVersion,
            userId = config.userId,
            userRole = config.userRole.key
        ).forEach { (k, v) ->
            reqBuilder.header(k, v)
        }
        if (cookie.isNotBlank()) {
            reqBuilder.header("Cookie", cookie)
        }

        return@withContext runCatching {
            NetworkClientProvider.getClient(context).newCall(reqBuilder.build()).execute().use { resp ->
                resp.isSuccessful
            }
        }.getOrDefault(false)
    }
}
