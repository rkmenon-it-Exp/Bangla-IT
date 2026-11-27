package com.example.sync

import com.example.model.AlertAudioMode
import com.example.model.AlertDeliveryMode
import com.example.model.EmergencyAlert
import com.example.model.PortalConfig
import com.example.model.RemoteControlSettings
import com.example.model.StoreNotification
import org.json.JSONObject

/**
 * Central policy resolver & strict PHP-safe JSON boolean parser.
 *
 * Fixes the classic PHP/MySQL `0` / `"0"` / `"false"` / `"off"` boolean serialization bug
 * where Android's `JSONObject.optBoolean(key, true)` ignores integer `0` and falls back to `true`,
 * and enforces the 4-level notification audio policy:
 *   1. Notification item override (if set by Admin Panel)
 *   2. Per-user override (`user_audio_overrides[user_id]`)
 *   3. Per-role override (`role_audio_overrides[role]`)
 *   4. Global panel policy (`alertAudioMode`, `voiceEnabled`, `soundEnabled`, allow/block lists, `voiceSchedule`)
 */
object NotificationPolicyResolver {

    fun parseNullableStrictBoolean(obj: JSONObject?, key: String): Boolean? {
        if (obj == null || !obj.has(key) || obj.isNull(key)) return null
        val raw = obj.opt(key) ?: return null
        return when (raw) {
            is Boolean -> raw
            is Number -> raw.toInt() != 0
            is String -> {
                when (raw.trim().lowercase()) {
                    "true", "1", "yes", "on", "enabled", "active" -> true
                    "false", "0", "no", "off", "disabled", "inactive", "none", "" -> false
                    else -> null
                }
            }
            else -> null
        }
    }

    fun parseStrictBoolean(obj: JSONObject?, key: String, default: Boolean): Boolean {
        return parseNullableStrictBoolean(obj, key) ?: default
    }

    fun resolveEffectiveAudioModeForCurrentUser(
        config: PortalConfig,
        itemOverride: AlertAudioMode? = null,
        nowMillis: Long = System.currentTimeMillis()
    ): AlertAudioMode {
        val remote = config.remoteControl
        if (!remote.notificationsEnabled || remote.alertDeliveryMode == AlertDeliveryMode.OFF) {
            return AlertAudioMode.MUTE
        }
        if (remote.alertDeliveryMode == AlertDeliveryMode.SILENT) {
            return AlertAudioMode.PUSH_ONLY
        }

        val currentUserKey = config.userId.trim().lowercase()
        val currentRoleKey = config.userRole.key.trim().lowercase()

        // 1. Determine base mode by precedence: item override > per-user > per-role > panel global
        val userSpecificMode = currentUserKey.takeIf { it.isNotBlank() }?.let { uid ->
            remote.userAudioOverrides[uid]
        }
        val roleSpecificMode = remote.roleAudioOverrides[currentRoleKey]

        var resolved = itemOverride
            ?: userSpecificMode
            ?: roleSpecificMode
            ?: remote.alertAudioMode

        // 2. Enforce explicit master kill-switches when no item/user explicitly opted into voice/sound
        //    NOTE: If master voiceEnabled == false and user wasn't explicitly overridden to voice,
        //    voice MUST stay OFF! Even better: if userAudioOverrides didn't explicitly grant voice,
        //    global voiceEnabled == false strips voice cleanly.
        val hasExplicitUserVoiceGrant = userSpecificMode?.includesVoice == true
        if (!remote.voiceEnabled && itemOverride == null && !hasExplicitUserVoiceGrant) {
            resolved = resolved.withoutVoice()
        }
        val hasExplicitUserSoundGrant = userSpecificMode?.includesSound == true
        if (!remote.soundEnabled && itemOverride == null && !hasExplicitUserSoundGrant) {
            resolved = resolved.withoutSound()
        }

        // 3. Enforce explicit per-user voice blocklist / allowlist
        if (currentUserKey.isNotBlank()) {
            if (currentUserKey in remote.voiceBlockedUserIds) {
                resolved = resolved.withoutVoice()
            } else if (remote.voiceAllowedUserIds.isNotEmpty() &&
                currentUserKey !in remote.voiceAllowedUserIds &&
                itemOverride?.includesVoice != true
            ) {
                resolved = resolved.withoutVoice()
            }
        }

        // 4. Enforce Voice Time Schedule (if enabled on panel and currently outside allowed hours)
        if (resolved.includesVoice &&
            remote.voiceSchedule.enabled &&
            !remote.voiceSchedule.isVoiceAllowedNow(nowMillis)
        ) {
            resolved = resolved.withoutVoice()
        }

        return resolved
    }

    fun resolveForNotification(
        notification: StoreNotification,
        config: PortalConfig,
        nowMillis: Long = System.currentTimeMillis()
    ): AlertAudioMode {
        return resolveEffectiveAudioModeForCurrentUser(
            config = config,
            itemOverride = notification.audioModeOverride,
            nowMillis = nowMillis
        )
    }

    fun isEmergencyAlertForCurrentUser(
        alert: EmergencyAlert,
        config: PortalConfig
    ): Boolean {
        if (config.panelId.isNotBlank() &&
            alert.panelId.isNotBlank() &&
            !alert.panelId.equals(config.panelId, ignoreCase = true)
        ) {
            return false
        }

        val roles = alert.targetRole
            .split(",", "|", " ")
            .map { it.trim().lowercase() }
            .filter { it.isNotBlank() }

        val roleMatches = roles.isEmpty() ||
            "all" in roles ||
            config.userRole.key.lowercase() in roles

        if (!roleMatches) return false

        if (alert.targetUserIds.isEmpty()) return true
        val uid = config.userId.trim().lowercase()
        if (uid.isBlank()) return true
        return alert.targetUserIds.any { it.equals(uid, ignoreCase = true) || it.equals("all", ignoreCase = true) }
    }

    fun describeEffectivePolicyBn(config: PortalConfig): String {
        val remote: RemoteControlSettings = config.remoteControl
        if (!remote.notificationsEnabled || remote.alertDeliveryMode == AlertDeliveryMode.OFF) {
            return "বন্ধ (Panel Off)"
        }
        val effective = resolveEffectiveAudioModeForCurrentUser(config)
        val schedNote = if (remote.voiceSchedule.enabled) {
            " • শিডিউল: ${remote.voiceSchedule.summaryBn}"
        } else {
            ""
        }
        return "${effective.labelBn}$schedNote"
    }
}
