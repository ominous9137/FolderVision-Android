package app.foldervision.tablet

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Alles wat het hernoemvenster toont: de instellingen, de presets en het voorbeeld. */
class RenameSession(
    val media: List<MediaItem>,
    private val store: Settings,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher,
) {
    private val originalNames = store.originalNames
    private var items = media.map {
        RenameItem(
            path = it.path,
            modified = it.details?.modified ?: File(it.path).lastModified(),
            preservedName = originalNames[it.details?.uri.toString()],
        )
    }
    private val existing = HashMap<String, List<String>>()
    private var metadataJob: Job? = null
    private var planJob: Job? = null
    private var metadataRead by mutableStateOf(false)

    var settings by mutableStateOf(store.renameSettings)
        private set
    var presets by mutableStateOf(store.renamePresets)
        private set
    var plan by mutableStateOf<List<RenamePlanItem>>(emptyList())
        private set
    private var plannedFor by mutableStateOf<RenameSettings?>(null)

    val preset get() = presets.firstOrNull { it.settings == settings }
    val invalidRegex get() = settings.elements.any(RenameEngine::isInvalid)
    val reading get() = settings.needsMetadata && !metadataRead
    val blocked get() = plan.count { it.problem?.blocking == true }

    /** Mag de knop Hernoemen aan? Enkel als het voorbeeld klopt met de huidige instellingen. */
    val ready
        get() = plannedFor == settings && !reading && !invalidRegex && blocked == 0 && plan.any { it.source != it.target }

    init {
        update(settings)
    }

    fun update(value: RenameSettings) {
        settings = value
        if (value.needsMetadata && metadataJob == null) readMetadata()
        refreshPlan()
    }

    fun changeElement(index: Int, element: RenameElement) =
        update(settings.copy(elements = settings.elements.toMutableList().also { it[index] = element }))

    fun addElement(index: Int) = update(
        settings.copy(elements = settings.elements.toMutableList().also { it.add(index, RenameElement(ElementKind.Text)) }),
    )

    fun removeElement(index: Int) {
        if (settings.elements.size > 1) {
            update(settings.copy(elements = settings.elements.filterIndexed { i, _ -> i != index }))
        }
    }

    fun moveElement(index: Int, offset: Int) {
        if (index + offset !in settings.elements.indices) return
        update(settings.copy(elements = settings.elements.toMutableList().also { it.add(index + offset, it.removeAt(index)) }))
    }

    fun savePreset(name: String) {
        presets = (presets.filter { it.name != name } + RenamePreset(name, settings)).sortedWith(compareBy(NaturalOrder) { it.name })
        store.renamePresets = presets
    }

    fun deletePreset(preset: RenamePreset) {
        presets = presets - preset
        store.renamePresets = presets
    }

    fun saveSettings() {
        store.renameSettings = settings
    }

    private fun readMetadata() {
        metadataJob = scope.launch {
            val videos = media.filter { it.isVideo }.mapTo(HashSet()) { it.path }
            items = withContext(io) { items.map { ensureActive(); MetadataReader.read(it, it.path in videos) } }
            metadataRead = true
            refreshPlan()
        }
    }

    private fun refreshPlan() {
        planJob?.cancel()
        val wanted = settings
        val source = items
        planJob = scope.launch {
            plan = withContext(io) {
                RenameEngine.plan(source, wanted.elements) { folder ->
                    synchronized(existing) { existing.getOrPut(folder) { File(folder).list().orEmpty().toList() } }
                }
            }
            plannedFor = wanted
        }
    }

    fun close() {
        metadataJob?.cancel()
        planJob?.cancel()
    }
}
