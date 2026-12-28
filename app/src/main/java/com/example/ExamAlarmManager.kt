package com.example

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.sin

/**
 * Mengelola bunyi peringatan/alarm ujian (AudioTrack USAGE_ALARM sintetis tanpa file eksternal),
 * penguncian volume otomatis ke level maksimal, dan getaran singkat.
 */
class ExamAlarmManager(private val context: Context) {

    private val audioManager: AudioManager? =
        context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private var continuousAlarmJob: Job? = null
    private var shortWarningJob: Job? = null
    private var volumeGuardJob: Job? = null

    private var savedAlarmVolume: Int? = null
    private var savedMusicVolume: Int? = null

    @Volatile
    var isContinuousAlarmPlaying: Boolean = false
        private set

    fun forceVolumeToMax() {
        val am = audioManager ?: return
        try {
            if (savedAlarmVolume == null) {
                savedAlarmVolume = am.getStreamVolume(AudioManager.STREAM_ALARM)
            }
            if (savedMusicVolume == null) {
                savedMusicVolume = am.getStreamVolume(AudioManager.STREAM_MUSIC)
            }

            val maxAlarm = am.getStreamMaxVolume(AudioManager.STREAM_ALARM)
            if (maxAlarm > 0) {
                am.setStreamVolume(AudioManager.STREAM_ALARM, maxAlarm, 0)
            }
            val maxMusic = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            if (maxMusic > 0) {
                am.setStreamVolume(AudioManager.STREAM_MUSIC, maxMusic, 0)
            }
        } catch (_: SecurityException) {
            // Sebagian perangkat dalam mode DND ketat dapat menolak perubahan stream volume
        } catch (_: Exception) {
            // Aman diabaikan bila layanan audio tidak tersedia (misalnya lingkungan pengujian)
        }
    }

    fun restoreSavedVolumes() {
        val am = audioManager ?: return
        try {
            savedAlarmVolume?.let { prev ->
                am.setStreamVolume(AudioManager.STREAM_ALARM, prev, 0)
            }
            savedMusicVolume?.let { prev ->
                am.setStreamVolume(AudioManager.STREAM_MUSIC, prev, 0)
            }
        } catch (_: Exception) {
            // Abaikan bila gagal mengembalikan volume
        } finally {
            savedAlarmVolume = null
            savedMusicVolume = null
        }
    }

    /**
     * Peringatan singkat saat peserta menekan tombol Back ketika layar ujian terkunci.
     */
    fun playShortWarning() {
        forceVolumeToMax()
        vibratePulse(longArrayOf(0, 180, 90, 220))
        if (isContinuousAlarmPlaying) return
        if (shortWarningJob?.isActive == true) return

        shortWarningJob = scope.launch {
            playToneBurst(freqHz = 1150.0, durationMs = 220)
            delay(80)
            playToneBurst(freqHz = 1480.0, durationMs = 260)
        }
    }

    /**
     * Alarm berulang pada volume maksimal saat peserta memaksa keluar (Home, Recent Apps, unpin).
     * Terus berbunyi sampai dihentikan oleh Pengawas/Admin atau izin keluar server.
     */
    fun startContinuousAlarm() {
        forceVolumeToMax()
        if (isContinuousAlarmPlaying) return
        isContinuousAlarmPlaying = true
        shortWarningJob?.cancel()
        shortWarningJob = null

        volumeGuardJob?.cancel()
        volumeGuardJob = scope.launch {
            while (isActive && isContinuousAlarmPlaying) {
                forceVolumeToMax()
                delay(VOLUME_GUARD_INTERVAL_MS)
            }
        }

        continuousAlarmJob?.cancel()
        continuousAlarmJob = scope.launch {
            while (isActive && isContinuousAlarmPlaying) {
                vibratePulse(longArrayOf(0, 280, 120, 280))
                playToneBurst(freqHz = 960.0, durationMs = 340)
                if (!isActive || !isContinuousAlarmPlaying) break
                playToneBurst(freqHz = 1440.0, durationMs = 340)
                if (!isActive || !isContinuousAlarmPlaying) break
                delay(220)
            }
        }
    }

    fun stopAlarm(restoreVolume: Boolean = false) {
        isContinuousAlarmPlaying = false
        continuousAlarmJob?.cancel()
        continuousAlarmJob = null
        volumeGuardJob?.cancel()
        volumeGuardJob = null
        shortWarningJob?.cancel()
        shortWarningJob = null
        cancelVibration()
        if (restoreVolume) {
            restoreSavedVolumes()
        }
    }

    fun release() {
        stopAlarm(restoreVolume = true)
    }

    private fun playToneBurst(freqHz: Double, durationMs: Int) {
        val sampleCount = (SAMPLE_RATE * durationMs) / 1000
        if (sampleCount <= 0) return

        val pcm = ShortArray(sampleCount)
        val fadeSamples = (sampleCount * 0.05).toInt().coerceAtLeast(1)
        for (i in 0 until sampleCount) {
            val angle = 2.0 * PI * i * freqHz / SAMPLE_RATE
            val envelope = when {
                i < fadeSamples -> i.toDouble() / fadeSamples
                i > sampleCount - fadeSamples -> (sampleCount - i).toDouble() / fadeSamples
                else -> 1.0
            }
            // Gelombang sinus + harmonik tipis agar bunyi peringatan lantang dan jelas
            val sample = (0.85 * sin(angle) + 0.15 * sin(angle * 2.0)) * envelope
            pcm[i] = (sample * Short.MAX_VALUE).toInt().toShort()
        }

        var track: AudioTrack? = null
        try {
            val minBuffer = AudioTrack.getMinBufferSize(
                SAMPLE_RATE,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(pcm.size * 2)

            val attributes = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ALARM)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()

            val format = AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(SAMPLE_RATE)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                .build()

            track = AudioTrack.Builder()
                .setAudioAttributes(attributes)
                .setAudioFormat(format)
                .setTransferMode(AudioTrack.MODE_STATIC)
                .setBufferSizeInBytes(maxOf(minBuffer, pcm.size * 2))
                .build()

            track.write(pcm, 0, pcm.size)
            track.play()
            Thread.sleep(durationMs.toLong() + 20L)
        } catch (_: InterruptedException) {
            // Normal saat alarm dihentikan
        } catch (_: Exception) {
            // Aman diabaikan pada perangkat tanpa dukungan AudioTrack alarm
        } finally {
            try {
                track?.stop()
                track?.release()
            } catch (_: Exception) {
                // Abaikan error release
            }
        }
    }

    private fun vibratePulse(pattern: LongArray) {
        try {
            val vibrator = getVibrator() ?: return
            if (!vibrator.hasVibrator()) return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vibrator.vibrate(VibrationEffect.createWaveform(pattern, -1))
            } else {
                @Suppress("DEPRECATION")
                vibrator.vibrate(pattern, -1)
            }
        } catch (_: Exception) {
            // Abaikan bila getaran tidak tersedia
        }
    }

    private fun cancelVibration() {
        try {
            getVibrator()?.cancel()
        } catch (_: Exception) {
            // Abaikan
        }
    }

    private fun getVibrator(): Vibrator? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val manager = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
            manager?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }
    }

    companion object {
        private const val SAMPLE_RATE = 22050
        private const val VOLUME_GUARD_INTERVAL_MS = 800L
    }
}
