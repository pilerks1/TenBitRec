package com.pilerks1.tenbitrec.camera.encoding

import java.io.File
import java.nio.ByteBuffer

/** What a HEIC really contains, read from its own boxes instead of through Android's parsers. */
class HeifOutput(
    /** The `colr` box of the main image. */
    val color: DeclaredColor?,
    /** Clockwise, from `irot`. */
    val rotationDegrees: Int,
    val tiles: Int,
    val hasExif: Boolean,
    /** From the first tile. */
    val sequence: HevcSequenceHeader
)

/** Reads the `meta` box of a HEIC (ISO/IEC 14496-12 and 23008-12). */
internal object HeifOutputInspector {
    private const val NAL_SEQUENCE_HEADER = 33

    fun read(file: File): HeifOutput = file.inputStream().use { input ->
        val meta = HeifMeta.read(input.fd).boxes().associateBy({ it.type }, { it.data })
        val properties = HeifBox.list(meta.getValue("iprp")).associateBy({ it.type }, { it.data })
        val values = HeifBox.list(properties.getValue("ipco"))
        val links = HeifPropertyLinks.parse(properties.getValue("ipma"))
        fun find(item: Int, type: String) = links.of(item).map { values[it - 1] }.firstOrNull { it.type == type }?.data?.duplicate()

        val main = meta.getValue("pitm").mainItem()
        val tiles = meta["iref"]?.let { tilesOf(main, it) }.orEmpty()
        val configuration = checkNotNull(find(tiles.firstOrNull() ?: main, "hvcC")) { "The HEIC has no HEVC configuration" }
        HeifOutput(
            color = find(main, "colr")?.let(::declaredColor),
            rotationDegrees = find(main, "irot")?.let { (360 - (it.get().toInt() and 3) * 90) % 360 } ?: 0,
            tiles = tiles.size.coerceAtLeast(1),
            hasExif = "Exif" in itemTypes(meta.getValue("iinf")),
            sequence = HevcSequenceHeader.parse(sequenceHeader(configuration))
        )
    }

    private fun tilesOf(item: Int, references: ByteBuffer): List<Int> {
        val isLarge = references.fullBoxVersion() != 0
        fun ByteBuffer.id() = if (isLarge) getInt() else unsignedShort()
        return HeifBox.list(references).filter { it.type == "dimg" }.firstOrNull { it.data.id() == item }
            ?.data?.run { List(unsignedShort()) { id() } }.orEmpty()
    }

    private fun itemTypes(data: ByteBuffer): List<String> {
        if (data.fullBoxVersion() == 0) data.unsignedShort() else data.getInt()
        return HeifBox.list(data).map { entry ->
            entry.data.position(if (entry.data.fullBoxVersion() >= 3) 10 else 8)
            ByteArray(4).also(entry.data::get).toString(Charsets.US_ASCII)
        }
    }

    private fun declaredColor(data: ByteBuffer): DeclaredColor? {
        if (ByteArray(4).also(data::get).toString(Charsets.US_ASCII) != "nclx") return null
        return DeclaredColor(data.unsignedShort(), data.unsignedShort(), data.unsignedShort(), data.unsignedByte() and 0x80 != 0)
    }

    private fun sequenceHeader(configuration: ByteBuffer): ByteArray {
        configuration.position(22)
        repeat(configuration.unsignedByte()) {
            val type = configuration.unsignedByte() and 0x3F
            repeat(configuration.unsignedShort()) {
                val unit = ByteArray(configuration.unsignedShort()).also(configuration::get)
                if (type == NAL_SEQUENCE_HEADER) return unit
            }
        }
        error("The HEIC has no sequence header")
    }
}
