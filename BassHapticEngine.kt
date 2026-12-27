package com.auravyn.music.audio

import android.content.Context
import android.media.audiofx.Visualizer
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import kotlin.math.hypot

/**
 * Real-time Android hardware sub-bass haptic engine.
 * Reads live FFT energy from the active audio session (~40–120Hz) and fires crisp
 * amplitude-scaled VibrationEffect pulses with cooldown so it never buzzes muddily.
 */
class BassHapticEngine(context: Context, audioSessionId: Int) {
    private val vibrator: Vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
    } else {
        @Suppress("DEPRECATION")
        context.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
    }

    private var visualizer: Visualizer? = null
    private var lastPulseMs = 0L
    var enabled: Boolean = true

    init {
        try {
            visualizer = Visualizer(audioSessionId).apply {
                captureSize = Visualizer.getCaptureSizeRange()[1].coerceAtMost(512)
                setDataCaptureListener(object : Visualizer.OnDataCaptureListener {
                    override fun onWaveFormDataCapture(v: Visualizer?, w: ByteArray?, rate: Int) {}
                    override fun onFftDataCapture(v: Visualizer?, fft: ByteArray?, rate: Int) {
                        if (!enabled || fft == null || fft.size < 16) return
                        var bassEnergy = 0.0
                        // Low frequency bins (roughly 40Hz - 120Hz)
                        for (k in 1..4) {
                            val re = fft[k * 2].toDouble()
                            val im = fft[k * 2 + 1].toDouble()
                            bassEnergy += hypot(re, im)
                        }
                        val avg = bassEnergy / 4.0
                        val now = System.currentTimeMillis()
                        if (avg > 42.0 && now - lastPulseMs > 140L) {
                            lastPulseMs = now
                            val amp = ((avg - 35.0) * 3.5).toInt().coerceIn(50, 220)
                            vibrator.vibrate(VibrationEffect.createOneShot(18L, amp))
                        }
                    }
                }, Visualizer.getMaxCaptureRate() / 2, false, true)
                this.enabled = true
            }
        } catch (_: Exception) {
            // Requires RECORD_AUDIO runtime permission on some Android OEMs
        }
    }

    fun release() {
        visualizer?.release()
        visualizer = null
    }
}
