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

data class FolderContents(val folders: List<Folder>, val media: List<MediaItem>)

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

    fun media(path: String): List<MediaItem> = File(path).listFiles().orEmpty().mapNotNull { mediaItem(it, "") }

    /** Ook alles in de submappen. Stopt zodra [active] niet meer klopt, want dit kan even duren. */
    fun mediaWithSubfolders(path: String, active: () -> Boolean = { true }): List<MediaItem> {
        val result = mutableListOf<MediaItem>()
        fun read(folder: File, relative: String) {
            if (!active()) return
            folder.listFiles().orEmpty().forEach { file ->
                val item = mediaItem(file, relative)
                if (item != null) {
                    result += item
                } else if (!file.name.startsWith(".") && file.isDirectory) {
                    read(file, if (relative.isEmpty()) file.name else "$relative/${file.name}")
                }
            }
        }
        read(File(path), "")
        return result
    }

    private fun mediaItem(file: File, folder: String): MediaItem? = when {
        file.name.startsWith(".") -> null
        file.extension.lowercase() in imageExtensions -> MediaItem(file.path, file.name, isVideo = false, folder = folder)
        file.extension.lowercase() in videoExtensions -> MediaItem(file.path, file.name, isVideo = true, folder = folder)
        else -> null
    }
}
