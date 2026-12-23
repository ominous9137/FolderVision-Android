package app.foldervision.tablet

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

private const val MAX_RATING = 5

/** Vijf sterren om op te tikken. Nog eens op dezelfde ster wist ze. */
@Composable
fun RatingStars(rating: Int, onRate: (Int) -> Unit) = Row(Modifier.testTag("rating")) {
    for (star in 1..MAX_RATING) {
        val filled = star <= rating
        IconButton({ onRate(if (star == rating) 0 else star) }, Modifier.size(36.dp, 48.dp).semantics { selected = star == rating }) {
            Icon(
                painterResource(if (filled) R.drawable.ic_star else R.drawable.ic_star_border),
                pluralStringResource(R.plurals.stars, star, star),
                tint = if (filled) starYellow else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** De sterren van een bestand, enkel om te bekijken. */
@Composable
fun SmallStars(rating: Int, modifier: Modifier = Modifier) {
    if (rating < 1) return
    val label = pluralStringResource(R.plurals.stars, rating, rating)
    Row(modifier.semantics { contentDescription = label }) {
        repeat(rating) { Icon(painterResource(R.drawable.ic_star), null, Modifier.size(16.dp), tint = starYellow) }
    }
}

/** Dezelfde sterren op een miniatuur, met een donkere achtergrond om ze op elke foto te zien. */
@Composable
fun RatingBadge(rating: Int, modifier: Modifier) {
    if (rating < 1) return
    SmallStars(rating, modifier.background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(6.dp)).padding(horizontal = 4.dp, vertical = 2.dp))
}

@Composable
fun FilterButton(model: BrowserViewModel) {
    var open by remember { mutableStateOf(false) }
    val filter = model.filter
    val active = filter.active || model.includeSubfolders
    Box {
        ToolButton(
            R.drawable.ic_filter,
            if (active) R.string.filter_active else R.string.filter,
            tint = if (active) MaterialTheme.colorScheme.primary else null,
        ) { open = true }
        // Blijft open, zodat je meteen meerdere dingen kunt kiezen.
        DropdownMenu(open, { open = false }, Modifier.testTag("filter")) {
            MediaKind.entries.forEach { kind ->
                Choice(filter.kind == kind, { model.changeFilter(filter.copy(kind = kind)) }) { Text(stringResource(kind.title)) }
            }
            HorizontalDivider()
            for (rating in 0..MAX_RATING) {
                Choice(filter.minimumRating == rating, { model.changeFilter(filter.copy(minimumRating = rating)) }) {
                    if (rating == 0) {
                        Text(stringResource(R.string.filter_any_rating))
                    } else {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            SmallStars(rating)
                            if (rating < MAX_RATING) Text(stringResource(R.string.filter_and_up), Modifier.padding(start = 8.dp))
                        }
                    }
                }
            }
            HorizontalDivider()
            DropdownMenuItem(
                text = { Text(stringResource(R.string.include_subfolders)) },
                leadingIcon = { Checkbox(model.includeSubfolders, onCheckedChange = null) },
                onClick = model::toggleSubfolders,
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.filter_clear)) },
                onClick = { model.changeFilter(MediaFilter()) },
                enabled = filter.active,
            )
        }
    }
}

@Composable
private fun Choice(chosen: Boolean, onClick: () -> Unit, text: @Composable () -> Unit) =
    DropdownMenuItem(text, onClick, leadingIcon = { RadioButton(chosen, onClick = null) })

/** Zegt het als sterren niet bewaard konden worden. */
@Composable
fun RatingNoticeBar(model: BrowserViewModel, modifier: Modifier) {
    val notice = model.ratingNotice ?: return
    val text = listOfNotNull(
        if (notice.noAccess) stringResource(R.string.rating_no_access) else null,
        if (notice.failed > 0) pluralStringResource(R.plurals.rating_failed, notice.failed, notice.failed) else null,
        if (notice.unsupported > 0) pluralStringResource(R.plurals.rating_unsupported, notice.unsupported, notice.unsupported) else null,
    ).joinToString(" ")
    val colors = MaterialTheme.colorScheme
    Surface(modifier.padding(16.dp), RoundedCornerShape(8.dp), colors.inverseSurface, colors.inverseOnSurface) {
        Row(Modifier.padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(text, Modifier.widthIn(max = 480.dp).padding(vertical = 12.dp))
            ToolButton(R.drawable.ic_close, R.string.close, onClick = model::dismissRatingNotice)
        }
    }
}
