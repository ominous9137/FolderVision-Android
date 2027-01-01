package app.foldervision.tablet

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import java.io.File
import java.text.DateFormat
import java.util.Date

private val leadingWidth = 76.dp
private val menuWidth = 48.dp

/** Eén regel per bestand, met kolommen. Passen ze niet, dan veeg je opzij. */
@Composable
fun DetailList(model: BrowserViewModel, contents: FolderContents, modifier: Modifier) {
    val columns = DetailColumn.entries.filter { it in model.columns }
    val listState = rememberLazyListState()
    val sideways = rememberScrollState()

    LaunchedEffect(contents) {
        val index = contents.media.indexOfFirst { it.path == model.lastViewed }
        if (index < 0) return@LaunchedEffect
        val position = contents.folders.size + index
        if (listState.layoutInfo.visibleItemsInfo.none { it.index == position }) listState.scrollToItem(position)
    }
    BoxWithConstraints(modifier) {
        val others = columns.filter { it != DetailColumn.Name }.sumOf { it.width }.dp
        val nameWidth = (maxWidth - leadingWidth - menuWidth - others).coerceAtLeast(DetailColumn.Name.width.dp)
        val rowWidth = leadingWidth + nameWidth + others + menuWidth
        Column(Modifier.fillMaxSize()) {
            Header(model, columns, nameWidth, rowWidth, sideways)
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Box(Modifier.weight(1f).horizontalScroll(sideways)) {
                LazyColumn(
                    Modifier.width(rowWidth).fillMaxHeight().testTag("list"),
                    listState,
                    contentPadding = PaddingValues(bottom = 72.dp),
                ) {
                    itemsIndexed(contents.folders, key = { _, it -> it.path }) { index, folder ->
                        ListRow(index, onClick = { model.select(folder.path) }) {
                            Box(Modifier.width(leadingWidth), Alignment.Center) {
                                Icon(painterResource(R.drawable.ic_folder), null, Modifier.size(32.dp), tint = Color(0xFF5AAEE3))
                            }
                            Cell(folder.name, nameWidth, main = true)
                        }
                    }
                    itemsIndexed(contents.media, key = { _, it -> it.path }) { index, item ->
                        val checked = model.selection?.contains(item.path)
                        ListRow(
                            contents.folders.size + index,
                            checked = checked,
                            onLongClick = { model.startSelection(item.path) },
                            onClick = { model.tap(item.path) },
                        ) {
                            Thumbnail(item, checked)
                            Cells(item, columns, nameWidth, highlighted = item.path == model.lastViewed)
                        }
                    }
                    itemsIndexed(contents.others, key = { _, it -> it.path }) { index, item ->
                        ListRow(contents.folders.size + contents.media.size + index) {
                            Box(Modifier.width(leadingWidth), Alignment.Center) {
                                Icon(painterResource(R.drawable.ic_file), null, Modifier.size(32.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Cells(item, columns, nameWidth)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Cells(item: MediaItem, columns: List<DetailColumn>, nameWidth: Dp, highlighted: Boolean = false) = columns.forEach { column ->
    if (column == DetailColumn.Name) {
        Column(Modifier.width(nameWidth)) {
            Cell(item.name, nameWidth, main = true, highlighted = highlighted)
            if (item.folder.isNotEmpty()) SubfolderName(item.folder, Modifier.padding(horizontal = 8.dp))
        }
    } else if (column == DetailColumn.Rating) {
        Box(Modifier.width(column.width.dp).padding(horizontal = 8.dp)) { SmallStars(item.rating ?: 0) }
    } else {
        Cell(cellText(item, column), column.width.dp, numeric = column.numeric)
    }
}

@Composable
private fun Header(model: BrowserViewModel, columns: List<DetailColumn>, nameWidth: Dp, rowWidth: Dp, sideways: ScrollState) {
    Row(Modifier.fillMaxWidth().height(44.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).horizontalScroll(sideways)) {
            Row(Modifier.width(rowWidth - menuWidth).padding(start = leadingWidth)) {
                columns.forEach { column ->
                    HeaderCell(column, model.sortOrder, if (column == DetailColumn.Name) nameWidth else column.width.dp) {
                        model.sortBy(column)
                    }
                }
            }
        }
        ColumnMenu(model)
    }
}

@Composable
private fun HeaderCell(column: DetailColumn, order: SortOrder, width: Dp, onClick: () -> Unit) {
    val active = order.column == column
    Row(
        Modifier.width(width).height(44.dp).clickable(onClick = onClick).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = if (column.numeric) Arrangement.End else Arrangement.Start,
    ) {
        Text(
            stringResource(column.title),
            Modifier.weight(1f, fill = false),
            style = MaterialTheme.typography.labelLarge,
            color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (active) {
            Icon(
                painterResource(if (order.descending) R.drawable.ic_expand_more else R.drawable.ic_expand_less),
                stringResource(if (order.descending) R.string.sorted_descending else R.string.sorted_ascending),
                Modifier.size(18.dp),
                tint = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

@Composable
private fun ColumnMenu(model: BrowserViewModel) {
    var open by remember { mutableStateOf(false) }
    Box(Modifier.width(menuWidth)) {
        ToolButton(R.drawable.ic_columns, R.string.choose_columns) { open = true }
        // Blijft open, zodat je meteen meerdere kolommen kunt kiezen.
        DropdownMenu(open, { open = false }) {
            DetailColumn.entries.filter { it != DetailColumn.Name }.forEach { column ->
                DropdownMenuItem(
                    text = { Text(stringResource(column.title)) },
                    leadingIcon = { Checkbox(column in model.columns, onCheckedChange = null) },
                    onClick = { model.toggleColumn(column) },
                )
            }
        }
    }
}

@Composable
private fun ListRow(
    index: Int,
    checked: Boolean? = null,
    onLongClick: (() -> Unit)? = null,
    onClick: (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val color = when {
        checked == true -> colors.secondaryContainer
        index % 2 == 1 -> colors.surfaceContainerLow
        else -> Color.Transparent
    }
    Row(
        Modifier.fillMaxWidth().height(52.dp).background(color)
            .then(if (onClick == null) Modifier else Modifier.combinedClickable(onClick = onClick, onLongClick = onLongClick))
            .semantics { if (checked != null) selected = checked },
        verticalAlignment = Alignment.CenterVertically,
    ) { content() }
}

@Composable
private fun Thumbnail(item: MediaItem, checked: Boolean?) = Box(Modifier.width(leadingWidth), Alignment.Center) {
    AsyncImage(File(item.path), null, Modifier.size(60.dp, 42.dp), contentScale = ContentScale.Fit)
    if (checked != null) {
        CheckMark(checked)
    } else if (item.isVideo) {
        Icon(
            painterResource(R.drawable.ic_play), stringResource(R.string.video),
            Modifier.size(22.dp).background(Color.Black.copy(alpha = 0.45f), CircleShape).padding(4.dp), tint = Color.White,
        )
    }
}

@Composable
private fun Cell(text: String, width: Dp, main: Boolean = false, numeric: Boolean = false, highlighted: Boolean = false) {
    val colors = MaterialTheme.colorScheme
    Text(
        text,
        Modifier.width(width).padding(horizontal = 8.dp),
        style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
        color = if (highlighted) colors.primary else if (main) colors.onSurface else colors.onSurfaceVariant,
        fontWeight = if (highlighted) FontWeight.SemiBold else null,
        textAlign = if (numeric) TextAlign.End else TextAlign.Start,
        maxLines = 1,
        overflow = if (main) TextOverflow.MiddleEllipsis else TextOverflow.Ellipsis,
    )
}

@Composable
private fun cellText(item: MediaItem, column: DetailColumn): String {
    val details = item.details ?: return ""
    fun date(time: Long) =
        if (time <= 0) "" else DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(time))
    return when (column) {
        DetailColumn.Name, DetailColumn.Rating -> ""
        DetailColumn.Modified -> date(details.modified)
        DetailColumn.Added -> date(details.added)
        DetailColumn.Size -> android.text.format.Formatter.formatShortFileSize(LocalContext.current, details.size)
        DetailColumn.Duration -> if (item.isVideo) DetailFormat.duration(details.durationMs) else ""
        DetailColumn.Dimensions -> DetailFormat.dimensions(details.width, details.height)
        DetailColumn.Resolution -> DetailFormat.resolution(details.width, details.height, item.isVideo)
        DetailColumn.Ratio -> DetailFormat.ratio(details.width, details.height)
        DetailColumn.Kind -> item.name.substringAfterLast('.', "").uppercase()
    }
}
