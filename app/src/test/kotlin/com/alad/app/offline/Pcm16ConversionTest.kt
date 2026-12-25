package com.alad.app.offline

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class Pcm16ConversionTest {
    @Test
    fun convertsLittleEndianPcm16ToNormalizedFloatSamples() {
        val pcm = byteArrayOf(
            0x00, 0x00,             // 0
            0xFF.toByte(), 0x7F,    // 32767
            0x00, 0x80.toByte()     // -32768
        )

        val actual = pcm16ToFloat(pcm)

        assertArrayEquals(
            floatArrayOf(0f, 32767f / 32768f, -1f),
            actual,
            0.00001f
        )
    }

    @Test
    fun ignoresAnIncompleteTrailingByte() {
        val actual = pcm16ToFloat(byteArrayOf(0x00, 0x40, 0x7F))

        assertEquals(1, actual.size)
        assertEquals(16384f / 32768f, actual[0], 0.00001f)
    }
}
