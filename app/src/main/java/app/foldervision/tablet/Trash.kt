package app.foldervision.tablet

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.provider.MediaStore.Files.FileColumns
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import java.util.concurrent.TimeUnit

/** [expires] is het tijdstip waarop Android het bestand zelf wist. */
data class TrashedItem(val uri: Uri, val name: String, val isVideo: Boolean, val expires: Long)

fun interface TrashIndex {
    fun items(): List<TrashedItem>
}

private val trashedName = Regex("""^\.trashed-\d+-""")

/** Leest wat er in de prullenbak van Android zit, wat het eerst verdwijnt achteraan. */
class AndroidTrashIndex(private val context: Context) : TrashIndex {
    override fun items(): List<TrashedItem> = MediaStore.getExternalVolumeNames(context).flatMap(::items).sortedByDescending { it.expires }

    private fun items(volume: String): List<TrashedItem> {
        val columns = arrayOf(FileColumns._ID, FileColumns.MEDIA_TYPE, FileColumns.DISPLAY_NAME, FileColumns.DATE_EXPIRES)
        val query = Bundle().apply { putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_ONLY) }
        return context.contentResolver.query(MediaStore.Files.getContentUri(volume), columns, query, null)?.use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    val isVideo = cursor.getInt(1) == FileColumns.MEDIA_TYPE_VIDEO
                    if (!isVideo && cursor.getInt(1) != FileColumns.MEDIA_TYPE_IMAGE) continue
                    val collection = if (isVideo) MediaStore.Video.Media.getContentUri(volume) else MediaStore.Images.Media.getContentUri(volume)
                    val name = cursor.getString(2).orEmpty().replace(trashedName, "")
                    add(TrashedItem(ContentUris.withAppendedId(collection, cursor.getLong(0)), name, isVideo, cursor.getLong(3) * 1000))
                }
            }
        }.orEmpty()
    }
}

@Composable
fun TrashScreen(model: BrowserViewModel, items: List<TrashedItem>) {
    val chosen = model.trashSelection
    var asking by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        ToolBar(
            Modifier.padding(end = 8.dp),
            start = {
                ToolButton(R.drawable.ic_chevron_left, R.string.back, onClick = model::closeTrash)
                Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                    Text(stringResource(R.string.trash), fontWeight = FontWeight.SemiBold)
                    Text(
                        stringResource(R.string.trash_text),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            tools = {
                if (items.isNotEmpty()) {
                    TextButton(model::toggleAllTrashed) {
                        Text(stringResource(if (chosen.size == items.size) R.string.select_none else R.string.select_all))
                    }
                    TextButton(
                        { if (model.asksBeforeDelete) model.deleteTrashed() else asking = true },
                        enabled = chosen.isNotEmpty() && !model.busy,
                    ) { Text(stringResource(R.string.trash_delete)) }
                    TextButton(model::restoreTrashed, enabled = chosen.isNotEmpty() && !model.busy) {
                        Text(stringResource(R.string.trash_restore))
                    }
                }
            },
            corner = {},
        )
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        if (items.isEmpty()) {
            Box(Modifier.fillMaxSize(), Alignment.Center) {
                Text(stringResource(R.string.trash_empty), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            return@Column
        }
        LazyVerticalGrid(
            GridCells.Adaptive(model.thumbnailSize.dp),
            Modifier.fillMaxSize().testTag("trash"),
            contentPadding = PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(items, key = { it.uri.toString() }) { item ->
                Trashed(item, item.uri in chosen) { model.toggleTrashed(item.uri) }
            }
        }
    }
    if (asking) {
        AlertDialog(
            onDismissRequest = { asking = false },
            title = { Text(pluralStringResource(R.plurals.trash_delete_question, chosen.size, chosen.size)) },
            text = { Text(stringResource(R.string.trash_delete_text)) },
            confirmButton = { TextButton({ asking = false; model.deleteTrashed() }) { Text(stringResource(R.string.trash_delete)) } },
            dismissButton = { TextButton({ asking = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun Trashed(item: TrashedItem, checked: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val days = TimeUnit.MILLISECONDS.toDays(item.expires - System.currentTimeMillis()).coerceAtLeast(0).toInt()
    Column(
        Modifier.clip(RoundedCornerShape(8.dp))
            .background(if (checked) colors.secondaryContainer else Color.Transparent)
            .clickable(onClick = onClick)
            .semantics { selected = checked },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(1.4f).clip(RoundedCornerShape(6.dp)).background(colors.surfaceContainerLow),
            Alignment.Center,
        ) {
            AsyncImage(item.uri, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
            if (item.isVideo) PlayBadge()
            CheckMark(checked, Modifier.align(Alignment.TopStart).padding(8.dp))
        }
        Text(
            item.name,
            Modifier.padding(horizontal = 6.dp).padding(top = 6.dp),
            style = MaterialTheme.typography.bodySmall,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.MiddleEllipsis,
        )
        Text(
            pluralStringResource(R.plurals.days_left, days, days),
            Modifier.padding(bottom = 6.dp),
            style = MaterialTheme.typography.labelSmall,
            color = colors.onSurfaceVariant,
        )
    }
}
