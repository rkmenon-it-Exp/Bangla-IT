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
import com.example.model.NotificationEventType
import com.example.model.SilentModeBehavior
import com.example.model.StoreNotification
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Plays Admin-Panel-controlled notification audio (Sound Only, Voice Only, or Sound + Voice)
 * and enforces Admin-Panel-controlled Silent Mode Behavior (Vibrate Only, Sound Only, or
 * Vibrate + Sound) both when the app is open and when closed (background WorkManager sync).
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

    fun playAlertAudio(
        context: Context,
        notification: StoreNotification,
        audioMode: AlertAudioMode = AlertAudioMode.SOUND_AND_VOICE,
        silentModeBehavior: SilentModeBehavior = SilentModeBehavior.VIBRATE_AND_SOUND,
        voiceLanguage: String = "bn-BD"
    ) {
        if (audioMode == AlertAudioMode.MUTE) return

        val appCtx = context.applicationContext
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
            }

            ttsRef = TextToSpeech(context) { status ->
                val engine = ttsRef ?: return@TextToSpeech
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
