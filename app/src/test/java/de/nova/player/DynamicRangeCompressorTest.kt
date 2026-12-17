package de.nova.player

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import de.nova.player.player.DynamicRangeCompressor
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DynamicRangeCompressorTest {

    private val stereo16 = AudioProcessor.AudioFormat(48000, 2, C.ENCODING_PCM_16BIT)

    private fun render(
        processor: DynamicRangeCompressor,
        sample: Short,
        frames: Int
    ): ShortArray {
        val input = ByteBuffer.allocateDirect(frames * 4).order(ByteOrder.nativeOrder())
        repeat(frames) {
            input.putShort(sample)
            input.putShort(sample)
        }
        input.flip()
        processor.queueInput(input)
        val output = processor.getOutput()
        val bytes = ByteArray(output.remaining())
        output.get(bytes)
        val shorts = ShortArray(bytes.size / 2)
        ByteBuffer.wrap(bytes).order(ByteOrder.nativeOrder()).asShortBuffer().get(shorts)
        return shorts
    }

    @Test
    fun acceptsPcm16AndReportsActive() {
        val processor = DynamicRangeCompressor()
        assertEquals(stereo16, processor.configure(stereo16))
        assertTrue(processor.isActive())
    }

    @Test
    fun unsupportedEncodingIsNotActive() {
        val processor = DynamicRangeCompressor()
        val mono8 = AudioProcessor.AudioFormat(48000, 2, C.ENCODING_PCM_8BIT)
        assertEquals(AudioProcessor.AudioFormat.NOT_SET, processor.configure(mono8))
        assertFalse(processor.isActive())
    }

    @Test
    fun quietSignalGetsLouder() {
        val processor = DynamicRangeCompressor()
        processor.configure(stereo16)
        val out = render(processor, 1000, 4800)
        assertTrue("quiet audio was not lifted: ${out.last()}", out.last() > 2500)
    }

    @Test
    fun loudSignalGetsQuieter() {
        val processor = DynamicRangeCompressor()
        processor.configure(stereo16)
        val out = render(processor, 30000, 48000)
        assertTrue("loud audio was not reduced: ${out.last()}", out.last() in 1..20000)
    }

    @Test
    fun multichannelPcmWorks() {
        val format = AudioProcessor.AudioFormat(48000, 6, C.ENCODING_PCM_16BIT)
        val processor = DynamicRangeCompressor()
        assertEquals(format, processor.configure(format))
        val frames = 4800
        val input = ByteBuffer.allocateDirect(frames * 12).order(ByteOrder.nativeOrder())
        repeat(frames) {
            repeat(6) { input.putShort(1000) }
        }
        input.flip()
        processor.queueInput(input)
        val output = processor.getOutput()
        val bytes = ByteArray(output.remaining())
        output.get(bytes)
        val shorts = ByteBuffer.wrap(bytes).order(ByteOrder.nativeOrder()).asShortBuffer()
        val last = shorts.get(shorts.limit() - 1)
        assertTrue("multichannel audio was not lifted: $last", last > 2500)
    }

    @Test
    fun floatFormatWorksToo() {
        val format = AudioProcessor.AudioFormat(48000, 1, C.ENCODING_PCM_FLOAT)
        val processor = DynamicRangeCompressor()
        assertEquals(format, processor.configure(format))
        val input = ByteBuffer.allocateDirect(48 * 4).order(ByteOrder.nativeOrder())
        repeat(48) { input.putFloat(0.05f) }
        input.flip()
        processor.queueInput(input)
        val output = processor.getOutput()
        val value = output.order(ByteOrder.nativeOrder()).float
        assertTrue("float audio was not lifted: $value", value > 0.1f)
    }
}
