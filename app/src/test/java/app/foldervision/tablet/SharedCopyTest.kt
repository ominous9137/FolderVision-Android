package app.foldervision.tablet

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.exifinterface.media.ExifInterface
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SharedCopyTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val everything = Personal.entries.toSet()

    private fun segment(marker: Int, content: String) = content.toByteArray(Charsets.ISO_8859_1).let {
        byteArrayOf(-1, marker.toByte(), (it.size + 2 shr 8).toByte(), (it.size + 2).toByte()) + it
    }

    private fun fill(file: File) = ExifInterface(file).run {
        setLatLong(50.5, 4.25)
        setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, "2026:07:12 10:11:12")
        setAttribute(ExifInterface.TAG_MODEL, "Testcamera")
        setAttribute(ExifInterface.TAG_F_NUMBER, "2.8")
        setAttribute(ExifInterface.TAG_ARTIST, "JANSSENS")
        setAttribute(ExifInterface.TAG_BODY_SERIAL_NUMBER, "SERIE123")
        setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_ROTATE_90.toString())
        saveAttributes()
    }

    /** Een foto met gegevens op alle plaatsen waar camera's en programma's ze zetten. */
    private fun photo(name: String = "DJI_20260712.JPG"): MediaItem {
        val file = temp.newFile(name)
        file.outputStream().use { Bitmap.createBitmap(60, 40, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.JPEG, 90, it) }
        fill(file)
        val bytes = file.readBytes()
        file.writeBytes(
            bytes.copyOf(2) + segment(0xE1, "http://ns.adobe.com/xap/1.0/\u0000<GEHEIM-xmp/>") + segment(0xED, "Photoshop 3.0\u0000GEHEIM-iptc") +
                segment(0xE4, "GEHEIM-merk") + segment(0xFE, "GEHEIM-tekst") + bytes.copyOfRange(2, bytes.size) + "GEHEIM-achteraan".toByteArray(),
        )
        return MediaItem(file.path, name, isVideo = false)
    }

    private fun copy(item: MediaItem, remove: Set<Personal>) = CleanCopy.create(item, remove, 1, temp.newFolder())

    private fun text(file: File) = file.readText(Charsets.ISO_8859_1)

    @Test
    fun `removing everything leaves only the picture, the right way up`() {
        val item = photo()
        val before = File(item.path).readBytes()
        val copy = copy(item, everything)
        assertEquals("foto-1.jpg", copy.name)
        val exif = ExifInterface(copy)
        everything.flatMap { it.tags }.forEach { assertNull(it, exif.getAttribute(it)) }
        assertNull(exif.latLong)
        assertEquals(90, exif.rotationDegrees)
        listOf("GEHEIM", "JANSSENS", "SERIE123", "Testcamera", "2026:07").forEach { assertFalse(it, it in text(copy)) }
        assertEquals(60, BitmapFactory.decodeFile(copy.path).width)
        // Het origineel blijft zoals het was.
        assertArrayEquals(before, File(item.path).readBytes())
    }

    @Test
    fun `only what you choose goes away, except for data nobody can check`() {
        val copy = copy(photo(), setOf(Personal.Location))
        assertEquals("DJI_20260712.jpg", copy.name)
        val exif = ExifInterface(copy)
        assertNull(exif.latLong)
        assertEquals("2026:07:12 10:11:12", exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL))
        assertEquals("Testcamera", exif.getAttribute(ExifInterface.TAG_MODEL))
        assertEquals(2.8, exif.getAttributeDouble(ExifInterface.TAG_F_NUMBER, 0.0), 0.001)
        assertEquals("JANSSENS", exif.getAttribute(ExifInterface.TAG_ARTIST))
        assertFalse("GEHEIM" in text(copy))
        assertFalse("SERIE123" in text(copy))

        val dateless = ExifInterface(copy(photo("b.jpg"), setOf(Personal.Date)))
        assertArrayEquals(doubleArrayOf(50.5, 4.25), dateless.latLong!!, 0.0001)
        assertNull(dateless.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL))
    }

    @Test
    fun `png loses its data too`() {
        val file = temp.newFile("a.png")
        file.outputStream().use { Bitmap.createBitmap(60, 40, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 90, it) }
        fill(file)
        assertTrue("JANSSENS" in text(file))
        val copy = copy(MediaItem(file.path, "a.png", isVideo = false), everything)
        assertFalse("JANSSENS" in text(copy))
        assertNull(ExifInterface(copy).latLong)
        assertEquals(60, BitmapFactory.decodeFile(copy.path).width)
    }

    @Test
    fun `webp loses its data too`() {
        // 16 bij 12 pixels, met EXIF en XMP. De testomgeving kan zelf geen WebP maken.
        val webp = "UklGRngAAABXRUJQVlA4WAoAAAAMAAAADwAACwAAVlA4TA8AAAAvD8ACAAcQUeT+ByKi/wEARVhJRjAAAABNTQAqAAAACAACARIAAwAAAAEABgAAATsAAgAAAAkAAAAmAAAAAEpBTlNTRU5TAABYTVAgCQAAADxHRUhFSU0vPgA="
        val file = temp.newFile("a.webp").apply { writeBytes(Base64.getDecoder().decode(webp)) }
        assertTrue("JANSSENS" in text(file) && "GEHEIM" in text(file))
        val copy = copy(MediaItem(file.path, "a.webp", isVideo = false), everything)
        assertFalse("JANSSENS" in text(copy) || "GEHEIM" in text(copy))
        assertEquals(90, ExifInterface(copy).rotationDegrees)
        val bytes = copy.readBytes()
        assertEquals(bytes.size - 8, ByteBuffer.wrap(bytes, 4, 4).order(ByteOrder.LITTLE_ENDIAN).getInt())
        assertEquals("WEBP", text(copy).substring(8, 12))
    }

    @Test
    fun `what cannot be cleaned is not shared`() {
        val damaged = temp.newFile("stuk.jpg").apply { writeBytes(File(photo().path).readBytes().copyOf(300)) }
        val folder = temp.newFolder()
        assertThrows(IOException::class.java) { CleanCopy.create(MediaItem(damaged.path, "stuk.jpg", false), everything, 1, folder) }
        val gif = temp.newFile("a.gif")
        assertThrows(IOException::class.java) { CleanCopy.create(MediaItem(gif.path, "a.gif", false), everything, 1, folder) }
        assertEquals(0, folder.list()!!.size)
    }

    @Test
    fun `video copies carry no time of sharing or Android version`() {
        fun box(name: String, content: ByteArray) =
            ByteBuffer.allocate(8).putInt(content.size + 8).put(name.toByteArray()).array() + content
        fun header(long: Boolean) = byteArrayOf(if (long) 1 else 0, 0, 0, 0) + ByteArray(if (long) 16 else 8) { 7 } + ByteArray(12) { 9 }
        val video = temp.newFile("a.mp4").apply {
            writeBytes(
                box("mdat", "mvhd-beeld".toByteArray()) + box(
                    "moov",
                    box("mvhd", header(false)) + box("meta", "com.android.version".toByteArray()) +
                        box("trak", box("tkhd", header(true)) + box("mdia", box("mdhd", header(false)))),
                ),
            )
        }
        val size = video.length()
        java.io.RandomAccessFile(video, "rw").use { CleanCopy.eraseTimes(it, 0, it.length()) }
        val bytes = video.readBytes()
        assertEquals(size, video.length())
        assertFalse(7.toByte() in bytes)
        assertEquals(36, bytes.count { it == 9.toByte() })
        assertFalse(text(video).contains("version"))
        assertTrue(text(video).contains("mvhd-beeld"))
    }
}
