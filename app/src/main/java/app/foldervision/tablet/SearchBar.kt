package app.foldervision.tablet

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DateRangePicker
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDateRangePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

@Composable
private fun DateFilter.text(): String = when (this) {
    is DateFilter.Range -> label()
    is DateFilter.SameDay -> stringResource(R.string.on_this_day_date, DateTimeFormatter.ofPattern("d MMMM", dutch).format(day))
}

/** Zoeken op naam en datum, onder de knoppenbalk. */
@Composable
fun SearchBar(model: BrowserViewModel) {
    val filter = model.filter
    val focus = remember { FocusRequester() }
    val keyboard = LocalFocusManager.current
    // Kom je van 'Op deze dag', dan hoeft het toetsenbord niet open.
    LaunchedEffect(Unit) { if (!filter.searching) focus.requestFocus() }
    Column {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
            Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                filter.query,
                { model.changeFilter(model.filter.copy(query = it)) },
                Modifier.weight(1f).widthIn(max = 520.dp).focusRequester(focus).testTag("search"),
                placeholder = { Text(stringResource(R.string.search_hint), maxLines = 1) },
                leadingIcon = { Icon(painterResource(R.drawable.ic_search), null) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions { keyboard.clearFocus() },
            )
            ToolButton(R.drawable.ic_close, R.string.search_close, onClick = model::closeSearch)
        }
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp).padding(bottom = 6.dp),
            Arrangement.spacedBy(8.dp),
        ) {
            FilterChip(
                filter.date != null, { keyboard.clearFocus(); model.chooseDate(true) },
                label = { Text(filter.date?.text() ?: stringResource(R.string.date)) },
                leadingIcon = { Icon(painterResource(R.drawable.ic_calendar), null, Modifier.size(18.dp)) },
            )
            FilterChip(model.includeSubfolders, model::toggleSubfolders, label = { Text(stringResource(R.string.include_subfolders)) })
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    }
    if (model.choosingDate) {
        DateDialog(model.days, model.readingDates, filter.date, { model.chooseDate(false) }) {
            model.chooseDate(false)
            model.changeFilter(model.filter.copy(date = it))
        }
    }
}

/** Kies een jaar, en als je wilt ook een maand en een dag. Enkel wat er echt is, staat erbij. */
@Composable
private fun DateDialog(days: Set<LocalDate>, reading: Boolean, chosen: DateFilter?, onDismiss: () -> Unit, onChoose: (DateFilter?) -> Unit) {
    val range = chosen as? DateFilter.Range
    var year by remember { mutableStateOf(range?.first?.year?.takeIf { it == range.last.year }) }
    var month by remember { mutableStateOf(range?.let { YearMonth.from(it.first) }?.takeIf { year != null && it == YearMonth.from(range.last) }) }
    var day by remember { mutableStateOf(range?.first?.takeIf { it == range.last }) }
    var period by remember { mutableStateOf(false) }
    if (period) {
        PeriodDialog(range, { period = false }, onChoose)
        return
    }
    val result = day?.let(DateFilter::day) ?: month?.let(DateFilter::month) ?: year?.let(DateFilter::year)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.date_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()).testTag("dates"), Arrangement.spacedBy(8.dp)) {
                if (reading) {
                    Text(stringResource(R.string.date_reading))
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                } else if (days.isEmpty()) Text(stringResource(R.string.date_none))
                Chips(days.map { it.year }.distinct().sortedDescending(), year, { it.toString() }) {
                    year = it
                    month = null
                    day = null
                }
                if (year != null) {
                    HorizontalDivider()
                    val names = DateTimeFormatter.ofPattern("LLL", dutch)
                    Chips(days.filter { it.year == year }.map(YearMonth::from).distinct().sorted(), month, names::format) {
                        month = it
                        day = null
                    }
                }
                if (month != null) {
                    HorizontalDivider()
                    Chips(days.filter { YearMonth.from(it) == month }.sorted(), day, { it.dayOfMonth.toString() }) { day = it }
                }
                HorizontalDivider()
                FlowRow {
                    TextButton({ onChoose(DateFilter.onThisDay()) }) { Text(stringResource(R.string.on_this_day)) }
                    TextButton({ period = true }) { Text(stringResource(R.string.date_period)) }
                    if (chosen != null) TextButton({ onChoose(null) }) { Text(stringResource(R.string.date_clear)) }
                }
            }
        },
        confirmButton = { TextButton({ onChoose(result) }, enabled = result != null) { Text(stringResource(R.string.search)) } },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> Chips(options: List<T>, chosen: T?, label: (T) -> String, onChoose: (T?) -> Unit) =
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        options.forEach { FilterChip(it == chosen, { onChoose(if (it == chosen) null else it) }, label = { Text(label(it)) }) }
    }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PeriodDialog(range: DateFilter.Range?, onDismiss: () -> Unit, onChoose: (DateFilter) -> Unit) {
    fun millis(date: LocalDate?) = date?.atStartOfDay()?.toInstant(ZoneOffset.UTC)?.toEpochMilli()
    fun date(millis: Long) = Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate()
    val state = rememberDateRangePickerState(millis(range?.first), millis(range?.last))
    val first = state.selectedStartDateMillis?.let(::date)
    DatePickerDialog(
        onDismiss,
        confirmButton = {
            TextButton(
                { onChoose(DateFilter.Range(first!!, state.selectedEndDateMillis?.let(::date) ?: first)) }, enabled = first != null,
            ) { Text(stringResource(R.string.search)) }
        },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } },
    ) {
        DateRangePicker(state, Modifier.weight(1f), title = null, showModeToggle = true)
    }
}
