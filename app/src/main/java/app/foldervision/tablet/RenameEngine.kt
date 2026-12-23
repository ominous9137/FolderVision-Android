package app.foldervision.tablet

import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID
import java.util.regex.Matcher
import java.util.regex.Pattern

// De naamregels van het hernoemvenster, naar het voorbeeld van Adobe Bridge.
// Dit bestand gebruikt niets van Android, zodat de regels apart te testen zijn.

enum class ElementKind {
    Text, NewExtension, CurrentName, PreservedName, SequenceNumber, SequenceLetter, DateTime, Metadata, FolderName, Substitution,
}

enum class LetterCase { Original, Lower, Upper }

enum class DateSource { Taken, Modified, Today }

enum class MetadataField { CameraMake, CameraModel, Lens, Iso, Aperture, ShutterSpeed, FocalLength, Width, Height }

enum class SubstitutionSource { OriginalName, NewName }

@Serializable
data class RenameElement(
    val kind: ElementKind,
    val text: String = "",
    val letterCase: LetterCase = LetterCase.Original,
    val start: Int = 1,
    val digits: Int = 3,
    val startLetter: String = "a",
    val dateSource: DateSource = DateSource.Taken,
    val dateFormat: String = "yyyyMMdd",
    val field: MetadataField = MetadataField.CameraModel,
    val find: String = "",
    val replacement: String = "",
    val source: SubstitutionSource = SubstitutionSource.OriginalName,
    val regex: Boolean = false,
    val ignoreCase: Boolean = false,
    val replaceAll: Boolean = true,
)

val dateFormats = listOf(
    "yyyyMMdd", "yyyy-MM-dd", "yyMMdd", "ddMMyyyy", "dd-MM-yyyy", "ddMMyy", "MMddyyyy",
    "yyyyMMdd_HHmmss", "yyyy-MM-dd_HH-mm-ss",
    "yyyy", "yy", "MM", "dd", "HHmmss", "HHmm", "HH", "mm", "ss",
)

@Serializable
data class RenameSettings(
    val elements: List<RenameElement> = listOf(
        RenameElement(ElementKind.DateTime),
        RenameElement(ElementKind.Text, text = "_"),
        RenameElement(ElementKind.SequenceNumber),
    ),
    val preserveName: Boolean = false,
) {
    /** Moeten de bestanden geopend worden om de nieuwe namen te kennen? */
    val needsMetadata
        get() = elements.any {
            it.kind == ElementKind.Metadata || it.kind == ElementKind.PreservedName ||
                (it.kind == ElementKind.DateTime && it.dateSource == DateSource.Taken)
        }
}

@Serializable
data class RenamePreset(val name: String, val settings: RenameSettings)

data class RenameItem(
    val path: String,
    val modified: Long,
    val taken: LocalDateTime? = null,
    val preservedName: String? = null,
    val metadata: Map<MetadataField, String> = emptyMap(),
) {
    val folder get() = path.substringBeforeLast('/')
    val name get() = path.substringAfterLast('/')
    val baseName get() = name.substringBeforeLast('.')
    val extension get() = name.substringAfterLast('.', "")
}

enum class RenameProblem(val blocking: Boolean = true) {
    EmptyName, TooLong, Duplicate, Exists, NoCaptureDate(blocking = false),
}

data class RenamePlanItem(val source: String, val target: String, val problem: RenameProblem? = null) {
    val oldName get() = source.substringAfterLast('/')
    val newName get() = target.substringAfterLast('/')
}

/** [stranded] zijn bestanden die niet teruggezet konden worden: oude plaats en huidige plaats. */
class RenameFailure(val file: String, val stranded: List<Pair<String, String>>, cause: Throwable) : Exception(cause)

object RenameEngine {
    const val TEMPORARY_PREFIX = "temp_rename_"

    /** a tot z, daarna aa, ab enzovoort. */
    fun letters(index: Int, start: String): String {
        var value = 0
        for (letter in start.lowercase()) {
            if (letter in 'a'..'z' && value < 1_000_000) value = value * 26 + (letter - 'a' + 1)
        }
        value = maxOf(value, 1) + index
        val result = StringBuilder()
        while (value > 0) {
            value--
            result.insert(0, 'a' + value % 26)
            value /= 26
        }
        return result.toString()
    }

    /** Wordt langer als het aantal cijfers niet volstaat. */
    fun number(index: Int, start: Int, digits: Int) = (start.toLong() + index).toString().padStart(digits, '0')

    private fun applyCase(case: LetterCase, text: String) = when (case) {
        LetterCase.Original -> text
        LetterCase.Lower -> text.lowercase()
        LetterCase.Upper -> text.uppercase()
    }

    private fun pattern(element: RenameElement): Pattern? {
        if (element.find.isEmpty()) return null
        val flags = if (element.ignoreCase) Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE else 0
        return runCatching {
            Pattern.compile(if (element.regex) element.find else Pattern.quote(element.find), flags)
        }.getOrNull()
    }

    /** Een reguliere expressie die niet klopt, of een vervanging die naar een onbestaande groep verwijst. */
    fun isInvalid(element: RenameElement): Boolean {
        if (element.kind != ElementKind.Substitution || !element.regex || element.find.isEmpty()) return false
        if (pattern(element) == null) return true
        return runCatching { Pattern.compile("(?:${element.find})|").matcher("").replaceFirst(element.replacement) }.isFailure
    }

    private fun substitute(element: RenameElement, pattern: Pattern?, text: String): String {
        val matcher = pattern?.matcher(text) ?: return text
        val replacement = if (element.regex) element.replacement else Matcher.quoteReplacement(element.replacement)
        return runCatching {
            if (element.replaceAll) matcher.replaceAll(replacement) else matcher.replaceFirst(replacement)
        }.getOrDefault(text)
    }

    /** Vervangt tekens die op een SD-kaart, op Windows of op een Mac niet mogen. */
    fun sanitize(name: String) = name.map { if (it in "/:<>\"\\|?*" || it.isISOControl()) '-' else it }.joinToString("")

    /** De nieuwe naam van elk bestand, en of de opnamedatum ontbrak. */
    fun newNames(
        items: List<RenameItem>,
        elements: List<RenameElement>,
        now: LocalDateTime = LocalDateTime.now(),
    ): List<Pair<String, Boolean>> {
        val patterns = elements.map { if (it.kind == ElementKind.Substitution) pattern(it) else null }
        return items.mapIndexed { index, item ->
            var base = ""
            var extension = item.extension
            var missed = false
            elements.forEachIndexed { position, element ->
                when (element.kind) {
                    ElementKind.Text -> base += element.text
                    ElementKind.NewExtension ->
                        extension = applyCase(element.letterCase, element.text.trim('.', ' ').ifEmpty { extension })
                    ElementKind.CurrentName -> base += applyCase(element.letterCase, item.baseName)
                    ElementKind.PreservedName -> base += applyCase(element.letterCase, item.preservedName ?: item.baseName)
                    ElementKind.SequenceNumber -> base += number(index, element.start, element.digits)
                    ElementKind.SequenceLetter -> base += applyCase(element.letterCase, letters(index, element.startLetter))
                    ElementKind.DateTime -> {
                        val modified = LocalDateTime.ofInstant(Instant.ofEpochMilli(item.modified), ZoneId.systemDefault())
                        val date = when (element.dateSource) {
                            DateSource.Taken -> item.taken ?: modified.also { missed = true }
                            DateSource.Modified -> modified
                            DateSource.Today -> now
                        }
                        base += DateTimeFormatter.ofPattern(element.dateFormat, Locale.ROOT).format(date)
                    }
                    ElementKind.Metadata -> base += item.metadata[element.field].orEmpty()
                    ElementKind.FolderName -> base += applyCase(element.letterCase, item.folder.substringAfterLast('/'))
                    ElementKind.Substitution -> when (element.source) {
                        SubstitutionSource.OriginalName -> base += substitute(element, patterns[position], item.baseName)
                        SubstitutionSource.NewName -> base = substitute(element, patterns[position], base)
                    }
                }
            }
            // Een punt vooraan zou het bestand verbergen.
            base = sanitize(base).trim().trimStart('.').trim()
            extension = sanitize(extension)
            val name = if (base.isEmpty()) "" else if (extension.isEmpty()) base else "$base.$extension"
            name to missed
        }
    }

    /** De opslag van Android maakt geen verschil tussen hoofdletters en kleine letters. */
    fun key(path: String) = path.lowercase()

    /** [existing] geeft de namen die al in een map staan. */
    fun plan(
        items: List<RenameItem>,
        elements: List<RenameElement>,
        now: LocalDateTime = LocalDateTime.now(),
        existing: (folder: String) -> Collection<String>,
    ): List<RenamePlanItem> {
        val names = newNames(items, elements, now)
        val targets = items.zip(names) { item, (name, _) -> if (name.isEmpty()) item.path else "${item.folder}/$name" }
        val counts = targets.filterIndexed { i, _ -> names[i].first.isNotEmpty() }.groupingBy(::key).eachCount()
        val freed = items.mapTo(HashSet()) { key(it.path) }
        val taken = items.map { it.folder }.distinct()
            .flatMapTo(HashSet()) { folder -> existing(folder).map { key("$folder/$it") } }
        return items.indices.map { i ->
            val (name, missed) = names[i]
            val target = key(targets[i])
            val problem = when {
                name.isEmpty() -> RenameProblem.EmptyName
                name.toByteArray().size > 255 -> RenameProblem.TooLong
                counts.getValue(target) > 1 -> RenameProblem.Duplicate
                target in taken && target !in freed -> RenameProblem.Exists
                missed -> RenameProblem.NoCaptureDate
                else -> null
            }
            RenamePlanItem(items[i].path, targets[i], problem)
        }
    }

    /**
     * Voert de hernoemingen uit. Staat een nieuwe naam nu nog op een ander bestand van dezelfde reeks,
     * dan krijgt dat bestand eerst een tijdelijke naam. Mislukt er iets, dan wordt alles teruggezet.
     *
     * [rename] krijgt het nummer van het paar, de huidige plaats en de nieuwe plaats, en mag nooit overschrijven.
     */
    fun execute(
        pairs: List<Pair<String, String>>,
        rename: (index: Int, from: String, to: String) -> Unit,
        onProgress: (Int) -> Unit = {},
    ) {
        val current = pairs.map { it.first }.toMutableList()

        fun step(index: Int, target: String) {
            rename(index, current[index], target)
            current[index] = target
        }

        fun rollBack(file: String, cause: Throwable): RenameFailure {
            val moved = pairs.indices.filter { current[it] != pairs[it].first }
            // Eerst alles opzij, zodat bestanden die van naam wisselden elkaar niet in de weg zitten.
            moved.filter { !isTemporary(current[it]) }.forEach { runCatching { step(it, temporary(pairs[it].first)) } }
            moved.forEach { runCatching { step(it, pairs[it].first) } }
            return RenameFailure(file, moved.filter { current[it] != pairs[it].first }.map { pairs[it].first to current[it] }, cause)
        }

        val wanted = pairs.mapTo(HashSet()) { key(it.second) }
        try {
            pairs.indices.filter { key(pairs[it].first) in wanted }.forEach { step(it, temporary(pairs[it].first)) }
            pairs.indices.forEach { index ->
                step(index, pairs[index].second)
                onProgress(index + 1)
            }
        } catch (error: Exception) {
            val failed = pairs.indices.firstOrNull { current[it] != pairs[it].second } ?: 0
            throw rollBack(pairs[failed].first, error)
        }
    }

    private fun isTemporary(path: String) = path.substringAfterLast('/').startsWith(TEMPORARY_PREFIX)

    private fun temporary(path: String): String {
        val name = path.substringAfterLast('/')
        val extension = name.substringAfterLast('.', "").let { if (it.isEmpty()) "" else ".$it" }
        return path.substringBeforeLast('/') + "/" + TEMPORARY_PREFIX + UUID.randomUUID() + extension
    }
}
