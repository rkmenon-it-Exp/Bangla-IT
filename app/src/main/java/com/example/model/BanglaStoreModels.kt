package com.example.model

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
    MUTE("mute", "মিউট (কোনো অডিও নয়)");

    companion object {
        fun fromKeyOrFlags(
            raw: String?,
            soundEnabled: Boolean? = null,
            voiceEnabled: Boolean? = null
        ): AlertAudioMode {
            val normalized = raw?.trim()?.lowercase().orEmpty()
            if (normalized.isNotBlank()) {
                return when (normalized) {
                    "sound_only", "sound", "chime", "chime_only", "ringtone" -> SOUND_ONLY
                    "voice_only", "voice", "tts", "tts_only", "speech", "speech_only" -> VOICE_ONLY
                    "sound_and_voice", "both", "sound_voice", "all" -> SOUND_AND_VOICE
                    "mute", "muted", "none", "off", "silent" -> MUTE
                    else -> entries.firstOrNull { it.key.equals(normalized, ignoreCase = true) }
                        ?: SOUND_AND_VOICE
                }
            }
            if (soundEnabled != null || voiceEnabled != null) {
                val s = soundEnabled ?: true
                val v = voiceEnabled ?: true
                return when {
                    s && v -> SOUND_AND_VOICE
                    s && !v -> SOUND_ONLY
                    !s && v -> VOICE_ONLY
                    else -> MUTE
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
    val refreshOnlyOnTabs: List<String> = listOf("tasks")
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
    val silentModeBehaviorOverride: SilentModeBehavior? = null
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
    val themeColorHex: String? = null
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
    val boundStoreUrl: String = "",
    val storeCode: String = "",
    val storeName: String = "",
    val appTitle: String = "",
    val logoUrl: String = "",
    val themeColorHex: String = "",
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
