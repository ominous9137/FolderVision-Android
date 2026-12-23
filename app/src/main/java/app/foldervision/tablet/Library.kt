package app.foldervision.tablet

import java.io.File

data class Folder(val path: String, val name: String, val hasChildren: Boolean)

data class MediaItem(
    val path: String,
    val name: String,
    val isVideo: Boolean,
    val details: MediaDetails? = null,
)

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
    private val parts = Regex("\\d+|\\D+")

    override fun compare(a: String, b: String): Int {
        val left = parts.findAll(a.lowercase()).map { it.value }.toList()
        val right = parts.findAll(b.lowercase()).map { it.value }.toList()
        for (i in 0 until minOf(left.size, right.size)) {
            val x = left[i]
            val y = right[i]
            val result = if (x[0].isDigit() && y[0].isDigit()) {
                x.toBigInteger().compareTo(y.toBigInteger())
            } else {
                x.compareTo(y)
            }
            if (result != 0) return result
        }
        return left.size.compareTo(right.size).takeIf { it != 0 } ?: a.compareTo(b)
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

    fun media(path: String): List<MediaItem> = File(path).listFiles().orEmpty()
        .filter { !it.name.startsWith(".") }
        .mapNotNull { file ->
            when (file.extension.lowercase()) {
                in imageExtensions -> MediaItem(file.path, file.name, isVideo = false)
                in videoExtensions -> MediaItem(file.path, file.name, isVideo = true)
                else -> null
            }
        }
        .sortedWith(compareBy(NaturalOrder) { it.name })
}
