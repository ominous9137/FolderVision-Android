package app.foldervision.tablet

import android.content.ContentValues
import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.MediaStore
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.io.IOException
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

/** Geeft één bestand een nieuwe naam binnen dezelfde map. Overschrijft nooit. */
fun interface FileRenamer {
    fun rename(uri: Uri?, from: String, to: String)
}

/** Hernoemt via de mediabibliotheek, zodat Android eerst jouw toestemming vraagt. */
class AndroidFileRenamer(private val context: Context) : FileRenamer {
    override fun rename(uri: Uri?, from: String, to: String) {
        if (uri == null) throw IOException("Not in the media library: $from")
        val target = File(to)
        val sameFile = RenameEngine.key(from) == RenameEngine.key(to)
        if (!sameFile && target.exists()) throw IOException("Already exists: $to")
        val values = ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME, target.name) }
        context.contentResolver.update(uri, values, null, null)
        // Android past een naam soms zelf aan. Dat telt als mislukt, zodat alles teruggezet wordt.
        val actual = currentName(uri)
        if (actual != target.name) {
            if (actual != null && actual != File(from).name) {
                values.put(MediaStore.MediaColumns.DISPLAY_NAME, File(from).name)
                runCatching { context.contentResolver.update(uri, values, null, null) }
            }
            throw IOException("Android did not accept the name ${target.name}")
        }
    }

    private fun currentName(uri: Uri) =
        context.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null }
}

/** Leest opnamedatum en cameragegevens uit een foto of video. */
object MetadataReader {
    private val exifDate = DateTimeFormatter.ofPattern("yyyy:MM:dd HH:mm:ss", Locale.ROOT)
    private val videoDate = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss.SSSX", Locale.ROOT)
    private val bridgeName = Regex("""PreservedFileName(?:="([^"]+)"|>([^<]+)<)""")

    fun read(item: RenameItem, isVideo: Boolean): RenameItem =
        runCatching { if (isVideo) readVideo(item) else readPhoto(item) }.getOrDefault(item)

    fun parseVideoDate(text: String): LocalDateTime? = runCatching {
        LocalDateTime.ofInstant(Instant.from(videoDate.parse(text)), ZoneId.systemDefault())
            // Camera's zonder ingestelde klok schrijven 1904.
            .takeIf { it.atZone(ZoneOffset.UTC).year > 1970 }
    }.getOrNull()

    private fun readVideo(item: RenameItem): RenameItem = MediaMetadataRetriever().use { retriever ->
        retriever.setDataSource(item.path)
        val taken = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DATE)?.let(::parseVideoDate)
        val sideways = (retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0) % 180 != 0
        val width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
        val height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
        item.copy(taken = taken, metadata = size(if (sideways) height else width, if (sideways) width else height))
    }

    private fun size(width: String?, height: String?) = buildMap {
        width?.let { put(MetadataField.Width, it) }
        height?.let { put(MetadataField.Height, it) }
    }

    private fun readPhoto(item: RenameItem): RenameItem {
        val exif = ExifInterface(File(item.path))
        fun text(tag: String) = exif.getAttribute(tag)?.trim()?.ifEmpty { null }
        fun number(tag: String) = exif.getAttributeDouble(tag, 0.0).takeIf { it > 0 }
        fun short(value: Double) = "%.1f".format(Locale.ROOT, value).removeSuffix(".0")

        val date = text(ExifInterface.TAG_DATETIME_ORIGINAL) ?: text(ExifInterface.TAG_DATETIME_DIGITIZED) ?: text(ExifInterface.TAG_DATETIME)
        val sideways = exif.rotationDegrees % 180 != 0
        val width = text(ExifInterface.TAG_IMAGE_WIDTH)?.takeIf { it != "0" }
        val height = text(ExifInterface.TAG_IMAGE_LENGTH)?.takeIf { it != "0" }
        val metadata = size(if (sideways) height else width, if (sideways) width else height).toMutableMap()
        text(ExifInterface.TAG_MAKE)?.let { metadata[MetadataField.CameraMake] = it }
        text(ExifInterface.TAG_MODEL)?.let { metadata[MetadataField.CameraModel] = it }
        text(ExifInterface.TAG_LENS_MODEL)?.let { metadata[MetadataField.Lens] = it }
        text(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY)?.let { metadata[MetadataField.Iso] = it }
        number(ExifInterface.TAG_F_NUMBER)?.let { metadata[MetadataField.Aperture] = "f" + short(it) }
        number(ExifInterface.TAG_EXPOSURE_TIME)?.let {
            metadata[MetadataField.ShutterSpeed] = if (it < 0.3) "1-${(1 / it).roundToInt()}s" else "${short(it)}s"
        }
        number(ExifInterface.TAG_FOCAL_LENGTH)?.let { metadata[MetadataField.FocalLength] = short(it) + "mm" }

        val fromBridge = exif.getAttributeBytes(ExifInterface.TAG_XMP)?.decodeToString()
            ?.let(bridgeName::find)?.groupValues?.drop(1)?.firstOrNull { it.isNotEmpty() }?.substringBeforeLast('.')
        return item.copy(
            taken = date?.let { runCatching { LocalDateTime.parse(it, exifDate) }.getOrNull() },
            preservedName = item.preservedName ?: fromBridge,
            metadata = metadata,
        )
    }
}
