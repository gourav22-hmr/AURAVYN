package com.auravyn.music.audio

import android.media.audiofx.DynamicsProcessing

/**
 * Distortion-free Dolby-style DSP chain using Android's DynamicsProcessing API.
 * Uses automatic negative preamp headroom + brickwall limiter so EQ boosts
 * NEVER clip or crackle ("fati hui aawaz").
 */
class CleanDolbyAudioEngine(audioSessionId: Int) {

    private val frequencies = floatArrayOf(60f, 150f, 400f, 1000f, 2400f, 6000f, 12000f, 16000f)

    private val config = DynamicsProcessing.Config.Builder(
        DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION,
        /* channelCount = */ 2,
        /* preEqInUse = */ true,
        /* preEqBandCount = */ frequencies.size,
        /* mbcInUse = */ false,
        /* mbcBandCount = */ 0,
        /* postEqInUse = */ false,
        /* postEqBandCount = */ 0,
        /* limiterInUse = */ true
    ).build()

    private val processor = DynamicsProcessing(0, audioSessionId, config).apply {
        enabled = true
    }

    fun applyGains(gainsDb: FloatArray) {
        val maxBoost = gainsDb.maxOrNull()?.coerceAtLeast(0f) ?: 0f
        // Negative preamp headroom prevents clipping
        processor.setInputGainAllChannelsTo(-(maxBoost + 1.5f))

        val eq = processor.getPreEqByChannelIndex(0)
        gainsDb.forEachIndexed { idx, gain ->
            if (idx < frequencies.size) {
                eq.getBand(idx).apply {
                    isEnabled = true
                    cutoffFrequency = frequencies[idx]
                    this.gain = gain.coerceIn(-6f, 6f)
                }
            }
        }
        processor.setPreEqAllChannelsTo(eq)

        // Safety brickwall limiter
        val limiter = processor.getLimiterByChannelIndex(0).apply {
            isEnabled = true
            threshold = -1.5f
            ratio = 12f
            attackTime = 4f
            releaseTime = 140f
        }
        processor.setLimiterAllChannelsTo(limiter)
    }

    fun release() {
        processor.release()
    }
}
