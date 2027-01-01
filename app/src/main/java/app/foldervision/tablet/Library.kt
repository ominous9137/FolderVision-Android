package app.foldervision.tablet

import java.io.File

data class Folder(val path: String, val name: String, val hasChildren: Boolean)

data class MediaItem(
    val path: String,
    val name: String,
    val isVideo: Boolean,
    val details: MediaDetails? = null,
    /** De submap waarin het bestand staat, als submappen mee getoond worden. */
    val folder: String = "",
    /** 0 tot 5 sterren, of null zolang het bestand nog niet gelezen is. */
    val rating: Int? = null,
)

enum class MediaKind(val title: Int) {
    All(R.string.filter_all),
    Photos(R.string.filter_photos),
    Videos(R.string.filter_videos),
}

data class MediaFilter(
    val kind: MediaKind = MediaKind.All,
    val minimumRating: Int = 0,
    val query: String = "",
    val date: DateFilter? = null,
) {
    /** Of er iets gekozen is in het filtermenu; zoeken staat daar los van. */
    val active get() = kind != MediaKind.All || minimumRating > 0
    val searching get() = query.isNotBlank() || date != null

    private val name = NameQuery(query)

    fun matches(item: MediaItem) = matchesUnrated(item) && (item.rating ?: 0) >= minimumRating

    /** Alles behalve de sterren, want die zijn niet meteen bekend. */
    fun matchesUnrated(item: MediaItem) = (kind == MediaKind.All || item.isVideo == (kind == MediaKind.Videos)) &&
        name.matches(item) && (date == null || item.day?.let(date::matches) == true)
}

/** Waarom er in een map meer kan staan dan wat we kunnen lezen. */
enum class Unseen {
    Nothing,

    /** Zonder toegang tot alle bestanden zwijgt Android over alles wat geen foto of video is. */
    NoAccess,

    /** Een map die Android voor elke app gesloten houdt, zoals Android/data. */
    Blocked,
}

/** Wat er rechtstreeks van de schijf gelezen is. */
class FolderFiles(
    val media: List<MediaItem>,
    val others: List<MediaItem>,
    /** Of er namen zijn die met een punt beginnen; die tonen we niet. */
    val dotNames: Boolean,
    /** Of een map niet gelezen kon worden. */
    val blocked: Boolean,
)

data class FolderContents(
    val folders: List<Folder>,
    val media: List<MediaItem>,
    /** Bestanden die geen foto of video zijn. Je ziet dat ze er zijn, maar selecteren of wijzigen kan niet. */
    val others: List<MediaItem> = emptyList(),
    val unseen: Unseen = Unseen.Nothing,
    val dotNames: Boolean = false,
)

/** Een zichtbare regel in de mappenboom. */
data class TreeRow(val folder: Folder, val depth: Int, val expanded: Boolean)

private val imageExtensions = setOf(
    "jpg", "jpeg", "png", "webp", "gif", "heic", "heif", "avif", "bmp", "dng",
)
private val videoExtensions = setOf(
    "mp4", "m4v", "mov", "mkv", "webm", "3gp", "ts", "mts", "m2ts", "avi",
)

/** Sorteert zoals een mens: DJI_9 komt voor DJI_10. */
object NaturalOrder : Comparator<String> {
    private fun isDigit(char: Char) = char in '0'..'9'

    override fun compare(a: String, b: String): Int {
        var i = 0
        var j = 0
        while (i < a.length && j < b.length) {
            if (isDigit(a[i]) && isDigit(b[j])) {
                val endA = numberEnd(a, i)
                val endB = numberEnd(b, j)
                while (i < endA - 1 && a[i] == '0') i++
                while (j < endB - 1 && b[j] == '0') j++
                var result = (endA - i).compareTo(endB - j)
                while (result == 0 && i < endA) result = a[i++].compareTo(b[j++])
                if (result != 0) return result
            } else {
                val result = a[i++].lowercaseChar().compareTo(b[j++].lowercaseChar())
                if (result != 0) return result
            }
        }
        return (a.length - i).compareTo(b.length - j).takeIf { it != 0 } ?: a.compareTo(b)
    }

    private fun numberEnd(text: String, start: Int): Int {
        var end = start
        while (end < text.length && isDigit(text[end])) end++
        return end
    }
}

fun isInside(path: String, ancestor: String) = path == ancestor || path.startsWith("$ancestor/")

/** Alle mappen van [root] tot en met [path]. */
fun pathChain(root: String, path: String): List<String> {
    if (!isInside(path, root)) return emptyList()
    val chain = mutableListOf(root)
    path.removePrefix(root).split('/').filter { it.isNotEmpty() }.forEach { chain += "${chain.last()}/$it" }
    return chain
}

fun buildTree(
    roots: List<Folder>,
    children: Map<String, List<Folder>>,
    expanded: Set<String>,
): List<TreeRow> {
    val rows = mutableListOf<TreeRow>()
    fun add(folder: Folder, depth: Int) {
        val open = folder.hasChildren && folder.path in expanded
        rows += TreeRow(folder, depth, open)
        if (open) children[folder.path].orEmpty().forEach { add(it, depth + 1) }
    }
    roots.forEach { add(it, 0) }
    return rows
}

/** Leest mappen van de schijf. Roep dit niet aan op de hoofdthread. */
object FolderReader {
    private fun subfolders(folder: File) =
        folder.listFiles { file -> file.isDirectory && !file.name.startsWith(".") }.orEmpty()

    fun folder(path: String, name: String = File(path).name) =
        Folder(path, name, subfolders(File(path)).isNotEmpty())

    fun children(path: String): List<Folder> = subfolders(File(path))
        .map { folder(it.path) }
        .sortedWith(compareBy(NaturalOrder) { it.name })

    /**
     * Alle bestanden in een map, met [subfolders] ook alles eronder. Stopt zodra [active] niet meer klopt,
     * want dat kan even duren.
     */
    fun files(path: String, subfolders: Boolean = false, active: () -> Boolean = { true }): FolderFiles {
        val media = mutableListOf<MediaItem>()
        val others = mutableListOf<MediaItem>()
        var dotNames = false
        var blocked = false
        fun read(folder: File, relative: String) {
            if (!active()) return
            val files = folder.listFiles()
            if (files == null) {
                blocked = true
                return
            }
            files.forEach { file ->
                val item = if (file.name.startsWith(".")) null else mediaItem(file, relative)
                when {
                    file.name.startsWith(".") -> dotNames = true
                    item != null -> media += item
                    !file.isDirectory -> others += otherFile(file, relative)
                    subfolders -> read(file, if (relative.isEmpty()) file.name else "$relative/${file.name}")
                }
            }
        }
        read(File(path), "")
        return FolderFiles(media, others, dotNames, blocked)
    }

    private fun mediaItem(file: File, folder: String): MediaItem? = when (file.extension.lowercase()) {
        in imageExtensions -> MediaItem(file.path, file.name, isVideo = false, folder = folder)
        in videoExtensions -> MediaItem(file.path, file.name, isVideo = true, folder = folder)
        else -> null
    }

    /** Zonder uri, zodat de app er niets aan kan wijzigen. */
    private fun otherFile(file: File, folder: String) = MediaItem(
        file.path, file.name, isVideo = false, folder = folder, rating = 0,
        details = MediaDetails(null, file.length(), file.lastModified(), 0, 0, 0, 0, null, TakenDates.NONE),
    )
}
