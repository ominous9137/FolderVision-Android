package app.foldervision.tablet

import java.io.DataInputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets.ISO_8859_1
import java.nio.charset.StandardCharsets.UTF_8

/** Wijzigt de sterren in een JPEG zonder het beeld of andere gegevens aan te raken. */
object Jpeg {
    private val exifMark = "Exif\u0000".toByteArray(ISO_8859_1)
    private val xmpMark = "http://ns.adobe.com/xap/1.0/\u0000".toByteArray(ISO_8859_1)
    private val mpfMark = "MPF\u0000".toByteArray(ISO_8859_1)
    private const val START_OF_SCAN = 0xDA
    private const val APP0 = 0xE0
    private const val APP1 = 0xE1
    private const val APP2 = 0xE2
    private const val MAX_SEGMENT = 0xFFFF
    private const val MP_ENTRIES = 0xB002

    /** Een blok uit de kop: [start] wijst naar 0xFF, [data] naar de inhoud na de lengte. */
    private class Segment(val marker: Int, val start: Int, val data: Int, val end: Int)

    /** Leest enkel de kop; het beeld zelf blijft ongelezen. Null als het geen JPEG is. */
    fun rating(input: InputStream): Int? {
        val data = DataInputStream(input.buffered())
        if (data.read() != 0xFF || data.read() != 0xD8) return null
        try {
            while (true) {
                val marker = nextMarker(data)
                if (marker == START_OF_SCAN) return 0
                val length = data.readUnsignedShort() - 2
                if (length < 0) throw IOException("Damaged JPEG")
                if (marker == APP1) {
                    val content = ByteArray(length).also(data::readFully)
                    if (content.startsWith(xmpMark)) return Xmp.rating(content.decodeToString(xmpMark.size))
                } else {
                    skip(data, length)
                }
            }
        } catch (_: EOFException) {
            return null
        }
    }

    private fun nextMarker(data: DataInputStream): Int {
        if (data.readUnsignedByte() != 0xFF) throw IOException("Damaged JPEG")
        var marker = 0xFF
        while (marker == 0xFF) marker = data.readUnsignedByte()
        if (marker == 0 || marker == 0xD9) throw IOException("Damaged JPEG")
        return marker
    }

    private fun skip(data: DataInputStream, length: Int) {
        var left = length
        while (left > 0) {
            val skipped = data.skipBytes(left)
            if (skipped > 0) left -= skipped else { data.readByte(); left-- }
        }
    }

    /** Alles voor het beeld zelf. */
    fun readHeader(input: InputStream): ByteArray {
        val source = input.buffered()
        val header = java.io.ByteArrayOutputStream()
        fun next(): Int = source.read().also { if (it < 0) throw EOFException("Damaged JPEG") else header.write(it) }
        if (next() != 0xFF || next() != 0xD8) throw IOException("Not a JPEG")
        while (true) {
            val before = header.size()
            if (next() != 0xFF) throw IOException("Damaged JPEG")
            var marker = 0xFF
            while (marker == 0xFF) marker = next()
            if (marker == START_OF_SCAN) return header.toByteArray().copyOf(before)
            if (marker == 0 || marker == 0xD9) throw IOException("Damaged JPEG")
            val length = (next() shl 8 or next()) - 2
            if (length < 0) throw IOException("Damaged JPEG")
            val content = ByteArray(length)
            DataInputStream(source).readFully(content)
            header.write(content)
        }
    }

    fun withRating(header: ByteArray, rating: Int): ByteArray {
        val segments = segments(header)
        val old = segments.firstOrNull { it.marker == APP1 && header.startsWith(xmpMark, it.data) }
        val packet = old?.let {
            val bytes = header.copyOfRange(it.data + xmpMark.size, it.end)
            bytes.decodeToString().also { text ->
                if (!text.toByteArray(UTF_8).contentEquals(bytes)) throw IOException("XMP is not UTF-8")
            }
        }
        if (old == null && rating == 0) return header
        val content = xmpMark + Xmp.withRating(packet, rating).toByteArray(UTF_8)
        val length = content.size + 2
        if (length > MAX_SEGMENT) throw IOException("XMP is too large")
        val segment = byteArrayOf(0xFF.toByte(), APP1.toByte(), (length shr 8).toByte(), length.toByte()) + content

        // Zonder XMP komt het nieuwe blok meteen na de cameragegevens.
        val start = old?.start ?: segments
            .takeWhile { it.marker == APP0 || (it.marker == APP1 && header.startsWith(exifMark, it.data)) }
            .lastOrNull()?.end ?: 2
        val end = old?.end ?: start
        val patched = header.copyOf()
        val grown = segment.size - (end - start)
        if (grown != 0) {
            segments.filter { it.marker == APP2 && header.startsWith(mpfMark, it.data) }
                .forEach { moveEmbeddedImages(patched, it, grown, moved = start > it.start) }
        }
        return patched.copyOf(start) + segment + patched.copyOfRange(end, patched.size)
    }

    private fun segments(header: ByteArray): List<Segment> {
        val result = mutableListOf<Segment>()
        var position = 2
        while (position < header.size) {
            val start = position
            while (header[position + 1] == 0xFF.toByte()) position++
            val marker = header[position + 1].toInt() and 0xFF
            val length = (header[position + 2].toInt() and 0xFF shl 8) or (header[position + 3].toInt() and 0xFF)
            val end = position + 2 + length
            result += Segment(marker, start, position + 4, end)
            position = end
        }
        return result
    }

    /**
     * Samsung en DJI zetten na de foto soms nog beelden, zoals een voorvertoning of HDR-gegevens.
     * De lijst daarvan bevat afstanden, geteld vanaf die lijst zelf: die schuiven hier mee.
     */
    private fun moveEmbeddedImages(header: ByteArray, segment: Segment, grown: Int, moved: Boolean) = try {
        val base = segment.data + mpfMark.size
        val buffer = ByteBuffer.wrap(header, base, segment.end - base).slice()
        buffer.order(if (buffer.get(0) == 'I'.code.toByte()) ByteOrder.LITTLE_ENDIAN else ByteOrder.BIG_ENDIAN)
        val directory = buffer.getInt(4)
        repeat(buffer.getShort(directory).toInt()) { index ->
            val field = directory + 2 + index * 12
            if (buffer.getShort(field).toInt() and 0xFFFF != MP_ENTRIES) return@repeat
            val entries = buffer.getInt(field + 8)
            repeat(buffer.getInt(field + 4) / 16) { image ->
                val entry = entries + image * 16
                if (image == 0) buffer.putInt(entry + 4, buffer.getInt(entry + 4) + grown)
                else if (moved && buffer.getInt(entry + 8) != 0) buffer.putInt(entry + 8, buffer.getInt(entry + 8) + grown)
            }
        }
    } catch (error: IndexOutOfBoundsException) {
        throw IOException("Damaged MPF data", error)
    }

    private fun ByteArray.startsWith(mark: ByteArray, offset: Int = 0) =
        size - offset >= mark.size && mark.indices.all { this[offset + it] == mark[it] }
}
