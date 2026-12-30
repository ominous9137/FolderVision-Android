package app.foldervision.tablet

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SearchTest {
    private fun item(name: String, folder: String = "", day: LocalDate? = null) = MediaItem(
        "/foto/$folder/$name", name, isVideo = false, folder = folder,
        details = day?.let {
            MediaDetails(null, 0, 0, 0, 0, 0, 0, null, taken = it.atTime(23, 30).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli())
        },
    )

    @Test
    fun `words match in any order, without accents or capitals`() {
        val item = item("Café aan zee.JPG", "2026/Vakantie")
        listOf("cafe", "ZEE café", "vakantie zee", " ", "2026").forEach { assertTrue(it, NameQuery(it).matches(item)) }
        assertFalse(NameQuery("cafe berg").matches(item))
    }

    @Test
    fun `dates match by year, month, day and period`() {
        val day = LocalDate.of(2024, 2, 29)
        val item = item("a.jpg", day = day)
        fun found(filter: DateFilter) = MediaFilter(date = filter).matches(item)
        assertTrue(found(DateFilter.year(2024)) && found(DateFilter.month(YearMonth.of(2024, 2))) && found(DateFilter.day(day)))
        assertFalse(found(DateFilter.year(2023)) || found(DateFilter.month(YearMonth.of(2024, 3))))
        assertTrue(found(DateFilter.onThisDay(LocalDate.of(2028, 2, 29))))
        assertFalse(found(DateFilter.onThisDay(day)))
        assertFalse(MediaFilter(date = DateFilter.year(2024)).matches(item("zonder.jpg")))
    }

    @Test
    fun `positions in videos and labels are readable`() {
        assertEquals(50.8503 to 4.3517, InfoReader.parsePlace("+50.8503+004.3517/"))
        assertEquals(-33.9 to 18.4, InfoReader.parsePlace("-33.9+018.4+012.5/"))
        assertNull(InfoReader.parsePlace("onbekend"))
        assertEquals("2025", DateFilter.year(2025).label())
        assertEquals("juli 2025", DateFilter.month(YearMonth.of(2025, 7)).label())
    }

    @Test
    fun `dates read from photos are kept until the photo changes`() {
        val store = java.io.File.createTempFile("dates", null)
        val details = MediaDetails(null, 5, 1000, 0, 0, 0, 0, null)
        assertNull(details.date)
        val dates = TakenDates(store)
        assertEquals(TakenDates.NONE, dates.read(item("zonder.jpg"), details))
        dates.save()
        val again = TakenDates(store)
        assertEquals(TakenDates.NONE, again.find("/foto//zonder.jpg", details))
        assertNull(again.find("/foto//zonder.jpg", details.copy(modified = 2000)))
        assertEquals(1000L, details.copy(taken = TakenDates.NONE).date)
        store.delete()
    }
}
