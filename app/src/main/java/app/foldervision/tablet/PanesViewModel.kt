package app.foldervision.tablet

import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/** Een opslagplaats: de tablet zelf of een SD-kaart. */
data class Volume(val path: String, val label: String)

/** De sterren van een bestand, zolang het bestand niet wijzigt. */
data class RatedFile(val modified: Long, val size: Long, val rating: Int)

/** Eén of twee vensters naast elkaar, en alles wat ze delen. */
class PanesViewModel(
    private val settings: Settings,
    val volumes: () -> List<Volume>,
    val mediaIndex: MediaIndex,
    val renamer: FileRenamer,
    val ratings: RatingStore,
    val trash: TrashIndex = TrashIndex { emptyList() },
    val copies: CleanCopies = CleanCopies { item, _, _ -> error("No copy of ${item.name}") },
    val dates: TakenDates = TakenDates(),
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {
    val knownRatings = ConcurrentHashMap<String, RatedFile>()

    /** Sterren die je net gaf, terwijl het bewaren nog bezig is. */
    val pendingRatings = ConcurrentHashMap<String, Int>()

    /** Android stelt één vraag tegelijk, en een foto wordt nooit door twee taken gewijzigd. */
    val changes = Mutex()
    private var restoreOffered = false

    var favorites by mutableStateOf(settings.favorites)
        private set

    /** Links en rechts, of boven en onder als de tablet rechtop staat. */
    var panes by mutableStateOf(
        listOfNotNull(newPane(settings), if (settings.split) newPane(settings.second()) else null),
    )
        private set
    val split get() = panes.size > 1

    /** Het venster dat je het laatst aanraakte; daar werkt de terugknop eerst. */
    var active by mutableStateOf(panes.first())
        private set

    /** Welk deel van het scherm het eerste venster krijgt. */
    var splitFraction by mutableFloatStateOf(settings.splitFraction)
        private set

    /** Laat Android vragen of deze bestanden gewijzigd mogen worden. */
    var requestWrite: suspend (List<Uri>) -> Boolean = { false }

    /** Vraagt wat er nodig is om sterren in foto's te bewaren. */
    var prepareRating: suspend () -> Boolean = { false }

    /** Zet bestanden in de prullenbak (true) of terug (false). Geeft wat gelukt is. */
    var requestTrash: suspend (List<Uri>, Boolean) -> List<Uri> = { _, _ -> emptyList() }

    /** Wist bestanden voorgoed. Geeft wat gelukt is. */
    var requestDelete: suspend (List<Uri>) -> List<Uri> = { emptyList() }

    /** Of Android zelf nog bevestiging vraagt voor er iets voorgoed weg is. */
    var asksBeforeDelete: () -> Boolean = { false }

    /** Toont de lijst met apps om naar te delen. */
    var openShare: (List<Uri>, String) -> Boolean = { _, _ -> false }

    /** Zonder deze toegang laat Android de plaats weg uit elke foto die we lezen. */
    var mayReadLocation: () -> Boolean = { true }
    var requestLocation: suspend () -> Boolean = { true }

    /** Of Android ook bestanden laat zien die geen foto of video zijn. */
    var seesAllFiles: () -> Boolean = { false }

    /** Legt uit waarvoor die toegang dient, en opent de instellingen als je dat wilt. */
    var requestAllFiles: () -> Unit = {}

    private fun newPane(settings: Settings) = BrowserViewModel(this, settings, viewModelScope, io)

    fun activate(pane: BrowserViewModel) {
        if (pane in panes) active = pane
    }

    /** Het nieuwe venster begint in dezelfde map en met dezelfde hoofdmap. */
    fun openSecond() {
        if (split) return
        val second = settings.second()
        second.copyPaneFrom(settings)
        settings.split = true
        panes = panes + newPane(second).also { it.refresh() }
        active = panes.last()
    }

    fun closePane(pane: BrowserViewModel) {
        if (!split || pane !in panes || pane.busy) return
        pane.close()
        panes = panes - pane
        active = panes.single()
        // Wat overblijft, staat er de volgende keer ook zo weer.
        active.settings.becomeFirst()
        settings.split = false
    }

    fun resizeSplit(fraction: Float) {
        splitFraction = fraction
    }

    fun saveSplit() {
        settings.splitFraction = splitFraction
    }

    fun refresh() {
        panes.forEach { it.refresh() }
        // Eén keer per start; daarna pas weer als je sterren geeft.
        if (restoreOffered) return
        restoreOffered = true
        viewModelScope.launch {
            if (!changes.withLock { restoreInterrupted() }) panes.first().showRestoreFailure()
        }
    }

    /** Stopte de app terwijl er een foto bewaard werd, dan zetten we die eerst terug. */
    suspend fun restoreInterrupted(): Boolean {
        val uris = withContext(io) { ratings.interrupted() }
        if (uris.isEmpty()) return true
        if (!prepareRating() || !requestWrite(uris)) return false
        return withContext(io) { uris.all { runCatching { ratings.restore(it) }.isSuccess } }
    }

    fun saveFavorites(value: List<String>) {
        favorites = value
        settings.favorites = value
    }

    // Wat in het ene venster wijzigt, klopt meteen ook in het andere.

    fun showRatings(found: Map<String, Int>) = panes.forEach { it.showRatings(found) }

    fun removed(uris: Set<Uri>) = panes.forEach { it.removed(uris) }

    fun forgetUndo(files: List<RenamedFile>) = panes.forEach { it.forgetUndo(files) }

    fun reload() = panes.forEach { it.reload() }
}
