package app.foldervision.tablet

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.exifinterface.media.ExifInterface
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RatingTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val xap = "http://ns.adobe.com/xap/1.0/"
    private val rdf = "http://www.w3.org/1999/02/22-rdf-syntax-ns#"

    private fun packet(description: String, padding: Int = 100) =
        "<?xpacket begin=\"\uFEFF\" id=\"W5M0MpCehiHzreSzNTczkc9d\"?><x:xmpmeta xmlns:x=\"adobe:ns:meta/\"><rdf:RDF xmlns:rdf=\"$rdf\">" +
            description + "</rdf:RDF></x:xmpmeta>" + " ".repeat(padding) + "<?xpacket end=\"w\"?>"

    @Test
    fun `ratings are read in every notation`() {
        assertEquals(4, Xmp.rating(packet("<rdf:Description xmlns:xmp=\"$xap\" xmp:Rating=\"4\"/>")))
        assertEquals(3, Xmp.rating(packet("<rdf:Description xmlns:xap='$xap' xap:Rating='3'/>")))
        assertEquals(5, Xmp.rating(packet("<rdf:Description xmlns:xmp=\"$xap\"><xmp:Rating>5</xmp:Rating></rdf:Description>")))
        assertEquals(0, Xmp.rating(packet("<rdf:Description xmlns:xmp=\"$xap\" xmp:Rating=\"-1\"/>")))
        assertEquals(0, Xmp.rating(packet("<rdf:Description xmlns:m=\"http://ns.microsoft.com/photo/1.0/\" m:Rating=\"99\"/>")))
    }

    @Test
    fun `a rating keeps everything else and the length`() {
        val drone = packet("<rdf:Description rdf:about=\"a > b\" xmlns:drone-dji=\"http://www.dji.com/drone-dji/1.0/\" drone-dji:GimbalPitch=\"-30\"><x>é</x></rdf:Description>")
        val rated = Xmp.withRating(drone, 4)
        assertEquals(4, Xmp.rating(rated))
        assertTrue("drone-dji:GimbalPitch=\"-30\"" in rated && "><x>é</x>" in rated)
        assertEquals(drone.toByteArray().size, rated.toByteArray().size)
        assertEquals(0, Xmp.rating(Xmp.withRating(rated, 0)))
        val element = packet("<rdf:Description xmlns:xmp=\"$xap\"><xmp:Rating>5</xmp:Rating></rdf:Description>")
        assertEquals(element.replace(">5<", ">2<"), Xmp.withRating(element, 2))
        assertThrows(IOException::class.java) { Xmp.withRating("geen xml", 3) }
        assertThrows(IOException::class.java) { Xmp.withRating(packet("<rdf:Description><kapot></rdf:Description>"), 3) }
    }

    private fun image(format: Bitmap.CompressFormat, name: String): File = temp.newFile(name).also { file ->
        file.outputStream().use { Bitmap.createBitmap(60, 40, Bitmap.Config.ARGB_8888).compress(format, 90, it) }
    }

    private fun rate(file: File, rating: Int): File =
        File(temp.root, "rated-$rating-${file.name}").also { RatedCopy.create(file, it, file.extension, rating) }

    @Test
    fun `a photo keeps its place and its picture`() {
        val photo = image(Bitmap.CompressFormat.JPEG, "a.JPG")
        ExifInterface(photo).apply { setLatLong(50.5, 4.25); setAttribute(ExifInterface.TAG_MODEL, "Camera"); saveAttributes() }
        assertEquals(0, RatedCopy.read(photo))
        val rated = rate(photo, 3)
        assertEquals(3, RatedCopy.read(rated))
        val exif = ExifInterface(rated)
        assertEquals("Camera", exif.getAttribute(ExifInterface.TAG_MODEL))
        assertArrayEquals(doubleArrayOf(50.5, 4.25), exif.latLong, 0.0001)
        assertEquals(3, Xmp.rating(exif.getAttributeBytes(ExifInterface.TAG_XMP)!!.decodeToString()))
        assertEquals(60, BitmapFactory.decodeFile(rated.path).width)
        // Achteraf wijzigen raakt enkel het ene cijfer.
        val again = rate(rated, 5)
        assertEquals(1, rated.readBytes().zip(again.readBytes().toList()).count { (a, b) -> a != b })
        assertEquals(rated.length(), again.length())
    }

    @Test
    fun `a png keeps its picture and other text`() {
        val file = image(Bitmap.CompressFormat.PNG, "a.png")
        assertEquals(0, RatedCopy.read(file))
        val rated = rate(file, 4)
        assertEquals(4, RatedCopy.read(rated))
        assertEquals(4, Xmp.rating(ExifInterface(rated).getAttributeBytes(ExifInterface.TAG_XMP)!!.decodeToString()))
        assertEquals(60, BitmapFactory.decodeFile(rated.path).width)
        val again = rate(rated, 2)
        assertEquals(2, RatedCopy.read(again))
        assertEquals(rated.length(), again.length())
        // Het nieuwe blok staat na de kop; de rest is byte voor byte gelijk.
        val added = (rated.length() - file.length()).toInt()
        assertArrayEquals(file.readBytes(), rated.readBytes().let { it.copyOf(33) + it.copyOfRange(33 + added, it.size) })
        File(temp.root, "stuk.png").run {
            writeBytes(file.readBytes().copyOf(60))
            assertThrows(IOException::class.java) { rate(this, 3) }
        }
    }

    private fun segment(marker: Int, content: ByteArray) =
        byteArrayOf(-1, marker.toByte(), (content.size + 2 shr 8).toByte(), (content.size + 2).toByte()) + content

    /** Een foto met een tweede beeld erachter, zoals Samsung en DJI die maken. */
    private fun withSecondImage(order: ByteOrder, xmpBefore: ByteArray, xmpAfter: ByteArray): ByteArray {
        val directory = ByteBuffer.allocate(8 + 2 + 12 + 4 + 32).order(order)
        directory.put(if (order == ByteOrder.LITTLE_ENDIAN) "II".toByteArray() else "MM".toByteArray()).putShort(42).putInt(8)
        directory.putShort(1).putShort(0xB002.toShort()).putShort(7).putInt(32).putInt(26).putInt(0)
        val mark = "MPF\u0000".toByteArray()
        val scan = byteArrayOf(-1, 0xDA.toByte(), 0, 2, 1, 2, 3, -1, 0xD9.toByte())
        val before = byteArrayOf(-1, 0xD8.toByte()) + xmpBefore
        val primary = before.size + 4 + mark.size + directory.capacity() + xmpAfter.size + scan.size
        val base = before.size + 4 + mark.size
        directory.putInt(0x30000).putInt(primary).putInt(0).putInt(0)
        directory.putInt(0).putInt(6).putInt(primary - base).putInt(0)
        return before + segment(0xE2, mark + directory.array()) + xmpAfter + scan + "TWEEDE".toByteArray()
    }

    @Test
    fun `an embedded second image is still found`() {
        val xmp = segment(0xE1, "$xap\u0000".toByteArray() + packet("<rdf:Description rdf:about=\"\"/>", padding = 0).toByteArray())
        val none = ByteArray(0)
        listOf(ByteOrder.LITTLE_ENDIAN, ByteOrder.BIG_ENDIAN).forEach { order ->
            listOf(none to none, xmp to none, none to xmp).forEach { (before, after) ->
                val photo = temp.newFile().apply { writeBytes(withSecondImage(order, before, after)) }
                val rated = File(temp.root, "out").also { RatedCopy.create(photo, it, "jpg", 5) }.readBytes()
                val text = String(rated, Charsets.ISO_8859_1)
                val base = text.indexOf("MPF\u0000") + 4
                val entries = ByteBuffer.wrap(rated).order(order)
                assertEquals("TWEEDE", text.substring(base + entries.getInt(base + 26 + 16 + 8)))
                assertEquals(text.indexOf("TWEEDE"), entries.getInt(base + 26 + 4))
            }
        }
    }

    @Test
    fun `a damaged photo is refused`() {
        val whole = ByteArrayOutputStream().also { Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray()
        listOf(byteArrayOf(), byteArrayOf(1, 2, 3), whole.copyOf(40)).forEach { bytes ->
            val file = temp.newFile().apply { writeBytes(bytes) }
            assertThrows(IOException::class.java) { RatedCopy.create(file, File(temp.root, "out"), "jpg", 5) }
        }
    }
}
