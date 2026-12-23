package app.foldervision.tablet

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets.ISO_8859_1
import java.nio.charset.StandardCharsets.UTF_8
import java.util.zip.CRC32

/** Wijzigt de sterren in een PNG zonder het beeld of andere gegevens aan te raken. */
object Png {
    private val signature = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
    private val keyword = "XML:com.adobe.xmp\u0000".toByteArray(ISO_8859_1)
    private const val TEXT = "iTXt"

    /** Lengte, type en controlegetal rond de inhoud van een blok. */
    private const val OVERHEAD = 12
    private const val MAX_TEXT = 16 * 1024 * 1024

    private class Block(val start: Long, val end: Long, val content: ByteArray)

    private class Layout(val firstBlockEnd: Long, val xmp: Block?)

    fun rating(file: File): Int = layout(file).xmp?.let { Xmp.rating(packet(it)) } ?: 0

    fun copyWithRating(original: File, result: File, rating: Int) {
        val layout = layout(original)
        val old = layout.xmp
        if (old == null && rating == 0) {
            original.copyTo(result, overwrite = true)
            return
        }
        val text = Xmp.withRating(old?.let(::packet), rating).toByteArray(UTF_8)
        // Niet samengepakt, en zonder taal of vertaling.
        val content = TEXT.toByteArray(ISO_8859_1) + keyword + ByteArray(4) + text
        val crc = CRC32().apply { update(content) }.value.toInt()
        val block = ByteBuffer.allocate(content.size + 8).putInt(content.size - 4).put(content).putInt(crc).array()
        result.outputStream().use { output ->
            original.inputStream().use { input ->
                val channel = input.channel
                val start = old?.start ?: layout.firstBlockEnd
                if (channel.transferTo(0, start, output.channel) != start) throw IOException("Damaged PNG")
                output.write(block)
                channel.position(old?.end ?: start)
                input.copyTo(output)
            }
        }
    }

    private fun packet(block: Block): String {
        val rest = block.content.copyOfRange(keyword.size, block.content.size)
        if (rest.size < 4 || rest[0] != 0.toByte()) throw IOException("Compressed XMP")
        val language = (2 until rest.size).firstOrNull { rest[it] == 0.toByte() } ?: throw IOException("Damaged PNG")
        val translation = (language + 1 until rest.size).firstOrNull { rest[it] == 0.toByte() } ?: throw IOException("Damaged PNG")
        val bytes = rest.copyOfRange(translation + 1, rest.size)
        return bytes.decodeToString().also { if (!it.toByteArray(UTF_8).contentEquals(bytes)) throw IOException("XMP is not UTF-8") }
    }

    private fun layout(file: File): Layout = RandomAccessFile(file, "r").use(::layout)

    private fun layout(input: RandomAccessFile): Layout {
        val head = ByteArray(signature.size)
        input.readFully(head)
        if (!head.contentEquals(signature)) throw IOException("Not a PNG")
        var firstBlockEnd = 0L
        var position = signature.size.toLong()
        val type = ByteArray(4)
        while (true) {
            input.seek(position)
            val length = input.readInt()
            input.readFully(type)
            val end = position + length + OVERHEAD
            if (length < 0 || end > input.length()) throw IOException("Damaged PNG")
            if (firstBlockEnd == 0L) firstBlockEnd = end
            val name = String(type, ISO_8859_1)
            if (name == TEXT && length in keyword.size..MAX_TEXT) {
                val content = ByteArray(length).also(input::readFully)
                if (keyword.indices.all { content[it] == keyword[it] }) return Layout(firstBlockEnd, Block(position, end, content))
            }
            if (name == "IEND") return Layout(firstBlockEnd, null)
            position = end
        }
    }
}
