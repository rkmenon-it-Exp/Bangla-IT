package com.example.notifications

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.example.model.AlertAudioMode
import com.example.model.EmergencyAlert
import com.example.model.EmergencyDeliveryType
import com.example.model.NotificationEventType
import com.example.model.SilentModeBehavior
import com.example.model.StoreNotification
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Plays Admin-Panel-controlled notification audio (Sound Only, Voice Only, Sound + Voice,
 * Push Only) and Emergency Alert audio (Push Only, Voice Only, or Full-Screen Alarm + Voice),
 * enforcing Admin-Panel-controlled Silent Mode Behavior both when open and closed.
 */
object TaskAlertAudioPlayer {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val recentAlertTimestamps = ConcurrentHashMap<String, Long>()
    private const val DEDUPE_WINDOW_MS = 2500L

    fun isPhoneInSilentOrVibrateMode(context: Context): Boolean {
        val audioManager = context.applicationContext
            .getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        return audioManager != null && audioManager.ringerMode != AudioManager.RINGER_MODE_NORMAL
    }

    /**
     * Detects active cellular phone calls, incoming ringing, VoIP audio/video calls
     * (WhatsApp, IMO, Messenger, Telegram, Zoom, Meet, etc.), or active voice recording/mic use
     * using zero-permission Android AudioManager APIs.
     */
    fun isCallOrVoiceActive(context: Context): Boolean {
        val audioManager = context.applicationContext
            .getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            ?: return false

        val mode = runCatching { audioManager.mode }.getOrDefault(AudioManager.MODE_NORMAL)
        if (mode == AudioManager.MODE_IN_CALL ||
            mode == AudioManager.MODE_IN_COMMUNICATION ||
            mode == AudioManager.MODE_RINGTONE
        ) {
            return true
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (mode == AudioManager.MODE_CALL_SCREENING ||
                mode == AudioManager.MODE_CALL_REDIRECT ||
                mode == AudioManager.MODE_COMMUNICATION_REDIRECT
            ) {
                return true
            }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val hasCommunicationPlayback = runCatching {
                audioManager.activePlaybackConfigurations.any { cfg ->
                    val usage = cfg.audioAttributes.usage
                    usage == AudioAttributes.USAGE_VOICE_COMMUNICATION ||
                        usage == AudioAttributes.USAGE_VOICE_COMMUNICATION_SIGNALLING ||
                        usage == AudioAttributes.USAGE_NOTIFICATION_RINGTONE
                }
            }.getOrDefault(false)
            if (hasCommunicationPlayback) return true
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            val hasActiveMicRecording = runCatching {
                audioManager.activeRecordingConfigurations.isNotEmpty()
            }.getOrDefault(false)
            if (hasActiveMicRecording) return true
        }

        return false
    }

    fun playAlertAudio(
        context: Context,
        notification: StoreNotification,
        audioMode: AlertAudioMode = AlertAudioMode.SOUND_AND_VOICE,
        silentModeBehavior: SilentModeBehavior = SilentModeBehavior.VIBRATE_AND_SOUND,
        voiceLanguage: String = "bn-BD"
    ) {
        if (audioMode == AlertAudioMode.MUTE || audioMode == AlertAudioMode.PUSH_ONLY) return

        val appCtx = context.applicationContext
        // Strict Call & Voice Guard: NEVER play notification sound or TTS voice during any
        // cellular call, WhatsApp/IMO/Messenger audio or video call, or active voice session.
        if (isCallOrVoiceActive(appCtx)) {
            stopCurrentAudio()
            return
        }

        val now = System.currentTimeMillis()
        val dedupeKey = notification.id.ifBlank { "${notification.type.key}_${notification.title}" }
        val prev = recentAlertTimestamps[dedupeKey]
        if (prev != null && (now - prev) < DEDUPE_WINDOW_MS) {
            return
        }
        recentAlertTimestamps[dedupeKey] = now
        if (recentAlertTimestamps.size > 60) {
            val cutoff = now - 60_000L
            recentAlertTimestamps.entries.removeIf { it.value < cutoff }
        }

        val isPhoneSilent = isPhoneInSilentOrVibrateMode(appCtx)
        val shouldPlayAudio = !isPhoneSilent ||
            silentModeBehavior == SilentModeBehavior.SOUND_ONLY ||
            silentModeBehavior == SilentModeBehavior.VIBRATE_AND_SOUND
        val shouldVibrate = !isPhoneSilent ||
            silentModeBehavior == SilentModeBehavior.VIBRATE_ONLY ||
            silentModeBehavior == SilentModeBehavior.VIBRATE_AND_SOUND

        if (shouldVibrate) {
            triggerVibration(appCtx)
        }
        if (!shouldPlayAudio) {
            return
        }

        val playSound = audioMode == AlertAudioMode.SOUND_ONLY || audioMode == AlertAudioMode.SOUND_AND_VOICE
        val playVoice = audioMode == AlertAudioMode.VOICE_ONLY || audioMode == AlertAudioMode.SOUND_AND_VOICE
        val useAlarmStream = isPhoneSilent || notification.type.isTaskEvent

        if (playSound) {
            playChime(appCtx, useAlarmStream = useAlarmStream)
        }
        if (playVoice) {
            // Delay slightly only when a chime is also playing so the chime doesn't overlap speech
            val speechDelayMs = if (playSound) 650L else 80L
            speakAlert(
                context = appCtx,
                spokenText = buildSpokenMessage(notification, voiceLanguage),
                voiceLanguage = voiceLanguage,
                useAlarmStream = useAlarmStream,
                delayMs = speechDelayMs
            )
        }
    }

    fun playEmergencyAudio(
        context: Context,
        alert: EmergencyAlert,
        voiceLanguage: String = "bn-BD",
        forceReplay: Boolean = false
    ) {
        val appCtx = context.applicationContext
        if (!forceReplay && isCallOrVoiceActive(appCtx)) {
            stopCurrentAudio()
            return
        }
        val now = System.currentTimeMillis()
        val dedupeKey = "emergency_${alert.id}"
        if (!forceReplay) {
            val prev = recentAlertTimestamps[dedupeKey]
            if (prev != null && (now - prev) < DEDUPE_WINDOW_MS) return
            recentAlertTimestamps[dedupeKey] = now
        }

        val isPhoneSilent = isPhoneInSilentOrVibrateMode(appCtx)
        val useAlarmStream = alert.bypassSilent || !isPhoneSilent

        when (alert.deliveryType) {
            EmergencyDeliveryType.PUSH_ONLY -> {
                triggerEmergencyVibration(appCtx)
                if (!isPhoneSilent || alert.bypassSilent) {
                    playChime(appCtx, useAlarmStream = useAlarmStream)
                }
            }
            EmergencyDeliveryType.VOICE_ONLY -> {
                triggerEmergencyVibration(appCtx)
                val speech = buildEmergencySpokenMessage(alert, voiceLanguage)
                speakAlert(
                    context = appCtx,
                    spokenText = speech,
                    voiceLanguage = voiceLanguage,
                    useAlarmStream = useAlarmStream,
                    delayMs = 100L
                )
            }
            EmergencyDeliveryType.FULL_SCREEN_SOUND_VOICE -> {
                triggerEmergencyVibration(appCtx)
                playEmergencyTone(appCtx, useAlarmStream = useAlarmStream)
                val speech = buildEmergencySpokenMessage(alert, voiceLanguage)
                speakAlert(
                    context = appCtx,
                    spokenText = speech,
                    voiceLanguage = voiceLanguage,
                    useAlarmStream = useAlarmStream,
                    delayMs = 850L
                )
            }
        }
    }

    private fun buildEmergencySpokenMessage(
        alert: EmergencyAlert,
        voiceLanguage: String
    ): String {
        val explicit = alert.voiceText.trim()
        if (explicit.isNotBlank()) return explicit.take(260)
        val isEnglish = voiceLanguage.trim().lowercase().startsWith("en")
        val prefix = if (isEnglish) "Emergency alert." else "জরুরি ইমার্জেন্সি অ্যালার্ট।"
        val body = alert.message.trim().ifBlank { alert.title.trim() }.take(200)
        return "$prefix ${alert.title.trim()}. $body".take(260)
    }

    private fun playEmergencyTone(context: Context, useAlarmStream: Boolean) {
        runCatching {
            val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
                ?: return
            val player = MediaPlayer()
            val attrs = AudioAttributes.Builder()
                .setUsage(
                    if (useAlarmStream) AudioAttributes.USAGE_ALARM
                    else AudioAttributes.USAGE_NOTIFICATION
                )
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            player.setAudioAttributes(attrs)
            player.setDataSource(context, uri)
            player.isLooping = false
            player.setOnPreparedListener { mp -> runCatching { mp.start() } }
            player.setOnCompletionListener { mp ->
                runCatching {
                    mp.stop()
                    mp.release()
                }
            }
            player.setOnErrorListener { mp, _, _ ->
                runCatching { mp.release() }
                true
            }
            player.prepareAsync()
            mainHandler.postDelayed({
                runCatching {
                    if (player.isPlaying) player.stop()
                    player.release()
                }
            }, 2200L)
        }
    }

    @Suppress("DEPRECATION")
    private fun triggerEmergencyVibration(context: Context) {
        runCatching {
            val pattern = longArrayOf(0L, 350L, 140L, 350L, 140L, 420L)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
                vm?.defaultVibrator?.vibrate(VibrationEffect.createWaveform(pattern, -1))
            } else {
                val vibrator = context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    vibrator?.vibrate(VibrationEffect.createWaveform(pattern, -1))
                } else {
                    vibrator?.vibrate(pattern, -1)
                }
            }
        }
    }

    private fun buildSpokenMessage(
        notification: StoreNotification,
        voiceLanguage: String
    ): String {
        val explicitVoice = notification.voiceText.trim()
        if (explicitVoice.isNotBlank()) {
            return explicitVoice.take(200)
        }

        val isEnglish = voiceLanguage.trim().lowercase().startsWith("en")
        val prefix = if (isEnglish) {
            when (notification.type) {
                NotificationEventType.TASK_ASSIGNED -> "New task added."
                NotificationEventType.TASK_COMPLETED -> "Task completed."
                NotificationEventType.TASK_UPDATED -> "Task updated."
                NotificationEventType.ATTENDANCE_SUBMITTED -> "Staff attendance submitted."
                else -> "New notification."
            }
        } else {
            when (notification.type) {
                NotificationEventType.TASK_ASSIGNED -> "নতুন টাস্ক যুক্ত হয়েছে।"
                NotificationEventType.TASK_COMPLETED -> "টাস্ক কমপ্লিট হয়েছে।"
                NotificationEventType.TASK_UPDATED -> "টাস্ক প্রসেস বা আপডেট হয়েছে।"
                NotificationEventType.ATTENDANCE_SUBMITTED -> "স্টাফ অ্যাটেন্ডেন্স জমা হয়েছে।"
                else -> "নতুন নোটিফিকেশন এসেছে।"
            }
        }
        val detail = notification.title.trim().take(120)
        return if (detail.isNotBlank() && !detail.equals(prefix, ignoreCase = true)) {
            "$prefix $detail"
        } else {
            prefix
        }
    }

    private fun playChime(context: Context, useAlarmStream: Boolean) {
        runCatching {
            val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                ?: return

            val player = MediaPlayer()
            val attrs = AudioAttributes.Builder()
                .setUsage(
                    if (useAlarmStream) AudioAttributes.USAGE_ALARM
                    else AudioAttributes.USAGE_NOTIFICATION
                )
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            player.setAudioAttributes(attrs)
            player.setDataSource(context, uri)
            player.isLooping = false
            player.setOnPreparedListener { mp ->
                runCatching { mp.start() }
            }
            player.setOnCompletionListener { mp ->
                runCatching {
                    mp.stop()
                    mp.release()
                }
            }
            player.setOnErrorListener { mp, _, _ ->
                runCatching { mp.release() }
                true
            }
            player.prepareAsync()

            // Safety cleanup in case a long alarm tone was chosen
            mainHandler.postDelayed({
                runCatching {
                    if (player.isPlaying) player.stop()
                    player.release()
                }
            }, 3200L)
        }
    }

    @Volatile
    private var activeTts: TextToSpeech? = null

    fun stopCurrentAudio() {
        mainHandler.post {
            runCatching {
                activeTts?.stop()
                activeTts?.shutdown()
            }
            activeTts = null
        }
    }

    private fun speakAlert(
        context: Context,
        spokenText: String,
        voiceLanguage: String,
        useAlarmStream: Boolean,
        delayMs: Long
    ) {
        if (spokenText.isBlank()) return
        mainHandler.post {
            var ttsRef: TextToSpeech? = null
            val shutdownRunnable = Runnable {
                runCatching {
                    ttsRef?.stop()
                    ttsRef?.shutdown()
                }
                if (activeTts === ttsRef) {
                    activeTts = null
                }
            }

            ttsRef = TextToSpeech(context) { status ->
                val engine = ttsRef ?: return@TextToSpeech
                activeTts = engine
                if (status != TextToSpeech.SUCCESS) {
                    runCatching { engine.shutdown() }
                    return@TextToSpeech
                }
                runCatching {
                    val attrs = AudioAttributes.Builder()
                        .setUsage(
                            if (useAlarmStream) AudioAttributes.USAGE_ALARM
                            else AudioAttributes.USAGE_NOTIFICATION
                        )
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                    engine.setAudioAttributes(attrs)

                    applyPreferredLocale(engine, voiceLanguage)

                    engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(utteranceId: String?) {}
                        override fun onDone(utteranceId: String?) {
                            mainHandler.removeCallbacks(shutdownRunnable)
                            mainHandler.postDelayed(shutdownRunnable, 250L)
                        }

                        @Deprecated("Deprecated in Android API")
                        override fun onError(utteranceId: String?) {
                            mainHandler.removeCallbacks(shutdownRunnable)
                            mainHandler.post(shutdownRunnable)
                        }
                    })

                    val streamType = if (useAlarmStream) {
                        AudioManager.STREAM_ALARM
                    } else {
                        AudioManager.STREAM_NOTIFICATION
                    }
                    val params = Bundle().apply {
                        putInt(TextToSpeech.Engine.KEY_PARAM_STREAM, streamType)
                        putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, 1.0f)
                    }

                    mainHandler.postDelayed({
                        runCatching {
                            engine.speak(
                                spokenText,
                                TextToSpeech.QUEUE_FLUSH,
                                params,
                                "alert_voice_${System.currentTimeMillis()}"
                            )
                        }
                    }, delayMs)

                    // Safety timeout to guarantee TTS resources are always released
                    mainHandler.postDelayed(shutdownRunnable, 12_000L)
                }.onFailure {
                    runCatching { engine.shutdown() }
                }
            }
        }
    }

    private fun applyPreferredLocale(engine: TextToSpeech, voiceLanguage: String) {
        val preferred = Locale.forLanguageTag(voiceLanguage.trim().ifBlank { "bn-BD" })
        val preferredRes = engine.setLanguage(preferred)
        if (preferredRes != TextToSpeech.LANG_MISSING_DATA &&
            preferredRes != TextToSpeech.LANG_NOT_SUPPORTED
        ) {
            return
        }
        val bnBd = engine.setLanguage(Locale("bn", "BD"))
        if (bnBd != TextToSpeech.LANG_MISSING_DATA && bnBd != TextToSpeech.LANG_NOT_SUPPORTED) {
            return
        }
        val bnIn = engine.setLanguage(Locale("bn", "IN"))
        if (bnIn != TextToSpeech.LANG_MISSING_DATA && bnIn != TextToSpeech.LANG_NOT_SUPPORTED) {
            return
        }
        engine.setLanguage(Locale.US)
    }

    @Suppress("DEPRECATION")
    private fun triggerVibration(context: Context) {
        runCatching {
            val pattern = longArrayOf(0L, 220L, 120L, 260L)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
                vm?.defaultVibrator?.vibrate(
                    VibrationEffect.createWaveform(pattern, -1)
                )
            } else {
                val vibrator = context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    vibrator?.vibrate(VibrationEffect.createWaveform(pattern, -1))
                } else {
                    vibrator?.vibrate(pattern, -1)
                }
            }
        }
    }
}
