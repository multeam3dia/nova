package de.nova.player.player

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Audio compressor for late listening: quiet dialog gets louder and loud action
 * gets quieter. Values follow Cloudstream's dynamic range compressor:
 * threshold -24 dB, ratio 8:1, attack 5 ms, release 400 ms and +12 dB makeup.
 * PCM 16-bit and float work; other encodings pass through unchanged.
 */
@UnstableApi
class DynamicRangeCompressor : BaseAudioProcessor() {

    private var sampleRate = 48000
    private var channelCount = 2
    private var encoding = C.ENCODING_PCM_16BIT
    private var supported = false
    private var attackCoefficient = 0f
    private var releaseCoefficient = 0f
    private var envelope = 0f
    private var frame = FloatArray(2)

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        sampleRate = inputAudioFormat.sampleRate
        channelCount = inputAudioFormat.channelCount
        encoding = inputAudioFormat.encoding
        supported = sampleRate > 0 && channelCount in 1..32 &&
            (encoding == C.ENCODING_PCM_16BIT || encoding == C.ENCODING_PCM_FLOAT)
        if (!supported) return AudioProcessor.AudioFormat.NOT_SET
        frame = FloatArray(channelCount)
        attackCoefficient = exp(-1.0 / (sampleRate * ATTACK_SECONDS)).toFloat()
        releaseCoefficient = exp(-1.0 / (sampleRate * RELEASE_SECONDS)).toFloat()
        envelope = 0f
        return inputAudioFormat
    }

    override fun onFlush() {
        envelope = 0f
    }

    override fun onReset() {
        envelope = 0f
        supported = false
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining == 0) return
        val bytesPerSample = if (encoding == C.ENCODING_PCM_FLOAT) 4 else 2
        val frameBytes = bytesPerSample * channelCount
        val frames = if (supported) remaining / frameBytes else 0
        if (frames == 0) {
            // Unsupported format or a partial frame: pass the bytes through.
            val output = replaceOutputBuffer(remaining)
            output.put(inputBuffer)
            output.flip()
            return
        }
        val output = replaceOutputBuffer(frames * frameBytes)
        val input = inputBuffer.order(ByteOrder.nativeOrder())
        output.order(ByteOrder.nativeOrder())
        for (index in 0 until frames) {
            var peak = 0f
            for (channel in 0 until channelCount) {
                val value = if (encoding == C.ENCODING_PCM_FLOAT) {
                    input.float
                } else {
                    input.short / 32768f
                }
                frame[channel] = value
                val level = abs(value)
                if (level > peak) peak = level
            }
            val coefficient = if (peak > envelope) attackCoefficient else releaseCoefficient
            envelope = coefficient * envelope + (1f - coefficient) * peak
            val gain = if (envelope > THRESHOLD) {
                (envelope / THRESHOLD).toDouble().pow(1.0 / RATIO - 1.0).toFloat() * MAKEUP_GAIN
            } else {
                MAKEUP_GAIN
            }
            for (channel in 0 until channelCount) {
                val value = (frame[channel] * gain).coerceIn(-1f, 1f)
                if (encoding == C.ENCODING_PCM_FLOAT) {
                    output.putFloat(value)
                } else {
                    output.putShort(
                        (value * 32767f).roundToInt().coerceIn(-32768, 32767).toShort()
                    )
                }
            }
        }
        inputBuffer.position(inputBuffer.limit())
        output.flip()
    }

    companion object {
        const val THRESHOLD_DB = -24.0
        const val RATIO = 8.0
        const val ATTACK_SECONDS = 0.005
        const val RELEASE_SECONDS = 0.4
        const val MAKEUP_DB = 12.0

        /** Linear threshold, about 0.0631 for -24 dB. */
        val THRESHOLD: Float = 10.0.pow(THRESHOLD_DB / 20.0).toFloat()

        /** Linear makeup gain, about 3.98 for +12 dB. */
        val MAKEUP_GAIN: Float = 10.0.pow(MAKEUP_DB / 20.0).toFloat()
    }
}
