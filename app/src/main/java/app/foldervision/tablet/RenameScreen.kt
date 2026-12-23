package app.foldervision.tablet

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Het hernoemvenster: links de opbouw van de naam, rechts het voorbeeld. */
@Composable
fun RenameScreen(model: BrowserViewModel, session: RenameSession) {
    DisposableEffect(session) { onDispose { session.close() } }
    Surface(Modifier.fillMaxSize().testTag("rename")) {
        Column(Modifier.fillMaxSize().imePadding()) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(end = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ToolButton(R.drawable.ic_close, R.string.close, !model.busy, onClick = model::cancelRename)
                Text(
                    pluralStringResource(R.plurals.rename_title, session.media.size, session.media.size),
                    Modifier.weight(1f).padding(horizontal = 8.dp),
                    fontWeight = FontWeight.SemiBold,
                )
                Presets(session)
                Button(model::performRename, Modifier.padding(start = 8.dp), enabled = session.ready && !model.busy) {
                    Text(stringResource(if (model.busy) R.string.renaming else R.string.rename))
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            BoxWithConstraints(Modifier.weight(1f)) {
                if (maxWidth >= 760.dp) {
                    Row {
                        Elements(session, Modifier.weight(1.1f).fillMaxHeight())
                        VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        Preview(session, Modifier.weight(1f).fillMaxHeight())
                    }
                } else {
                    Column {
                        Elements(session, Modifier.weight(1.2f).fillMaxWidth())
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        Preview(session, Modifier.weight(1f).fillMaxWidth())
                    }
                }
            }
        }
    }
}

@Composable
private fun Elements(session: RenameSession, modifier: Modifier) = Column(
    modifier.verticalScroll(rememberScrollState()).padding(16.dp),
    verticalArrangement = Arrangement.spacedBy(10.dp),
) {
    val elements = session.settings.elements
    elements.forEachIndexed { index, element ->
        Surface(shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
            Column(Modifier.fillMaxWidth().padding(start = 12.dp, top = 4.dp, end = 4.dp, bottom = 10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Choice(ElementKind.entries, element.kind, { stringResource(it.title) }) {
                        session.changeElement(index, RenameElement(it))
                    }
                    Box(Modifier.weight(1f))
                    ToolButton(R.drawable.ic_expand_less, R.string.move_up, index > 0) { session.moveElement(index, -1) }
                    ToolButton(R.drawable.ic_expand_more, R.string.move_down, index < elements.lastIndex) { session.moveElement(index, 1) }
                    ToolButton(R.drawable.ic_add, R.string.element_add) { session.addElement(index + 1) }
                    ToolButton(R.drawable.ic_remove, R.string.element_remove, elements.size > 1) { session.removeElement(index) }
                }
                FlowRow(
                    Modifier.padding(end = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    ElementFields(element) { session.changeElement(index, it) }
                }
            }
        }
    }
    Check(session.settings.preserveName, R.string.preserve_name) {
        session.update(session.settings.copy(preserveName = it))
    }
}

@Composable
private fun ElementFields(element: RenameElement, onChange: (RenameElement) -> Unit) {
    @Composable
    fun case(options: List<LetterCase> = LetterCase.entries) =
        Choice(options, element.letterCase.takeIf { it in options } ?: options.first(), { stringResource(it.title) }) {
            onChange(element.copy(letterCase = it))
        }

    when (element.kind) {
        ElementKind.Text -> Field(element.text, R.string.element_text, 300) { onChange(element.copy(text = it)) }
        ElementKind.NewExtension -> {
            Field(element.text, R.string.extension, 150) { onChange(element.copy(text = it)) }
            case()
        }
        ElementKind.CurrentName, ElementKind.PreservedName, ElementKind.FolderName -> case()
        ElementKind.SequenceNumber -> {
            NumberField(element.start) { onChange(element.copy(start = it)) }
            Choice((1..6).toList(), element.digits, { digits ->
                pluralStringResource(R.plurals.digits, digits, digits, RenameEngine.number(0, 1, digits))
            }) { onChange(element.copy(digits = it)) }
        }
        ElementKind.SequenceLetter -> {
            Field(element.startLetter, R.string.start_at, 110) { onChange(element.copy(startLetter = it)) }
            case(listOf(LetterCase.Lower, LetterCase.Upper))
        }
        ElementKind.DateTime -> {
            Choice(DateSource.entries, element.dateSource, { stringResource(it.title) }) { onChange(element.copy(dateSource = it)) }
            val now = remember { LocalDateTime.now() }
            Choice(dateFormats, element.dateFormat, { formatLabel(it, now) }) { onChange(element.copy(dateFormat = it)) }
        }
        ElementKind.Metadata ->
            Choice(MetadataField.entries, element.field, { stringResource(it.title) }) { onChange(element.copy(field = it)) }
        ElementKind.Substitution -> {
            Choice(SubstitutionSource.entries, element.source, { stringResource(it.title) }) { onChange(element.copy(source = it)) }
            Field(element.find, R.string.find, 180) { onChange(element.copy(find = it)) }
            Field(element.replacement, R.string.replace_with, 180) { onChange(element.copy(replacement = it)) }
            Check(element.replaceAll, R.string.replace_all) { onChange(element.copy(replaceAll = it)) }
            Check(element.ignoreCase, R.string.ignore_case) { onChange(element.copy(ignoreCase = it)) }
            Check(element.regex, R.string.regex) { onChange(element.copy(regex = it)) }
        }
    }
}

/** De datumnotatie in het Nederlands, met een voorbeeld: jjjjMMdd (20261222). */
private fun formatLabel(format: String, now: LocalDateTime): String {
    val dutch = format.replace('y', 'j').replace('H', 'u')
    return "$dutch  (${DateTimeFormatter.ofPattern(format, Locale.ROOT).format(now)})"
}

@Composable
private fun Preview(session: RenameSession, modifier: Modifier) = Column(modifier) {
    val colors = MaterialTheme.colorScheme
    val (message, warning) = when {
        session.invalidRegex -> stringResource(R.string.regex_invalid) to true
        session.reading -> stringResource(R.string.reading_metadata) to false
        session.blocked > 0 -> pluralStringResource(R.plurals.names_blocked, session.blocked, session.blocked) to true
        else -> stringResource(R.string.preview) to false
    }
    Text(
        message,
        Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
        style = MaterialTheme.typography.titleSmall,
        color = if (warning) colors.error else colors.onSurfaceVariant,
    )
    LazyColumn(Modifier.fillMaxSize().testTag("preview")) {
        items(session.plan, key = { it.source }) { entry ->
            val blocking = entry.problem?.blocking == true
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 7.dp)) {
                Text(entry.oldName, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                if (entry.problem != RenameProblem.EmptyName) {
                    Text(entry.newName, color = if (blocking) colors.error else colors.onSurface, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                }
                entry.problem?.let {
                    Text(
                        stringResource(it.title),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (blocking) colors.error else colors.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun Presets(session: RenameSession) {
    var open by remember { mutableStateOf(false) }
    var naming by remember { mutableStateOf(false) }
    Box {
        TextButton({ open = true }) {
            Text(session.preset?.name ?: stringResource(R.string.presets))
            Icon(painterResource(R.drawable.ic_expand_more), null)
        }
        DropdownMenu(open, { open = false }) {
            session.presets.forEach { preset ->
                DropdownMenuItem(
                    text = { Text(preset.name) },
                    onClick = { open = false; session.update(preset.settings) },
                    trailingIcon = {
                        ToolButton(R.drawable.ic_close, R.string.preset_delete) { session.deletePreset(preset) }
                    },
                )
            }
            if (session.presets.isNotEmpty()) HorizontalDivider()
            DropdownMenuItem(text = { Text(stringResource(R.string.preset_save)) }, onClick = { open = false; naming = true })
        }
    }
    if (naming) {
        var name by remember { mutableStateOf(session.preset?.name.orEmpty()) }
        AlertDialog(
            onDismissRequest = { naming = false },
            title = { Text(stringResource(R.string.preset_save)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Field(name, R.string.preset_name, 280) { name = it }
                    Text(stringResource(R.string.preset_hint))
                }
            },
            confirmButton = {
                TextButton({ session.savePreset(name.trim()); naming = false }, enabled = name.isNotBlank()) {
                    Text(stringResource(R.string.save))
                }
            },
            dismissButton = { TextButton({ naming = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

/** Na het hernoemen: melden wat er gebeurde, en de kans om terug te gaan. */
@Composable
fun UndoBar(model: BrowserViewModel, modifier: Modifier) {
    val count = model.lastRename.size
    if (count == 0 || model.renaming != null) return
    val colors = MaterialTheme.colorScheme
    Surface(modifier.padding(16.dp), RoundedCornerShape(12.dp), colors.inverseSurface, colors.inverseOnSurface) {
        Row(Modifier.padding(start = 20.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(pluralStringResource(R.plurals.renamed, count, count))
            TextButton(model::undoRename, Modifier.padding(start = 8.dp), enabled = !model.busy) {
                Text(stringResource(R.string.undo), color = colors.inversePrimary)
            }
            ToolButton(R.drawable.ic_close, R.string.close, onClick = model::dismissUndo)
        }
    }
}

@Composable
fun FailureDialog(model: BrowserViewModel) {
    val failure = model.renameFailure ?: return
    AlertDialog(
        onDismissRequest = model::dismissFailure,
        title = { Text(stringResource(R.string.rename_failed)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.rename_failed_file, failure.file.substringAfterLast('/')))
                if (failure.stranded.isEmpty()) {
                    Text(stringResource(R.string.rename_restored))
                } else {
                    Text(stringResource(R.string.rename_stranded))
                    failure.stranded.forEach { (original, current) ->
                        Text("${current.substringAfterLast('/')} (${original.substringAfterLast('/')})")
                    }
                }
            }
        },
        confirmButton = { TextButton(model::dismissFailure) { Text(stringResource(R.string.ok)) } },
    )
}

// Bouwstenen

@Composable
private fun <T> Choice(options: List<T>, selected: T, label: @Composable (T) -> String, onSelect: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedButton({ open = true }, shape = RoundedCornerShape(8.dp)) {
            Text(label(selected), maxLines = 1)
            Icon(painterResource(R.drawable.ic_expand_more), null, Modifier.padding(start = 4.dp))
        }
        DropdownMenu(open, { open = false }) {
            options.forEach { option ->
                DropdownMenuItem(text = { Text(label(option)) }, onClick = { open = false; if (option != selected) onSelect(option) })
            }
        }
    }
}

@Composable
private fun Field(value: String, label: Int, width: Int, onChange: (String) -> Unit) = OutlinedTextField(
    value, onChange, Modifier.width(width.dp), label = { Text(stringResource(label), maxLines = 1) }, singleLine = true,
)

@Composable
private fun NumberField(value: Int, onChange: (Int) -> Unit) {
    // Eigen tekst, zodat het veld even leeg mag zijn tijdens het typen.
    var text by remember { mutableStateOf(value.toString()) }
    if ((text.toIntOrNull() ?: 1) != value) text = value.toString()
    OutlinedTextField(
        text,
        { typed ->
            text = typed.filter(Char::isDigit).take(9)
            onChange(text.toIntOrNull() ?: 1)
        },
        Modifier.width(130.dp),
        label = { Text(stringResource(R.string.start_at)) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
    )
}

@Composable
private fun Check(checked: Boolean, label: Int, onChange: (Boolean) -> Unit) = Row(
    Modifier.toggleable(checked, role = Role.Checkbox, onValueChange = onChange).heightIn(min = 44.dp).padding(end = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Checkbox(checked, onCheckedChange = null)
    Text(stringResource(label), Modifier.padding(start = 8.dp))
}

private val ElementKind.title
    get() = when (this) {
        ElementKind.Text -> R.string.element_text
        ElementKind.NewExtension -> R.string.element_extension
        ElementKind.CurrentName -> R.string.element_current_name
        ElementKind.PreservedName -> R.string.element_preserved_name
        ElementKind.SequenceNumber -> R.string.element_number
        ElementKind.SequenceLetter -> R.string.element_letter
        ElementKind.DateTime -> R.string.element_date
        ElementKind.Metadata -> R.string.element_metadata
        ElementKind.FolderName -> R.string.element_folder
        ElementKind.Substitution -> R.string.element_substitution
    }

private val LetterCase.title
    get() = when (this) {
        LetterCase.Original -> R.string.case_original
        LetterCase.Lower -> R.string.case_lower
        LetterCase.Upper -> R.string.case_upper
    }

private val DateSource.title
    get() = when (this) {
        DateSource.Taken -> R.string.date_taken
        DateSource.Modified -> R.string.date_modified
        DateSource.Today -> R.string.date_today
    }

private val MetadataField.title
    get() = when (this) {
        MetadataField.CameraMake -> R.string.field_make
        MetadataField.CameraModel -> R.string.field_model
        MetadataField.Lens -> R.string.field_lens
        MetadataField.Iso -> R.string.field_iso
        MetadataField.Aperture -> R.string.field_aperture
        MetadataField.ShutterSpeed -> R.string.field_shutter
        MetadataField.FocalLength -> R.string.field_focal_length
        MetadataField.Width -> R.string.field_width
        MetadataField.Height -> R.string.field_height
    }

private val SubstitutionSource.title
    get() = when (this) {
        SubstitutionSource.OriginalName -> R.string.source_original
        SubstitutionSource.NewName -> R.string.source_new
    }

private val RenameProblem.title
    get() = when (this) {
        RenameProblem.EmptyName -> R.string.problem_empty
        RenameProblem.TooLong -> R.string.problem_long
        RenameProblem.Duplicate -> R.string.problem_duplicate
        RenameProblem.Exists -> R.string.problem_exists
        RenameProblem.NoCaptureDate -> R.string.problem_no_date
    }
