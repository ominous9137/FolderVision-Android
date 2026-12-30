package app.foldervision.tablet

import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import coil3.compose.AsyncImage
import kotlinx.coroutines.launch
import me.saket.telephoto.zoomable.coil3.ZoomableAsyncImage
import java.io.File
import androidx.media3.common.MediaItem as PlayerItem

/** Toont een foto of video in het rechterdeel. Vegen gaat naar de vorige of volgende. */
@Composable
fun Viewer(model: BrowserViewModel, media: List<MediaItem>, startIndex: Int, visible: Boolean) {
    val pager = rememberPagerState(startIndex) { media.size }
    val scope = rememberCoroutineScope()
    val current = media[pager.settledPage.coerceIn(media.indices)]

    LaunchedEffect(current.path) { model.openFile(current.path) }

    Column(Modifier.fillMaxSize()) {
        if (!model.fullscreen) {
            val page = pager.currentPage.coerceIn(media.indices)
            ToolBar(
                Modifier.padding(end = 8.dp),
                start = {
                    ToolButton(R.drawable.ic_sidebar, R.string.sidebar_toggle, onClick = model::toggleSidebar)
                    Row(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                        Text(
                            media[page].name,
                            Modifier.weight(1f, fill = false),
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.MiddleEllipsis,
                        )
                        Text(
                            stringResource(R.string.position, page + 1, media.size),
                            Modifier.padding(start = 8.dp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                        )
                    }
                },
                tools = {
                    if (media[page].canRate) RatingStars(media[page].rating ?: 0) { model.rate(listOf(media[page]), it) }
                    ToolButton(
                        R.drawable.ic_info, R.string.info,
                        tint = if (model.showInfo) MaterialTheme.colorScheme.primary else null,
                        onClick = model::toggleInfo,
                    )
                    ToolButton(R.drawable.ic_share, R.string.share) { model.startSharing(listOf(media[page])) }
                    ToolButton(R.drawable.ic_delete, R.string.delete, !model.busy) { model.moveToTrash(listOf(media[page])) }
                    ToolButton(R.drawable.ic_slideshow, R.string.slideshow, onClick = model::startSlideshow)
                    // Op een telefoon is vegen genoeg.
                    if (!model.compact) {
                        ToolButton(R.drawable.ic_chevron_left, R.string.previous, page > 0) {
                            scope.launch { pager.animateScrollToPage(page - 1) }
                        }
                        ToolButton(R.drawable.ic_chevron_right, R.string.next, page < media.lastIndex) {
                            scope.launch { pager.animateScrollToPage(page + 1) }
                        }
                    }
                },
                wideFrom = 820.dp,
                corner = {
                    ToolButton(R.drawable.ic_fullscreen, R.string.fullscreen, onClick = model::toggleFullscreen)
                    ToolButton(R.drawable.ic_close, R.string.close, onClick = model::closeFile)
                },
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
        WithInfo(model, current, Modifier.weight(1f).fillMaxWidth()) {
            HorizontalPager(
                pager,
                Modifier.fillMaxSize().testTag("viewer"),
                key = { media[it].path },
            ) { page ->
                val item = media[page]
                when {
                    !item.isVideo -> Photo(item)
                    page == pager.settledPage -> Video(item, visible)
                    else -> VideoPreview(item)
                }
            }
            if (model.fullscreen) {
                Box(
                    Modifier.align(Alignment.TopEnd).padding(16.dp)
                        .background(Color.Black.copy(alpha = 0.45f), CircleShape),
                ) {
                    ToolButton(
                        R.drawable.ic_fullscreen_exit, R.string.fullscreen_exit,
                        tint = Color.White, onClick = model::toggleFullscreen,
                    )
                }
            }
        }
    }
}

/** Knijpen of dubbeltikken om in te zoomen. */
@Composable
private fun Photo(item: MediaItem) =
    ZoomableAsyncImage(File(item.path), item.name, Modifier.fillMaxSize())

@Composable
private fun VideoPreview(item: MediaItem) = Box(Modifier.fillMaxSize().background(Color.Black), Alignment.Center) {
    AsyncImage(File(item.path), item.name, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
    PlayBadge()
}

@OptIn(UnstableApi::class)
@Composable
fun Video(item: MediaItem, visible: Boolean, controls: Boolean = true, onEnded: () -> Unit = {}) {
    val context = LocalContext.current
    var failed by remember { mutableStateOf(false) }
    val ended by rememberUpdatedState(onEnded)
    val player = remember {
        val source = DefaultMediaSourceFactory(context, SeekableExtractors(File(item.path)))
        ExoPlayer.Builder(context, source).setHandleAudioBecomingNoisy(true).build().apply {
            setMediaItem(PlayerItem.fromUri(android.net.Uri.fromFile(File(item.path))))
            playWhenReady = true
            prepare()
        }
    }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                failed = true
                ended()
            }

            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_ENDED) ended()
            }
        }
        player.addListener(listener)
        onDispose { player.release() }
    }
    // Achter een foto in volledig scherm speelt er niets verder.
    LaunchedEffect(visible) { if (!visible) player.pause() else if (!controls) player.play() }
    LifecycleStartEffect(player) { onStopOrDispose { player.pause() } }

    if (failed) {
        Box(Modifier.fillMaxSize(), Alignment.Center) { Text(stringResource(R.string.cannot_open)) }
    } else {
        AndroidView(
            factory = {
                PlayerView(it).apply {
                    useController = controls
                    setShowNextButton(false)
                    setShowPreviousButton(false)
                    keepScreenOn = true
                    this.player = player
                }
            },
            // Zwart naast de video: een lichte achtergrond schemert als een grijze balk door de bediening.
            modifier = Modifier.fillMaxSize().background(Color.Black),
            onRelease = { it.player = null },
        )
    }
}
