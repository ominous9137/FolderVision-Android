package app.foldervision.tablet

import java.text.Normalizer
import java.time.Instant
import java.time.LocalDate
import java.time.MonthDay
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

/** Welke datums je zoekt. */
sealed interface DateFilter {
    fun matches(date: LocalDate): Boolean

    /** Van en tot en met deze dagen. */
    data class Range(val first: LocalDate, val last: LocalDate) : DateFilter {
        override fun matches(date: LocalDate) = date in first..last
    }

    /** Dezelfde dag in de jaren voor [year]. */
    data class SameDay(val day: MonthDay, val year: Int) : DateFilter {
        override fun matches(date: LocalDate) = date.year < year && MonthDay.from(date) == day
    }

    companion object {
        fun year(year: Int) = Range(LocalDate.of(year, 1, 1), LocalDate.of(year, 12, 31))
        fun month(month: YearMonth) = Range(month.atDay(1), month.atEndOfMonth())
        fun day(day: LocalDate) = Range(day, day)
        fun onThisDay(today: LocalDate = LocalDate.now()) = SameDay(MonthDay.from(today), today.year)
    }
}

/** De app is in het Nederlands, dus de maanden ook, wat er ook op het toestel is ingesteld. */
val dutch: Locale = Locale.forLanguageTag("nl-BE")

/** Een heel jaar en een hele maand krijgen hun gewone naam. */
fun DateFilter.Range.label(locale: Locale = dutch): String {
    val month = YearMonth.from(first)
    val medium = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale)
    return when {
        this == DateFilter.year(first.year) -> first.year.toString()
        this == DateFilter.month(month) -> DateTimeFormatter.ofPattern("LLLL yyyy", locale).format(month)
        first == last -> medium.format(first)
        else -> "${medium.format(first)} – ${medium.format(last)}"
    }
}

/** De dag waarop een foto of video gemaakt is, volgens de klok van dit toestel. */
val MediaItem.day: LocalDate?
    get() = details?.date?.takeIf { it > 0 }?.let { Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).toLocalDate() }

private val accents = Regex("\\p{Mn}+")

/** Zonder hoofdletters en accenten, zodat 'cafe' ook 'Café' vindt. */
private fun plain(text: String): String {
    val lower = text.lowercase()
    return if (lower.all { it.code < 128 }) lower else Normalizer.normalize(lower, Normalizer.Form.NFD).replace(accents, "")
}

/** Alle woorden moeten voorkomen, in de naam of in de submap. De volgorde telt niet. */
class NameQuery(text: String) {
    private val words = plain(text).split(' ').filter { it.isNotEmpty() }
    val empty get() = words.isEmpty()

    fun matches(item: MediaItem): Boolean {
        if (empty) return true
        val target = plain(if (item.folder.isEmpty()) item.name else "${item.folder}/${item.name}")
        return words.all { it in target }
    }
}
