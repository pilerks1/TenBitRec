package com.pilerks1.tenbitrec.camera.encoding

/** The color codes a file or stream declares, by their ISO numbers. 2 means unspecified. */
data class DeclaredColor(val primaries: Int, val transfer: Int, val matrix: Int, val isFullRange: Boolean)

/** What an HEVC sequence header (SPS) says about its pixels. Null where it leaves something out. */
class HevcSequenceHeader(val bitDepth: Int, val color: DeclaredColor?, val chromaLocation: Int?) {
    companion object {
        private const val UNSPECIFIED = 2
        private const val EXTENDED_ASPECT_RATIO = 255

        /** [nal] is the whole unit, with its two-byte header. Field names and order are ITU-T H.265's, 7.3.2.2 and E.2.1. */
        fun parse(nal: ByteArray): HevcSequenceHeader = BitReader(withoutEmulationPrevention(nal)).run {
            skip(16 + 4)
            val maxSubLayers = bits(3)
            skip(1)
            skipProfileTierLevel(maxSubLayers)
            unsigned() // sequence id
            if (unsigned() == 3) skip(1) // chroma format
            repeat(2) { unsigned() } // size
            if (flag()) repeat(4) { unsigned() } // conformance window
            val bitDepth = unsigned() + 8
            unsigned() // chroma bit depth
            val pictureOrderBits = unsigned() + 4
            val orderedSubLayers = if (flag()) maxSubLayers + 1 else 1
            repeat(orderedSubLayers * 3) { unsigned() }
            repeat(6) { unsigned() } // block sizes and depths
            if (flag() && flag()) skipScalingLists()
            skip(2)
            if (flag()) { // PCM
                skip(8)
                repeat(2) { unsigned() }
                skip(1)
            }
            skipShortTermReferences(unsigned())
            if (flag()) repeat(unsigned()) { skip(pictureOrderBits + 1) }
            skip(2)
            if (flag()) readUsability(bitDepth) else HevcSequenceHeader(bitDepth, null, null)
        }

        private fun BitReader.readUsability(bitDepth: Int): HevcSequenceHeader {
            if (flag() && bits(8) == EXTENDED_ASPECT_RATIO) skip(32)
            if (flag()) skip(1) // overscan
            var color: DeclaredColor? = null
            if (flag()) {
                skip(3)
                val isFullRange = flag()
                color = if (flag()) DeclaredColor(bits(8), bits(8), bits(8), isFullRange)
                    else DeclaredColor(UNSPECIFIED, UNSPECIFIED, UNSPECIFIED, isFullRange)
            }
            return HevcSequenceHeader(bitDepth, color, chromaLocation = if (flag()) unsigned() else null)
        }

        private fun BitReader.skipProfileTierLevel(maxSubLayers: Int) {
            skip(96)
            val present = List(maxSubLayers) { flag() to flag() }
            if (maxSubLayers > 0) skip((8 - maxSubLayers) * 2)
            present.forEach { (hasProfile, hasLevel) -> skip((if (hasProfile) 88 else 0) + (if (hasLevel) 8 else 0)) }
        }

        private fun BitReader.skipScalingLists() {
            for (size in 0..3) for (matrix in 0 until 6 step if (size == 3) 3 else 1) {
                if (!flag()) unsigned() else {
                    if (size > 1) unsigned()
                    repeat(minOf(64, 1 shl (4 + 2 * size))) { unsigned() }
                }
            }
        }

        private fun BitReader.skipShortTermReferences(sets: Int) {
            var pictures = 0
            for (set in 0 until sets) {
                if (set > 0 && flag()) {
                    skip(1)
                    unsigned()
                    pictures = (0..pictures).count { flag() || flag() }
                } else {
                    pictures = unsigned() + unsigned()
                    repeat(pictures) { unsigned(); skip(1) }
                }
            }
        }

        /** A 3 after two zero bytes only keeps the stream from looking like a start code. */
        private fun withoutEmulationPrevention(nal: ByteArray): ByteArray = nal.filterIndexed { index, byte ->
            !(byte.toInt() == 3 && index >= 2 && nal[index - 1].toInt() == 0 && nal[index - 2].toInt() == 0)
        }.toByteArray()
    }
}

private class BitReader(private val data: ByteArray) {
    private var position = 0

    fun flag(): Boolean = bits(1) == 1

    fun bits(count: Int): Int {
        var value = 0
        repeat(count) {
            value = value shl 1 or (data[position ushr 3].toInt() ushr (7 - (position and 7)) and 1)
            position++
        }
        return value
    }

    fun skip(count: Int) {
        position += count
    }

    /** An Exp-Golomb number. A signed one takes the same bits. */
    fun unsigned(): Int {
        var zeros = 0
        while (!flag()) zeros++
        return (1 shl zeros) - 1 + bits(zeros)
    }
}
