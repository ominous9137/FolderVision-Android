package app.foldervision.tablet

import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import kotlinx.coroutines.delay
import java.io.File
import kotlin.random.Random

val slideSeconds = listOf(3, 5, 8, 15, 30)

/** Een lopende diavoorstelling. Na de laatste foto begint ze opnieuw. */
class Slideshow(
    private val media: List<MediaItem>,
    start: Int,
    val fromViewer: Boolean,
    private val settings: Settings,
    private val random: Random = Random,
) {
    var shuffle by mutableStateOf(settings.slideShuffle)
        private set
    var seconds by mutableIntStateOf(settings.slideSeconds)
        private set
    var playing by mutableStateOf(true)
        private set
    private var order = order(start)
    var position by mutableIntStateOf(order.indexOf(start).coerceAtLeast(0))
        private set
    val current get() = media[order[position]]
    val next get() = media[order[(position + 1) % media.size]]
    val size get() = media.size

    /** Een foto die je al koos, komt ook in willekeurige volgorde eerst. */
    private fun order(first: Int): List<Int> = when {
        !shuffle -> media.indices.toList()
        first < 0 -> media.indices.shuffled(random)
        else -> listOf(first) + (media.indices - first).shuffled(random)
    }

    fun move(step: Int) {
        position = (position + step).mod(media.size)
    }

    fun togglePlaying() {
        playing = !playing
    }

    fun toggleShuffle() {
        val now = order[position]
        shuffle = !shuffle
        settings.slideShuffle = shuffle
        order = order(now)
        position = order.indexOf(now)
    }

    fun chooseSeconds(value: Int) {
        seconds = value
        settings.slideSeconds = value
    }
}

private fun request(context: Context, item: MediaItem) =
    ImageRequest.Builder(context).data(File(item.path)).build()

@Composable
fun SlideshowScreen(model: BrowserViewModel, show: Slideshow, visible: Boolean) {
    val context = LocalContext.current
    val view = LocalView.current
    val item = show.current
    var loaded by remember { mutableStateOf<String?>(null) }
    var controls by remember { mutableStateOf(false) }

    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
    // De tijd begint pas te lopen als de foto er staat. Een video speelt gewoon uit.
    LaunchedEffect(show.position, loaded, show.playing, show.seconds, visible) {
        if (item.isVideo || !show.playing || !visible || loaded != item.path) return@LaunchedEffect
        if (show.size > 1 && !show.next.isVideo) SingletonImageLoader.get(context).enqueue(request(context, show.next))
        delay(show.seconds * 1000L)
        show.move(1)
    }
    LaunchedEffect(controls, show.position, show.playing) {
        if (controls && show.playing) {
            delay(4_000)
            controls = false
        }
    }

    Box(
        Modifier.fillMaxSize().background(Color.Black).testTag("slideshow")
            .clickable(remember { MutableInteractionSource() }, null) { controls = !controls },
    ) {
        Crossfade(show.position, animationSpec = tween(700), label = "slideshow") { position ->
            // Tijdens het overvloeien blijft de vorige foto staan zoals ze was.
            val slide = remember(position) { show.current }
            Box(Modifier.fillMaxSize().background(Color.Black)) {
                if (slide.isVideo) {
                    Video(slide, visible && show.playing && position == show.position, controls = false) {
                        // Eén video alleen speelt niet eindeloos opnieuw.
                        if (show.size > 1 && position == show.position) show.move(1)
                    }
                } else {
                    AsyncImage(
                        request(context, slide), slide.name, Modifier.fillMaxSize(),
                        contentScale = ContentScale.Fit,
                        onSuccess = { loaded = slide.path },
                        // Een beschadigde foto houdt de rest niet tegen.
                        onError = { loaded = slide.path },
                    )
                }
            }
        }
        AnimatedVisibility(controls || !show.playing, Modifier.align(Alignment.BottomCenter), enter = fadeIn(), exit = fadeOut()) {
            Controls(model, show)
        }
    }
}

@Composable
private fun Controls(model: BrowserViewModel, show: Slideshow) = Row(
    Modifier.navigationBarsPadding().padding(16.dp)
        .background(Color.Black.copy(alpha = 0.65f), RoundedCornerShape(28.dp)).padding(horizontal = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    ToolButton(R.drawable.ic_chevron_left, R.string.previous, tint = Color.White) { show.move(-1) }
    ToolButton(
        if (show.playing) R.drawable.ic_pause else R.drawable.ic_play,
        if (show.playing) R.string.slideshow_pause else R.string.slideshow_play,
        tint = Color.White, onClick = show::togglePlaying,
    )
    ToolButton(R.drawable.ic_chevron_right, R.string.next, tint = Color.White) { show.move(1) }
    Speed(show)
    ToolButton(
        R.drawable.ic_shuffle, R.string.slideshow_shuffle,
        tint = if (show.shuffle) starYellow else Color.White, onClick = show::toggleShuffle,
    )
    ToolButton(R.drawable.ic_close, R.string.slideshow_stop, tint = Color.White, onClick = model::stopSlideshow)
}

@Composable
private fun Speed(show: Slideshow) = Box {
    var open by remember { mutableStateOf(false) }
    val label = stringResource(R.string.slideshow_speed)
    TextButton({ open = true }, Modifier.semantics { contentDescription = label }) {
        Text(stringResource(R.string.slideshow_seconds, show.seconds), color = Color.White, style = MaterialTheme.typography.titleSmall)
    }
    DropdownMenu(open, { open = false }) {
        slideSeconds.forEach { seconds ->
            DropdownMenuItem(
                text = { Text(stringResource(R.string.slideshow_seconds, seconds)) },
                leadingIcon = { RadioButton(seconds == show.seconds, onClick = null) },
                onClick = { show.chooseSeconds(seconds); open = false },
            )
        }
    }
}
