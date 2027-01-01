package app.foldervision.tablet

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import java.io.File

@Composable
fun FolderGrid(panes: PanesViewModel, model: BrowserViewModel, gridState: LazyGridState) {
    val contents = model.contents
    Column(Modifier.fillMaxSize()) {
        if (model.selection == null) FolderBar(panes, model) else SelectionBar(model)
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        if (model.searching && model.selection == null) SearchBar(model)
        if ((model.loading && model.includeSubfolders) || model.readingDates) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (contents == null) return@Column
        if (contents.folders.isEmpty() && contents.media.isEmpty() && contents.others.isEmpty()) {
            Empty(model, contents)
            return@Column
        }
        if (model.listView) {
            DetailList(model, contents, Modifier.weight(1f))
            return@Column
        }
        // Na het bladeren door foto's staat de laatst bekeken foto weer in beeld.
        LaunchedEffect(contents) {
            val index = contents.media.indexOfFirst { it.path == model.lastViewed }
            if (index < 0) return@LaunchedEffect
            val position = contents.folders.size + index
            if (gridState.layoutInfo.visibleItemsInfo.none { it.index == position }) gridState.scrollToItem(position)
        }
        val space = if (model.compact) 8.dp else 16.dp
        val yearsAgo = (model.filter.date as? DateFilter.SameDay)?.year
        LazyVerticalGrid(
            GridCells.Adaptive(model.thumbnailSize.dp),
            Modifier.fillMaxSize().testTag("grid"),
            gridState,
            contentPadding = PaddingValues(space),
            verticalArrangement = Arrangement.spacedBy(space),
            horizontalArrangement = Arrangement.spacedBy(space),
        ) {
            items(contents.folders, key = { it.path }, contentType = { "folder" }) { folder ->
                Tile(folder.name, onClick = { model.select(folder.path) }) {
                    Icon(
                        painterResource(R.drawable.ic_folder), null,
                        Modifier.fillMaxSize(0.6f), tint = Color(0xFF5AAEE3),
                    )
                }
            }
            items(contents.media, key = { it.path }, contentType = { "media" }) { item ->
                Tile(
                    item.name,
                    folder = item.day?.takeIf { yearsAgo != null }
                        ?.let { pluralStringResource(R.plurals.years_ago, yearsAgo!! - it.year, yearsAgo - it.year) } ?: item.folder,
                    highlighted = item.path == model.lastViewed,
                    checked = model.selection?.contains(item.path),
                    onLongClick = { model.startSelection(item.path) },
                    onClick = { model.tap(item.path) },
                ) {
                    AsyncImage(File(item.path), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                    if (item.isVideo) PlayBadge()
                    CheckMark(model.selection?.contains(item.path), Modifier.align(Alignment.TopStart).padding(8.dp))
                    RatingBadge(item.rating ?: 0, Modifier.align(Alignment.BottomStart).padding(6.dp))
                }
            }
            items(contents.others, key = { it.path }, contentType = { "other" }) { item ->
                Tile(item.name, folder = item.folder) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            painterResource(R.drawable.ic_file), null,
                            Modifier.size(44.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        val kind = File(item.name).extension.uppercase()
                        if (kind.length in 1..8) Text(kind, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

@Composable
private fun Tile(
    name: String,
    folder: String = "",
    highlighted: Boolean = false,
    checked: Boolean? = null,
    onLongClick: (() -> Unit)? = null,
    onClick: (() -> Unit)? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Column(
        Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (checked == true) colors.secondaryContainer else Color.Transparent)
            .then(if (onClick == null) Modifier else Modifier.combinedClickable(onClick = onClick, onLongClick = onLongClick))
            .semantics { if (checked != null) selected = checked },
    ) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(1.4f).clip(RoundedCornerShape(6.dp)).background(colors.surfaceContainerLow),
            Alignment.Center,
        ) { content() }
        Text(
            name,
            Modifier.fillMaxWidth().padding(6.dp),
            style = MaterialTheme.typography.bodySmall,
            color = if (highlighted) colors.primary else colors.onSurfaceVariant,
            fontWeight = if (highlighted) FontWeight.SemiBold else null,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.MiddleEllipsis,
        )
        if (folder.isNotEmpty()) SubfolderName(folder, Modifier.fillMaxWidth().padding(start = 6.dp, end = 6.dp, bottom = 6.dp), TextAlign.Center)
    }
}

/** Waar een bestand staat, als submappen mee getoond worden. */
@Composable
fun SubfolderName(folder: String, modifier: Modifier, align: TextAlign = TextAlign.Start) = Text(
    folder,
    modifier,
    style = MaterialTheme.typography.labelSmall,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    fontWeight = FontWeight.Normal,
    textAlign = align,
    maxLines = 1,
    overflow = TextOverflow.StartEllipsis,
)

@Composable
private fun Empty(model: BrowserViewModel, contents: FolderContents) = Column(
    Modifier.fillMaxSize().padding(24.dp),
    Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
    Alignment.CenterHorizontally,
) {
    val hidden = model.hiddenCount > 0
    val search = model.searching && model.filter.searching
    val text = when {
        model.onlyOthersHidden > 0 && !search -> null
        search && (model.loading || model.readingDates) -> R.string.searching
        model.filter.date is DateFilter.SameDay -> R.string.on_this_day_nothing
        search -> R.string.search_nothing
        hidden && model.filter.minimumRating > 0 && model.readingRatings -> R.string.reading_ratings
        hidden -> R.string.empty_filter
        contents.unseen == Unseen.NoAccess -> R.string.empty_folder
        contents.unseen == Unseen.Blocked -> R.string.folder_blocked
        contents.dotNames -> R.string.only_dot_names
        else -> R.string.no_files
    }
    Text(
        text?.let { stringResource(it) } ?: pluralStringResource(R.plurals.only_others, model.onlyOthersHidden, model.onlyOthersHidden),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
    )
    // Een map lijkt nooit leeg als we dat niet zeker weten.
    val unsure = contents.unseen == Unseen.NoAccess && model.filter.date !is DateFilter.SameDay && !model.loading
    if (unsure) {
        Text(
            stringResource(R.string.others_possible),
            Modifier.widthIn(max = 420.dp),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
    if (unsure || text == null) TextButton(model::toggleOthers) { Text(stringResource(R.string.show_others)) }
    if (search && !model.loading && !model.readingDates && model.canSearchEverywhere) {
        TextButton(model::searchEverywhere) { Text(stringResource(R.string.search_everywhere)) }
    }
    if (hidden && model.filter.active) TextButton({ model.changeFilter(model.filter.copy(kind = MediaKind.All, minimumRating = 0)) }) { Text(stringResource(R.string.filter_clear)) }
}

/** Het vinkje bij selecteren; null als je niet aan het selecteren bent. */
@Composable
fun CheckMark(checked: Boolean?, modifier: Modifier = Modifier) {
    if (checked == null) return
    val colors = MaterialTheme.colorScheme
    Box(
        modifier.size(26.dp)
            .background(if (checked) colors.primary else colors.surface.copy(alpha = 0.7f), CircleShape)
            .border(1.5.dp, if (checked) colors.primary else colors.onSurfaceVariant, CircleShape),
        Alignment.Center,
    ) {
        if (checked) Icon(painterResource(R.drawable.ic_check), null, Modifier.size(18.dp), tint = colors.onPrimary)
    }
}

@Composable
fun PlayBadge() = Icon(
    painterResource(R.drawable.ic_play),
    stringResource(R.string.video),
    Modifier.size(48.dp).background(Color.Black.copy(alpha = 0.45f), CircleShape).padding(8.dp),
    tint = Color.White,
)

@Composable
private fun FolderBar(panes: PanesViewModel, model: BrowserViewModel) {
    val path = model.selected
    ToolBar(
        Modifier.padding(end = 8.dp),
        start = {
            ToolButton(R.drawable.ic_sidebar, R.string.sidebar_toggle, onClick = model::toggleSidebar)
            ToolButton(R.drawable.ic_chevron_left, R.string.back, model.canGoBack, onClick = model::goBack)
            ToolButton(R.drawable.ic_chevron_right, R.string.forward, model.canGoForward, onClick = model::goForward)
            Column(Modifier.weight(1f).padding(horizontal = 4.dp)) {
                if (path != null) {
                    Breadcrumbs(model, path)
                    Counts(model)
                }
            }
        },
        tools = {
            if (path != null) {
                ToolButton(
                    R.drawable.ic_search, if (model.searching) R.string.search_close else R.string.search,
                    tint = if (model.searching) MaterialTheme.colorScheme.primary else null,
                ) { if (model.searching) model.closeSearch() else model.openSearch() }
                ToolButton(
                    R.drawable.ic_slideshow, R.string.slideshow, model.contents?.media?.isNotEmpty() == true,
                    onClick = model::startSlideshow,
                )
                FavoriteButton(model, path)
                FilterButton(model)
            }
            ToolButton(
                R.drawable.ic_select, R.string.select, model.contents?.media?.isNotEmpty() == true,
            ) { model.startSelection() }
            ToolButton(
                if (model.listView) R.drawable.ic_grid else R.drawable.ic_list,
                if (model.listView) R.string.show_grid else R.string.show_list,
                onClick = model::toggleListView,
            )
            if (!model.listView) {
                ToolButton(
                    R.drawable.ic_remove, R.string.smaller, model.thumbnailSize > thumbnailSizes.first(),
                ) { model.resizeThumbnails(-1) }
                ToolButton(
                    R.drawable.ic_add, R.string.bigger, model.thumbnailSize < thumbnailSizes.last(),
                ) { model.resizeThumbnails(1) }
            }
        },
        corner = {
            if (panes.split) {
                ToolButton(R.drawable.ic_close, R.string.split_close, !model.busy) { panes.closePane(model) }
            } else if (!model.compact) {
                ToolButton(R.drawable.ic_split, R.string.split_open, onClick = panes::openSecond)
            }
        },
        wideFrom = 780.dp,
    )
}

@Composable
private fun SelectionBar(model: BrowserViewModel) {
    val count = model.selection?.size ?: 0
    ToolBar(
        Modifier.background(MaterialTheme.colorScheme.secondaryContainer).padding(end = 12.dp),
        start = {
            ToolButton(R.drawable.ic_close, R.string.selection_stop, onClick = model::stopSelection)
            Text(
                pluralStringResource(R.plurals.selected, count, count),
                Modifier.weight(1f).padding(horizontal = 8.dp),
                fontWeight = FontWeight.SemiBold,
            )
        },
        tools = {
            val media = model.selectedMedia()
            if (media.any { it.canRate }) {
                // Enkel ingevuld als de hele selectie evenveel sterren heeft.
                RatingStars(media.filter { it.canRate }.map { it.rating ?: 0 }.distinct().singleOrNull() ?: 0, model::rateSelection)
            }
            ToolButton(R.drawable.ic_share, R.string.share, count > 0) { model.startSharing(media) }
            ToolButton(R.drawable.ic_delete, R.string.delete, count > 0 && !model.busy) { model.moveToTrash(media) }
            TextButton(model::toggleSelectAll) {
                Text(stringResource(if (count == model.contents?.media?.size) R.string.select_none else R.string.select_all))
            }
        },
        corner = {
            Button(model::startRename, enabled = count > 0 && !model.busy) { Text(stringResource(R.string.rename)) }
        },
        wideFrom = 780.dp,
    )
}

@Composable
private fun FavoriteButton(model: BrowserViewModel, path: String) {
    val favorite = model.isFavorite(path)
    ToolButton(
        if (favorite) R.drawable.ic_star else R.drawable.ic_star_border,
        if (favorite) R.string.favorite_remove else R.string.favorite_add,
        tint = if (favorite) starYellow else null,
    ) { model.toggleFavorite(path) }
}

@Composable
private fun Breadcrumbs(model: BrowserViewModel, path: String) {
    val scroll = rememberScrollState()
    // Bij een lang pad blijft het einde zichtbaar: de map waar je nu bent.
    LaunchedEffect(path, scroll.maxValue) { scroll.scrollTo(scroll.maxValue) }
    Row(Modifier.horizontalScroll(scroll), verticalAlignment = Alignment.CenterVertically) {
        val crumbs = model.breadcrumbs(path)
        crumbs.forEachIndexed { index, crumb ->
            if (index > 0) {
                Icon(
                    painterResource(R.drawable.ic_chevron_right), null,
                    Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                model.displayName(crumb),
                Modifier.clip(RoundedCornerShape(4.dp)).clickable { model.select(crumb) }.padding(4.dp),
                fontWeight = if (index == crumbs.lastIndex) FontWeight.SemiBold else null,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun Counts(model: BrowserViewModel) {
    val contents = model.contents
    val videos = contents?.media?.count { it.isVideo } ?: 0
    val photos = (contents?.media?.size ?: 0) - videos
    val others = contents?.others?.size ?: 0
    val text = listOfNotNull(
        if (photos > 0) pluralStringResource(R.plurals.photos, photos, photos) else null,
        if (videos > 0) pluralStringResource(R.plurals.videos, videos, videos) else null,
        if (others > 0) pluralStringResource(R.plurals.others, others, others) else null,
        if (model.hiddenCount > 0) stringResource(R.string.filter_hidden, model.hiddenCount) else null,
        when (contents?.unseen) {
            Unseen.NoAccess -> stringResource(R.string.others_unseen)
            Unseen.Blocked -> stringResource(R.string.partly_blocked)
            else -> null
        },
    ).joinToString(", ")
    if (text.isEmpty()) return
    Text(
        text,
        Modifier.padding(horizontal = 4.dp),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}
