package app.foldervision.tablet

import android.net.Uri
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

val thumbnailSizes = listOf(120, 160, 200, 260, 340, 440)

/** Een opslagplaats: de tablet zelf of een SD-kaart. */
data class Volume(val path: String, val label: String)

data class RenamedFile(val uri: Uri?, val from: String, val to: String)

class BrowserViewModel(
    private val settings: Settings,
    private val volumes: () -> List<Volume>,
    private val mediaIndex: MediaIndex,
    private val renamer: FileRenamer,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {

    private var volumeFolders by mutableStateOf<List<Folder>>(emptyList())
    private var rootFolder by mutableStateOf<Folder?>(null)
    private var children by mutableStateOf<Map<String, List<Folder>>>(emptyMap())
    private var expanded by mutableStateOf<Set<String>>(emptySet())
    private var history by mutableStateOf<List<String>>(emptyList())
    private var historyIndex by mutableIntStateOf(-1)
    private var refreshJob: Job? = null

    var favorites by mutableStateOf(settings.favorites)
        private set
    var root by mutableStateOf(settings.root)
        private set
    var selected by mutableStateOf<String?>(null)
        private set
    var contents by mutableStateOf<FolderContents?>(null)
        private set

    /** Het bestand dat rechts open staat, of null als de miniaturen zichtbaar zijn. */
    var openFile by mutableStateOf<String?>(null)
        private set

    /** Het laatst bekeken bestand, om het in de miniaturen terug te vinden. */
    var lastViewed by mutableStateOf<String?>(null)
        private set
    var fullscreen by mutableStateOf(false)
        private set
    var sidebarVisible by mutableStateOf(true)
        private set
    var sidebarWidth by mutableFloatStateOf(settings.sidebarWidth)
        private set
    var thumbnailSize by mutableIntStateOf(settings.thumbnailSize)
        private set

    var listView by mutableStateOf(settings.listView)
        private set
    var columns by mutableStateOf(settings.columns)
        private set
    var sortOrder by mutableStateOf(settings.sortOrder)
        private set

    /** De aangevinkte bestanden, of null als je niets aan het selecteren bent. */
    var selection by mutableStateOf<Set<String>?>(null)
        private set

    /** Het open hernoemvenster. */
    var renaming by mutableStateOf<RenameSession?>(null)
        private set

    /** De laatste hernoeming, zolang je die nog ongedaan kunt maken. */
    var lastRename by mutableStateOf<List<RenamedFile>>(emptyList())
        private set
    var renameFailure by mutableStateOf<RenameFailure?>(null)
        private set
    var busy by mutableStateOf(false)
        private set

    /** Laat Android vragen of deze bestanden gewijzigd mogen worden. */
    var requestWrite: suspend (List<Uri>) -> Boolean = { false }

    val tree by derivedStateOf {
        buildTree(rootFolder?.let(::listOf) ?: volumeFolders, children, expanded)
    }
    val canGoBack get() = historyIndex > 0
    val canGoForward get() = historyIndex < history.lastIndex

    /** Leest alles opnieuw in, ook als er intussen foto's bij kwamen of een SD-kaart weg is. */
    fun refresh() {
        refreshJob?.cancel()
        refreshJob = viewModelScope.launch {
            val found = withContext(io) { volumes().map { FolderReader.folder(it.path, it.label) } }
            volumeFolders = found
            val wantedRoot = root
            val rootExists = wantedRoot != null && withContext(io) { File(wantedRoot).isDirectory }
            // Een favoriet op een SD-kaart blijft bewaard, ook als de kaart er even niet in zit.
            if (!rootExists) root = null
            rootFolder = root?.let { withContext(io) { FolderReader.folder(it) } }

            val wanted = selected ?: settings.selected
            val target = wanted?.takeIf { path -> withContext(io) { File(path).isDirectory } }
                ?: root ?: found.firstOrNull()?.path ?: return@launch
            val paths = expanded + treeRoots().map { it.path }
            val fresh = withContext(io) { paths.associateWith(FolderReader::children) }
            children = children + fresh
            expanded = expanded + paths
            if (target == selected) load(target) else select(target)
        }
    }

    fun select(path: String) {
        if (historyIndex < 0 || history[historyIndex] != path) {
            history = history.take(historyIndex + 1) + path
            historyIndex = history.lastIndex
        }
        show(path)
    }

    fun goBack() {
        if (canGoBack) show(history[--historyIndex])
    }

    fun goForward() {
        if (canGoForward) show(history[++historyIndex])
    }

    private fun show(path: String) {
        root?.let { if (!isInside(path, it)) clearRoot() }
        openFile = null
        fullscreen = false
        renaming = null
        if (path != selected) {
            selection = null
            contents = null
            lastViewed = null
        }
        selected = path
        settings.selected = path
        viewModelScope.launch {
            val top = treeRoots().map { it.path }.firstOrNull { isInside(path, it) }
            if (top != null) expand(pathChain(top, path))
            load(path)
        }
    }

    private suspend fun load(path: String) {
        val found = withContext(io) {
            val details = mediaIndex.details(path)
            FolderContents(FolderReader.children(path), FolderReader.media(path).map { it.copy(details = details[it.name]) })
        }
        if (selected != path) return
        contents = found.copy(media = sortMedia(found.media, sortOrder))
        selection = selection?.let { chosen -> found.media.map { it.path }.filter { it in chosen }.toSet() }
        if (openFile != null && found.media.none { it.path == openFile }) closeFile()
    }

    private fun treeRoots() = rootFolder?.let(::listOf) ?: volumeFolders

    private suspend fun expand(paths: List<String>) {
        val fresh = withContext(io) { paths.associateWith(FolderReader::children) }
        children = children + fresh
        expanded = expanded + paths
    }

    fun toggleExpanded(path: String) {
        if (path in expanded) expanded = expanded - path
        else viewModelScope.launch { expand(listOf(path)) }
    }

    fun useAsRoot(path: String) {
        root = path
        settings.root = path
        viewModelScope.launch {
            rootFolder = withContext(io) { FolderReader.folder(path) }
            select(path)
        }
    }

    fun clearRoot() {
        root = null
        rootFolder = null
        settings.root = null
        selected?.let { path ->
            viewModelScope.launch {
                val top = volumeFolders.map { it.path }.firstOrNull { isInside(path, it) }
                if (top != null) expand(pathChain(top, path))
            }
        }
    }

    fun isFavorite(path: String) = path in favorites

    fun toggleFavorite(path: String) =
        saveFavorites(if (path in favorites) favorites - path else favorites + path)

    fun moveFavorite(path: String, offset: Int) {
        val from = favorites.indexOf(path)
        val to = from + offset
        if (from < 0 || to !in favorites.indices) return
        saveFavorites(favorites.toMutableList().apply { add(to, removeAt(from)) })
    }

    private fun saveFavorites(value: List<String>) {
        favorites = value
        settings.favorites = value
    }

    fun openFile(path: String) {
        openFile = path
        lastViewed = path
    }

    fun closeFile() {
        openFile = null
        fullscreen = false
    }

    fun toggleFullscreen() {
        fullscreen = !fullscreen
    }

    fun toggleSidebar() {
        sidebarVisible = !sidebarVisible
    }

    fun resizeSidebar(width: Float) {
        sidebarWidth = width
    }

    fun saveSidebarWidth() {
        settings.sidebarWidth = sidebarWidth
    }

    fun resizeThumbnails(step: Int) {
        val index = thumbnailSizes.indexOf(thumbnailSize).coerceAtLeast(0) + step
        thumbnailSize = thumbnailSizes[index.coerceIn(thumbnailSizes.indices)]
        settings.thumbnailSize = thumbnailSize
    }

    fun toggleListView() {
        listView = !listView
        settings.listView = listView
    }

    fun toggleColumn(column: DetailColumn) {
        if (column == DetailColumn.Name) return
        columns = if (column in columns) columns - column else columns + column
        settings.columns = columns
    }

    /** Nog eens op dezelfde kolom draait de volgorde om. */
    fun sortBy(column: DetailColumn) {
        sortOrder = SortOrder(column, sortOrder.column == column && !sortOrder.descending)
        settings.sortOrder = sortOrder
        contents = contents?.let { it.copy(media = sortMedia(it.media, sortOrder)) }
    }

    fun startSelection(path: String? = null) {
        selection = selection.orEmpty() + setOfNotNull(path)
    }

    fun stopSelection() {
        selection = null
    }

    /** Tikken opent een bestand, of vinkt het aan of uit tijdens het selecteren. */
    fun tap(path: String) = if (selection == null) openFile(path) else toggleSelected(path)

    fun toggleSelected(path: String) {
        selection = selection.orEmpty().let { if (path in it) it - path else it + path }
    }

    fun toggleSelectAll() {
        val all = contents?.media.orEmpty().map { it.path }.toSet()
        selection = if (selection == all) emptySet() else all
    }

    /** Opent het hernoemvenster voor de selectie, in de volgorde die op het scherm staat. */
    fun startRename() {
        val chosen = selection.orEmpty()
        val media = contents?.media.orEmpty().filter { it.path in chosen }
        if (media.isEmpty() || busy) return
        renaming = RenameSession(media, settings, viewModelScope, io)
    }

    fun cancelRename() {
        if (!busy) renaming = null
    }

    fun performRename() {
        val session = renaming ?: return
        if (busy || !session.ready) return
        session.saveSettings()
        val uris = session.media.associate { it.path to it.details?.uri }
        val files = session.plan.filter { it.source != it.target }.map { RenamedFile(uris[it.source], it.source, it.target) }
        execute(files) {
            if (session.settings.preserveName) {
                settings.originalNames += files.mapNotNull { file ->
                    file.uri?.let { it.toString() to file.from.substringAfterLast('/').substringBeforeLast('.') }
                }
            }
            lastRename = files
            renaming = null
            selection = null
        }
    }

    fun undoRename() {
        if (busy) return
        execute(lastRename.map { RenamedFile(it.uri, it.to, it.from) }) { lastRename = emptyList() }
    }

    fun dismissUndo() {
        lastRename = emptyList()
    }

    fun dismissFailure() {
        renameFailure = null
    }

    private fun execute(files: List<RenamedFile>, onDone: () -> Unit) {
        if (files.isEmpty()) return
        busy = true
        viewModelScope.launch {
            try {
                if (!requestWrite(files.mapNotNull { it.uri })) return@launch
                withContext(io) {
                    RenameEngine.execute(
                        files.map { it.from to it.to },
                        rename = { index, from, to -> renamer.rename(files[index].uri, from, to) },
                    )
                }
                onDone()
            } catch (failure: RenameFailure) {
                renameFailure = failure
            } finally {
                busy = false
                selected?.let { load(it) }
            }
        }
    }

    /** Naam voor in het pad bovenaan: een opslagplaats heeft een eigen naam. */
    fun displayName(path: String) =
        volumeFolders.firstOrNull { it.path == path }?.name ?: File(path).name

    fun breadcrumbs(path: String): List<String> =
        treeRoots().map { it.path }.firstOrNull { isInside(path, it) }?.let { pathChain(it, path) }
            ?: listOf(path)
}
