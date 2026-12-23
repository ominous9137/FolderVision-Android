package app.foldervision.tablet

import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.IconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

private const val MIN_SIDEBAR = 200f

@Composable
fun BrowserScreen(model: BrowserViewModel) {
    BackHandler(enabled = model.canGoBack) { model.goBack() }
    BackHandler(enabled = model.openFile != null) { model.closeFile() }
    BackHandler(enabled = model.fullscreen) { model.toggleFullscreen() }
    BackHandler(enabled = model.selection != null) { model.stopSelection() }
    BackHandler(enabled = model.renaming != null) { model.cancelRename() }
    HideSystemBars(model.fullscreen)

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val maxSidebar = (maxWidth.value * 0.6f).coerceAtLeast(MIN_SIDEBAR)
        Row(Modifier.fillMaxSize()) {
            if (model.sidebarVisible && !model.fullscreen) {
                val width = model.sidebarWidth.coerceIn(MIN_SIDEBAR, maxSidebar)
                Sidebar(
                    model,
                    Modifier
                        .background(MaterialTheme.colorScheme.surfaceContainerLow)
                        .windowInsetsPadding(
                            WindowInsets.safeDrawing.only(WindowInsetsSides.Start + WindowInsetsSides.Vertical),
                        )
                        .width(width.dp)
                        .fillMaxHeight()
                        .testTag("sidebar"),
                )
                SidebarDivider(
                    onDrag = { model.resizeSidebar((model.sidebarWidth.coerceIn(MIN_SIDEBAR, maxSidebar) + it).coerceIn(MIN_SIDEBAR, maxSidebar)) },
                    onDragStopped = model::saveSidebarWidth,
                )
            }
            ContentPane(model, Modifier.weight(1f).fillMaxHeight().testTag("content"))
        }
    }
}

@Composable
private fun ContentPane(model: BrowserViewModel, modifier: Modifier) {
    val media = model.contents?.media.orEmpty()
    val openIndex = media.indexOfFirst { it.path == model.openFile }
    val sides = if (model.sidebarVisible) WindowInsetsSides.End else WindowInsetsSides.Horizontal
    val padded = if (model.fullscreen) modifier.background(Color.Black)
    else modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(sides + WindowInsetsSides.Vertical))

    // De positie in de miniaturen blijft bewaard terwijl een foto open staat.
    val gridState = key(model.selected) { rememberLazyGridState() }
    Box(padded) {
        val renaming = model.renaming
        if (renaming != null) {
            RenameScreen(model, renaming)
        } else if (openIndex >= 0) {
            key(model.selected) { Viewer(model, media, openIndex) }
        } else {
            FolderGrid(model, gridState)
            UndoBar(model, Modifier.align(Alignment.BottomCenter))
        }
        RatingNoticeBar(model, Modifier.align(Alignment.BottomCenter))
        FailureDialog(model)
    }
}

/** De lijn tussen links en rechts, die je kunt verslepen. */
@Composable
private fun SidebarDivider(onDrag: (Float) -> Unit, onDragStopped: () -> Unit) {
    val density = LocalDensity.current.density
    Box(
        Modifier
            .width(16.dp)
            .fillMaxHeight()
            .draggable(
                rememberDraggableState { onDrag(it / density) },
                Orientation.Horizontal,
                startDragImmediately = true,
                onDragStopped = { onDragStopped() },
            )
            .testTag("divider"),
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(Modifier.width(1.dp).fillMaxHeight().background(MaterialTheme.colorScheme.outlineVariant))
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
