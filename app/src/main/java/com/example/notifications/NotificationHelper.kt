package com.example.notifications

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.model.AlertAudioMode
import com.example.model.AlertDeliveryMode
import com.example.model.EmergencyAlert
import com.example.model.NotificationEventType
import com.example.model.SilentModeBehavior
import com.example.model.StoreNotification
import com.example.model.UserRole
import java.util.Locale

object NotificationHelper {

    const val CHANNEL_ATTENDANCE = "channel_admin_attendance"
    const val CHANNEL_TASKS = "channel_staff_tasks"
    const val CHANNEL_TASKS_URGENT = "channel_staff_tasks_urgent_v2"
    const val CHANNEL_VOICE_ONLY = "channel_voice_only_alerts_v1"
    const val CHANNEL_SOUND_NO_VIBRATE = "channel_alert_no_vibrate_v1"
    const val CHANNEL_EMERGENCY_ALERTS = "channel_emergency_alerts_v1"
    const val CHANNEL_UPDATES = "channel_task_updates"
    const val CHANNEL_SILENT_UPDATES = "channel_silent_updates"
    const val CHANNEL_GPS_TRACKING = "channel_gps_tracking"
    const val CHANNEL_APP_UPDATES = "channel_app_updates"

    const val EXTRA_TARGET_URL = "extra_target_url"
    const val EXTRA_NOTIFICATION_ID = "extra_notification_id"
    const val EXTRA_EVENT_TYPE = "extra_event_type"
    const val EXTRA_EMERGENCY_ID = "extra_emergency_id"
    const val EXTRA_AUTO_ENABLE_GPS = "extra_auto_enable_gps"

    fun ensureChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        val attendanceChannel = NotificationChannel(
            CHANNEL_ATTENDANCE,
            "Admin & Manager Attendance Alerts (অ্যাটেন্ডেন্স)",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Notifications sent strictly to Admin and Manager when staff submit attendance."
            enableVibration(true)
        }

        val taskChannel = NotificationChannel(
            CHANNEL_TASKS,
            "Task Alerts (টাস্ক অ্যালার্ট)",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Notifications sent when a task is added, processed, or completed."
            enableVibration(true)
        }

        val alarmSoundUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
        val alarmAudioAttrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()

        val urgentTaskChannel = NotificationChannel(
            CHANNEL_TASKS_URGENT,
            "Task Sound & Voice Alerts (সাইলেন্ট মোডেও সাউন্ড)",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "High-priority task alerts with sound and voice even in Silent mode."
            enableVibration(true)
            vibrationPattern = longArrayOf(0L, 220L, 120L, 260L)
            setSound(alarmSoundUri, alarmAudioAttrs)
            setBypassDnd(true)
        }

        val voiceOnlyChannel = NotificationChannel(
            CHANNEL_VOICE_ONLY,
            "Voice Only Alerts (শুধু ভয়েস অ্যালার্ট)",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "High-priority visual alerts with spoken voice announcement only (no system chime)."
            enableVibration(true)
            vibrationPattern = longArrayOf(0L, 220L, 120L, 260L)
            setSound(null, null)
            setBypassDnd(true)
        }

        val managedAlertChannel = NotificationChannel(
            CHANNEL_SOUND_NO_VIBRATE,
            "Panel Managed Alerts (প্যানেল নিয়ন্ত্রিত অ্যালার্ট)",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "High-priority visual banner whose sound, voice, and vibration strictly follow Admin Panel rules."
            enableVibration(false)
            setSound(null, null)
            setBypassDnd(true)
        }

        val emergencyChannel = NotificationChannel(
            CHANNEL_EMERGENCY_ALERTS,
            "Emergency Alerts (ইমার্জেন্সি অ্যালার্ট)",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Urgent emergency broadcasts from Admin Panel with bypass-silent audio & voice."
            enableVibration(false)
            setSound(null, null)
            setBypassDnd(true)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }

        val updateChannel = NotificationChannel(
            CHANNEL_UPDATES,
            "General Updates (সাধারণ বিজ্ঞপ্তি)",
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = "General panel status and disconnect alerts."
        }

        val gpsChannel = NotificationChannel(
            CHANNEL_GPS_TRACKING,
            "Live GPS Tracker (জিপিএস ট্র্যাকিং)",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Ongoing indicator while Bangla Store continuously syncs staff GPS location."
            setShowBadge(false)
        }

        val silentChannel = NotificationChannel(
            CHANNEL_SILENT_UPDATES,
            "Silent Updates (নীরব বিজ্ঞপ্তি)",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Silent panel notifications without sound or pop-up."
        }

        val appUpdateChannel = NotificationChannel(
            CHANNEL_APP_UPDATES,
            "App Software Updates (অ্যাপ আপডেট)",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Notifications when a new software version or APK is published."
            enableVibration(true)
        }

        manager.createNotificationChannels(
            listOf(
                attendanceChannel,
                taskChannel,
                urgentTaskChannel,
                voiceOnlyChannel,
                managedAlertChannel,
                emergencyChannel,
                updateChannel,
                silentChannel,
                gpsChannel,
                appUpdateChannel
            )
        )
    }

    fun hasNotificationPermission(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    fun buildLocationTrackingNotification(
        context: Context,
        latitude: Double? = null,
        longitude: Double? = null
    ): Notification {
        ensureChannels(context)
        val openAppIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            9001,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val contentText = if (latitude != null && longitude != null) {
            String.format(
                Locale.US,
                "লাইভ GPS ট্র্যাকিং সক্রিয় (%.5f, %.5f)",
                latitude,
                longitude
            )
        } else {
            "বাংলা স্টোর ব্যাকগ্রাউন্ড GPS লোকেশন ট্র্যাকিং চালু আছে"
        }

        return NotificationCompat.Builder(context, CHANNEL_GPS_TRACKING)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setColor(0xFF0D6E5E.toInt())
            .setContentTitle("বাংলা স্টোর GPS ট্র্যাকার সক্রিয়")
            .setContentText(contentText)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(pendingIntent)
            .build()
    }

    fun buildLocationDisabledWarningNotification(context: Context): Notification {
        ensureChannels(context)
        val openAppIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_AUTO_ENABLE_GPS, true)
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            9002,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(context, CHANNEL_UPDATES)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setColor(0xFFC62828.toInt())
            .setContentTitle("⚠️ GPS বন্ধ আছে — ১ ট্যাপে অন করুন")
            .setContentText("এখানে ট্যাপ করলেই বাংলা স্টোর নিজেই GPS অন করে নিবে।")
            .setStyle(
                NotificationCompat.BigTextStyle()
                    .bigText("আপনার ফোনের GPS বন্ধ আছে। এখানে ট্যাপ করলেই বাংলা স্টোর স্বয়ংক্রিয়ভাবে GPS চালু করে নিবে।")
            )
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(pendingIntent)
            .build()
    }

    fun showNotification(
        context: Context,
        notification: StoreNotification,
        deliveryMode: AlertDeliveryMode = AlertDeliveryMode.POPUP_SOUND,
        audioMode: AlertAudioMode = AlertAudioMode.SOUND_AND_VOICE,
        silentModeBehavior: SilentModeBehavior = SilentModeBehavior.VIBRATE_AND_SOUND,
        voiceLanguage: String = "bn-BD",
        currentRole: UserRole? = null
    ) {
        // Strict role guard: ONLY Admin and Manager may ever receive Attendance notices on phone
        if (notification.type == NotificationEventType.ATTENDANCE_SUBMITTED &&
            currentRole != null &&
            !currentRole.canReceiveAttendanceAlerts
        ) {
            return
        }

        val isTaskAlert = notification.type.isTaskEvent
        if (deliveryMode == AlertDeliveryMode.OFF) {
            return
        }
        if (!isTaskAlert && deliveryMode == AlertDeliveryMode.INBOX_ONLY) {
            return
        }

        // Resolve effective audio behavior strictly from Admin Panel settings:
        // - deliveryMode == SILENT or audioMode == MUTE -> silent (no chime, no voice, no vibration)
        // - SOUND_ONLY / VOICE_ONLY / SOUND_AND_VOICE -> TaskAlertAudioPlayer enforces both audioMode
        //   and silentModeBehavior (vibrate_only / sound_only / vibrate_and_sound when phone is Silent)
        val isCallOrVoiceActive = TaskAlertAudioPlayer.isCallOrVoiceActive(context)
        val effectiveAudioMode = when {
            isCallOrVoiceActive -> AlertAudioMode.PUSH_ONLY
            deliveryMode == AlertDeliveryMode.SILENT -> AlertAudioMode.PUSH_ONLY
            else -> audioMode
        }

        if (!isCallOrVoiceActive &&
            effectiveAudioMode != AlertAudioMode.MUTE &&
            effectiveAudioMode != AlertAudioMode.PUSH_ONLY
        ) {
            TaskAlertAudioPlayer.playAlertAudio(
                context = context,
                notification = notification,
                audioMode = effectiveAudioMode,
                silentModeBehavior = silentModeBehavior,
                voiceLanguage = voiceLanguage
            )
        }

        ensureChannels(context)
        if (!hasNotificationPermission(context)) return

        // Use CHANNEL_SILENT_UPDATES when muted or during an active call/voice session,
        // and CHANNEL_SOUND_NO_VIBRATE (setSound(null), enableVibration(false)) otherwise
        // so TaskAlertAudioPlayer strictly owns sound, voice, and vibration.
        val channelId = if (effectiveAudioMode == AlertAudioMode.MUTE || isCallOrVoiceActive) {
            CHANNEL_SILENT_UPDATES
        } else {
            CHANNEL_SOUND_NO_VIBRATE
        }

        val tapIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_TARGET_URL, notification.targetUrl)
            putExtra(EXTRA_NOTIFICATION_ID, notification.id)
            putExtra(EXTRA_EVENT_TYPE, notification.type.key)
        }

        val pendingIntent = PendingIntent.getActivity(
            context,
            notification.id.hashCode(),
            tapIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setColor(0xFF0D6E5E.toInt())
            .setContentTitle(notification.title)
            .setContentText(notification.message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(notification.message))
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .setSound(null)
            .setDefaults(0)
            .setCategory(
                if (isTaskAlert) NotificationCompat.CATEGORY_ALARM else NotificationCompat.CATEGORY_MESSAGE
            )
            .setPriority(
                when {
                    effectiveAudioMode == AlertAudioMode.MUTE || isCallOrVoiceActive -> NotificationCompat.PRIORITY_LOW
                    isTaskAlert -> NotificationCompat.PRIORITY_MAX
                    else -> NotificationCompat.PRIORITY_HIGH
                }
            )

        if (isCallOrVoiceActive ||
            effectiveAudioMode == AlertAudioMode.MUTE ||
            effectiveAudioMode == AlertAudioMode.PUSH_ONLY
        ) {
            builder.setSilent(true)
        }

        runCatching {
            NotificationManagerCompat.from(context).notify(
                notification.id.hashCode(),
                builder.build()
            )
        }
    }

    fun showEmergencyNotification(
        context: Context,
        alert: EmergencyAlert,
        voiceLanguage: String = "bn-BD"
    ) {
        val isCallOrVoiceActive = TaskAlertAudioPlayer.isCallOrVoiceActive(context)
        if (!isCallOrVoiceActive) {
            TaskAlertAudioPlayer.playEmergencyAudio(
                context = context,
                alert = alert,
                voiceLanguage = voiceLanguage
            )
        }

        ensureChannels(context)
        if (!hasNotificationPermission(context)) return

        val tapIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_EMERGENCY_ID, alert.id)
            putExtra(EXTRA_NOTIFICATION_ID, alert.id)
            putExtra(EXTRA_EVENT_TYPE, NotificationEventType.EMERGENCY_ALERT.key)
            if (alert.targetUrl.isNotBlank()) {
                putExtra(EXTRA_TARGET_URL, alert.targetUrl)
            }
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            ("emergency_${alert.id}").hashCode(),
            tapIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val channelId = if (isCallOrVoiceActive) CHANNEL_SILENT_UPDATES else CHANNEL_EMERGENCY_ALERTS
        val builder = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setColor(0xFFB91C1C.toInt())
            .setContentTitle("🚨 ${alert.title}")
            .setContentText(alert.message)
            .setStyle(
                NotificationCompat.BigTextStyle()
                    .bigText("${alert.message}\n\nপ্রেরক: ${alert.senderName}")
            )
            .setContentIntent(pendingIntent)
            .setAutoCancel(!alert.requireAcknowledge)
            .setOngoing(alert.requireAcknowledge)
            .setSound(null)
            .setDefaults(0)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(if (isCallOrVoiceActive) NotificationCompat.PRIORITY_LOW else NotificationCompat.PRIORITY_MAX)

        if (isCallOrVoiceActive) {
            builder.setSilent(true)
        }

        runCatching {
            NotificationManagerCompat.from(context).notify(
                ("emergency_${alert.id}").hashCode(),
                builder.build()
            )
        }
    }

    fun showRemoteDisconnectNotification(
        context: Context,
        reasonMessage: String = "অ্যাডমিন প্যানেল থেকে এই ফোনটি ডিসকানেক্ট করা হয়েছে — অ্যাপ রিসেট ও ডেটা ক্লিয়ার করা হয়েছে।"
    ) {
        ensureChannels(context)
        if (!hasNotificationPermission(context)) return

        val openAppIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            9099,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = NotificationCompat.Builder(context, CHANNEL_APP_UPDATES)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setColor(0xFFC62828.toInt())
            .setContentTitle("অ্যাডমিন প্যানেল থেকে ডিসকানেক্ট করা হয়েছে")
            .setContentText(reasonMessage)
            .setStyle(NotificationCompat.BigTextStyle().bigText(reasonMessage))
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)

        runCatching {
            NotificationManagerCompat.from(context).notify(9099, builder.build())
        }
    }

    fun showAppUpdateNotification(
        context: Context,
        newVersion: String,
        downloadUrl: String,
        releaseNotes: String = ""
    ) {
        ensureChannels(context)
        if (!hasNotificationPermission(context)) return

        val browserIntent = Intent(Intent.ACTION_VIEW, Uri.parse(downloadUrl)).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            9999,
            browserIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val noteText = if (releaseNotes.isNotBlank()) {
            "নতুন সংস্করণ $newVersion পাওয়া গেছে:\n$releaseNotes\n\nডাউনলোড করতে ট্যাপ করুন।"
        } else {
            "নতুন সংস্করণ $newVersion পাওয়া গেছে। নতুন ফিচার ও বাগ ফিক্স পেতে এখনই আপডেট করুন।"
        }

        val builder = NotificationCompat.Builder(context, CHANNEL_APP_UPDATES)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setColor(0xFF0D6E5E.toInt())
            .setContentTitle("বাংলা স্টোর নতুন আপডেট ($newVersion)")
            .setContentText("নতুন আপডেট ইনস্টল করতে এখানে ট্যাপ করুন।")
            .setStyle(NotificationCompat.BigTextStyle().bigText(noteText))
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)

        runCatching {
            NotificationManagerCompat.from(context).notify(9999, builder.build())
        }
    }
}
