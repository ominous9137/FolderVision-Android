package app.foldervision.tablet

import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp

private val folderBlue = Color(0xFF5AAEE3)
val starYellow = Color(0xFFE5A100)

@Composable
fun Sidebar(model: BrowserViewModel, modifier: Modifier) {
    Column(modifier) {
        SidebarAction(R.drawable.ic_calendar, R.string.on_this_day, model::showOnThisDay)
        SidebarAction(R.drawable.ic_delete, R.string.trash, model::openTrash)
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Favorites(model)
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            SectionTitle(R.string.folders, Modifier.weight(1f))
            if (model.root != null) {
                TextButton(model::clearRoot) { Text(stringResource(R.string.all_folders)) }
            }
        }
        FolderTree(model, Modifier.weight(1f))
    }
}

@Composable
private fun SidebarAction(icon: Int, label: Int, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 48.dp).padding(horizontal = 18.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Icon(painterResource(icon), null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    Text(stringResource(label), Modifier.padding(start = 12.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable
private fun Favorites(model: BrowserViewModel) {
    SectionTitle(R.string.favorites, Modifier.padding(top = 14.dp, bottom = 6.dp))
    if (model.favorites.isEmpty()) {
        Text(
            stringResource(R.string.favorites_empty),
            Modifier.padding(start = 16.dp, end = 12.dp, bottom = 14.dp),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        return
    }
    // Bij veel favorieten schuift dit vak, zodat de mappenboom altijd plaats houdt.
    val names = model.favorites.map(model::displayName)
    SidewaysList(names.map { it to 30 }, Modifier.heightIn(max = 260.dp).padding(bottom = 8.dp)) { sideways ->
        LazyColumn(sideways.modifier.testTag("favorites")) {
            itemsIndexed(model.favorites, key = { _, it -> it }) { index, path ->
                FolderRow(
                    model = model,
                    path = path,
                    name = names[index],
                    highlighted = path == model.root,
                    favorite = true,
                    onClick = { model.pick(path, asRoot = true) },
                    hidden = sideways.hidden,
                ) {
                    Icon(painterResource(R.drawable.ic_star), null, Modifier.size(22.dp), tint = starYellow)
                }
            }
        }
    }
}

@Composable
private fun FolderTree(model: BrowserViewModel, modifier: Modifier) {
    val rows = model.tree
    val listState = rememberLazyListState()

    // Schuif enkel mee als de gekozen map buiten beeld staat.
    LaunchedEffect(model.selected, rows.size) {
        val index = rows.indexOfFirst { it.folder.path == model.selected }
        val layout = listState.layoutInfo
        val inView = layout.visibleItemsInfo.any {
            it.index == index && it.offset >= 0 && it.offset + it.size <= layout.viewportEndOffset
        }
        if (index >= 0 && !inView) {
            listState.animateScrollToItem((index - 2).coerceAtLeast(0))
        }
    }
    SidewaysList(rows.map { it.folder.name to it.depth * 18 + 58 }, modifier.fillMaxWidth()) { sideways ->
        LazyColumn(sideways.modifier.fillMaxHeight().testTag("tree"), listState) {
            items(rows, key = { it.folder.path }) { row ->
                val path = row.folder.path
                FolderRow(
                    model = model,
                    path = path,
                    name = row.folder.name,
                    highlighted = path == model.selected,
                    favorite = false,
                    indent = row.depth * 18,
                    onClick = { model.pick(path) },
                    hidden = sideways.hidden,
                ) {
                    if (row.folder.hasChildren) {
                        IconButton({ model.toggleExpanded(path) }, Modifier.size(36.dp)) {
                            Icon(
                                painterResource(if (row.expanded) R.drawable.ic_expand_more else R.drawable.ic_chevron_right),
                                stringResource(if (row.expanded) R.string.collapse else R.string.expand),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    } else {
                        Spacer(Modifier.width(36.dp))
                    }
                    Icon(painterResource(R.drawable.ic_folder), null, Modifier.size(22.dp), tint = folderBlue)
                }
            }
        }
    }
}

private class Sideways(val modifier: Modifier, val hidden: () -> Int)

/**
 * Een lijst die je opzij kunt schuiven als er namen niet in passen. [names] zijn alle namen, met de ruimte
 * in dp die ervoor staat. [Sideways.hidden] zegt hoeveel pixels er rechts nog buiten beeld vallen.
 */
@Composable
private fun SidewaysList(names: List<Pair<String, Int>>, modifier: Modifier, list: @Composable (Sideways) -> Unit) {
    val measurer = rememberTextMeasurer(cacheSize = 0)
    val style = LocalTextStyle.current
    val density = LocalDensity.current
    val needed = remember(names, style, density) {
        with(density) { names.maxOfOrNull { (name, before) -> measurer.measure(name, style, maxLines = 1).size.width.toDp() + before.dp } ?: 0.dp }
    }
    val scroll = rememberScrollState()
    BoxWithConstraints(modifier) {
        // Rond de naam: de marges van de rij, en plaats voor de knop met opties.
        val width = maxOf(maxWidth, needed + 86.dp)
        val extra = with(density) { (width - maxWidth).roundToPx() }
        Box(Modifier.horizontalScroll(scroll)) {
            list(Sideways(Modifier.width(width)) { (extra - scroll.value).coerceAtLeast(0) })
        }
    }
}

@Composable
private fun FolderRow(
    model: BrowserViewModel,
    path: String,
    name: String,
    highlighted: Boolean,
    favorite: Boolean,
    onClick: () -> Unit,
    hidden: () -> Int,
    indent: Int = 8,
    leading: @Composable () -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    Surface(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 1.dp),
        shape = RoundedCornerShape(8.dp),
        color = if (highlighted) colors.secondaryContainer else Color.Transparent,
        contentColor = if (highlighted) colors.onSecondaryContainer else colors.onSurface,
    ) {
        Row(
            Modifier
                .combinedClickable(onClick = onClick, onLongClick = { menuOpen = true })
                .heightIn(min = 44.dp)
                .padding(start = indent.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            leading()
            Text(name, Modifier.weight(1f).padding(horizontal = 10.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
            // De knop blijft in beeld, ook als de rij breder is dan de kolom. De naam verdwijnt eronder, tot aan de rand.
            val cover = if (highlighted) colors.secondaryContainer else Color.Transparent
            Box(
                Modifier.offset { IntOffset(-hidden(), 0) }
                    .drawBehind { drawRect(cover, size = Size(size.width + 8.dp.toPx(), size.height)) },
            ) {
                if (highlighted) ToolButton(R.drawable.ic_more, R.string.folder_menu) { menuOpen = true }
                FolderMenu(model, path, favorite, menuOpen) { menuOpen = false }
            }
        }
    }
}

@Composable
private fun FolderMenu(
    model: BrowserViewModel,
    path: String,
    favorite: Boolean,
    open: Boolean,
    onDismiss: () -> Unit,
) = DropdownMenu(open, onDismiss) {
    @Composable
    fun item(label: Int, action: () -> Unit) = DropdownMenuItem(
        text = { Text(stringResource(label)) },
        onClick = { onDismiss(); action() },
    )
    if (path != model.root) item(R.string.set_root) { model.useAsRoot(path) }
    item(if (model.isFavorite(path)) R.string.favorite_remove else R.string.favorite_add) {
        model.toggleFavorite(path)
    }
    if (favorite && path != model.favorites.first()) item(R.string.move_up) { model.moveFavorite(path, -1) }
    if (favorite && path != model.favorites.last()) item(R.string.move_down) { model.moveFavorite(path, 1) }
}

@Composable
private fun SectionTitle(text: Int, modifier: Modifier) = Text(
    stringResource(text),
    modifier.padding(horizontal = 16.dp),
    style = MaterialTheme.typography.titleSmall,
    fontWeight = FontWeight.SemiBold,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
)
