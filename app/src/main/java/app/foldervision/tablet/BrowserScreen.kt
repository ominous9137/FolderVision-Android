package app.foldervision.tablet

import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import kotlin.math.roundToInt

private const val MIN_SIDEBAR = 200f
private val PANE_DIVIDER = 12.dp

/** Smaller dan dit staan de mappen en de foto's niet naast elkaar, zoals op een telefoon. */
private val COMPACT_WIDTH = 520.dp

/** Aan welke kanten een venster de rand van het scherm raakt. */
private data class Edges(val start: Boolean = true, val top: Boolean = true, val end: Boolean = true, val bottom: Boolean = true) {
    val sides
        get() = listOfNotNull(
            WindowInsetsSides.Start.takeIf { start },
            WindowInsetsSides.Top.takeIf { top },
            WindowInsetsSides.End.takeIf { end },
            WindowInsetsSides.Bottom.takeIf { bottom },
        ).reduceOrNull { a, b -> a + b }
}

@Composable
private fun Modifier.edgePadding(edges: Edges) =
    edges.sides?.let { windowInsetsPadding(WindowInsets.safeDrawing.only(it)) } ?: this

@Composable
fun BrowserScreen(panes: PanesViewModel) {
    val shown = panes.panes
    val fullscreen = shown.firstOrNull { it.fullscreen }
    // De terugknop werkt in het venster waar je bezig was, en anders in het andere.
    val back = fullscreen ?: (listOf(panes.active) + shown).firstOrNull { it.handlesBack }
    BackHandler(enabled = back != null) { back?.back() }
    HideSystemBars(fullscreen != null)

    // Het toetsenbord verkleint beide vensters samen.
    BoxWithConstraints(Modifier.fillMaxSize().imePadding()) {
        val sideBySide = maxWidth >= maxHeight
        val length = if (sideBySide) maxWidth else maxHeight
        SplitLayout(sideBySide, panes.splitFraction, fullscreen?.let(shown::indexOf)) {
            shown.forEachIndexed { index, pane ->
                key(pane) {
                    val edges = when {
                        shown.size == 1 -> Edges()
                        sideBySide -> Edges(start = index == 0, end = index == 1)
                        else -> Edges(top = index == 0, bottom = index == 1)
                    }
                    Pane(
                        panes, pane, edges,
                        visible = fullscreen == null || fullscreen == pane,
                        Modifier.testTag("pane$index").pointerInput(pane) {
                            awaitEachGesture {
                                awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                                panes.activate(pane)
                            }
                        },
                    )
                }
            }
            if (shown.size > 1) {
                PaneDivider(
                    sideBySide,
                    onDrag = { panes.resizeSplit((panes.splitFraction + it / length.value).coerceIn(0.25f, 0.75f)) },
                    onDragStopped = panes::saveSplit,
                )
            }
        }
    }
}

/**
 * Zet twee vensters naast of onder elkaar, met de scheidingslijn ertussen. Bij draaien of volledig scherm
 * blijven beide bestaan, zodat je plaats in de map en een open foto bewaard blijven.
 */
@Composable
private fun SplitLayout(sideBySide: Boolean, fraction: Float, fullscreen: Int?, content: @Composable () -> Unit) =
    Layout(content, Modifier.fillMaxSize()) { measurables, constraints ->
        val width = constraints.maxWidth
        val height = constraints.maxHeight
        if (measurables.size == 1) {
            val only = measurables.single().measure(constraints)
            return@Layout layout(width, height) { only.place(0, 0) }
        }
        val length = if (sideBySide) width else height
        val line = PANE_DIVIDER.roundToPx()
        val first = ((length - line) * fraction).roundToInt()
        fun part(size: Int) = if (sideBySide) Constraints.fixed(size, height) else Constraints.fixed(width, size)
        val sizes = listOf(first, length - line - first, line)
        val placed = measurables.mapIndexed { index, it ->
            it.measure(if (index == fullscreen) Constraints.fixed(width, height) else part(sizes[index]))
        }
        layout(width, height) {
            if (fullscreen != null) {
                placed[fullscreen].place(0, 0)
            } else {
                listOf(0, first + line, first).forEachIndexed { index, start ->
                    if (sideBySide) placed[index].place(start, 0) else placed[index].place(0, start)
                }
            }
        }
    }

/** Eén venster: links de mappen, rechts de miniaturen of de open foto. */
@Composable
private fun Pane(panes: PanesViewModel, model: BrowserViewModel, edges: Edges, visible: Boolean, modifier: Modifier) =
    BoxWithConstraints(modifier.fillMaxSize()) {
        val compact = maxWidth < COMPACT_WIDTH
        SideEffect { model.layOut(compact) }
        // De positie in de miniaturen blijft bewaard terwijl een foto open staat, of de mappenlijst op een telefoon.
        val gridState = key(model.selected) { rememberLazyGridState() }
        if (compact) {
            if (model.foldersOnly) {
                Sidebar(
                    model,
                    Modifier
                        .background(MaterialTheme.colorScheme.surfaceContainerLow)
                        .edgePadding(edges)
                        .fillMaxSize()
                        .testTag("sidebar"),
                )
            } else {
                ContentPane(panes, model, gridState, edges, visible, sidebar = false, Modifier.fillMaxSize().testTag("content"))
            }
            return@BoxWithConstraints
        }
        val maxSidebar = (maxWidth.value * 0.6f).coerceAtLeast(MIN_SIDEBAR)
        Row(Modifier.fillMaxSize()) {
            if (model.sidebarVisible && !model.fullscreen) {
                val width = model.sidebarWidth.coerceIn(MIN_SIDEBAR, maxSidebar)
                Sidebar(
                    model,
                    Modifier
                        .background(MaterialTheme.colorScheme.surfaceContainerLow)
                        .edgePadding(edges.copy(end = false))
                        .width(width.dp)
                        .fillMaxHeight()
                        .testTag("sidebar"),
                )
                SidebarDivider(
                    onDrag = { model.resizeSidebar((model.sidebarWidth.coerceIn(MIN_SIDEBAR, maxSidebar) + it).coerceIn(MIN_SIDEBAR, maxSidebar)) },
                    onDragStopped = model::saveSidebarWidth,
                )
            }
            ContentPane(panes, model, gridState, edges, visible, model.sidebarVisible, Modifier.weight(1f).fillMaxHeight().testTag("content"))
        }
    }

@Composable
private fun ContentPane(
    panes: PanesViewModel,
    model: BrowserViewModel,
    gridState: LazyGridState,
    edges: Edges,
    visible: Boolean,
    sidebar: Boolean,
    modifier: Modifier,
) {
    val media = model.contents?.media.orEmpty()
    val openIndex = media.indexOfFirst { it.path == model.openFile }
    val padded = if (model.fullscreen) modifier.background(Color.Black)
    else modifier.edgePadding(edges.copy(start = edges.start && !sidebar))

    Box(padded) {
        val renaming = model.renaming
        val show = model.slideshow
        val trash = model.trash
        if (show != null) {
            SlideshowScreen(model, show, visible)
        } else if (trash != null) {
            TrashScreen(model, trash)
        } else if (renaming != null) {
            RenameScreen(model, renaming)
        } else if (openIndex >= 0) {
            key(model.selected) { Viewer(model, media, openIndex, visible) }
        } else {
            FolderGrid(panes, model, gridState)
            UndoBar(model, Modifier.align(Alignment.BottomCenter))
        }
        Column(Modifier.align(Alignment.BottomCenter), horizontalAlignment = Alignment.CenterHorizontally) {
            TrashedBar(model)
            RatingNoticeBar(model)
            NoticeBar(model)
        }
        FailureDialog(model)
        ShareDialog(model)
    }
}

/** De lijn tussen links en rechts, die je kunt verslepen. */
@Composable
private fun SidebarDivider(onDrag: (Float) -> Unit, onDragStopped: () -> Unit) = Box(
    Modifier.width(16.dp).fillMaxHeight().dragHandle(Orientation.Horizontal, onDrag, onDragStopped).testTag("divider"),
    contentAlignment = Alignment.CenterStart,
) {
    Box(Modifier.width(1.dp).fillMaxHeight().background(MaterialTheme.colorScheme.outlineVariant))
}

/** De balk tussen twee vensters. */
@Composable
private fun PaneDivider(sideBySide: Boolean, onDrag: (Float) -> Unit, onDragStopped: () -> Unit) = Box(
    Modifier
        .fillMaxSize()
        .background(MaterialTheme.colorScheme.outlineVariant)
        .dragHandle(if (sideBySide) Orientation.Horizontal else Orientation.Vertical, onDrag, onDragStopped)
        .testTag("paneDivider"),
    contentAlignment = Alignment.Center,
) {
    val grip = if (sideBySide) Modifier.size(4.dp, 48.dp) else Modifier.size(48.dp, 4.dp)
    Box(grip.background(MaterialTheme.colorScheme.onSurfaceVariant, CircleShape))
}

@Composable
private fun Modifier.dragHandle(orientation: Orientation, onDrag: (Float) -> Unit, onDragStopped: () -> Unit): Modifier {
    val density = LocalDensity.current.density
    return draggable(
        rememberDraggableState { onDrag(it / density) },
        orientation,
        startDragImmediately = true,
        onDragStopped = { onDragStopped() },
    )
}

/** De knoppenbalk van een venster. In een smal venster staan de [tools] op een tweede regel. */
@Composable
fun ToolBar(
    modifier: Modifier,
    start: @Composable RowScope.() -> Unit,
    tools: @Composable RowScope.() -> Unit,
    corner: @Composable RowScope.() -> Unit,
    wideFrom: Dp = 660.dp,
) = BoxWithConstraints(modifier.fillMaxWidth()) {
    val wide = maxWidth >= wideFrom
    Column {
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
            start()
            if (wide) tools()
            corner()
        }
        if (!wide) {
            // Op een heel smal scherm schuif je de knoppen opzij.
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).heightIn(min = 48.dp),
                Arrangement.End, Alignment.CenterVertically,
            ) { tools() }
        }
    }
}

@Composable
private fun HideSystemBars(hide: Boolean) {
    val window = LocalActivity.current?.window ?: return
    DisposableEffect(hide) {
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        if (hide) {
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
        }
        onDispose { if (hide) controller.show(WindowInsetsCompat.Type.systemBars()) }
    }
}

@Composable
fun ToolButton(
    icon: Int,
    label: Int,
    enabled: Boolean = true,
    tint: Color? = null,
    onClick: () -> Unit,
) = IconButton(onClick, enabled = enabled) {
    Icon(painterResource(icon), stringResource(label), tint = tint ?: LocalContentColor.current)
}
