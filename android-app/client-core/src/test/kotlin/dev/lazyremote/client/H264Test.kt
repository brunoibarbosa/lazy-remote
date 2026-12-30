package dev.lazyremote.client

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertNull

class H264Test {

    private fun nal(header: Byte, payload: ByteArray, fourByteStartCode: Boolean = true): ByteArray {
        val start = if (fourByteStartCode) byteArrayOf(0, 0, 0, 1) else byteArrayOf(0, 0, 1)
        return start + byteArrayOf(header) + payload
    }

    @Test
    fun `extracts sps and pps before the first idr`() {
        val sps = nal(0x67, byteArrayOf(1, 2, 3))
        val pps = nal(0x68, byteArrayOf(4, 5))
        val idr = nal(0x65, byteArrayOf(0x80.toByte(), 6))
        val sets = H264.parameterSets(sps + pps + idr)

        assertContentEquals(byteArrayOf(0x67, 1, 2, 3), sets!!.sps)
        assertContentEquals(byteArrayOf(0x68, 4, 5), sets.pps)
    }

    @Test
    fun `accepts three byte start codes`() {
        val stream = nal(0x67, byteArrayOf(1), fourByteStartCode = false) +
            nal(0x68, byteArrayOf(2), fourByteStartCode = false)
        val sets = H264.parameterSets(stream)

        assertContentEquals(byteArrayOf(0x67, 1), sets!!.sps)
        assertContentEquals(byteArrayOf(0x68, 2), sets.pps)
    }

    @Test
    fun `returns null when pps is missing`() {
        val stream = nal(0x67, byteArrayOf(1)) + nal(0x65, byteArrayOf(0x80.toByte()))
        assertNull(H264.parameterSets(stream))
    }

    @Test
    fun `removes sps and pps from the stream`() {
        val stream = nal(0x67, byteArrayOf(1)) + nal(0x68, byteArrayOf(2)) + nal(0x65, byteArrayOf(0x80.toByte(), 3))
        val stripped = H264.withoutParameterSets(stream)
        assertNull(H264.parameterSets(stripped))
        assertContentEquals(byteArrayOf(0, 0, 0, 1, 0x65, 0x80.toByte(), 3), stripped)
    }
}
