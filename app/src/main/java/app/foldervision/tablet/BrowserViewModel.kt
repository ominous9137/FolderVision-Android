package app.foldervision.tablet

import android.net.Uri
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

val thumbnailSizes = listOf(120, 160, 200, 260, 340, 440)

/** Wat er na het geven van sterren te melden valt. */
data class RatingNotice(val unsupported: Int = 0, val failed: Int = 0, val noAccess: Boolean = false)

/** Iets wat niet lukte, om onderaan te melden. */
sealed interface Notice {
    data object TrashFailed : Notice
    data object ShareFailed : Notice
    data class NotShared(val count: Int) : Notice
}

data class RenamedFile(val uri: Uri?, val from: String, val to: String)

/** Eén venster: een eigen hoofdmap, mappenboom, map, weergave, filter en selectie. */
class BrowserViewModel(
    private val panes: PanesViewModel,
    val settings: Settings,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher,
) {

    private var volumeFolders by mutableStateOf<List<Folder>>(emptyList())
    private var rootFolder by mutableStateOf<Folder?>(null)
    private var children by mutableStateOf<Map<String, List<Folder>>>(emptyMap())
    private var expanded by mutableStateOf<Set<String>>(emptySet())
    private var history by mutableStateOf<List<String>>(emptyList())
    private var historyIndex by mutableIntStateOf(-1)
    private var refreshJob: Job? = null
    private var ratingsJob: Job? = null
    private var datesJob: Job? = null

    /** Volgnummer van de laatste keer dat een map gelezen werd; oudere antwoorden vervallen. */
    @Volatile
    private var loadId = 0

    /** Alles in de map, ook wat de filter verbergt. */
    private var all by mutableStateOf<List<MediaItem>>(emptyList())
    private var allOthers by mutableStateOf<List<MediaItem>>(emptyList())
    private val knownRatings get() = panes.knownRatings
    private val pendingRatings get() = panes.pendingRatings
    private val changes get() = panes.changes

    val favorites get() = panes.favorites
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
    private var singleSidebarWidth by mutableFloatStateOf(settings.sidebarWidth)
    private var splitSidebarWidth by mutableFloatStateOf(settings.splitSidebarWidth)

    /** Naast een tweede venster is er minder plaats, dus daar hoort een eigen breedte bij. */
    val sidebarWidth get() = if (panes.split) splitSidebarWidth else singleSidebarWidth
    var thumbnailSize by mutableIntStateOf(settings.thumbnailSize)
        private set

    var listView by mutableStateOf(settings.listView)
        private set
    var columns by mutableStateOf(settings.columns)
        private set
    var sortOrder by mutableStateOf(settings.sortOrder)
        private set

    var showOthers by mutableStateOf(settings.showOthers)
        private set
    val seesAllFiles get() = panes.seesAllFiles()

    var filter by mutableStateOf(MediaFilter())
        private set
    var includeSubfolders by mutableStateOf(false)
        private set
    var loading by mutableStateOf(false)
        private set
    var readingRatings by mutableStateOf(false)
        private set
    var ratingNotice by mutableStateOf<RatingNotice?>(null)
        private set
    private val hiddenOthers get() = allOthers.size - (contents?.others?.size ?: 0)
    val hiddenCount get() = all.size - (contents?.media?.size ?: 0) + hiddenOthers

    /** Andere bestanden die je zelf verborg, in een map zonder foto's of video's. */
    val onlyOthersHidden get() = if (showOthers || all.isNotEmpty()) 0 else hiddenOthers

    /** De aangevinkte bestanden, of null als je niets aan het selecteren bent. */
    var selection by mutableStateOf<Set<String>?>(null)
        private set

    /** In een smal venster zie je de mappen of de foto's, niet allebei. */
    var compact by mutableStateOf(false)
        private set
    private var foldersOpen by mutableStateOf(true)

    /** Of de mappenlijst over open foto's kwam, zodat terug er weer naartoe gaat. */
    private var foldersOver by mutableStateOf(false)
    private var pickedIndex by mutableIntStateOf(-1)
    val foldersOnly get() = compact && foldersOpen && !fullscreen

    /** Of de zoekbalk open staat. */
    var searching by mutableStateOf(false)
        private set

    var choosingDate by mutableStateOf(false)
        private set
    var readingDates by mutableStateOf(false)
        private set

    /** Zoeken gebeurt ook in de submappen; na het zoeken staat dat weer zoals voordien. */
    private var subfoldersForSearch = false

    var slideshow by mutableStateOf<Slideshow?>(null)
        private set
    var showInfo by mutableStateOf(settings.showInfo)
        private set

    /** De bestanden die je wilt delen, zolang het deelvenster open staat. */
    var sharing by mutableStateOf<List<MediaItem>?>(null)
        private set

    /** Hoeveel kopieën er al klaar zijn, of null als er niets bezig is. */
    var shareProgress by mutableStateOf<Int?>(null)
        private set
    private var shareJob: Job? = null
    var notice by mutableStateOf<Notice?>(null)
        private set

    /** Wat je net weggooide, zolang je het meteen kunt terugzetten. */
    var lastTrashed by mutableStateOf<List<Uri>>(emptyList())
        private set

    /** De inhoud van de prullenbak, of null als die niet open staat. */
    var trash by mutableStateOf<List<TrashedItem>?>(null)
        private set
    var trashSelection by mutableStateOf<Set<Uri>>(emptySet())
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

    val tree by derivedStateOf {
        buildTree(rootFolder?.let(::listOf) ?: volumeFolders, children, expanded)
    }
    val canGoBack get() = historyIndex > 0
    val canGoForward get() = historyIndex < history.lastIndex

    /** Leest alles opnieuw in, ook als er intussen foto's bij kwamen of een SD-kaart weg is. */
    fun refresh() {
        refreshJob?.cancel()
        refreshJob = scope.launch {
            val found = withContext(io) { panes.volumes().map { FolderReader.folder(it.path, it.label) } }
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

    fun select(path: String) = go(path)

    private fun go(path: String, search: MediaFilter? = null) {
        if (historyIndex < 0 || history[historyIndex] != path) {
            history = history.take(historyIndex + 1) + path
            historyIndex = history.lastIndex
        }
        show(path, search)
    }

    fun goBack() {
        if (canGoBack) show(history[--historyIndex])
    }

    fun goForward() {
        if (canGoForward) show(history[++historyIndex])
    }

    /** Een keuze in de mappenlijst. In een smal venster komen de foto's dan in beeld. */
    fun pick(path: String, asRoot: Boolean = false) {
        if (asRoot) useAsRoot(path) else select(path)
        leaveFolders()
    }

    private fun leaveFolders() {
        foldersOpen = false
        foldersOver = false
        pickedIndex = historyIndex
    }

    private fun show(path: String, search: MediaFilter? = null) {
        root?.let { if (!isInside(path, it)) clearRoot() }
        slideshow = null
        openFile = null
        fullscreen = false
        renaming = null
        trash = null
        if (search == null) {
            endSearch()
        } else {
            filter = search
            startSearch()
        }
        if (path != selected) {
            selection = null
            contents = null
            all = emptyList()
            allOthers = emptyList()
            lastViewed = null
        }
        selected = path
        settings.selected = path
        scope.launch {
            val top = treeRoots().map { it.path }.firstOrNull { isInside(path, it) }
            if (top != null) expand(pathChain(top, path))
            load(path)
        }
    }

    private suspend fun load(path: String) {
        val id = ++loadId
        val deep = includeSubfolders
        loading = true
        val order = sortOrder
        val (folders, media, files) = withContext(io) {
            val details = panes.mediaIndex.details(path, deep)
            val files = FolderReader.files(path, deep) { loadId == id }
            val complete = files.media.map { it.copy(details = details[it.path.lowercase()]?.let { found -> withDate(it.path, found) }, rating = knownRating(it)) }
            Triple(if (deep) emptyList() else FolderReader.children(path), sortMedia(complete, order), files)
        }
        if (loadId != id) return
        loading = false
        if (selected != path) return
        all = if (sortOrder == order) media else sortMedia(media, sortOrder)
        allOthers = sortMedia(files.others, sortOrder)
        val unseen = if (!seesAllFiles) Unseen.NoAccess else if (files.blocked) Unseen.Blocked else Unseen.Nothing
        contents = FolderContents(folders, emptyList(), unseen = unseen, dotNames = files.dotNames)
        applyFilter()
        if (openFile != null && all.none { it.path == openFile }) closeFile()
        // Bestanden die intussen in het andere venster een andere naam kregen, kun je hier niet meer hernoemen.
        if (!busy && renaming?.media?.any { item -> all.none { it.path == item.path } } == true) renaming = null
        readDates()
    }

    private fun withDate(path: String, details: MediaDetails) =
        if (details.taken != 0L) details else details.copy(taken = panes.dates.find(path, details) ?: 0)

    /** Opnamedatums die Android niet kent, lezen we pas als je op datum zoekt. Daarna volgen de sterren. */
    private fun readDates() {
        datesJob?.cancel()
        val unread = if (filter.date == null && !choosingDate) emptyList() else all.filter { it.details?.taken == 0L }
        readingDates = unread.isNotEmpty()
        if (unread.isEmpty()) {
            readRatings()
            return
        }
        ratingsJob?.cancel()
        datesJob = scope.launch {
            try {
                val waiting = unread.iterator()
                while (waiting.hasNext()) {
                    val found = withContext(io) {
                        val stop = System.nanoTime() + 400_000_000
                        buildMap {
                            while (waiting.hasNext() && System.nanoTime() < stop) {
                                ensureActive()
                                waiting.next().let { put(it.path, panes.dates.read(it, it.details!!)) }
                            }
                        }
                    }
                    all = all.map { item -> found[item.path]?.let { item.copy(details = item.details?.copy(taken = it)) } ?: item }
                    if (filter.date != null) applyFilter()
                }
                readingDates = false
                readRatings()
            } finally {
                withContext(NonCancellable + io) { panes.dates.save() }
            }
        }
    }

    fun chooseDate(open: Boolean) {
        choosingDate = open
        if (open) readDates()
    }

    private fun knownRating(item: MediaItem): Int? {
        if (item.isVideo) return 0
        pendingRatings[item.path]?.let { return it }
        val known = knownRatings[item.path] ?: return null
        val file = File(item.path)
        return known.rating.takeIf { known.modified == file.lastModified() && known.size == file.length() }
    }

    private fun readRating(path: String): Int {
        val file = File(path)
        val rated = RatedFile(file.lastModified(), file.length(), panes.ratings.read(path))
        knownRatings[path] = rated
        return pendingRatings[path] ?: rated.rating
    }

    /** De sterren staan in de foto's zelf. Ze komen er op het scherm geleidelijk bij. */
    private fun readRatings() {
        ratingsJob?.cancel()
        // Wat toch niet getoond wordt, hoeft niet gelezen te worden.
        val unread = all.filter { it.rating == null && filter.matchesUnrated(it) }.map { it.path }
        readingRatings = unread.isNotEmpty()
        if (unread.isEmpty()) return
        ratingsJob = scope.launch {
            val waiting = unread.iterator()
            while (waiting.hasNext()) {
                val found = withContext(io) {
                    val stop = System.nanoTime() + 400_000_000
                    buildMap {
                        while (waiting.hasNext() && System.nanoTime() < stop) {
                            ensureActive()
                            waiting.next().let { put(it, readRating(it)) }
                        }
                    }
                }
                showRatings(found.mapValues { (path, rating) -> pendingRatings[path] ?: rating })
            }
            readingRatings = false
        }
    }

    fun showRatings(found: Map<String, Int>) {
        if (all.none { it.path in found }) return
        fun update(media: List<MediaItem>) = media.map { item -> found[item.path]?.let { item.copy(rating = it) } ?: item }
        all = update(all)
        // Terwijl een foto open staat, verdwijnt of verspringt er niets.
        if (openFile != null) {
            contents = contents?.let { it.copy(media = update(it.media)) }
        } else {
            if (sortOrder.column == DetailColumn.Rating) all = sortMedia(all, sortOrder)
            applyFilter()
        }
    }

    private fun applyFilter() {
        val current = contents ?: return
        val matching = all.filter { filter.matches(it) || it.path == openFile }
        // Bij 'Op deze dag' staat het recentste jaar eerst.
        val visible = if (filter.date is DateFilter.SameDay) matching.sortedByDescending { it.details?.date ?: 0 } else matching
        // Sterren en 'Op deze dag' gaan enkel over foto's en video's.
        val withOthers = showOthers && !filter.active && filter.date !is DateFilter.SameDay
        contents = current.copy(media = visible, others = if (withOthers) allOthers.filter(filter::matchesUnrated) else emptyList())
        selection = selection?.let { chosen -> visible.map { it.path }.filter { it in chosen }.toSet() }
    }

    fun changeFilter(value: MediaFilter) {
        filter = value
        applyFilter()
        readDates()
    }

    /** Opent de zoekbalk, en zoekt meteen ook in de submappen. */
    fun openSearch() {
        if (searching) return
        val wasDeep = includeSubfolders
        startSearch()
        if (!wasDeep) reload()
    }

    private fun startSearch() {
        searching = true
        if (!includeSubfolders) {
            includeSubfolders = true
            subfoldersForSearch = true
        }
    }

    private fun endSearch(): Boolean {
        if (!searching) return false
        searching = false
        choosingDate = false
        filter = filter.copy(query = "", date = null)
        val reload = subfoldersForSearch
        if (reload) includeSubfolders = false
        subfoldersForSearch = false
        return reload
    }

    fun closeSearch() {
        val reload = endSearch()
        applyFilter()
        if (reload) reload() else readDates()
    }

    /** De bovenste map waarin je nu kunt kijken. */
    private fun top() = treeRoots().map { it.path }.let { roots -> roots.firstOrNull { isInside(selected.orEmpty(), it) } ?: roots.firstOrNull() }

    fun showOnThisDay() {
        val top = top() ?: return
        go(top, MediaFilter(date = DateFilter.onThisDay()))
        leaveFolders()
    }

    /** Of er buiten deze map nog plaats is om te zoeken. */
    val canSearchEverywhere get() = searching && volumeFolders.any { it.path != selected && isInside(selected.orEmpty(), it.path) }

    fun searchEverywhere() {
        val volume = volumeFolders.map { it.path }.firstOrNull { isInside(selected.orEmpty(), it) } ?: return
        go(volume, filter)
    }

    fun toggleSubfolders() {
        includeSubfolders = !includeSubfolders
        subfoldersForSearch = false
        selected?.let { scope.launch { load(it) } }
    }

    /** Geeft sterren aan de open foto of de selectie; 0 wist ze. */
    fun rate(items: List<MediaItem>, rating: Int) {
        val files = items.filter { it.canRate && it.details?.uri != null }
        val unsupported = items.size - files.size
        ratingNotice = if (unsupported > 0) RatingNotice(unsupported) else null
        if (files.isEmpty()) return
        val wanted = files.associate { it.path to rating }
        pendingRatings += wanted
        panes.showRatings(wanted)
        scope.launch {
            var failed = 0
            var noAccess = false
            changes.withLock {
                try {
                    if (!panes.prepareRating()) noAccess = true
                    else if (!panes.restoreInterrupted()) failed = files.size
                    else if (panes.requestWrite(files.mapNotNull { it.details?.uri })) {
                        failed = withContext(io) {
                            files.count { runCatching { panes.ratings.write(it.details!!.uri!!, it.path, rating) }.isFailure }
                        }
                    }
                } finally {
                    // Wat intussen opnieuw sterren kreeg, komt nog aan de beurt.
                    wanted.forEach { (path, value) -> pendingRatings.remove(path, value) }
                }
                panes.showRatings(withContext(io) { wanted.keys.associateWith(::readRating) })
            }
            if (failed > 0 || noAccess) ratingNotice = RatingNotice(unsupported, failed, noAccess)
        }
    }

    fun rateSelection(rating: Int) = rate(selectedMedia(), rating)

    fun selectedMedia(): List<MediaItem> {
        val chosen = selection.orEmpty()
        return contents?.media.orEmpty().filter { it.path in chosen }
    }

    fun dismissRatingNotice() {
        ratingNotice = null
    }

    fun showRestoreFailure() {
        ratingNotice = RatingNotice(failed = 1)
    }

    private fun treeRoots() = rootFolder?.let(::listOf) ?: volumeFolders

    private suspend fun expand(paths: List<String>) {
        val fresh = withContext(io) { paths.associateWith(FolderReader::children) }
        children = children + fresh
        expanded = expanded + paths
    }

    fun toggleExpanded(path: String) {
        if (path in expanded) expanded = expanded - path
        else scope.launch { expand(listOf(path)) }
    }

    fun useAsRoot(path: String) {
        root = path
        settings.root = path
        scope.launch {
            rootFolder = withContext(io) { FolderReader.folder(path) }
            select(path)
            if (!foldersOpen) pickedIndex = historyIndex
        }
    }

    fun clearRoot() {
        root = null
        rootFolder = null
        settings.root = null
        selected?.let { path ->
            scope.launch {
                val top = volumeFolders.map { it.path }.firstOrNull { isInside(path, it) }
                if (top != null) expand(pathChain(top, path))
            }
        }
    }

    fun isFavorite(path: String) = path in favorites

    fun toggleFavorite(path: String) =
        panes.saveFavorites(if (path in favorites) favorites - path else favorites + path)

    fun moveFavorite(path: String, offset: Int) {
        val from = favorites.indexOf(path)
        val to = from + offset
        if (from < 0 || to !in favorites.indices) return
        panes.saveFavorites(favorites.toMutableList().apply { add(to, removeAt(from)) })
    }

    fun openFile(path: String) {
        foldersOpen = false
        openFile = path
        lastViewed = path
    }

    fun closeFile() {
        slideshow = null
        openFile = null
        fullscreen = false
        if (sortOrder.column == DetailColumn.Rating) all = sortMedia(all, sortOrder)
        applyFilter()
    }

    fun toggleFullscreen() {
        fullscreen = !fullscreen
    }

    fun toggleSidebar() {
        if (compact) {
            foldersOpen = !foldersOpen
            foldersOver = foldersOpen
        } else {
            sidebarVisible = !sidebarVisible
        }
    }

    fun layOut(compact: Boolean) {
        this.compact = compact
    }

    fun toggleInfo() {
        showInfo = !showInfo
        settings.showInfo = showInfo
    }

    /** Begint bij de open foto, en anders vooraan. */
    fun startSlideshow() {
        val media = contents?.media.orEmpty()
        if (media.isEmpty()) return
        slideshow = Slideshow(media, media.indexOfFirst { it.path == openFile }, openFile != null, settings)
        fullscreen = true
    }

    fun stopSlideshow() {
        val show = slideshow ?: return
        slideshow = null
        fullscreen = false
        val current = show.current.path
        if (show.fromViewer && contents?.media?.any { it.path == current } == true) openFile = current
        lastViewed = current
        // De miniaturen schuiven naar de laatst getoonde foto.
        applyFilter()
    }

    fun startSharing(items: List<MediaItem>) {
        if (items.isNotEmpty()) sharing = items
    }

    fun cancelSharing() {
        shareJob?.cancel()
        shareJob = null
        shareProgress = null
        sharing = null
    }

    /** Deelt de bestanden zelf, of kopieën waar deze gegevens uit gewist zijn. */
    fun share(remove: Set<Personal>) {
        val items = sharing ?: return
        if (shareProgress != null) return
        settings.shareRemoves = remove
        shareProgress = 0
        shareJob = scope.launch {
            // Anders zou de plaats die je wilt houden toch wegvallen.
            if (remove.isNotEmpty() && Personal.Location !in remove) panes.requestLocation()
            val uris = if (remove.isEmpty()) {
                items.mapNotNull { it.details?.uri }
            } else {
                items.mapIndexedNotNull { index, item ->
                    val uri = try {
                        runInterruptible(io) { panes.copies.create(item, remove, index + 1) }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        null
                    } catch (_: OutOfMemoryError) {
                        null
                    }
                    shareProgress = index + 1
                    uri
                }
            }
            sharing = null
            shareProgress = null
            val type = when {
                items.all { it.isVideo } -> "video/*"
                items.none { it.isVideo } -> "image/*"
                else -> "*/*"
            }
            if (uris.isEmpty() || !panes.openShare(uris, type)) notice = Notice.ShareFailed
            else if (uris.size < items.size) notice = Notice.NotShared(items.size - uris.size)
        }
    }

    fun dismissNotice() {
        notice = null
    }

    /** Naar de prullenbak van Android. */
    fun moveToTrash(items: List<MediaItem>) {
        val uris = items.mapNotNull { it.details?.uri }
        if (busy) return
        if (uris.isEmpty()) {
            notice = Notice.TrashFailed
            return
        }
        change {
            val done = panes.requestTrash(uris, true)
            if (done.isEmpty()) return@change
            // Na een open foto komt de volgende in beeld.
            val media = contents?.media.orEmpty()
            val index = media.indexOfFirst { it.path == openFile }
            if (index >= 0 && media[index].details?.uri in done) {
                val next = media.drop(index + 1).firstOrNull { it.details?.uri !in done }
                    ?: media.take(index).lastOrNull { it.details?.uri !in done }
                if (next == null) closeFile() else openFile(next.path)
            }
            panes.removed(done.toSet())
            selection = null
            lastTrashed = done
        }
    }

    fun undoTrash() {
        val uris = lastTrashed
        if (busy || uris.isEmpty()) return
        change {
            lastTrashed = uris - panes.requestTrash(uris, false).toSet()
            panes.reload()
        }
    }

    fun dismissTrashed() {
        lastTrashed = emptyList()
    }

    /** Haalt weg wat niet meer in de map staat, zonder ze opnieuw te lezen. */
    fun removed(uris: Set<Uri>) {
        if (all.none { it.details?.uri in uris }) return
        all = all.filter { it.details?.uri !in uris }
        if (openFile != null && all.none { it.path == openFile }) closeFile() else applyFilter()
        if (renaming?.media?.any { it.details?.uri in uris } == true) renaming = null
    }

    fun openTrash() {
        slideshow = null
        openFile = null
        selection = null
        renaming = null
        lastTrashed = emptyList()
        trashSelection = emptySet()
        trash = emptyList()
        leaveFolders()
        loadTrash()
    }

    fun closeTrash() {
        trash = null
        reload()
    }

    private fun loadTrash() {
        scope.launch {
            val found = withContext(io) { panes.trash.items() }
            if (trash != null) trash = found
        }
    }

    fun toggleTrashed(uri: Uri) {
        trashSelection = if (uri in trashSelection) trashSelection - uri else trashSelection + uri
    }

    fun toggleAllTrashed() {
        val everything = trash.orEmpty().map { it.uri }.toSet()
        trashSelection = if (trashSelection == everything) emptySet() else everything
    }

    val asksBeforeDelete get() = panes.asksBeforeDelete()

    fun restoreTrashed() = changeTrash { panes.requestTrash(it, false) }

    fun deleteTrashed() = changeTrash { panes.requestDelete(it) }

    private fun changeTrash(request: suspend (List<Uri>) -> List<Uri>) {
        val uris = trash.orEmpty().map { it.uri }.filter { it in trashSelection }
        if (busy || uris.isEmpty()) return
        change {
            val done = request(uris).toSet()
            trashSelection -= done
            loadTrash()
            if (done.isNotEmpty()) panes.reload()
        }
    }

    private fun change(action: suspend () -> Unit) {
        busy = true
        scope.launch {
            try {
                changes.withLock { action() }
            } finally {
                busy = false
            }
        }
    }

    val mayReadLocation get() = panes.mayReadLocation()

    fun allowLocation(onAnswer: () -> Unit) {
        scope.launch {
            changes.withLock { panes.requestLocation() }
            onAnswer()
        }
    }

    fun resizeSidebar(width: Float) {
        if (panes.split) splitSidebarWidth = width else singleSidebarWidth = width
    }

    fun saveSidebarWidth() {
        if (panes.split) settings.splitSidebarWidth = splitSidebarWidth else settings.sidebarWidth = singleSidebarWidth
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

    /** Zonder toegang valt er nog niets te tonen; dan vragen we die eerst. */
    fun toggleOthers() {
        showOthers = !seesAllFiles || !showOthers
        settings.showOthers = showOthers
        if (seesAllFiles) applyFilter() else panes.requestAllFiles()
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
        all = sortMedia(all, sortOrder)
        allOthers = sortMedia(allOthers, sortOrder)
        applyFilter()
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
        val media = selectedMedia()
        if (media.isEmpty() || busy) return
        renaming = RenameSession(media, settings, scope, io)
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
            panes.forgetUndo(files)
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

    /** Kreeg een bestand intussen nog een andere naam, dan kan de vorige hernoeming niet meer terug. */
    fun forgetUndo(files: List<RenamedFile>) {
        val moved = files.mapTo(HashSet()) { it.from }
        if (lastRename.any { it.to in moved }) lastRename = emptyList()
    }

    fun dismissFailure() {
        renameFailure = null
    }

    private fun execute(files: List<RenamedFile>, onDone: () -> Unit) {
        if (files.isEmpty()) return
        busy = true
        scope.launch {
            try {
                changes.withLock {
                    if (!panes.requestWrite(files.mapNotNull { it.uri })) return@launch
                    withContext(io) {
                        RenameEngine.execute(
                            files.map { it.from to it.to },
                            rename = { index, from, to -> panes.renamer.rename(files[index].uri, from, to) },
                        )
                    }
                }
                onDone()
            } catch (failure: RenameFailure) {
                renameFailure = failure
            } finally {
                busy = false
                panes.reload()
            }
        }
    }

    /** Leest de map opnieuw, omdat er namen van bestanden veranderd zijn. */
    fun reload() {
        selected?.let { scope.launch { load(it) } }
    }

    private val leavesFolders get() = foldersOnly && foldersOver
    private val returnsToFolders get() = compact && !foldersOpen

    val handlesBack
        get() = if (foldersOnly) leavesFolders else renaming != null || selection != null || slideshow != null || openFile != null ||
            searching || trash != null || canGoBack || returnsToFolders

    /** Terug: eerst wat er open staat, dan pas de vorige map. */
    fun back() = when {
        foldersOnly -> toggleSidebar()
        slideshow != null -> stopSlideshow()
        trash != null -> closeTrash()
        renaming != null -> cancelRename()
        selection != null -> stopSelection()
        fullscreen -> toggleFullscreen()
        openFile != null -> closeFile()
        searching -> closeSearch()
        // In een smal venster kom je na de map die je koos weer bij de mappenlijst.
        returnsToFolders && (historyIndex <= pickedIndex || !canGoBack) -> foldersOpen = true
        else -> goBack()
    }

    /** Dit venster gaat dicht; wat nog aan het lezen is, mag stoppen. */
    fun close() {
        refreshJob?.cancel()
        ratingsJob?.cancel()
        datesJob?.cancel()
        loadId++
    }

    /** De dagen waarop er iets gemaakt is, om uit te kiezen. */
    val days get() = all.mapNotNullTo(HashSet()) { it.day }

    /** De map van een bestand, leesbaar en zonder het begin dat voor elk bestand gelijk is. */
    fun displayFolder(path: String): String {
        val folder = path.substringBeforeLast('/')
        val volume = volumeFolders.firstOrNull { isInside(folder, it.path) } ?: return folder
        return volume.name + folder.removePrefix(volume.path)
    }

    /** Naam voor in het pad bovenaan: een opslagplaats heeft een eigen naam. */
    fun displayName(path: String) =
        volumeFolders.firstOrNull { it.path == path }?.name ?: File(path).name

    fun breadcrumbs(path: String): List<String> =
        treeRoots().map { it.path }.firstOrNull { isInside(path, it) }?.let { pathChain(it, path) }
            ?: listOf(path)
}
