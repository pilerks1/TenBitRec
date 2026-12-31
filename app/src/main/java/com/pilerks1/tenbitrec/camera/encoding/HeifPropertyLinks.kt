package com.pilerks1.tenbitrec.camera.encoding

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.nio.ByteBuffer

/** The `ipma` box: which properties belong to which item. Properties are numbered from 1. */
internal class HeifPropertyLinks(private val header: Int, private val items: List<Pair<Int, List<Link>>>) {
    class Link(val property: Int, val isEssential: Boolean)

    fun of(item: Int): List<Int> = items.firstOrNull { it.first == item }?.second.orEmpty().map { it.property }

    /**
     * With [property] linked to [item] as well, as a hint that viewers may ignore. It goes first, because
     * descriptions must come before changes such as a rotation.
     */
    fun with(item: Int, property: Int) = HeifPropertyLinks(header, items.map { (id, links) ->
        id to if (id == item) listOf(Link(property, isEssential = false)) + links else links
    })

    fun toByteArray(): ByteArray = ByteArrayOutputStream().also { bytes ->
        // One byte holds numbers up to 127; bit 0 of the flags means two bytes.
        val isLarge = items.any { (_, links) -> links.any { it.property > 0x7F } }
        DataOutputStream(bytes).apply {
            writeInt(if (isLarge) header or 1 else header and 1.inv())
            writeInt(items.size)
            items.forEach { (item, links) ->
                if (header ushr 24 == 0) writeShort(item) else writeInt(item)
                writeByte(links.size)
                links.forEach {
                    if (isLarge) writeShort(it.property or if (it.isEssential) 0x8000 else 0)
                    else writeByte(it.property or if (it.isEssential) 0x80 else 0)
                }
            }
        }
    }.toByteArray()

    companion object {
        fun parse(data: ByteBuffer): HeifPropertyLinks {
            val header = data.getInt()
            return HeifPropertyLinks(header, List(data.getInt()) {
                val item = if (header ushr 24 == 0) data.unsignedShort() else data.getInt()
                item to List(data.unsignedByte()) {
                    if (header and 1 != 0) data.unsignedShort().let { Link(it and 0x7FFF, it and 0x8000 != 0) }
                    else data.unsignedByte().let { Link(it and 0x7F, it and 0x80 != 0) }
                }
            })
        }
    }
}
