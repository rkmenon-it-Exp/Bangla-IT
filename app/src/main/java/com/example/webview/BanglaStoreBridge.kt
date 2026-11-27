package com.example.webview

import android.os.Build
import android.webkit.JavascriptInterface
import com.example.model.EmergencyAlert
import com.example.model.EmergencyDeliveryType
import com.example.model.LocationSnapshot
import com.example.model.NotificationEventType
import com.example.model.StoreNotification
import com.example.model.UserRole
import org.json.JSONObject

class BanglaStoreBridge(
    private val onSessionDetectedCallback: (UserRole?, String?, String?, String?) -> Unit,
    private val onLoginSubmittedCallback: (String) -> Unit,
    private val onLogoutDetectedCallback: () -> Unit,
    private val onPageReadyCallback: (String, Boolean) -> Unit,
    private val onIncomingEventCallback: (StoreNotification, Boolean) -> Unit,
    private val onEmergencyAlertCallback: (EmergencyAlert) -> Unit = {},
    private val onRemoteRebootCallback: (String) -> Unit = {},
    private val onRefreshRequestedCallback: (String?) -> Unit,
    private val onGpsRequestedCallback: (String) -> Unit = {},
    private val onDeviceDisconnectedCallback: (String) -> Unit = {},
    private val onInnerScrollChangedCallback: (Boolean) -> Unit,
    private val locationSnapshotProvider: () -> LocationSnapshot,
    private val deviceInfoProvider: () -> String = { "{}" },
    private val deviceIdProvider: () -> String = { "" },
    private val deviceModelProvider: () -> String = { Build.MODEL.orEmpty() },
    private val batteryLevelProvider: () -> Int = { -1 }
) {

    @JavascriptInterface
    fun onSessionDetected(role: String?, userId: String?, userName: String?) {
        val parsedRole = if (role.isNullOrBlank()) null else UserRole.fromKey(role)
        onSessionDetectedCallback(parsedRole, userId, userName, null)
    }

    @JavascriptInterface
    fun onSessionWithPanel(role: String?, userId: String?, userName: String?, panelId: String?) {
        val parsedRole = if (role.isNullOrBlank()) null else UserRole.fromKey(role)
        onSessionDetectedCallback(parsedRole, userId, userName, panelId)
    }

    @JavascriptInterface
    fun onLoginSubmitted(userId: String?) {
        onLoginSubmittedCallback(userId.orEmpty().trim())
    }

    @JavascriptInterface
    fun onLogoutDetected() {
        onLogoutDetectedCallback()
    }

    @JavascriptInterface
    fun onPageReady(url: String?, hasLoginForm: Boolean) {
        onPageReadyCallback(url.orEmpty(), hasLoginForm)
    }

    @JavascriptInterface
    fun setInnerScrollActive(active: Boolean) {
        onInnerScrollChangedCallback(active)
    }

    @JavascriptInterface
    fun getCurrentLocationJson(): String {
        val snap = locationSnapshotProvider()
        return JSONObject().apply {
            put("has_fix", snap.hasFix)
            put("latitude", snap.latitude)
            put("longitude", snap.longitude)
            put("accuracy", snap.accuracyMeters.toDouble())
            put("timestamp", snap.timestampMillis)
            put("status", snap.syncStatus)
        }.toString()
    }

    @JavascriptInterface
    fun getDeviceInfoJson(): String = deviceInfoProvider()

    @JavascriptInterface
    fun getDeviceId(): String = deviceIdProvider()

    @JavascriptInterface
    fun getDeviceModel(): String = deviceModelProvider()

    @JavascriptInterface
    fun getBatteryLevel(): Int = batteryLevelProvider()

    @JavascriptInterface
    fun onAttendanceSubmitted(
        staffName: String?,
        timeText: String?,
        targetUrl: String?
    ) {
        val actor = staffName?.ifBlank { "একজন কর্মী" } ?: "একজন কর্মী"
        val timePart = if (!timeText.isNullOrBlank()) " ($timeText)" else ""
        val notification = StoreNotification(
            id = "att_${System.currentTimeMillis()}_${actor.hashCode()}",
            type = NotificationEventType.ATTENDANCE_SUBMITTED,
            title = "নতুন অ্যাটেন্ডেন্স জমা হয়েছে",
            message = "$actor সফলভাবে অ্যাটেন্ডেন্স জমা দিয়েছেন$timePart।",
            actorName = actor,
            targetRole = "${UserRole.ADMIN.key},${UserRole.MANAGER.key}",
            targetUserId = "",
            targetUrl = targetUrl?.ifBlank { "" }.orEmpty(),
            timestampMillis = System.currentTimeMillis(),
            isRead = false
        )
        onIncomingEventCallback(notification, false)
    }

    @JavascriptInterface
    fun onTaskAssigned(
        assigneeUserId: String?,
        taskTitle: String?,
        assignedBy: String?,
        targetUrl: String?
    ) {
        val titleText = taskTitle?.ifBlank { "নতুন কাজ" } ?: "নতুন কাজ"
        val byText = if (!assignedBy.isNullOrBlank()) " — $assignedBy" else ""
        val notification = StoreNotification(
            id = "task_${System.currentTimeMillis()}_${titleText.hashCode()}",
            type = NotificationEventType.TASK_ASSIGNED,
            title = "আপনার জন্য নতুন টাস্ক যোগ হয়েছে",
            message = "$titleText$byText",
            actorName = assignedBy.orEmpty(),
            targetRole = "all",
            targetUserId = assigneeUserId.orEmpty(),
            targetUrl = targetUrl?.ifBlank { "" }.orEmpty(),
            timestampMillis = System.currentTimeMillis(),
            isRead = false
        )
        onIncomingEventCallback(notification, true)
    }

    @JavascriptInterface
    fun onTaskUpdated(
        taskId: String?,
        taskTitle: String?,
        status: String?,
        updatedBy: String?
    ) {
        val actor = updatedBy?.ifBlank { "কর্মী" } ?: "কর্মী"
        val titleText = taskTitle?.ifBlank { "একটি টাস্ক" } ?: "একটি টাস্ক"
        val statusText = status?.ifBlank { "প্রসেসিং" } ?: "প্রসেসিং"
        val notification = StoreNotification(
            id = "proc_${taskId.orEmpty()}_${System.currentTimeMillis()}",
            type = NotificationEventType.TASK_UPDATED,
            title = "টাস্ক প্রসেস / আপডেট হয়েছে",
            message = "$actor \"$titleText\" ($statusText) আপডেট করেছেন।",
            actorName = actor,
            targetRole = "all",
            targetUserId = "",
            targetUrl = "",
            timestampMillis = System.currentTimeMillis(),
            isRead = false
        )
        onIncomingEventCallback(notification, true)
    }

    @JavascriptInterface
    fun onTaskCompleted(
        taskId: String?,
        taskTitle: String?,
        completedBy: String?
    ) {
        val actor = completedBy?.ifBlank { "কর্মী" } ?: "কর্মী"
        val titleText = taskTitle?.ifBlank { "একটি টাস্ক" } ?: "একটি টাস্ক"
        val notification = StoreNotification(
            id = "done_${taskId.orEmpty()}_${System.currentTimeMillis()}",
            type = NotificationEventType.TASK_COMPLETED,
            title = "টাস্ক কমপ্লিট হয়েছে",
            message = "$actor \"$titleText\" সম্পন্ন করেছেন।",
            actorName = actor,
            targetRole = "all",
            targetUserId = "",
            targetUrl = "",
            timestampMillis = System.currentTimeMillis(),
            isRead = false
        )
        onIncomingEventCallback(notification, true)
    }

    @JavascriptInterface
    fun requestRefresh(targetUrl: String?) {
        onRefreshRequestedCallback(targetUrl)
    }

    @JavascriptInterface
    fun onGpsRequested(requestId: String?) {
        val cleanId = requestId?.trim().orEmpty().ifBlank { "js_${System.currentTimeMillis()}" }
        onGpsRequestedCallback(cleanId)
    }

    @JavascriptInterface
    fun onDeviceDisconnected(reason: String?) {
        val cleanReason = reason?.trim().orEmpty()
            .ifBlank { "অ্যাডমিন প্যানেল থেকে এই ফোনটি ডিসকানেক্ট করা হয়েছে — অ্যাপ রিসেট করা হয়েছে।" }
        onDeviceDisconnectedCallback(cleanReason)
    }

    @JavascriptInterface
    fun onEmergencyAlert(
        alertId: String?,
        title: String?,
        message: String?,
        deliveryType: String?,
        voiceText: String?,
        senderName: String?
    ) {
        val cleanTitle = title?.trim().orEmpty().ifBlank { "ইমার্জেন্সি অ্যালার্ট" }
        val cleanMsg = message?.trim().orEmpty().ifBlank { cleanTitle }
        val alert = EmergencyAlert(
            id = alertId?.trim().orEmpty().ifBlank { "emg_js_${System.currentTimeMillis()}" },
            title = cleanTitle,
            message = cleanMsg,
            voiceText = voiceText?.trim().orEmpty(),
            deliveryType = EmergencyDeliveryType.fromKey(deliveryType),
            bypassSilent = true,
            requireAcknowledge = true,
            senderName = senderName?.trim().orEmpty().ifBlank { "Admin Panel" },
            timestampMillis = System.currentTimeMillis()
        )
        onEmergencyAlertCallback(alert)
    }

    @JavascriptInterface
    fun onRemoteRebootRequested(message: String?) {
        onRemoteRebootCallback(
            message?.trim().orEmpty().ifBlank { "প্যানেল থেকে নতুন সেটিংস আপডেট ও রিবুট হচ্ছে..." }
        )
    }

    companion object {
        const val BRIDGE_NAME = "BanglaStoreBridge"

        val AUTO_HOOK_JS = """
            (function() {
                try {
                    if (window.BanglaStoreBridge) {
                        window.BanglaStoreApp = window.BanglaStoreBridge;
                        window.__BANGLA_STORE_NATIVE_APP__ = true;
                        window.__BANGLA_STORE_NATIVE_AUDIO__ = true;
                    }
                    // Prevent WebView browser speechSynthesis from speaking when Admin Panel
                    // turned off voice or assigned push-only mode; native Android strictly owns TTS.
                    if (window.speechSynthesis && !window.__banglaStoreTtsGuarded) {
                        window.__banglaStoreTtsGuarded = true;
                        try {
                            window.speechSynthesis.cancel();
                            window.speechSynthesis.speak = function() { /* Managed by BanglaStore native app */ };
                        } catch (e) {}
                    }
                } catch (e) {}
                function isLoginFormEl(form) {
                    if (!form) return false;
                    var passInputs = form.querySelectorAll('input[type="password"]');
                    if (!passInputs || passInputs.length !== 1) return false;
                    var passName = ((passInputs[0].getAttribute('name') || '') + ' ' + (passInputs[0].getAttribute('id') || '')).toLowerCase();
                    if (passName.indexOf('new') !== -1 || passName.indexOf('old') !== -1 || passName.indexOf('current') !== -1 || passName.indexOf('confirm') !== -1) {
                        return false;
                    }
                    var visibleInputs = form.querySelectorAll('input:not([type="hidden"]):not([type="submit"]):not([type="button"]):not([type="checkbox"])');
                    if (visibleInputs.length <= 4) return true;
                    var action = (form.getAttribute('action') || '').toLowerCase();
                    return action.indexOf('login') !== -1 || action.indexOf('signin') !== -1;
                }

                function detectLoginPage() {
                    try {
                        var userMeta = document.querySelector('meta[name="banglastore-user-id"]');
                        var urlLower = (window.location.href || '').toLowerCase();
                        if (userMeta && userMeta.content && userMeta.content.trim() !== '' && urlLower.indexOf('login') === -1) {
                            return false;
                        }
                        var forms = document.querySelectorAll('form');
                        for (var i = 0; i < forms.length; i++) {
                            if (isLoginFormEl(forms[i])) return true;
                        }
                        return (urlLower.indexOf('login') !== -1 || urlLower.indexOf('signin') !== -1) &&
                            !!document.querySelector('input[type="password"]');
                    } catch (e) {
                        return false;
                    }
                }

                function extractUserIdFromForm(form) {
                    if (!form) return '';
                    var idInput = form.querySelector(
                        'input[name*="user"], input[name*="id"], input[name*="email"], input[name*="phone"], input[type="email"], input[type="text"]'
                    );
                    return idInput && idInput.value ? idInput.value : '';
                }

                try {
                    var roleMeta = document.querySelector('meta[name="banglastore-role"]');
                    var userMeta = document.querySelector('meta[name="banglastore-user-id"]');
                    var nameMeta = document.querySelector('meta[name="banglastore-user-name"]');
                    var panelMeta = document.querySelector('meta[name="banglastore-panel-id"]');
                    var panelEl = !panelMeta ? document.querySelector('[data-panel-id]') : null;
                    var panelId = panelMeta ? (panelMeta.content || '') : (panelEl ? (panelEl.getAttribute('data-panel-id') || '') : '');
                    if (roleMeta || userMeta || nameMeta || panelId) {
                        window.BanglaStoreBridge.onSessionWithPanel(
                            roleMeta ? roleMeta.content : '',
                            userMeta ? userMeta.content : '',
                            nameMeta ? nameMeta.content : '',
                            panelId
                        );
                    }
                    window.BanglaStoreBridge.onPageReady(window.location.href || '', detectLoginPage());
                } catch (e) {}

                if (window.__banglaStoreHooked) return;
                window.__banglaStoreHooked = true;

                try {
                    document.addEventListener('touchstart', function(ev) {
                        try {
                            var scrolled = (window.scrollY || document.documentElement.scrollTop || 0) > 0;
                            var el = ev.target;
                            while (el && el !== document && !scrolled) {
                                if (el.scrollTop && el.scrollTop > 0) {
                                    scrolled = true;
                                }
                                el = el.parentElement;
                            }
                            window.BanglaStoreBridge.setInnerScrollActive(scrolled);
                        } catch (e) {}
                    }, { passive: true });

                    document.addEventListener('submit', function(ev) {
                        try {
                            var form = ev.target;
                            if (!isLoginFormEl(form)) return;
                            window.BanglaStoreBridge.onLoginSubmitted(extractUserIdFromForm(form));
                        } catch (e) {}
                    }, true);

                    document.addEventListener('click', function(ev) {
                        try {
                            var target = ev.target && ev.target.closest ? ev.target.closest('a, button, input[type="submit"], input[type="button"]') : null;
                            if (!target) return;
                            var form = target.closest ? target.closest('form') : null;
                            if (form && isLoginFormEl(form) && (target.tagName === 'BUTTON' || target.tagName === 'INPUT')) {
                                window.BanglaStoreBridge.onLoginSubmitted(extractUserIdFromForm(form));
                            }
                            var href = (target.getAttribute('href') || '').toLowerCase();
                            var text = (target.innerText || target.value || '').toLowerCase();
                            if (href.indexOf('logout') !== -1 || text.indexOf('logout') !== -1 || text.indexOf('log out') !== -1) {
                                window.BanglaStoreBridge.onLogoutDetected();
                            }
                        } catch (e) {}
                    }, true);

                    window.addEventListener('message', function(e) {
                        var d = e.data;
                        if (!d || d.source !== 'bangla_store') return;
                        var p = d.payload || {};
                        if (d.event === 'session_updated') {
                            window.BanglaStoreBridge.onSessionWithPanel(
                                p.role || '',
                                p.userId || p.user_id || '',
                                p.userName || p.user_name || '',
                                p.panelId || p.panel_id || ''
                            );
                        } else if (d.event === 'attendance_submitted') {
                            window.BanglaStoreBridge.onAttendanceSubmitted(p.staffName || '', p.timeText || '', p.targetUrl || '');
                        } else if (d.event === 'task_assigned' || d.event === 'task_added' || d.event === 'task_created') {
                            window.BanglaStoreBridge.onTaskAssigned(p.assigneeUserId || '', p.taskTitle || '', p.assignedBy || '', p.targetUrl || '');
                        } else if (d.event === 'task_updated' || d.event === 'task_in_progress' || d.event === 'task_processing' || d.event === 'task_process') {
                            window.BanglaStoreBridge.onTaskUpdated(p.taskId || '', p.taskTitle || '', p.status || 'in_progress', p.updatedBy || '');
                        } else if (d.event === 'task_completed' || d.event === 'task_done') {
                            window.BanglaStoreBridge.onTaskCompleted(p.taskId || '', p.taskTitle || '', p.completedBy || '');
                        } else if (d.event === 'refresh') {
                            window.BanglaStoreBridge.requestRefresh(p.targetUrl || '');
                        } else if (d.event === 'gps_request') {
                            window.BanglaStoreBridge.onGpsRequested(p.requestId || p.request_id || '');
                        } else if (d.event === 'device_disconnected' || d.event === 'force_reset' || d.event === 'unlink_device') {
                            window.BanglaStoreBridge.onDeviceDisconnected(p.message || p.reason || '');
                        } else if (d.event === 'emergency_alert' || d.event === 'emergency') {
                            window.BanglaStoreBridge.onEmergencyAlert(
                                p.id || p.alert_id || '',
                                p.title || '',
                                p.message || p.body || '',
                                p.delivery_type || p.mode || 'full_screen_sound_voice',
                                p.voice_text || '',
                                p.sender_name || ''
                            );
                        } else if (d.event === 'remote_reboot' || d.event === 'force_reboot') {
                            window.BanglaStoreBridge.onRemoteRebootRequested(p.message || '');
                        }
                    });
                } catch (err) {}
            })();
        """.trimIndent()

        val SCROLL_ONLY_HOOK_JS = """
            (function() {
                if (window.__banglaStoreScrollHooked) return;
                window.__banglaStoreScrollHooked = true;
                try {
                    document.addEventListener('touchstart', function(ev) {
                        try {
                            var scrolled = (window.scrollY || document.documentElement.scrollTop || 0) > 0;
                            var el = ev.target;
                            while (el && el !== document && !scrolled) {
                                if (el.scrollTop && el.scrollTop > 0) {
                                    scrolled = true;
                                }
                                el = el.parentElement;
                            }
                            window.BanglaStoreBridge.setInnerScrollActive(scrolled);
                        } catch (e) {}
                    }, { passive: true });
                } catch (err) {}
            })();
        """.trimIndent()
    }
}
