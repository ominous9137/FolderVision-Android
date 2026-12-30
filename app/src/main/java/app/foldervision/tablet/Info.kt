package app.foldervision.tablet

import android.content.Intent
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.exifinterface.media.ExifInterface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import kotlin.math.roundToInt

/** Wat er in een foto of video zelf staat. */
data class PhotoInfo(
    val taken: LocalDateTime? = null,
    val camera: String? = null,
    val lens: String? = null,
    val settings: String? = null,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val description: String? = null,
    val maker: String? = null,
) {
    /** Zoals andere kaart-apps het begrijpen, met een punt. */
    val position get() = if (latitude == null || longitude == null) null else "%.5f, %.5f".format(Locale.ROOT, latitude, longitude)
}

object InfoReader {
    private val place = Regex("""^([+-]\d+(?:\.\d+)?)([+-]\d+(?:\.\d+)?)""")

    fun read(path: String, isVideo: Boolean): PhotoInfo =
        runCatching { if (isVideo) video(path) else photo(path) }.getOrDefault(PhotoInfo())

    /** De plaats in een video ziet eruit als +50.8503+004.3517/ */
    fun parsePlace(text: String): Pair<Double, Double>? =
        place.find(text)?.destructured?.let { (latitude, longitude) -> latitude.toDouble() to longitude.toDouble() }

    private fun video(path: String): PhotoInfo = MediaMetadataRetriever().use { retriever ->
        retriever.setDataSource(path)
        val position = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_LOCATION)?.let(::parsePlace)
        PhotoInfo(
            taken = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DATE)?.let(MetadataReader::parseVideoDate),
            latitude = position?.first,
            longitude = position?.second,
        )
    }

    private fun photo(path: String): PhotoInfo {
        val exif = ExifInterface(File(path))
        fun text(tag: String) = exif.getAttribute(tag)?.trim('\u0000', ' ')?.ifEmpty { null }
        fun number(tag: String) = exif.getAttributeDouble(tag, 0.0).takeIf { it > 0 }
        fun short(value: Double) = "%.1f".format(value).removeSuffix(".0").removeSuffix(",0")
        val make = text(ExifInterface.TAG_MAKE)
        val model = text(ExifInterface.TAG_MODEL)
        val item = MetadataReader.read(RenameItem(path, 0), isVideo = false)
        // Foto's waarvan de plaats gewist is, hebben soms nog 0, 0.
        val position = exif.latLong?.takeIf { it[0] != 0.0 || it[1] != 0.0 }
        return PhotoInfo(
            taken = item.taken,
            // Veel merken herhalen hun naam in het model.
            camera = if (make != null && model?.startsWith(make, ignoreCase = true) != true) listOfNotNull(make, model).joinToString(" ") else model,
            lens = text(ExifInterface.TAG_LENS_MODEL),
            settings = listOfNotNull(
                number(ExifInterface.TAG_F_NUMBER)?.let { "f/${short(it)}" },
                number(ExifInterface.TAG_EXPOSURE_TIME)?.let { if (it < 0.3) "1/${(1 / it).roundToInt()} s" else "${short(it)} s" },
                text(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY)?.let { "ISO $it" },
                number(ExifInterface.TAG_FOCAL_LENGTH)?.let { "${short(it)} mm" },
            ).joinToString("  ").ifEmpty { null },
            latitude = position?.get(0),
            longitude = position?.get(1),
            description = text(ExifInterface.TAG_IMAGE_DESCRIPTION),
            maker = text(ExifInterface.TAG_ARTIST),
        )
    }
}

/** De foto met de informatie ernaast, of eronder in een smal venster. */
@Composable
fun WithInfo(model: BrowserViewModel, item: MediaItem, modifier: Modifier, content: @Composable BoxScope.() -> Unit) {
    val open = model.showInfo && !model.fullscreen
    if (model.compact) {
        Column(modifier) {
            Box(Modifier.weight(1f).fillMaxWidth(), content = content)
            if (open) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                InfoPanel(model, item, Modifier.weight(1f).fillMaxWidth())
            }
        }
    } else {
        Row(modifier) {
            Box(Modifier.weight(1f).fillMaxHeight(), content = content)
            if (open) {
                VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                InfoPanel(model, item, Modifier.width(300.dp).fillMaxHeight())
            }
        }
    }
}

@Composable
private fun InfoPanel(model: BrowserViewModel, item: MediaItem, modifier: Modifier) {
    val context = LocalContext.current
    var answers by remember { mutableIntStateOf(0) }
    var noMapApp by remember { mutableStateOf(false) }
    val info by produceState<PhotoInfo?>(null, item.path, answers) {
        value = null
        value = withContext(Dispatchers.IO) { InfoReader.read(item.path, item.isVideo) }
    }
    val details = item.details
    Column(modifier.verticalScroll(rememberScrollState()).padding(16.dp).testTag("info"), Arrangement.spacedBy(14.dp)) {
        Line(R.string.info_file, item.name)
        Line(R.string.info_folder, model.displayFolder(item.path))
        val taken = info?.taken ?: details?.taken?.takeIf { it > 0 }?.let { LocalDateTime.ofInstant(Instant.ofEpochMilli(it), ZoneId.systemDefault()) }
        val format = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.FULL, FormatStyle.SHORT).withLocale(dutch)
        if (taken != null) Line(R.string.info_taken, format.format(taken))
        else if (details != null && info != null) {
            Line(R.string.column_modified, format.format(LocalDateTime.ofInstant(Instant.ofEpochMilli(details.modified), ZoneId.systemDefault())))
        }
        if (details != null) {
            val size = listOf(
                DetailFormat.dimensions(details.width, details.height),
                DetailFormat.resolution(details.width, details.height, item.isVideo),
                if (item.isVideo) DetailFormat.duration(details.durationMs) else "",
                Formatter.formatShortFileSize(context, details.size),
            )
            Line(R.string.column_size, size.filter { it.isNotEmpty() }.joinToString("  "))
        }
        val found = info ?: return@Column
        Line(R.string.info_camera, listOfNotNull(found.camera, found.lens).joinToString("\n"))
        Line(R.string.info_settings, found.settings)
        Line(R.string.info_description, found.description)
        Line(R.string.info_maker, found.maker)
        val position = found.position
        Line(R.string.info_location, position ?: if (model.mayReadLocation) stringResource(R.string.info_no_location) else null)
        if (position != null) {
            TextButton({
                val point = position.replace(" ", "")
                noMapApp = runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("geo:$point?q=$point"))) }.isFailure
            }) { Text(stringResource(R.string.info_open_map)) }
            if (noMapApp) Text(stringResource(R.string.info_no_map), color = MaterialTheme.colorScheme.error)
        } else if (!model.mayReadLocation) {
            TextButton({ model.allowLocation { answers++ } }) { Text(stringResource(R.string.info_allow_location)) }
        }
    }
}

@Composable
private fun Line(label: Int, text: String?) {
    if (text.isNullOrEmpty()) return
    Column {
        Text(stringResource(label), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        SelectionContainer { Text(text) }
    }
}
