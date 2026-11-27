package com.example.model

import java.util.Calendar
import java.util.TimeZone

enum class UserRole(
    val key: String,
    val labelBn: String,
    val shortLabel: String
) {
    ADMIN(
        key = "admin",
        labelBn = "অ্যাডমিন (Admin)",
        shortLabel = "Admin"
    ),
    MANAGER(
        key = "manager",
        labelBn = "ম্যানেজার (Manager)",
        shortLabel = "Manager"
    ),
    STAFF(
        key = "staff",
        labelBn = "স্টাফ / কর্মী (Staff)",
        shortLabel = "Staff"
    );

    val canReceiveAttendanceAlerts: Boolean
        get() = this == ADMIN || this == MANAGER

    companion object {
        fun fromKey(raw: String?): UserRole {
            return when (raw?.trim()?.lowercase()) {
                "admin", "super_admin", "superadmin", "owner" -> ADMIN
                "manager", "store_manager", "branch_manager", "supervisor", "maneger" -> MANAGER
                "staff", "employee", "user", "worker", "technician" -> STAFF
                else -> STAFF
            }
        }
    }
}

enum class NotificationEventType(
    val key: String,
    val labelBn: String,
    val labelEn: String
) {
    ATTENDANCE_SUBMITTED(
        key = "attendance_submitted",
        labelBn = "অ্যাটেন্ডেন্স",
        labelEn = "Attendance"
    ),
    TASK_ASSIGNED(
        key = "task_assigned",
        labelBn = "নতুন টাস্ক",
        labelEn = "Task Assigned"
    ),
    TASK_UPDATED(
        key = "task_updated",
        labelBn = "টাস্ক প্রসেস / আপডেট",
        labelEn = "Task In Progress"
    ),
    TASK_COMPLETED(
        key = "task_completed",
        labelBn = "কাজ সম্পন্ন",
        labelEn = "Task Completed"
    ),
    EMERGENCY_ALERT(
        key = "emergency_alert",
        labelBn = "ইমার্জেন্সি অ্যালার্ট",
        labelEn = "Emergency Alert"
    ),
    GPS_REQUEST(
        key = "gps_request",
        labelBn = "GPS অনুরোধ",
        labelEn = "GPS Request"
    ),
    GENERAL(
        key = "general",
        labelBn = "বিজ্ঞপ্তি",
        labelEn = "Notice"
    );

    val isTaskEvent: Boolean
        get() = this == TASK_ASSIGNED || this == TASK_UPDATED || this == TASK_COMPLETED

    companion object {
        fun fromKey(raw: String?): NotificationEventType {
            val normalized = raw?.trim()?.lowercase().orEmpty()
            return when (normalized) {
                "attendance_submitted", "attendance", "staff_attendance" -> ATTENDANCE_SUBMITTED
                "task_assigned", "task_added", "task_created", "new_task" -> TASK_ASSIGNED
                "task_updated", "task_in_progress", "task_processing", "task_process",
                "task_status_changed", "task_started", "task_progress" -> TASK_UPDATED
                "task_completed", "task_done", "task_finished", "task_complete" -> TASK_COMPLETED
                "emergency_alert", "emergency", "urgent_alert", "emergency_message",
                "broadcast_emergency", "sos_alert" -> EMERGENCY_ALERT
                "gps_request", "location_request" -> GPS_REQUEST
                else -> entries.firstOrNull { it.key.equals(normalized, ignoreCase = true) } ?: GENERAL
            }
        }
    }
}

enum class AlertDeliveryMode(val key: String) {
    POPUP_SOUND("popup_sound"),
    SILENT("silent"),
    INBOX_ONLY("inbox_only"),
    OFF("off");

    companion object {
        fun fromKey(raw: String?): AlertDeliveryMode {
            return entries.firstOrNull { it.key.equals(raw?.trim(), ignoreCase = true) } ?: POPUP_SOUND
        }
    }
}

enum class AlertAudioMode(val key: String, val labelBn: String) {
    SOUND_ONLY("sound_only", "শুধু সাউন্ড"),
    VOICE_ONLY("voice_only", "শুধু ভয়েস"),
    SOUND_AND_VOICE("sound_and_voice", "সাউন্ড + ভয়েস"),
    PUSH_ONLY("push_only", "শুধু পুশ (ভয়েস/সাউন্ড ছাড়া)"),
    MUTE("mute", "মিউট (কোনো অডিও নয়)");

    fun withoutVoice(): AlertAudioMode = when (this) {
        SOUND_AND_VOICE -> SOUND_ONLY
        VOICE_ONLY -> PUSH_ONLY
        SOUND_ONLY -> SOUND_ONLY
        PUSH_ONLY -> PUSH_ONLY
        MUTE -> MUTE
    }

    fun withoutSound(): AlertAudioMode = when (this) {
        SOUND_AND_VOICE -> VOICE_ONLY
        SOUND_ONLY -> PUSH_ONLY
        VOICE_ONLY -> VOICE_ONLY
        PUSH_ONLY -> PUSH_ONLY
        MUTE -> MUTE
    }

    val includesVoice: Boolean
        get() = this == VOICE_ONLY || this == SOUND_AND_VOICE

    val includesSound: Boolean
        get() = this == SOUND_ONLY || this == SOUND_AND_VOICE

    companion object {
        fun fromKeyOrFlags(
            raw: String?,
            soundEnabled: Boolean? = null,
            voiceEnabled: Boolean? = null
        ): AlertAudioMode {
            val normalized = raw?.trim()?.lowercase().orEmpty()
            val baseFromKey: AlertAudioMode? = if (normalized.isNotBlank()) {
                when (normalized) {
                    "sound_only", "sound", "chime", "chime_only", "ringtone", "push_sound", "push_and_sound" -> SOUND_ONLY
                    "voice_only", "voice", "tts", "tts_only", "speech", "speech_only" -> VOICE_ONLY
                    "sound_and_voice", "both", "sound_voice", "voice_and_sound", "all" -> SOUND_AND_VOICE
                    "push_only", "push", "silent_push", "visual_only", "banner_only" -> PUSH_ONLY
                    "mute", "muted", "none", "off", "silent", "disabled" -> MUTE
                    else -> entries.firstOrNull { it.key.equals(normalized, ignoreCase = true) }
                }
            } else {
                null
            }

            if (baseFromKey != null) {
                var resolved = baseFromKey
                if (voiceEnabled == false) resolved = resolved.withoutVoice()
                if (soundEnabled == false) resolved = resolved.withoutSound()
                return resolved
            }

            if (soundEnabled != null || voiceEnabled != null) {
                val s = soundEnabled ?: true
                val v = voiceEnabled ?: true
                return when {
                    s && v -> SOUND_AND_VOICE
                    s && !v -> SOUND_ONLY
                    !s && v -> VOICE_ONLY
                    else -> PUSH_ONLY
                }
            }
            return SOUND_AND_VOICE
        }
    }
}

enum class SilentModeBehavior(val key: String, val labelBn: String) {
    VIBRATE_ONLY("vibrate_only", "সাইলেন্টে শুধু ভাইব্রেশন"),
    SOUND_ONLY("sound_only", "সাইলেন্টে শুধু সাউন্ড/ভয়েস"),
    VIBRATE_AND_SOUND("vibrate_and_sound", "সাইলেন্টে ভাইব্রেশন + সাউন্ড");

    companion object {
        fun fromKey(raw: String?): SilentModeBehavior {
            return when (raw?.trim()?.lowercase()) {
                "vibrate_only", "vibrate", "vibration_only", "only_vibrate", "only_vibration" -> VIBRATE_ONLY
                "sound_only", "sound", "audio_only", "only_sound", "sound_no_vibrate" -> SOUND_ONLY
                "vibrate_and_sound", "sound_and_vibrate", "both", "vibrate_sound", "all" -> VIBRATE_AND_SOUND
                else -> entries.firstOrNull { it.key.equals(raw?.trim(), ignoreCase = true) }
                    ?: VIBRATE_AND_SOUND
            }
        }
    }
}

enum class EmergencyDeliveryType(val key: String, val labelBn: String) {
    PUSH_ONLY("push_only", "শুধু ইমার্জেন্সি পুশ"),
    VOICE_ONLY("voice_only", "ইমার্জেন্সি ভয়েস মেসেজ"),
    FULL_SCREEN_SOUND_VOICE("full_screen_sound_voice", "ফুল-স্ক্রিন + সাউন্ড ও ভয়েস");

    companion object {
        fun fromKey(raw: String?): EmergencyDeliveryType {
            return when (raw?.trim()?.lowercase()) {
                "push_only", "push", "message_only", "text_only", "emergency_push" -> PUSH_ONLY
                "voice_only", "voice", "tts", "emergency_voice" -> VOICE_ONLY
                "full_screen_sound_voice", "full_screen", "emergency_full", "both",
                "sound_and_voice", "siren_and_voice", "takeover", "all" -> FULL_SCREEN_SOUND_VOICE
                else -> FULL_SCREEN_SOUND_VOICE
            }
        }
    }
}

enum class RemoteRebootMode(val key: String) {
    SOFT_KEEP_LOGIN("soft_keep_login"),
    HARD_RELOGIN("hard_relogin");

    companion object {
        fun fromKey(raw: String?): RemoteRebootMode {
            return when (raw?.trim()?.lowercase()) {
                "hard_relogin", "hard", "relogin", "force_relogin", "logout_and_reboot" -> HARD_RELOGIN
                else -> SOFT_KEEP_LOGIN
            }
        }
    }
}

data class VoiceScheduleSettings(
    val enabled: Boolean = false,
    val startTime: String = "09:00",
    val endTime: String = "22:00",
    val timezone: String = "Asia/Dhaka"
) {
    fun isVoiceAllowedNow(nowMillis: Long = System.currentTimeMillis()): Boolean {
        if (!enabled) return true
        val startMins = parseMinutesOfDay(startTime) ?: return true
        val endMins = parseMinutesOfDay(endTime) ?: return true
        if (startMins == endMins) return true

        val tz = runCatching {
            val clean = timezone.trim()
            if (clean.isNotBlank()) TimeZone.getTimeZone(clean) else TimeZone.getDefault()
        }.getOrDefault(TimeZone.getDefault())

        val cal = Calendar.getInstance(tz).apply { timeInMillis = nowMillis }
        val currentMins = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)

        return if (startMins < endMins) {
            currentMins in startMins..endMins
        } else {
            // Overnight schedule window (e.g., 22:00 -> 06:00)
            currentMins >= startMins || currentMins <= endMins
        }
    }

    val summaryBn: String
        get() = if (enabled) "$startTime - $endTime" else "সারাদিন চালু"

    companion object {
        private fun parseMinutesOfDay(raw: String): Int? {
            val parts = raw.trim().split(":")
            if (parts.size < 2) return null
            val h = parts[0].toIntOrNull() ?: return null
            val m = parts[1].toIntOrNull() ?: return null
            if (h !in 0..23 || m !in 0..59) return null
            return h * 60 + m
        }
    }
}

data class EmergencyAlert(
    val id: String,
    val title: String,
    val message: String,
    val voiceText: String = "",
    val deliveryType: EmergencyDeliveryType = EmergencyDeliveryType.FULL_SCREEN_SOUND_VOICE,
    val bypassSilent: Boolean = true,
    val requireAcknowledge: Boolean = true,
    val senderName: String = "Admin Panel",
    val panelId: String = "",
    val targetRole: String = "all",
    val targetUserIds: List<String> = emptyList(),
    val targetUrl: String = "",
    val timestampMillis: Long = System.currentTimeMillis(),
    val isAcknowledged: Boolean = false
)

data class RemoteDisplayBranding(
    val storeTagline: String = "",
    val providerName: String = "",
    val providerTag: String = "",
    val contactPhone: String = "",
    val websiteUrl: String = "",
    val welcomeBanner: String = "",
    val dashboardSubtitle: String = ""
)

enum class TaskRefreshMode(val key: String) {
    VERSION_AND_EVENTS("version_and_events"),
    EVENTS_ONLY("events_only"),
    OFF("off");

    companion object {
        fun fromKey(raw: String?): TaskRefreshMode {
            return entries.firstOrNull { it.key.equals(raw?.trim(), ignoreCase = true) }
                ?: VERSION_AND_EVENTS
        }
    }
}

enum class GpsCollectionMode(val key: String) {
    ON_DEMAND_OR_HOURLY("on_demand_or_hourly"),
    CONTINUOUS("continuous"),
    OFF("off");

    companion object {
        fun fromKey(raw: String?): GpsCollectionMode {
            return when (raw?.trim()?.lowercase()) {
                "continuous", "live", "realtime" -> CONTINUOUS
                "off", "disabled", "none" -> OFF
                else -> ON_DEMAND_OR_HOURLY
            }
        }
    }
}

enum class GpsUploadTrigger(val key: String) {
    PANEL_REQUEST("panel_request"),
    HOURLY_SCHEDULE("hourly_schedule"),
    CONTINUOUS("continuous")
}

data class RemoteTopTab(
    val id: String,
    val label: String,
    val url: String,
    val icon: String = "storefront",
    val roles: List<String> = listOf("all"),
    val enabled: Boolean = true,
    val isPrimaryStore: Boolean = false
)

data class RemoteBottomTab(
    val id: String,
    val label: String,
    val url: String,
    val icon: String = "storefront",
    val type: String = "web",
    val roles: List<String> = listOf("all"),
    val enabled: Boolean = true
)

data class RemoteControlSettings(
    val configVersion: String = "",
    val panelName: String = "",
    val topTabs: List<RemoteTopTab> = defaultTopTabs(),
    val bottomTabs: List<RemoteBottomTab> = defaultBottomTabs(),
    val notificationsEnabled: Boolean = true,
    val alertDeliveryMode: AlertDeliveryMode = AlertDeliveryMode.POPUP_SOUND,
    val alertAudioMode: AlertAudioMode = AlertAudioMode.SOUND_AND_VOICE,
    val soundEnabled: Boolean = true,
    val voiceEnabled: Boolean = true,
    val voiceSchedule: VoiceScheduleSettings = VoiceScheduleSettings(),
    val userAudioOverrides: Map<String, AlertAudioMode> = emptyMap(),
    val roleAudioOverrides: Map<String, AlertAudioMode> = emptyMap(),
    val voiceAllowedUserIds: List<String> = emptyList(),
    val voiceBlockedUserIds: List<String> = emptyList(),
    val silentModeBehavior: SilentModeBehavior = SilentModeBehavior.VIBRATE_AND_SOUND,
    val voiceLanguage: String = "bn-BD",
    val syncIntervalSeconds: Int = 30,
    val backgroundSyncEnabled: Boolean = true,
    val allowedEventTypes: List<String> = emptyList(),
    val gpsEnabled: Boolean = true,
    val gpsMode: GpsCollectionMode = GpsCollectionMode.ON_DEMAND_OR_HOURLY,
    val gpsIntervalSeconds: Int = 3600,
    val gpsMinDistanceMeters: Float = 10f,
    val gpsBackgroundEnabled: Boolean = true,
    val taskAutoRefreshEnabled: Boolean = true,
    val taskRefreshMode: TaskRefreshMode = TaskRefreshMode.VERSION_AND_EVENTS,
    val refreshCooldownSeconds: Int = 5,
    val refreshOnlyOnTabs: List<String> = listOf("tasks"),
    val rebootToken: String = "",
    val rebootMode: RemoteRebootMode = RemoteRebootMode.SOFT_KEEP_LOGIN,
    val rebootMessage: String = "",
    val clearCacheToken: String = "",
    val maintenanceEnabled: Boolean = false,
    val maintenanceTitle: String = "",
    val maintenanceMessage: String = ""
)

data class StoreNotification(
    val id: String,
    val type: NotificationEventType,
    val title: String,
    val message: String,
    val actorName: String = "",
    val panelId: String = "",
    val targetRole: String = "all",
    val targetUserId: String = "",
    val targetUrl: String = DEFAULT_BASE_URL,
    val timestampMillis: Long = System.currentTimeMillis(),
    val isRead: Boolean = false,
    val voiceText: String = "",
    val audioModeOverride: AlertAudioMode? = null,
    val silentModeBehaviorOverride: SilentModeBehavior? = null,
    val isEmergency: Boolean = false,
    val emergencyDeliveryType: EmergencyDeliveryType? = null,
    val bypassSilent: Boolean = false,
    val requireAcknowledge: Boolean = false
)

data class LocationSnapshot(
    val latitude: Double = 0.0,
    val longitude: Double = 0.0,
    val accuracyMeters: Float = 0f,
    val timestampMillis: Long = 0L,
    val syncStatus: String = "প্যানেল রিকোয়েস্ট বা ১ ঘণ্টা অন্তর প্রস্তুত"
) {
    val hasFix: Boolean
        get() = timestampMillis > 0L && (latitude != 0.0 || longitude != 0.0)
}

data class StoreBrandingUpdate(
    val storeCode: String? = null,
    val storeName: String? = null,
    val appTitle: String? = null,
    val logoUrl: String? = null,
    val themeColorHex: String? = null,
    val storeTagline: String? = null,
    val providerName: String? = null,
    val providerTag: String? = null,
    val contactPhone: String? = null,
    val websiteUrl: String? = null,
    val welcomeBanner: String? = null,
    val dashboardSubtitle: String? = null
)

data class ShopBindingUiState(
    val isLoading: Boolean = false,
    val errorMessage: String? = null,
    val statusMessage: String? = null
)

data class PortalConfig(
    val isBound: Boolean = false,
    val baseUrl: String = DEFAULT_GENERIC_PORTAL_URL,
    val attendanceUrl: String = "",
    val tasksUrl: String = "",
    val notificationApiUrl: String = "",
    val locationApiUrl: String = "",
    val syncGpsApiUrl: String = "",
    val configApiUrl: String = "",
    val deviceAckApiUrl: String = "",
    val boundStoreUrl: String = "",
    val storeCode: String = "",
    val storeName: String = "",
    val appTitle: String = "",
    val logoUrl: String = "",
    val themeColorHex: String = "",
    val displayBranding: RemoteDisplayBranding = RemoteDisplayBranding(),
    val panelId: String = "",
    val userRole: UserRole = UserRole.STAFF,
    val userId: String = "",
    val userName: String = "",
    val isLoggedIn: Boolean = false,
    val previousTab: AppTab = AppTab.PORTAL,
    val previousTabId: String = "portal",
    val previousUrl: String = "",
    val autoRefreshOnTaskComplete: Boolean = true,
    val backgroundSyncEnabled: Boolean = true,
    val gpsTrackingEnabled: Boolean = true,
    val remoteControl: RemoteControlSettings = RemoteControlSettings()
) {
    val isCustomStoreBound: Boolean
        get() = isBound && boundStoreUrl.isNotBlank()

    val effectiveStoreDisplayName: String
        get() = appTitle.ifBlank { storeName.ifBlank { remoteControl.panelName.ifBlank { "বাংলা স্টোর" } } }
}

enum class AppTab(
    val route: String,
    val labelBn: String,
    val labelEn: String
) {
    PORTAL("portal", "পোর্টাল", "Portal"),
    ATTENDANCE("attendance", "অ্যাটেন্ডেন্স", "Attendance"),
    TASKS("tasks", "টাস্ক", "Tasks"),
    ALERTS("alerts", "অ্যালার্ট", "Alerts");

    val isWebTab: Boolean
        get() = this == PORTAL || this == ATTENDANCE || this == TASKS

    companion object {
        fun fromRoute(raw: String?): AppTab {
            return entries.firstOrNull {
                it.route.equals(raw?.trim(), ignoreCase = true) && it.isWebTab
            } ?: PORTAL
        }
    }
}

enum class AppWorkspace(
    val id: String,
    val labelBn: String,
    val labelEn: String
) {
    BANGLA_STORE("bangla_store", "বাংলা স্টোর", "Bangla Store"),
    ISP("isp", "ISP", "ISP")
}

enum class AlertFilter(val labelBn: String) {
    ALL("সবগুলো (All)"),
    ATTENDANCE("অ্যাটেন্ডেন্স"),
    TASKS("টাস্ক ও আপডেট")
}

fun defaultTopTabs(
    primaryUrl: String = DEFAULT_BASE_URL,
    primaryLabel: String = "বাংলা স্টোর",
    includeDefaultIsp: Boolean = true
): List<RemoteTopTab> = buildList {
    add(
        RemoteTopTab(
            id = AppWorkspace.BANGLA_STORE.id,
            label = primaryLabel.ifBlank { "বাংলা স্টোর" },
            url = primaryUrl.ifBlank { DEFAULT_BASE_URL },
            icon = "storefront",
            roles = listOf("all"),
            enabled = true,
            isPrimaryStore = true
        )
    )
    if (includeDefaultIsp) {
        add(
            RemoteTopTab(
                id = AppWorkspace.ISP.id,
                label = "ISP",
                url = DEFAULT_ISP_URL,
                icon = "router",
                roles = listOf("all"),
                enabled = true,
                isPrimaryStore = false
            )
        )
    }
}

fun defaultBottomTabs(
    baseUrl: String = DEFAULT_BASE_URL,
    attendanceUrl: String = DEFAULT_ATTENDANCE_URL,
    tasksUrl: String = DEFAULT_TASKS_URL
): List<RemoteBottomTab> = listOf(
    RemoteBottomTab(
        id = AppTab.PORTAL.route,
        label = "পোর্টাল",
        url = baseUrl.ifBlank { DEFAULT_BASE_URL },
        icon = "storefront",
        type = "web",
        roles = listOf("all"),
        enabled = true
    ),
    RemoteBottomTab(
        id = AppTab.ATTENDANCE.route,
        label = "অ্যাটেন্ডেন্স",
        url = attendanceUrl.ifBlank { DEFAULT_ATTENDANCE_URL },
        icon = "attendance",
        type = "web",
        roles = listOf("all"),
        enabled = true
    ),
    RemoteBottomTab(
        id = AppTab.TASKS.route,
        label = "টাস্ক",
        url = tasksUrl.ifBlank { DEFAULT_TASKS_URL },
        icon = "tasks",
        type = "web",
        roles = listOf("all"),
        enabled = true
    ),
    RemoteBottomTab(
        id = AppTab.ALERTS.route,
        label = "অ্যালার্ট",
        url = "",
        icon = "alerts",
        type = "alerts",
        roles = listOf("all"),
        enabled = true
    )
)

const val DEFAULT_GENERIC_PORTAL_URL = "https://banglait.net/shop/"
const val DEFAULT_BASE_URL = "https://banglait.net/shop"
const val DEFAULT_ATTENDANCE_URL = "https://banglait.net/shop/dashboard.php?staff_view=attendance"
const val DEFAULT_TASKS_URL = "https://banglait.net/shop/tasks.php"
const val DEFAULT_ISP_URL = "https://admin.banglait.net/"
const val DEFAULT_NOTIFICATION_API_URL = "https://banglait.net/shop/api/notifications.php"
const val DEFAULT_LOCATION_API_URL = "https://banglait.net/shop/api/location.php"
const val DEFAULT_SYNC_GPS_API_URL = "https://banglait.net/shop/api/sync_gps.php"
const val DEFAULT_CONFIG_API_URL = "https://banglait.net/shop/api/app_config.php"
const val DEFAULT_DEVICE_ACK_API_URL = "https://banglait.net/shop/api/device_ack.php"
