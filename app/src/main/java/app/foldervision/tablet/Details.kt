package app.foldervision.tablet

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.storage.StorageManager
import android.provider.MediaStore
import android.provider.MediaStore.Files.FileColumns
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.time.ZoneId
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong

data class MediaDetails(
    val uri: Uri?,
    val size: Long,
    /** Tijdstippen in milliseconden sinds 1970. */
    val modified: Long,
    val added: Long,
    val durationMs: Long,
    val width: Int,
    val height: Int,
    val mimeType: String?,
    /** Wanneer de foto of video gemaakt is, 0 zolang we dat niet weten, of [TakenDates.NONE] als het er niet in staat. */
    val taken: Long = 0,
) {
    /** Zonder opnamedatum telt de wijzigingsdatum. Null zolang het bestand nog gelezen moet worden. */
    val date get() = when {
        taken > 0 -> taken
        taken == TakenDates.NONE -> modified
        else -> null
    }
}

/** De volgorde hier is de volgorde op het scherm. */
enum class DetailColumn(val title: Int, val width: Int, val numeric: Boolean = false) {
    Name(R.string.column_name, 215),
    Rating(R.string.column_rating, 96),
    Modified(R.string.column_modified, 165),
    Size(R.string.column_size, 90, numeric = true),
    Duration(R.string.column_duration, 80, numeric = true),
    Dimensions(R.string.column_dimensions, 110, numeric = true),
    Resolution(R.string.column_resolution, 90, numeric = true),
    Ratio(R.string.column_ratio, 100, numeric = true),
    Kind(R.string.column_kind, 70),
    Added(R.string.column_added, 165),
    ;

    companion object {
        val defaultVisible = entries.toSet() - Added
    }
}

data class SortOrder(val column: DetailColumn = DetailColumn.Name, val descending: Boolean = false)

fun sortMedia(media: List<MediaItem>, order: SortOrder): List<MediaItem> {
    val byName = compareBy(NaturalOrder, MediaItem::folder).thenBy(NaturalOrder, MediaItem::name)
    if (order.column == DetailColumn.Rating) {
        val byRating = compareBy<MediaItem> { it.rating ?: 0 }
        return media.sortedWith((if (order.descending) byRating.reversed() else byRating).then(byName))
    }
    fun value(item: MediaItem): Comparable<*>? = item.details?.let { details ->
        when (order.column) {
            DetailColumn.Name, DetailColumn.Rating -> null
            DetailColumn.Modified -> details.modified
            DetailColumn.Added -> details.added
            DetailColumn.Size -> details.size
            DetailColumn.Duration -> details.durationMs
            DetailColumn.Dimensions, DetailColumn.Resolution -> details.width.toLong() * details.height
            DetailColumn.Ratio -> if (details.height > 0) details.width.toDouble() / details.height else 0.0
            DetailColumn.Kind -> item.name.substringAfterLast('.', "").lowercase()
        }
    }
    val ascending = Comparator<MediaItem> { a, b -> compareValues(value(a) as Comparable<Any>?, value(b) as Comparable<Any>?) }
    val comparator = if (order.column == DetailColumn.Name) byName else ascending
    return media.sortedWith((if (order.descending) comparator.reversed() else comparator).then(byName))
}

object DetailFormat {
    fun duration(milliseconds: Long): String {
        if (milliseconds <= 0) return ""
        val total = max(1, (milliseconds / 1000.0).roundToLong())
        val hours = total / 3600
        val minutes = total % 3600 / 60
        val seconds = total % 60
        return if (hours > 0) "%d:%02d:%02d".format(Locale.ROOT, hours, minutes, seconds)
        else "%d:%02d".format(Locale.ROOT, minutes, seconds)
    }

    fun dimensions(width: Int, height: Int) = if (width < 1 || height < 1) "" else "$width × $height"

    /** De gangbare naam voor een video, megapixels voor een foto. */
    fun resolution(width: Int, height: Int, isVideo: Boolean, locale: Locale = Locale.getDefault()): String {
        if (width < 1 || height < 1) return ""
        if (!isVideo) {
            val megapixels = width.toDouble() * height / 1_000_000
            if (megapixels < 0.005) return ""
            return (if (megapixels < 0.1) "%.2f MP" else "%.1f MP").format(locale, megapixels)
        }
        val long = max(width, height)
        val short = min(width, height)
        return when {
            long >= 7680 || short >= 4320 -> "8K"
            long >= 5000 -> "%.1fK".format(locale, long / 1000.0)
            long >= 3840 || short >= 2160 -> "4K"
            long >= 2688 || short >= 1512 -> "%.1fK".format(locale, 2.7)
            long >= 2560 || short >= 1440 -> "1440p"
            long >= 1920 || short >= 1080 -> "1080p"
            long >= 1280 || short >= 720 -> "720p"
            else -> "${short}p"
        }
    }

    private val commonRatios = listOf(
        1 to 1, 5 to 4, 4 to 3, 3 to 2, 16 to 10, 5 to 3, 16 to 9, 17 to 9, 2 to 1, 21 to 9, 3 to 1,
    )

    /** Een gangbare verhouding als die tot op 1% klopt, anders bijvoorbeeld 1,85:1. */
    fun ratio(width: Int, height: Int, locale: Locale = Locale.getDefault()): String {
        if (width < 1 || height < 1) return ""
        val value = max(width, height).toDouble() / min(width, height)
        val portrait = height > width
        val (long, short) = commonRatios.minBy { abs(it.first.toDouble() / it.second - value) }
        if (abs(long.toDouble() / short - value) / value <= 0.01) {
            return if (portrait) "$short:$long" else "$long:$short"
        }
        val text = "%.2f".format(locale, value)
        return if (portrait) "1:$text" else "$text:1"
    }
}

/**
 * Android laat de opnamedatum weg bij foto's die later gekopieerd zijn en geen tijdzone bevatten.
 * Dan lezen we ze zelf uit het bestand, en onthouden we ze op dit toestel.
 */
class TakenDates(private val store: File? = null) {
    private class Known(val modified: Long, val size: Long, val taken: Long)

    private val known by lazy { ConcurrentHashMap<String, Known>().also { map -> store?.let { runCatching { load(it, map) } } } }
    private var changed = false

    fun find(path: String, details: MediaDetails): Long? =
        known[path]?.takeIf { it.modified == details.modified && it.size == details.size }?.taken

    fun read(item: MediaItem, details: MediaDetails): Long {
        val taken = MetadataReader.read(RenameItem(item.path, 0), item.isVideo).taken
            ?.atZone(ZoneId.systemDefault())?.toInstant()?.toEpochMilli()?.takeIf { it > 0 } ?: NONE
        known[item.path] = Known(details.modified, details.size, taken)
        changed = true
        return taken
    }

    @Synchronized
    fun save() {
        if (!changed || store == null) return
        changed = false
        val fresh = File(store.path + ".new")
        DataOutputStream(fresh.outputStream().buffered()).use { output ->
            known.forEach { (path, value) ->
                output.writeUTF(path)
                output.writeLong(value.modified)
                output.writeLong(value.size)
                output.writeLong(value.taken)
            }
        }
        fresh.renameTo(store)
    }

    private fun load(file: File, map: MutableMap<String, Known>) = DataInputStream(file.inputStream().buffered()).use { input ->
        while (true) map[input.readUTF()] = Known(input.readLong(), input.readLong(), input.readLong())
    }

    companion object {
        const val NONE = -1L
    }
}

/** Geeft de gegevens van alle foto's en video's in een map, per pad in kleine letters. */
fun interface MediaIndex {
    fun details(folder: String, subfolders: Boolean): Map<String, MediaDetails>
}

/** Leest de gegevens uit de mediabibliotheek van Android, zonder elk bestand te openen. */
class AndroidMediaIndex(private val context: Context) : MediaIndex {
    override fun details(folder: String, subfolders: Boolean): Map<String, MediaDetails> {
        val volume = context.getSystemService(StorageManager::class.java).getStorageVolume(File(folder))
        val root = volume?.directory?.path ?: return emptyMap()
        val volumeName = volume.mediaStoreVolumeName ?: return emptyMap()
        val relativePath = folder.removePrefix(root).trim('/') + "/"
        val pattern = if (relativePath == "/") "%" else relativePath.replace(Regex("[\\\\%_]")) { "\\" + it.value } + "%"
        val columns = arrayOf(
            FileColumns._ID, FileColumns.MEDIA_TYPE, FileColumns.DISPLAY_NAME, FileColumns.SIZE,
            FileColumns.DATE_MODIFIED, FileColumns.DATE_ADDED, FileColumns.DURATION,
            FileColumns.WIDTH, FileColumns.HEIGHT, FileColumns.ORIENTATION, FileColumns.MIME_TYPE,
            FileColumns.RELATIVE_PATH, FileColumns.DATE_TAKEN,
        )
        val result = mutableMapOf<String, MediaDetails>()
        context.contentResolver.query(
            MediaStore.Files.getContentUri(volumeName),
            columns,
            if (subfolders) "${FileColumns.RELATIVE_PATH} LIKE ? ESCAPE '\\'" else "${FileColumns.RELATIVE_PATH} = ? COLLATE NOCASE",
            arrayOf(if (subfolders) pattern else relativePath),
            null,
        )?.use { cursor ->
            while (cursor.moveToNext()) {
                val collection = when (cursor.getInt(1)) {
                    FileColumns.MEDIA_TYPE_IMAGE -> MediaStore.Images.Media.getContentUri(volumeName)
                    FileColumns.MEDIA_TYPE_VIDEO -> MediaStore.Video.Media.getContentUri(volumeName)
                    else -> null
                }
                val sideways = cursor.getInt(9) % 180 != 0
                val width = cursor.getInt(7)
                val height = cursor.getInt(8)
                val name = cursor.getString(2) ?: continue
                val parent = cursor.getString(11)?.trim('/').orEmpty()
                val path = if (parent.isEmpty()) "$root/$name" else "$root/$parent/$name"
                result[path.lowercase()] = MediaDetails(
                    uri = collection?.let { ContentUris.withAppendedId(it, cursor.getLong(0)) },
                    size = cursor.getLong(3),
                    modified = cursor.getLong(4) * 1000,
                    added = cursor.getLong(5) * 1000,
                    durationMs = cursor.getLong(6),
                    width = if (sideways) height else width,
                    height = if (sideways) width else height,
                    mimeType = cursor.getString(10),
                    taken = cursor.getLong(12),
                )
            }
        }
        return result
    }
}
