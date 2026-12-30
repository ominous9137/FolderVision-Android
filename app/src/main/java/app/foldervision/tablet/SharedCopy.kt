package app.foldervision.tablet

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.exifinterface.media.ExifInterface
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets.ISO_8859_1

/** Wat je uit een foto kunt wissen voor je ze deelt. */
enum class Personal(val title: Int, val tags: List<String>) {
    Location(
        R.string.share_location,
        listOf(
            ExifInterface.TAG_GPS_LATITUDE, ExifInterface.TAG_GPS_LATITUDE_REF,
            ExifInterface.TAG_GPS_LONGITUDE, ExifInterface.TAG_GPS_LONGITUDE_REF,
            ExifInterface.TAG_GPS_ALTITUDE, ExifInterface.TAG_GPS_ALTITUDE_REF,
        ),
    ),
    Date(
        R.string.share_date,
        listOf(
            ExifInterface.TAG_DATETIME, ExifInterface.TAG_DATETIME_ORIGINAL, ExifInterface.TAG_DATETIME_DIGITIZED,
            ExifInterface.TAG_OFFSET_TIME, ExifInterface.TAG_OFFSET_TIME_ORIGINAL, ExifInterface.TAG_OFFSET_TIME_DIGITIZED,
            ExifInterface.TAG_SUBSEC_TIME, ExifInterface.TAG_SUBSEC_TIME_ORIGINAL, ExifInterface.TAG_SUBSEC_TIME_DIGITIZED,
        ),
    ),
    Camera(
        R.string.share_camera,
        listOf(
            ExifInterface.TAG_MAKE, ExifInterface.TAG_MODEL, ExifInterface.TAG_LENS_MAKE, ExifInterface.TAG_LENS_MODEL,
            ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY, ExifInterface.TAG_F_NUMBER, ExifInterface.TAG_EXPOSURE_TIME,
            ExifInterface.TAG_FOCAL_LENGTH, ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM,
            ExifInterface.TAG_EXPOSURE_BIAS_VALUE, ExifInterface.TAG_FLASH, ExifInterface.TAG_WHITE_BALANCE,
        ),
    ),
    Text(
        R.string.share_text,
        listOf(ExifInterface.TAG_IMAGE_DESCRIPTION, ExifInterface.TAG_ARTIST, ExifInterface.TAG_COPYRIGHT),
    ),
}

/** Maakt een kopie waarin gekozen gegevens niet meer staan. Het origineel blijft zoals het is. */
fun interface CleanCopies {
    /** [number] telt vanaf 1 en dient voor een neutrale naam. */
    fun create(item: MediaItem, remove: Set<Personal>, number: Int): Uri
}

/**
 * Een kopie begint zonder gegevens. Wat je wilt houden, schrijven we er daarna weer in.
 * Zo lekt er niets uit een vak dat we niet kennen, zoals de eigen notities van een camera.
 */
object CleanCopy {
    private val jpeg = setOf("jpg", "jpeg")

    /** Van deze soorten kunnen we de gegevens niet los van het beeld halen: die worden JPG. */
    fun isConverted(item: MediaItem) = !item.isVideo && extension(item) !in jpeg + setOf("png", "webp", "gif")

    private fun extension(item: MediaItem) = File(item.name).extension.lowercase()

    fun create(item: MediaItem, remove: Set<Personal>, number: Int, folder: File): File {
        val source = File(item.path)
        val extension = when {
            item.isVideo -> if (extension(item) == "webm") "webm" else "mp4"
            isConverted(item) -> "jpg"
            else -> extension(item)
        }
        // In een bestandsnaam staat vaak een datum.
        val base = if (Personal.Date in remove) (if (item.isVideo) "video-$number" else "foto-$number") else source.nameWithoutExtension
        var target = File(folder, "$base.$extension")
        var copy = 2
        while (target.exists()) target = File(folder, "$base-${copy++}.$extension")
        try {
            if (item.isVideo) {
                copyTracks(source, target)
            } else {
                photo(source, target, extension(item), Personal.entries - remove)
                check(target, remove)
            }
        } catch (error: Throwable) {
            target.delete()
            throw error
        }
        return target
    }

    private fun photo(source: File, target: File, extension: String, keep: List<Personal>) {
        val original = runCatching { ExifInterface(source) }.getOrNull()
        when (extension) {
            in jpeg -> target.outputStream().buffered().use { copyJpeg(source, it) }
            "png" -> target.outputStream().buffered().use { copyPng(source, it) }
            "webp" -> copyWebp(source, target)
            // Een beschrijving in een GIF is zeldzaam, maar wissen kunnen we ze niet.
            "gif" -> throw IOException("GIF is not supported")
            else -> {
                convert(source, target)
                store(target, original, keep, orientation = false)
                return
            }
        }
        store(target, original, keep, orientation = true)
    }

    private fun store(target: File, original: ExifInterface?, keep: List<Personal>, orientation: Boolean) {
        if (original == null) return
        val wanted = keep.flatMap { it.tags }.mapNotNull { tag -> original.getAttribute(tag)?.let { tag to it } }
        val turned = original.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        val turn = orientation && turned > ExifInterface.ORIENTATION_NORMAL
        if (wanted.isEmpty() && !turn) return
        ExifInterface(target).run {
            wanted.forEach { (tag, value) -> setAttribute(tag, value) }
            // Zonder deze waarde ligt een rechtop gemaakte foto op zijn kant.
            if (turn) setAttribute(ExifInterface.TAG_ORIENTATION, turned.toString())
            saveAttributes()
        }
    }

    /** Lees na wat er echt in staat, voor de foto de app verlaat. */
    private fun check(target: File, remove: Set<Personal>) {
        val exif = ExifInterface(target)
        val left = remove.flatMap { it.tags }.filter { exif.getAttribute(it) != null }
        if (left.isNotEmpty() || (Personal.Location in remove && exif.latLong != null) || exif.getAttributeBytes(ExifInterface.TAG_XMP) != null) {
            throw IOException("Personal data is still in the copy")
        }
    }

    /** Neemt het beeld en het kleurprofiel over, en verder niets. Ook wat na de foto komt, zoals voorvertoningen, valt weg. */
    fun copyJpeg(source: File, output: OutputStream) = DataInputStream(BufferedInputStream(source.inputStream(), 1 shl 18)).use { input ->
        if (input.readUnsignedShort() != 0xFFD8) throw IOException("Not a JPEG")
        output.write(byteArrayOf(0xFF.toByte(), 0xD8.toByte()))
        var marker = nextMarker(input)
        while (marker != 0xD9) {
            val length = input.readUnsignedShort()
            if (length < 2) throw IOException("Damaged JPEG")
            val content = ByteArray(length - 2).also(input::readFully)
            val wanted = when (marker) {
                0xE0 -> content.startsWith("JFIF\u0000")
                0xE2 -> content.startsWith("ICC_PROFILE\u0000")
                0xEE -> content.startsWith("Adobe")
                in 0xE1..0xEF, 0xFE -> false
                else -> true
            }
            if (wanted) {
                output.write(byteArrayOf(0xFF.toByte(), marker.toByte(), (length shr 8).toByte(), length.toByte()))
                output.write(content)
            }
            marker = if (marker == 0xDA) copyScan(input, output) else nextMarker(input)
        }
        output.write(byteArrayOf(0xFF.toByte(), 0xD9.toByte()))
    }

    private fun nextMarker(input: DataInputStream): Int {
        if (input.readUnsignedByte() != 0xFF) throw IOException("Damaged JPEG")
        var marker = 0xFF
        while (marker == 0xFF) marker = input.readUnsignedByte()
        if (marker == 0 || marker == 0xD8) throw IOException("Damaged JPEG")
        return marker
    }

    /** Geeft de eerste markering na de beeldgegevens. */
    private fun copyScan(input: DataInputStream, output: OutputStream): Int {
        while (true) {
            val byte = input.readUnsignedByte()
            if (byte != 0xFF) {
                output.write(byte)
                continue
            }
            var next = 0xFF
            while (next == 0xFF) next = input.readUnsignedByte()
            if (next != 0 && next !in 0xD0..0xD7) return next
            output.write(0xFF)
            output.write(next)
        }
    }

    private val pngBlocks = setOf(
        "IHDR", "PLTE", "IDAT", "IEND", "tRNS", "gAMA", "cHRM", "sRGB", "iCCP", "cICP", "mDCV", "cLLI",
        "sBIT", "bKGD", "pHYs", "acTL", "fcTL", "fdAT",
    )

    fun copyPng(source: File, output: OutputStream) = DataInputStream(BufferedInputStream(source.inputStream(), 1 shl 18)).use { input ->
        val signature = ByteArray(8).also(input::readFully)
        if (String(signature, 1, 3, ISO_8859_1) != "PNG") throw IOException("Not a PNG")
        output.write(signature)
        while (true) {
            val length = input.readInt()
            if (length < 0) throw IOException("Damaged PNG")
            val type = ByteArray(4).also(input::readFully)
            val name = String(type, ISO_8859_1)
            val wanted = name in pngBlocks
            if (wanted) {
                output.write(ByteBuffer.allocate(4).putInt(length).array())
                output.write(type)
            }
            copyExactly(input, if (wanted) output else null, length + 4L)
            if (name == "IEND") return@use
        }
    }

    private val webpBlocks = setOf("VP8 ", "VP8L", "VP8X", "ALPH", "ANIM", "ANMF", "ICCP")

    fun copyWebp(source: File, target: File) = RandomAccessFile(target, "rw").use { output ->
        output.setLength(0)
        DataInputStream(BufferedInputStream(source.inputStream(), 1 shl 18)).use { input ->
            fun mark() = String(ByteArray(4).also(input::readFully), ISO_8859_1)
            fun size() = Integer.reverseBytes(input.readInt())
            if (mark() != "RIFF") throw IOException("Not a WebP")
            var left = size().toLong() - 4
            if (mark() != "WEBP") throw IOException("Not a WebP")
            output.write("RIFF0000WEBP".toByteArray(ISO_8859_1))
            while (left >= 8) {
                val name = mark()
                val length = size()
                val padded = length + (length and 1)
                if (length < 0 || padded > left - 8 + 1) throw IOException("Damaged WebP")
                val content = ByteArray(padded)
                // De laatste opvulbyte ontbreekt soms.
                if (padded > left - 8) input.readFully(content, 0, length) else input.readFully(content)
                left -= 8 + padded
                if (name !in webpBlocks) continue
                // Deze vlaggen zeggen dat er EXIF of XMP volgt.
                if (name == "VP8X") content[0] = (content[0].toInt() and 0x0C.inv()).toByte()
                output.write(name.toByteArray(ISO_8859_1))
                output.writeInt(Integer.reverseBytes(length))
                output.write(content)
            }
        }
        val total = output.filePointer - 8
        output.seek(4)
        output.writeInt(Integer.reverseBytes(total.toInt()))
    }

    private fun copyExactly(input: DataInputStream, output: OutputStream?, count: Long) {
        val buffer = ByteArray(1 shl 16)
        var left = count
        while (left > 0) {
            val read = input.read(buffer, 0, minOf(left, buffer.size.toLong()).toInt())
            if (read < 0) throw EOFException()
            output?.write(buffer, 0, read)
            left -= read
        }
    }

    private fun convert(source: File, target: File) {
        val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(source)) { decoder, _, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
        val stored = target.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it) }
        bitmap.recycle()
        if (!stored) throw IOException("Cannot convert ${source.extension}")
    }

    /**
     * Neemt enkel beeld en geluid over in een nieuw bestand, zonder iets opnieuw te coderen.
     * De plaats, de datum en de vluchtgegevens van een drone zitten in andere sporen.
     */
    private fun copyTracks(source: File, target: File) {
        val extractor = MediaExtractor()
        var muxer: MediaMuxer? = null
        try {
            extractor.setDataSource(source.path)
            val webm = target.extension == "webm"
            muxer = MediaMuxer(target.path, if (webm) MediaMuxer.OutputFormat.MUXER_OUTPUT_WEBM else MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val tracks = mutableMapOf<Int, Int>()
            var hasPicture = false
            for (index in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(index)
                val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
                val picture = mime.startsWith("video/")
                if (!picture && !mime.startsWith("audio/")) continue
                if (picture && hasPicture) continue
                hasPicture = hasPicture || picture
                tracks[index] = muxer.addTrack(format)
                extractor.selectTrack(index)
            }
            if (!hasPicture) throw IOException("No video track")
            val rotation = MediaMetadataRetriever().use {
                it.setDataSource(source.path)
                it.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            }
            if (!webm) muxer.setOrientationHint(rotation)
            muxer.start()
            var buffer = ByteBuffer.allocateDirect(1 shl 20)
            val info = MediaCodec.BufferInfo()
            while (extractor.sampleTrackIndex >= 0) {
                if (Thread.interrupted()) throw InterruptedException()
                val size = extractor.sampleSize
                if (size > buffer.capacity()) buffer = ByteBuffer.allocateDirect((size + size / 2).toInt())
                buffer.clear()
                val read = extractor.readSampleData(buffer, 0)
                if (read < 0) break
                val flags = if (extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                info.set(0, read, extractor.sampleTime, flags)
                muxer.writeSampleData(tracks.getValue(extractor.sampleTrackIndex), buffer, info)
                extractor.advance()
            }
            muxer.stop()
        } finally {
            muxer?.release()
            extractor.release()
        }
        if (target.extension != "webm") RandomAccessFile(target, "rw").use { eraseTimes(it, 0, it.length()) }
    }

    /** Android zet zelf het tijdstip van de kopie en zijn versie in een MP4. Die gaan er ook uit, zonder iets te verschuiven. */
    internal fun eraseTimes(file: RandomAccessFile, from: Long, until: Long) {
        var start = from
        while (start + 8 <= until) {
            file.seek(start)
            var size = file.readInt().toLong() and 0xffffffffL
            val name = String(ByteArray(4).also(file::readFully), ISO_8859_1)
            if (size == 1L) size = file.readLong()
            if (size == 0L) size = until - start
            if (size < 8 || start + size > until) throw IOException("Damaged video")
            when (name) {
                "moov", "trak", "mdia" -> eraseTimes(file, start + 8, start + size)
                "mvhd", "tkhd", "mdhd" -> {
                    file.seek(start + 8)
                    val long = file.read() == 1
                    file.seek(start + 12)
                    file.write(ByteArray(if (long) 16 else 8))
                }
                "meta", "udta" -> {
                    file.seek(start + 4)
                    file.write("free".toByteArray(ISO_8859_1))
                    file.write(ByteArray((size - 8).toInt()))
                }
            }
            start += size
        }
    }

    private fun ByteArray.startsWith(mark: String) =
        size >= mark.length && mark.indices.all { this[it] == mark[it].code.toByte() }
}

/** Zet de kopieën in de tijdelijke map van de app; na een dag zijn ze weer weg. */
class AndroidCleanCopies(private val context: Context) : CleanCopies {
    private val folder get() = File(context.cacheDir, "shared")

    override fun create(item: MediaItem, remove: Set<Personal>, number: Int): Uri {
        if (number == 1) removeOld()
        // Elke keer een eigen map, want de vorige kopieën kunnen nog onderweg zijn.
        val batch = File(folder, System.nanoTime().toString()).apply { mkdirs() }
        val copy = CleanCopy.create(item, remove, number, batch)
        return FileProvider.getUriForFile(context, "${context.packageName}.share", copy)
    }

    private fun removeOld() {
        val limit = System.currentTimeMillis() - 24 * 60 * 60 * 1000L
        folder.listFiles().orEmpty().filter { it.lastModified() < limit }.forEach { it.deleteRecursively() }
    }
}
