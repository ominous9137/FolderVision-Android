package app.foldervision.tablet

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/** Vraagt voor het delen welke gegevens er eerst uit moeten. */
@Composable
fun ShareDialog(model: BrowserViewModel) {
    val items = model.sharing ?: return
    var remove by remember { mutableStateOf(model.settings.shareRemoves) }
    val progress = model.shareProgress
    AlertDialog(
        onDismissRequest = model::cancelSharing,
        title = { Text(stringResource(R.string.share)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()).testTag("share")) {
                if (progress != null) {
                    Text(stringResource(R.string.share_busy, progress, items.size), Modifier.padding(bottom = 12.dp))
                    if (items.size == 1) LinearProgressIndicator(Modifier.fillMaxWidth())
                    else LinearProgressIndicator({ progress.toFloat() / items.size }, Modifier.fillMaxWidth())
                    return@Column
                }
                Text(stringResource(R.string.share_question), Modifier.padding(bottom = 8.dp))
                val everything = Personal.entries.toSet()
                Option(R.string.share_all, remove == everything, bold = true) { remove = if (it) everything else emptySet() }
                HorizontalDivider()
                Personal.entries.forEach { part ->
                    Option(part.title, part in remove) { remove = if (it) remove + part else remove - part }
                }
                Notes(items, remove)
            }
        },
        confirmButton = { TextButton({ model.share(remove) }, enabled = progress == null) { Text(stringResource(R.string.share)) } },
        dismissButton = { TextButton(model::cancelSharing) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun Notes(items: List<MediaItem>, remove: Set<Personal>) = Column(
    Modifier.padding(top = 12.dp), Arrangement.spacedBy(6.dp),
) {
    val notes = if (remove.isEmpty()) {
        listOf(R.string.share_nothing)
    } else {
        listOfNotNull(
            R.string.share_original,
            if (Personal.Date in remove) R.string.share_date_name else null,
            if (items.any { it.isVideo }) R.string.share_video else null,
            if (items.any(CleanCopy::isConverted)) R.string.share_converted else null,
        )
    }
    notes.forEach {
        Text(stringResource(it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun Option(label: Int, checked: Boolean, bold: Boolean = false, onChange: (Boolean) -> Unit) = Row(
    Modifier.fillMaxWidth().toggleable(checked, role = Role.Checkbox, onValueChange = onChange).heightIn(min = 48.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Checkbox(checked, onCheckedChange = null)
    Text(stringResource(label), Modifier.padding(start = 12.dp), fontWeight = if (bold) FontWeight.SemiBold else null)
}
