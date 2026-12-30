package dev.lazyremote.client

/** SPS e PPS de um fluxo H.264 Annex B. */
class H264ParameterSets(val sps: ByteArray, val pps: ByteArray)

/**
 * Utilitários Annex B do H.264 usados na decodificação do cliente (SPEC-003).
 *
 * O `MediaCodec` precisa dos parâmetros (SPS/PPS) no formato na configuração
 * (`csd-0`/`csd-1`); eles vêm dentro do próprio fluxo, antes do primeiro IDR.
 */
object H264 {

    private const val NAL_SPS = 7
    private const val NAL_PPS = 8
    private val startCode = byteArrayOf(0, 0, 0, 1)

    private class Nal(val start: Int, val end: Int, val type: Int)

    /** Devolve SPS e PPS encontrados em [data], ou null se faltar algum. */
    fun parameterSets(data: ByteArray): H264ParameterSets? {
        var sps: ByteArray? = null
        var pps: ByteArray? = null
        forEachNal(data) { nal ->
            when (nal.type) {
                NAL_SPS -> sps = data.copyOfRange(nal.start, nal.end)
                NAL_PPS -> pps = data.copyOfRange(nal.start, nal.end)
            }
            sps != null && pps != null
        }
        val s = sps
        val p = pps
        return if (s != null && p != null) H264ParameterSets(s, p) else null
    }

    /**
     * Remove SPS/PPS de [data], para quando eles já foram passados na
     * configuração do codec (`csd-0`/`csd-1`) e o decodificador recusa duplicatas.
     */
    fun withoutParameterSets(data: ByteArray): ByteArray {
        val out = java.io.ByteArrayOutputStream(data.size)
        forEachNal(data) { nal ->
            if (nal.type != NAL_SPS && nal.type != NAL_PPS) {
                out.write(startCode)
                out.write(data, nal.start, nal.end - nal.start)
            }
            false
        }
        return if (out.size() == 0) data else out.toByteArray()
    }

    /** Chama [visit] para cada NAL completo; para quando ela devolve true. */
    private fun forEachNal(data: ByteArray, visit: (Nal) -> Boolean) {
        var i = 0
        while (i + 3 < data.size) {
            val start = startCodeEnd(data, i)
            if (start < 0) {
                i++
                continue
            }
            val end = nextStartCode(data, start)
            if (end > start && visit(Nal(start, end, data[start].toInt() and 0x1f))) return
            i = if (end > start) end else start
        }
    }

    /** Offset após o start code que começa em [i], ou -1. */
    private fun startCodeEnd(data: ByteArray, i: Int): Int {
        if (data[i] != 0.toByte() || data[i + 1] != 0.toByte()) return -1
        if (data[i + 2] == 1.toByte()) return i + 3
        if (i + 3 < data.size && data[i + 2] == 0.toByte() && data[i + 3] == 1.toByte()) return i + 4
        return -1
    }

    /** Offset do próximo start code a partir de [from], ou o tamanho do fluxo. */
    private fun nextStartCode(data: ByteArray, from: Int): Int {
        var i = from
        while (i + 2 < data.size) {
            if (data[i] == 0.toByte() && data[i + 1] == 0.toByte() &&
                (data[i + 2] == 1.toByte() ||
                    (i + 3 < data.size && data[i + 2] == 0.toByte() && data[i + 3] == 1.toByte()))
            ) {
                return i
            }
            i++
        }
        return data.size
    }
}
