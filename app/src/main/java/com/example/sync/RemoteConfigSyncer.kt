package com.example.sync

import android.content.Context
import android.net.Uri
import android.webkit.CookieManager
import com.example.data.StorePreferencesRepository
import com.example.location.OnDemandGpsCapturer
import com.example.model.AlertAudioMode
import com.example.model.AlertDeliveryMode
import com.example.model.DEFAULT_ATTENDANCE_URL
import com.example.model.DEFAULT_BASE_URL
import com.example.model.DEFAULT_TASKS_URL
import com.example.model.EmergencyAlert
import com.example.model.EmergencyDeliveryType
import com.example.model.GpsCollectionMode
import com.example.model.GpsUploadTrigger
import com.example.model.NotificationEventType
import com.example.model.PortalConfig
import com.example.model.RemoteBottomTab
import com.example.model.RemoteControlSettings
import com.example.model.RemoteRebootMode
import com.example.model.RemoteTopTab
import com.example.model.SilentModeBehavior
import com.example.model.StoreBrandingUpdate
import com.example.model.StoreNotification
import com.example.model.TaskRefreshMode
import com.example.model.VoiceScheduleSettings
import com.example.model.defaultBottomTabs
import com.example.model.defaultTopTabs
import com.example.notifications.NotificationHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

data class RemoteConfigSyncResult(
    val success: Boolean,
    val updated: Boolean,
    val gpsRequestFulfilled: Boolean = false,
    val deviceDisconnected: Boolean = false,
    val rebootTriggered: Boolean = false,
    val settings: RemoteControlSettings? = null,
    val statusMessage: String = ""
)

class RemoteConfigSyncer(
    private val context: Context,
    private val repository: StorePreferencesRepository
) {
    private val httpClient: OkHttpClient
        get() = NetworkClientProvider.getClient(context)

    suspend fun syncConfig(isBackground: Boolean = false): RemoteConfigSyncResult = withContext(Dispatchers.IO) {
        val config = repository.getConfigSnapshot()
        if (!config.isCustomStoreBound || config.configApiUrl.isBlank()) {
            return@withContext RemoteConfigSyncResult(
                success = false,
                updated = false,
                statusMessage = "কোনো শপ বাইন্ড করা নেই"
            )
        }
        val deviceId = repository.getOrCreateUniqueDeviceId()
        val requestUrl = buildConfigUrl(config, deviceId)
        val cookie = runCatching { CookieManager.getInstance().getCookie(config.baseUrl) }
            .getOrNull().orEmpty()
            .ifBlank { repository.getSessionCookie() }

        val requestBuilder = Request.Builder()
            .url(requestUrl)
            .header("Accept", "application/json")
        DeviceTelemetryHelper.buildRequestHeaders(
            context = context,
            deviceId = deviceId,
            configVersion = config.remoteControl.configVersion,
            userId = config.userId,
            userRole = config.userRole.key
        ).forEach { (k, v) ->
            requestBuilder.header(k, v)
        }
        if (cookie.isNotBlank()) {
            requestBuilder.header("Cookie", cookie)
        }

        return@withContext try {
            httpClient.newCall(requestBuilder.build()).execute().use { response ->
                val bodyString = response.body?.string().orEmpty().trim()
                val parsedJson = if (bodyString.startsWith("{")) {
                    runCatching { JSONObject(bodyString) }.getOrNull()
                } else {
                    null
                }

                if (DeviceDisconnectManager.isRemoteDisconnectSignal(response.code, parsedJson)) {
                    val reason = parsedJson?.optString("message", "").orEmpty().trim()
                        .ifBlank { "অ্যাডমিন প্যানেল থেকে এই ফোনটি ডিসকানেক্ট করা হয়েছে — অ্যাপ রিসেট ও ডেটা ক্লিয়ার করা হয়েছে।" }
                    DeviceDisconnectManager.executeFullResetAndWipe(
                        context = context,
                        repository = repository,
                        reasonMessage = reason,
                        showNotification = true
                    )
                    return@withContext RemoteConfigSyncResult(
                        success = false,
                        updated = false,
                        deviceDisconnected = true,
                        statusMessage = reason
                    )
                }

                if (response.code == 404) {
                    return@withContext RemoteConfigSyncResult(
                        success = false,
                        updated = false,
                        statusMessage = "ডিফল্ট কনফিগ সক্রিয় (app_config.php অপেক্ষমাণ)"
                    )
                }
                if (!response.isSuccessful) {
                    return@withContext RemoteConfigSyncResult(
                        success = false,
                        updated = false,
                        statusMessage = "কনফিগ HTTP ${response.code}"
                    )
                }

                val rootObj = parsedJson
                    ?: return@withContext RemoteConfigSyncResult(
                        success = false,
                        updated = false,
                        statusMessage = "অবৈধ কনফিগ JSON"
                    )
                val responsePanelId = rootObj.optString("panel_id", "").trim()

                // Strict multi-panel isolation: never apply another panel's config
                if (config.panelId.isNotBlank() &&
                    responsePanelId.isNotBlank() &&
                    !responsePanelId.equals(config.panelId, ignoreCase = true)
                ) {
                    return@withContext RemoteConfigSyncResult(
                        success = false,
                        updated = false,
                        statusMessage = "প্যানেল আইডি অমিল হওয়ায় কনফিগ উপেক্ষিত"
                    )
                }

                if (config.panelId.isBlank() && responsePanelId.isNotBlank()) {
                    repository.updateSessionFromWeb(
                        role = null,
                        userId = null,
                        userName = null,
                        panelId = responsePanelId
                    )
                }

                val boundRoot = config.boundStoreUrl.trim().trimEnd('/')
                val parsed = parseRemoteControlSettings(
                    sourceObj = rootObj,
                    fallbackBaseUrl = config.baseUrl,
                    fallbackAttendanceUrl = config.attendanceUrl,
                    fallbackTasksUrl = config.tasksUrl,
                    fallbackPrimaryLabel = config.effectiveStoreDisplayName,
                    includeDefaultIsp = !config.isCustomStoreBound,
                    boundStoreRootUrl = boundRoot,
                    previousSettings = config.remoteControl
                )
                    ?: return@withContext RemoteConfigSyncResult(
                        success = false,
                        updated = false,
                        statusMessage = "কনফিগ পার্স করা যায়নি"
                    )

                val rawOverrides = extractUrlOverrides(rootObj, boundRoot.ifBlank { config.baseUrl })
                val urlOverrides = rawOverrides.filter { (k, v) ->
                    if (k == "base_url" && boundRoot.isNotBlank()) {
                        !isGlobalPortalUrlForBoundStore(v, boundRoot)
                    } else {
                        true
                    }
                }
                val brandingUpdate = extractBrandingUpdate(rootObj, boundRoot.ifBlank { config.baseUrl })
                repository.saveRemoteControl(parsed, urlOverrides, brandingUpdate)

                val latestConfig = repository.getConfigSnapshot()
                val gpsFulfilled = handleRemoteGpsRequestObject(
                    sourceObj = rootObj,
                    config = latestConfig,
                    context = context,
                    repository = repository
                )

                processEmergencyAlertsFromJson(
                    rootObj = rootObj,
                    config = latestConfig,
                    context = context,
                    repository = repository
                )

                val configChanged = parsed.configVersion != config.remoteControl.configVersion ||
                    parsed != config.remoteControl
                if (configChanged && parsed.configVersion.isNotBlank()) {
                    DeviceCommandManager.sendConfigAppliedAck(
                        context = context,
                        repository = repository,
                        config = latestConfig
                    )
                }

                val rebootTriggered = DeviceCommandManager.processRemoteCommandsIfNeeded(
                    context = context,
                    repository = repository,
                    config = latestConfig,
                    isBackground = isBackground
                )

                RemoteConfigSyncResult(
                    success = true,
                    updated = configChanged,
                    gpsRequestFulfilled = gpsFulfilled,
                    rebootTriggered = rebootTriggered,
                    settings = parsed,
                    statusMessage = "প্যানেল কনফিগ আপডেট হয়েছে"
                )
            }
        } catch (_: Exception) {
            RemoteConfigSyncResult(
                success = false,
                updated = false,
                statusMessage = "কনফিগ সিঙ্ক অফলাইন"
            )
        }
    }

    private fun buildConfigUrl(config: PortalConfig, deviceId: String): String {
        return Uri.parse(config.configApiUrl)
            .buildUpon()
            .appendQueryParameter("role", config.userRole.key)
            .apply {
                if (deviceId.isNotBlank()) {
                    appendQueryParameter("device_id", deviceId)
                }
                if (config.panelId.isNotBlank()) {
                    appendQueryParameter("panel_id", config.panelId)
                }
                if (config.storeCode.isNotBlank()) {
                    appendQueryParameter("store_code", config.storeCode)
                }
                if (config.userId.isNotBlank()) {
                    appendQueryParameter("user_id", config.userId)
                }
                if (config.remoteControl.configVersion.isNotBlank()) {
                    appendQueryParameter("config_version", config.remoteControl.configVersion)
                }
            }
            .build()
            .toString()
    }

    companion object {
        suspend fun processEmergencyAlertsFromJson(
            rootObj: JSONObject,
            config: PortalConfig,
            context: Context,
            repository: StorePreferencesRepository
        ) {
            val containerObj = rootObj.optJSONObject("app_config")
                ?: rootObj.optJSONObject("config")
                ?: rootObj
            val array = rootObj.optJSONArray("emergency_alerts")
                ?: containerObj.optJSONArray("emergency_alerts")
            val single = rootObj.optJSONObject("emergency_alert")
                ?: containerObj.optJSONObject("emergency_alert")

            val parsedList = buildList {
                if (array != null) {
                    for (i in 0 until array.length()) {
                        array.optJSONObject(i)?.let { obj ->
                            parseEmergencyAlert(obj, config)?.let { add(it) }
                        }
                    }
                }
                if (single != null) {
                    parseEmergencyAlert(single, config)?.let { add(it) }
                }
            }

            for (alert in parsedList) {
                if (!NotificationPolicyResolver.isEmergencyAlertForCurrentUser(alert, config)) continue
                if (repository.isEmergencyAcknowledged(alert.id)) continue

                val inboxItem = StoreNotification(
                    id = alert.id,
                    type = NotificationEventType.EMERGENCY_ALERT,
                    title = alert.title,
                    message = alert.message,
                    actorName = alert.senderName,
                    panelId = alert.panelId.ifBlank { config.panelId },
                    targetRole = alert.targetRole,
                    targetUserId = alert.targetUserIds.joinToString(","),
                    targetUrl = alert.targetUrl.ifBlank { config.baseUrl },
                    timestampMillis = alert.timestampMillis,
                    isRead = false,
                    voiceText = alert.voiceText,
                    isEmergency = true,
                    emergencyDeliveryType = alert.deliveryType,
                    bypassSilent = alert.bypassSilent,
                    requireAcknowledge = alert.requireAcknowledge
                )
                val isNew = repository.recordIncomingNotification(inboxItem, deduplicate = true)
                repository.savePendingEmergencyAlert(alert)
                DeviceCommandManager.publishActiveEmergencyAlert(alert)
                if (isNew) {
                    NotificationHelper.showEmergencyNotification(
                        context = context,
                        alert = alert,
                        voiceLanguage = config.remoteControl.voiceLanguage
                    )
                }
            }
        }

        fun parseEmergencyAlert(obj: JSONObject, config: PortalConfig): EmergencyAlert? {
            val id = obj.optString("id", obj.optString("alert_id", "")).trim()
            val title = obj.optString("title", "").trim()
            val message = obj.optString("message", obj.optString("body", "")).trim()
            if (title.isBlank() && message.isBlank()) return null

            val effectiveId = id.ifBlank {
                "emg_${obj.optLong("created_at", obj.optLong("timestamp", System.currentTimeMillis()))}_${title.hashCode()}"
            }
            val rawTs = obj.optLong("created_at", obj.optLong("timestamp", System.currentTimeMillis()))
            val millis = if (rawTs in 1L..9_999_999_999L) rawTs * 1000L else rawTs

            val userIds = buildList {
                val arr = obj.optJSONArray("target_user_ids")
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val u = arr.optString(i).trim()
                        if (u.isNotBlank()) add(u)
                    }
                }
                val singleUser = obj.optString("target_user_id", "").trim()
                if (singleUser.isNotBlank()) {
                    singleUser.split(",", "|").map { it.trim() }.filter { it.isNotBlank() }.forEach { add(it) }
                }
            }.distinct()

            return EmergencyAlert(
                id = effectiveId,
                title = title.ifBlank { "ইমার্জেন্সি অ্যালার্ট" },
                message = message.ifBlank { title },
                voiceText = obj.optString("voice_text", "").trim(),
                deliveryType = EmergencyDeliveryType.fromKey(
                    obj.optString("delivery_type", obj.optString("mode", obj.optString("emergency_mode", "full_screen_sound_voice")))
                ),
                bypassSilent = NotificationPolicyResolver.parseStrictBoolean(obj, "bypass_silent", true),
                requireAcknowledge = NotificationPolicyResolver.parseStrictBoolean(obj, "require_acknowledge", true),
                senderName = obj.optString("sender_name", obj.optString("actor_name", "Admin Panel")).trim()
                    .ifBlank { "Admin Panel" },
                panelId = obj.optString("panel_id", config.panelId).trim(),
                targetRole = obj.optString("target_role", "all").trim().lowercase().ifBlank { "all" },
                targetUserIds = userIds,
                targetUrl = obj.optString("target_url", "").trim(),
                timestampMillis = millis,
                isAcknowledged = false
            )
        }

        suspend fun handleRemoteGpsRequestObject(
            sourceObj: JSONObject,
            config: PortalConfig,
            context: Context,
            repository: StorePreferencesRepository
        ): Boolean {
            val containerObj = sourceObj.optJSONObject("app_config")
                ?: sourceObj.optJSONObject("config")
                ?: sourceObj
            val gpsSettingsObj = containerObj.optJSONObject("gps_settings") ?: sourceObj.optJSONObject("gps_settings")
            val gpsReqObj = sourceObj.optJSONObject("gps_request")
                ?: containerObj.optJSONObject("gps_request")
                ?: gpsSettingsObj?.optJSONObject("gps_request")

            var requestId = gpsReqObj?.optString("request_id", "").orEmpty().trim()
                .ifBlank { gpsReqObj?.optString("id", "").orEmpty().trim() }
                .ifBlank { gpsSettingsObj?.optString("gps_request_id", "").orEmpty().trim() }
                .ifBlank { containerObj.optString("gps_request_id", "").trim() }
                .ifBlank { sourceObj.optString("gps_request_id", "").trim() }

            val requestFlag = NotificationPolicyResolver.parseNullableStrictBoolean(gpsReqObj, "requested")
                ?: NotificationPolicyResolver.parseNullableStrictBoolean(gpsSettingsObj, "request_gps_now")
                ?: NotificationPolicyResolver.parseNullableStrictBoolean(containerObj, "request_gps_now")
                ?: false

            if (requestId.isBlank() && requestFlag) {
                requestId = "req_flag_${containerObj.optString("config_version", System.currentTimeMillis().toString())}"
            }
            if (requestId.isBlank()) return false

            if (gpsReqObj != null) {
                val reqPanelId = gpsReqObj.optString("panel_id", "").trim()
                if (config.panelId.isNotBlank() &&
                    reqPanelId.isNotBlank() &&
                    !reqPanelId.equals(config.panelId, ignoreCase = true)
                ) {
                    return false
                }
                val reqRole = gpsReqObj.optString("target_role", "all").trim().lowercase()
                if (reqRole.isNotBlank() && reqRole != "all" && !reqRole.equals(config.userRole.key, ignoreCase = true)) {
                    return false
                }
                val reqUserId = gpsReqObj.optString("target_user_id", "").trim()
                if (reqUserId.isNotBlank() && config.userId.isNotBlank() && !reqUserId.equals(config.userId, ignoreCase = true)) {
                    return false
                }
            }

            if (repository.isGpsRequestFulfilled(requestId)) {
                return false
            }

            val snapshot = OnDemandGpsCapturer(context, repository).captureAndUploadIfAllowed(
                trigger = GpsUploadTrigger.PANEL_REQUEST,
                requestId = requestId,
                isBackground = true
            )
            return snapshot != null
        }

        fun extractUrlOverrides(
            rootObj: JSONObject,
            baseUrlForRelative: String = DEFAULT_BASE_URL
        ): Map<String, String> {
            val urlsObj = rootObj.optJSONObject("urls")
                ?: rootObj.optJSONObject("app_config")?.optJSONObject("urls")
                ?: rootObj
            val overrides = mutableMapOf<String, String>()
            listOf(
                "base_url",
                "attendance_url",
                "tasks_url",
                "notification_api_url",
                "location_api_url",
                "sync_gps_api_url",
                "config_api_url",
                "device_ack_api_url"
            ).forEach { key ->
                val valStr = urlsObj.optString(key, "").trim()
                if (valStr.startsWith("https://", ignoreCase = true) ||
                    valStr.startsWith("http://", ignoreCase = true) ||
                    valStr.startsWith("/")
                ) {
                    overrides[key] = resolveUrlAgainstBase(valStr, baseUrlForRelative)
                }
            }
            return overrides
        }

        fun extractBrandingUpdate(
            rootObj: JSONObject,
            baseUrlForRelative: String = DEFAULT_BASE_URL
        ): StoreBrandingUpdate? {
            val obj = rootObj.optJSONObject("app_config")
                ?: rootObj.optJSONObject("config")
                ?: rootObj
            val brandObj = obj.optJSONObject("branding")
                ?: obj.optJSONObject("display_settings")
                ?: rootObj.optJSONObject("branding")
                ?: rootObj.optJSONObject("display_settings")

            fun readField(vararg keys: String): String {
                for (k in keys) {
                    val v1 = brandObj?.optString(k, "").orEmpty().trim()
                    if (v1.isNotBlank()) return v1
                    val v2 = obj.optString(k, "").trim()
                    if (v2.isNotBlank()) return v2
                    val v3 = rootObj.optString(k, "").trim()
                    if (v3.isNotBlank()) return v3
                }
                return ""
            }

            val storeCode = readField("store_code")
            val storeName = readField("store_name")
            val appTitle = readField("app_title", "display_title")
            val rawLogo = readField("logo_url", "app_logo_url")
            val logoUrl = if (rawLogo.isNotBlank()) resolveUrlAgainstBase(rawLogo, baseUrlForRelative) else ""
            val themeColor = readField("theme_color", "primary_color")
            val storeTagline = readField("store_tagline", "tagline", "app_tagline")
            val providerName = readField("provider_name", "company_name")
            val providerTag = readField("provider_tag", "company_tagline")
            val contactPhone = readField("contact_phone", "support_phone", "contact_number")
            val websiteUrl = readField("website_url", "web_url", "company_website")
            val welcomeBanner = readField("welcome_banner", "preview_notice", "welcome_message")
            val dashboardSubtitle = readField("dashboard_subtitle", "header_subtitle")

            if (storeCode.isBlank() &&
                storeName.isBlank() &&
                appTitle.isBlank() &&
                logoUrl.isBlank() &&
                themeColor.isBlank() &&
                storeTagline.isBlank() &&
                providerName.isBlank() &&
                providerTag.isBlank() &&
                contactPhone.isBlank() &&
                websiteUrl.isBlank() &&
                welcomeBanner.isBlank() &&
                dashboardSubtitle.isBlank()
            ) {
                return null
            }
            return StoreBrandingUpdate(
                storeCode = storeCode.ifBlank { null },
                storeName = storeName.ifBlank { null },
                appTitle = appTitle.ifBlank { null },
                logoUrl = logoUrl.ifBlank { null },
                themeColorHex = themeColor.ifBlank { null },
                storeTagline = storeTagline.ifBlank { null },
                providerName = providerName.ifBlank { null },
                providerTag = providerTag.ifBlank { null },
                contactPhone = contactPhone.ifBlank { null },
                websiteUrl = websiteUrl.ifBlank { null },
                welcomeBanner = welcomeBanner.ifBlank { null },
                dashboardSubtitle = dashboardSubtitle.ifBlank { null }
            )
        }

        fun parseRemoteControlSettings(
            sourceObj: JSONObject,
            fallbackBaseUrl: String = DEFAULT_BASE_URL,
            fallbackAttendanceUrl: String = DEFAULT_ATTENDANCE_URL,
            fallbackTasksUrl: String = DEFAULT_TASKS_URL,
            fallbackPrimaryLabel: String = "বাংলা স্টোর",
            includeDefaultIsp: Boolean = true,
            boundStoreRootUrl: String = "",
            previousSettings: RemoteControlSettings? = null
        ): RemoteControlSettings? {
            val obj = sourceObj.optJSONObject("app_config")
                ?: sourceObj.optJSONObject("config")
                ?: sourceObj

            val hasAnyControlField = obj.has("top_tabs") ||
                obj.has("bottom_tabs") ||
                obj.has("bottom_nav") ||
                obj.has("notification_settings") ||
                sourceObj.has("notification_settings") ||
                obj.has("gps_settings") ||
                obj.has("task_settings") ||
                obj.has("remote_commands") ||
                sourceObj.has("remote_commands") ||
                obj.has("maintenance") ||
                sourceObj.has("maintenance") ||
                obj.has("branding") ||
                obj.has("display_settings") ||
                obj.has("config_version") ||
                sourceObj.has("config_version") ||
                obj.has("reboot_token") ||
                sourceObj.has("reboot_token") ||
                obj.has("panel_name") ||
                obj.has("store_name") ||
                obj.has("app_title")
            if (!hasAnyControlField) return null

            val notifObj = obj.optJSONObject("notification_settings")
                ?: sourceObj.optJSONObject("notification_settings")
                ?: obj
            val gpsObj = obj.optJSONObject("gps_settings") ?: obj
            val taskObj = obj.optJSONObject("task_settings") ?: obj
            val cmdObj = obj.optJSONObject("remote_commands")
                ?: sourceObj.optJSONObject("remote_commands")
                ?: obj
            val maintObj = obj.optJSONObject("maintenance")
                ?: sourceObj.optJSONObject("maintenance")
                ?: obj

            val prev = previousSettings

            val defaultTop = prev?.topTabs?.takeIf { it.isNotEmpty() } ?: defaultTopTabs(
                primaryUrl = fallbackBaseUrl,
                primaryLabel = fallbackPrimaryLabel,
                includeDefaultIsp = includeDefaultIsp
            )
            val defaultBottom = prev?.bottomTabs?.takeIf { it.isNotEmpty() } ?: defaultBottomTabs(
                baseUrl = fallbackBaseUrl,
                attendanceUrl = fallbackAttendanceUrl,
                tasksUrl = fallbackTasksUrl
            )

            val relativeBase = boundStoreRootUrl.trim().trimEnd('/').ifBlank { fallbackBaseUrl }
            val parsedTopTabs = parseTopTabs(obj.optJSONArray("top_tabs"), relativeBase)
                .ifEmpty { defaultTop }
                .let { list ->
                    val withPrimary = if (list.any { it.isPrimaryStore }) {
                        list
                    } else {
                        list.mapIndexed { idx, tab ->
                            if (idx == 0) tab.copy(isPrimaryStore = true) else tab
                        }
                    }
                    if (boundStoreRootUrl.isNotBlank()) {
                        withPrimary.map { tab ->
                            if (tab.isPrimaryStore && isGlobalPortalUrlForBoundStore(tab.url, boundStoreRootUrl)) {
                                tab.copy(url = fallbackBaseUrl)
                            } else {
                                tab
                            }
                        }
                    } else {
                        withPrimary
                    }
                }

            val bottomJsonArray = obj.optJSONArray("bottom_tabs") ?: obj.optJSONArray("bottom_nav")
            val parsedBottomTabs = parseBottomTabs(bottomJsonArray, relativeBase)
                .ifEmpty { defaultBottom }
                .let { list ->
                    if (boundStoreRootUrl.isNotBlank()) {
                        list.map { tab ->
                            if (tab.id.equals("portal", ignoreCase = true) &&
                                isGlobalPortalUrlForBoundStore(tab.url, boundStoreRootUrl)
                            ) {
                                tab.copy(url = fallbackBaseUrl)
                            } else {
                                tab
                            }
                        }
                    } else {
                        list
                    }
                }

            val allowedEventsArr = notifObj.optJSONArray("allowed_event_types")
                ?: obj.optJSONArray("allowed_event_types")
            val allowedEvents = if (allowedEventsArr != null) {
                parseStringList(allowedEventsArr)
            } else {
                prev?.allowedEventTypes ?: emptyList()
            }

            val refreshTabsArr = taskObj.optJSONArray("refresh_only_on_tabs")
                ?: obj.optJSONArray("refresh_only_on_tabs")
            val refreshTabs = if (refreshTabsArr != null) {
                parseStringList(refreshTabsArr)
            } else {
                prev?.refreshOnlyOnTabs ?: listOf("tasks")
            }

            val gpsMode = if (gpsObj.has("mode") || gpsObj.has("gps_mode")) {
                GpsCollectionMode.fromKey(
                    gpsObj.optString("mode", gpsObj.optString("gps_mode", "on_demand_or_hourly"))
                )
            } else {
                prev?.gpsMode ?: GpsCollectionMode.ON_DEMAND_OR_HOURLY
            }
            val defaultGpsInterval = if (gpsMode == GpsCollectionMode.ON_DEMAND_OR_HOURLY) 3600 else 30

            val resolvedPanelName = obj.optString("panel_name", sourceObj.optString("panel_name", ""))
                .ifBlank { obj.optString("store_name", sourceObj.optString("store_name", "")) }
                .ifBlank { prev?.panelName.orEmpty() }

            // Strictly parse sound_enabled & voice_enabled using PHP-safe strict boolean parser!
            // Supports server-resolved per-user effective flags as well as global flags.
            val userPolicyObj = notifObj.optJSONObject("effective_user_policy")
                ?: obj.optJSONObject("effective_user_policy")
                ?: sourceObj.optJSONObject("effective_user_policy")

            val rawAudioMode = userPolicyObj?.optString("audio_mode", "").orEmpty().trim()
                .ifBlank { notifObj.optString("audio_mode", "").trim() }
                .ifBlank { notifObj.optString("alert_audio_mode", "").trim() }
                .ifBlank { notifObj.optString("notification_audio_type", "").trim() }
                .ifBlank { obj.optString("audio_mode", "").trim() }
                .ifBlank { obj.optString("alert_audio_mode", "").trim() }

            val soundEnabledFlag: Boolean? = NotificationPolicyResolver.parseNullableStrictBoolean(userPolicyObj, "sound_enabled")
                ?: NotificationPolicyResolver.parseNullableStrictBoolean(notifObj, "sound_enabled")
                ?: NotificationPolicyResolver.parseNullableStrictBoolean(obj, "sound_enabled")

            val voiceEnabledFlag: Boolean? = NotificationPolicyResolver.parseNullableStrictBoolean(userPolicyObj, "voice_enabled")
                ?: NotificationPolicyResolver.parseNullableStrictBoolean(notifObj, "voice_enabled")
                ?: NotificationPolicyResolver.parseNullableStrictBoolean(obj, "voice_enabled")

            val parsedAudioMode = if (rawAudioMode.isNotBlank() || soundEnabledFlag != null || voiceEnabledFlag != null) {
                AlertAudioMode.fromKeyOrFlags(
                    raw = rawAudioMode,
                    soundEnabled = soundEnabledFlag,
                    voiceEnabled = voiceEnabledFlag
                )
            } else {
                prev?.alertAudioMode ?: AlertAudioMode.SOUND_AND_VOICE
            }

            val effectiveSoundEnabled = soundEnabledFlag
                ?: if (rawAudioMode.isNotBlank()) parsedAudioMode.includesSound else (prev?.soundEnabled ?: true)
            val effectiveVoiceEnabled = voiceEnabledFlag
                ?: if (rawAudioMode.isNotBlank()) parsedAudioMode.includesVoice else (prev?.voiceEnabled ?: true)

            val schedObj = notifObj.optJSONObject("voice_schedule")
                ?: obj.optJSONObject("voice_schedule")
                ?: sourceObj.optJSONObject("voice_schedule")
            val parsedVoiceSchedule = if (schedObj != null) {
                VoiceScheduleSettings(
                    enabled = NotificationPolicyResolver.parseStrictBoolean(schedObj, "enabled", false),
                    startTime = schedObj.optString("start_time", schedObj.optString("from", "09:00")).trim().ifBlank { "09:00" },
                    endTime = schedObj.optString("end_time", schedObj.optString("to", "22:00")).trim().ifBlank { "22:00" },
                    timezone = schedObj.optString("timezone", "Asia/Dhaka").trim().ifBlank { "Asia/Dhaka" }
                )
            } else if (notifObj.has("voice_schedule_enabled") || obj.has("voice_schedule_enabled")) {
                VoiceScheduleSettings(
                    enabled = NotificationPolicyResolver.parseStrictBoolean(
                        notifObj,
                        "voice_schedule_enabled",
                        NotificationPolicyResolver.parseStrictBoolean(obj, "voice_schedule_enabled", false)
                    ),
                    startTime = notifObj.optString("voice_start_time", obj.optString("voice_start_time", "09:00")).trim().ifBlank { "09:00" },
                    endTime = notifObj.optString("voice_end_time", obj.optString("voice_end_time", "22:00")).trim().ifBlank { "22:00" },
                    timezone = notifObj.optString("voice_timezone", "Asia/Dhaka").trim().ifBlank { "Asia/Dhaka" }
                )
            } else {
                prev?.voiceSchedule ?: VoiceScheduleSettings()
            }

            val userOverridesObj = notifObj.optJSONObject("user_audio_overrides")
                ?: notifObj.optJSONObject("user_notification_rules")
                ?: obj.optJSONObject("user_audio_overrides")
            val parsedUserOverrides = if (userOverridesObj != null) {
                parseAudioOverridesMap(userOverridesObj)
            } else {
                prev?.userAudioOverrides ?: emptyMap()
            }

            val roleOverridesObj = notifObj.optJSONObject("role_audio_overrides")
                ?: notifObj.optJSONObject("role_notification_rules")
                ?: obj.optJSONObject("role_audio_overrides")
            val parsedRoleOverrides = if (roleOverridesObj != null) {
                parseAudioOverridesMap(roleOverridesObj)
            } else {
                prev?.roleAudioOverrides ?: emptyMap()
            }

            val voiceAllowedArr = notifObj.optJSONArray("voice_allowed_user_ids")
                ?: obj.optJSONArray("voice_allowed_user_ids")
            val parsedVoiceAllowed = if (voiceAllowedArr != null) {
                parseStringList(voiceAllowedArr)
            } else {
                prev?.voiceAllowedUserIds ?: emptyList()
            }

            val voiceBlockedArr = notifObj.optJSONArray("voice_blocked_user_ids")
                ?: obj.optJSONArray("voice_blocked_user_ids")
            val parsedVoiceBlocked = if (voiceBlockedArr != null) {
                parseStringList(voiceBlockedArr)
            } else {
                prev?.voiceBlockedUserIds ?: emptyList()
            }

            val parsedVoiceLanguage = notifObj.optString("voice_language", "")
                .ifBlank { obj.optString("voice_language", "") }
                .trim()
                .ifBlank { prev?.voiceLanguage ?: "bn-BD" }

            val rawSilentBehavior = notifObj.optString("silent_mode_behavior", "")
                .ifBlank { notifObj.optString("silent_behavior", "") }
                .ifBlank { notifObj.optString("phone_silent_mode", "") }
                .ifBlank { notifObj.optString("on_phone_silent", "") }
                .ifBlank { obj.optString("silent_mode_behavior", "") }
                .ifBlank { obj.optString("phone_silent_mode", "") }
                .trim()
            val parsedSilentBehavior = if (rawSilentBehavior.isNotBlank()) {
                SilentModeBehavior.fromKey(rawSilentBehavior)
            } else {
                prev?.silentModeBehavior ?: SilentModeBehavior.VIBRATE_AND_SOUND
            }

            val rawDeliveryMode = notifObj.optString("delivery_mode", "")
                .ifBlank { notifObj.optString("alert_delivery_mode", "") }
                .trim()
            val parsedDeliveryMode = if (rawDeliveryMode.isNotBlank()) {
                AlertDeliveryMode.fromKey(rawDeliveryMode)
            } else {
                prev?.alertDeliveryMode ?: AlertDeliveryMode.POPUP_SOUND
            }

            val parsedNotifsEnabled = NotificationPolicyResolver.parseNullableStrictBoolean(notifObj, "enabled")
                ?: NotificationPolicyResolver.parseNullableStrictBoolean(notifObj, "notifications_enabled")
                ?: prev?.notificationsEnabled
                ?: true

            val parsedRebootToken = cmdObj.optString("reboot_token", "")
                .ifBlank { cmdObj.optString("force_reboot_token", "") }
                .ifBlank { obj.optString("reboot_token", "") }
                .ifBlank { sourceObj.optString("reboot_token", "") }
                .trim()
                .ifBlank { prev?.rebootToken.orEmpty() }

            val parsedRebootMode = RemoteRebootMode.fromKey(
                cmdObj.optString("reboot_mode", obj.optString("reboot_mode", prev?.rebootMode?.key ?: "soft_keep_login"))
            )
            val parsedRebootMsg = cmdObj.optString("reboot_message", obj.optString("reboot_message", "")).trim()
                .ifBlank { prev?.rebootMessage.orEmpty() }

            val parsedCacheToken = cmdObj.optString("clear_cache_token", "")
                .ifBlank { obj.optString("clear_cache_token", "") }
                .ifBlank { sourceObj.optString("clear_cache_token", "") }
                .trim()
                .ifBlank { prev?.clearCacheToken.orEmpty() }

            val parsedMaintEnabled = NotificationPolicyResolver.parseNullableStrictBoolean(maintObj, "enabled")
                ?: NotificationPolicyResolver.parseNullableStrictBoolean(obj, "maintenance_enabled")
                ?: NotificationPolicyResolver.parseNullableStrictBoolean(sourceObj, "maintenance_enabled")
                ?: prev?.maintenanceEnabled
                ?: false
            val parsedMaintTitle = maintObj.optString("title", obj.optString("maintenance_title", "")).trim()
                .ifBlank { prev?.maintenanceTitle.orEmpty() }
            val parsedMaintMessage = maintObj.optString("message", obj.optString("maintenance_message", "")).trim()
                .ifBlank { prev?.maintenanceMessage.orEmpty() }

            val resolvedConfigVersion = obj.optString("config_version", sourceObj.optString("config_version", ""))
                .trim()
                .ifBlank { prev?.configVersion.orEmpty() }

            return RemoteControlSettings(
                configVersion = resolvedConfigVersion,
                panelName = resolvedPanelName,
                topTabs = parsedTopTabs,
                bottomTabs = parsedBottomTabs,
                notificationsEnabled = parsedNotifsEnabled,
                alertDeliveryMode = parsedDeliveryMode,
                alertAudioMode = parsedAudioMode,
                soundEnabled = effectiveSoundEnabled,
                voiceEnabled = effectiveVoiceEnabled,
                voiceSchedule = parsedVoiceSchedule,
                userAudioOverrides = parsedUserOverrides,
                roleAudioOverrides = parsedRoleOverrides,
                voiceAllowedUserIds = parsedVoiceAllowed,
                voiceBlockedUserIds = parsedVoiceBlocked,
                silentModeBehavior = parsedSilentBehavior,
                voiceLanguage = parsedVoiceLanguage,
                syncIntervalSeconds = notifObj.optInt(
                    "sync_interval_seconds",
                    prev?.syncIntervalSeconds ?: 30
                ).coerceIn(10, 3600),
                backgroundSyncEnabled = NotificationPolicyResolver.parseStrictBoolean(
                    notifObj,
                    "background_sync_enabled",
                    prev?.backgroundSyncEnabled ?: true
                ),
                allowedEventTypes = allowedEvents,
                gpsEnabled = NotificationPolicyResolver.parseNullableStrictBoolean(gpsObj, "enabled")
                    ?: NotificationPolicyResolver.parseNullableStrictBoolean(gpsObj, "gps_enabled")
                    ?: prev?.gpsEnabled
                    ?: true,
                gpsMode = gpsMode,
                gpsIntervalSeconds = gpsObj.optInt(
                    "interval_seconds",
                    gpsObj.optInt("gps_interval_seconds", prev?.gpsIntervalSeconds ?: defaultGpsInterval)
                ).coerceIn(10, 86400),
                gpsMinDistanceMeters = gpsObj.optDouble(
                    "min_distance_meters",
                    gpsObj.optDouble("gps_min_distance_meters", (prev?.gpsMinDistanceMeters ?: 10f).toDouble())
                ).toFloat().coerceIn(0f, 5000f),
                gpsBackgroundEnabled = NotificationPolicyResolver.parseNullableStrictBoolean(gpsObj, "background_enabled")
                    ?: NotificationPolicyResolver.parseNullableStrictBoolean(gpsObj, "gps_background_enabled")
                    ?: prev?.gpsBackgroundEnabled
                    ?: true,
                taskAutoRefreshEnabled = NotificationPolicyResolver.parseNullableStrictBoolean(taskObj, "auto_refresh_on_update")
                    ?: NotificationPolicyResolver.parseNullableStrictBoolean(taskObj, "task_auto_refresh_enabled")
                    ?: prev?.taskAutoRefreshEnabled
                    ?: true,
                taskRefreshMode = if (taskObj.has("refresh_mode") || taskObj.has("task_refresh_mode")) {
                    TaskRefreshMode.fromKey(
                        taskObj.optString("refresh_mode", taskObj.optString("task_refresh_mode", "version_and_events"))
                    )
                } else {
                    prev?.taskRefreshMode ?: TaskRefreshMode.VERSION_AND_EVENTS
                },
                refreshCooldownSeconds = taskObj.optInt(
                    "refresh_cooldown_seconds",
                    taskObj.optInt("task_refresh_cooldown_seconds", prev?.refreshCooldownSeconds ?: 20)
                ).coerceIn(5, 3600),
                refreshOnlyOnTabs = refreshTabs,
                rebootToken = parsedRebootToken,
                rebootMode = parsedRebootMode,
                rebootMessage = parsedRebootMsg,
                clearCacheToken = parsedCacheToken,
                maintenanceEnabled = parsedMaintEnabled,
                maintenanceTitle = parsedMaintTitle,
                maintenanceMessage = parsedMaintMessage
            )
        }

        private fun parseAudioOverridesMap(obj: JSONObject): Map<String, AlertAudioMode> {
            val result = mutableMapOf<String, AlertAudioMode>()
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next().trim().lowercase()
                if (k.isBlank()) continue
                val rawVal = obj.opt(k)
                val mode = when (rawVal) {
                    is String -> AlertAudioMode.fromKeyOrFlags(rawVal)
                    is JSONObject -> AlertAudioMode.fromKeyOrFlags(
                        raw = rawVal.optString("audio_mode", rawVal.optString("mode", "")),
                        soundEnabled = NotificationPolicyResolver.parseNullableStrictBoolean(rawVal, "sound_enabled"),
                        voiceEnabled = NotificationPolicyResolver.parseNullableStrictBoolean(rawVal, "voice_enabled")
                    )
                    else -> null
                }
                if (mode != null) result[k] = mode
            }
            return result
        }

        private fun parseTopTabs(
            array: JSONArray?,
            baseUrlForRelative: String
        ): List<RemoteTopTab> {
            if (array == null || array.length() == 0) return emptyList()
            return buildList {
                for (i in 0 until array.length()) {
                    val item = array.optJSONObject(i) ?: continue
                    val id = item.optString("id").trim()
                        .ifBlank { item.optString("key").trim() }
                        .ifBlank { "tab_$i" }
                    val label = item.optString("label").trim()
                        .ifBlank { item.optString("title").trim() }
                        .ifBlank { item.optString("name").trim() }
                    val url = item.optString("url").trim()
                        .ifBlank { item.optString("link").trim() }
                    if (id.isBlank() || label.isBlank() || url.isBlank()) continue
                    add(
                        RemoteTopTab(
                            id = id,
                            label = label,
                            url = resolveUrlAgainstBase(url, baseUrlForRelative),
                            icon = item.optString("icon", "storefront").trim().ifBlank { "storefront" },
                            roles = parseStringList(item.optJSONArray("roles")).ifEmpty { listOf("all") },
                            enabled = NotificationPolicyResolver.parseStrictBoolean(item, "enabled", true),
                            isPrimaryStore = NotificationPolicyResolver.parseStrictBoolean(
                                item,
                                "is_primary_store",
                                id == "bangla_store" || i == 0
                            )
                        )
                    )
                }
            }
        }

        private fun parseBottomTabs(
            array: JSONArray?,
            baseUrlForRelative: String
        ): List<RemoteBottomTab> {
            if (array == null || array.length() == 0) return emptyList()
            return buildList {
                for (i in 0 until array.length()) {
                    val item = array.optJSONObject(i) ?: continue
                    val id = item.optString("id").trim()
                        .ifBlank { item.optString("key").trim() }
                        .ifBlank { item.optString("route").trim() }
                        .ifBlank { "nav_$i" }
                    val label = item.optString("label").trim()
                        .ifBlank { item.optString("title").trim() }
                        .ifBlank { item.optString("name").trim() }
                    if (id.isBlank() || label.isBlank()) continue
                    val type = item.optString("type", if (id == "alerts") "alerts" else "web")
                        .trim()
                        .lowercase()
                        .ifBlank { "web" }
                    val url = item.optString("url").trim()
                        .ifBlank { item.optString("link").trim() }
                    if (type == "web" && url.isBlank()) continue
                    add(
                        RemoteBottomTab(
                            id = id,
                            label = label,
                            url = if (url.isBlank()) "" else resolveUrlAgainstBase(url, baseUrlForRelative),
                            icon = item.optString("icon", id).trim().ifBlank { id },
                            type = type,
                            roles = parseStringList(item.optJSONArray("roles")).ifEmpty { listOf("all") },
                            enabled = NotificationPolicyResolver.parseStrictBoolean(item, "enabled", true)
                        )
                    )
                }
            }
        }

        private fun parseStringList(array: JSONArray?): List<String> {
            if (array == null || array.length() == 0) return emptyList()
            return buildList {
                for (i in 0 until array.length()) {
                    val value = array.optString(i).trim().lowercase()
                    if (value.isNotBlank()) add(value)
                }
            }
        }

        fun isGlobalPortalUrlForBoundStore(candidateUrl: String, boundStoreRootUrl: String): Boolean {
            val cleanBound = boundStoreRootUrl.trim().trimEnd('/')
            val cleanCandidate = candidateUrl.trim().trimEnd('/')
            if (cleanBound.isBlank() || cleanCandidate.isBlank()) return false

            val boundUri = runCatching { Uri.parse(cleanBound) }.getOrNull() ?: return false
            val candUri = runCatching { Uri.parse(cleanCandidate) }.getOrNull() ?: return false
            val boundHost = boundUri.host.orEmpty().lowercase()
            val candHost = candUri.host.orEmpty().lowercase()
            if (boundHost.isBlank() || candHost != boundHost) return false

            val boundPath = boundUri.path.orEmpty().trimEnd('/').lowercase()
            val candPath = candUri.path.orEmpty().trimEnd('/').lowercase()

            if (boundPath.isNotBlank() && !candPath.startsWith(boundPath)) {
                val parentPath = boundPath.substringBeforeLast('/', missingDelimiterValue = "")
                val isParentRoot = candPath.isBlank() ||
                    candPath == parentPath ||
                    candPath == "$parentPath/index.php" ||
                    candPath == "$parentPath/login" ||
                    candPath == "$parentPath/login.php" ||
                    candPath == "/login" ||
                    candPath == "/login.php"
                if (isParentRoot) return true
            }

            return false
        }

        fun resolveUrlAgainstBase(raw: String, baseUrl: String): String {
            val trimmed = raw.trim()
            if (trimmed.isBlank()) return baseUrl
            return when {
                trimmed.startsWith("https://", ignoreCase = true) -> trimmed
                trimmed.startsWith("http://", ignoreCase = true) ->
                    "https://" + trimmed.removePrefix("http://").removePrefix("HTTP://")
                trimmed.startsWith("/") -> {
                    val parsedBase = runCatching { Uri.parse(baseUrl) }.getOrNull()
                    val scheme = parsedBase?.scheme?.ifBlank { "https" } ?: "https"
                    val authority = parsedBase?.encodedAuthority.orEmpty()
                    if (authority.isNotBlank()) "$scheme://$authority$trimmed" else "${baseUrl.trimEnd('/')}$trimmed"
                }
                !trimmed.contains('.') || trimmed.contains(".php", ignoreCase = true) -> {
                    "${baseUrl.trimEnd('/')}/${trimmed.trimStart('/')}"
                }
                else -> "https://$trimmed"
            }
        }
    }
}
