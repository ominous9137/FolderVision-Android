package app.foldervision.tablet

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

class DetailsTest {
    private val nl = Locale.forLanguageTag("nl-BE")

    @Test
    fun `duration`() = assertEquals(
        listOf("", "0:01", "0:08", "1:05", "1:01:01"),
        listOf(0L, 300, 8_000, 65_000, 3_661_000).map(DetailFormat::duration),
    )

    @Test
    fun `resolution`() {
        assertEquals("4K", DetailFormat.resolution(3840, 2160, true, nl))
        assertEquals("1080p", DetailFormat.resolution(1080, 1920, true, nl))
        assertEquals("2,7K", DetailFormat.resolution(2720, 1530, true, nl))
        assertEquals("12,0 MP", DetailFormat.resolution(4000, 3000, false, nl))
    }

    @Test
    fun `ratio`() {
        assertEquals("16:9", DetailFormat.ratio(3840, 2160, nl))
        assertEquals("9:16", DetailFormat.ratio(1080, 1920, nl))
        assertEquals("1,85:1", DetailFormat.ratio(1850, 1000, nl))
        assertEquals("", DetailFormat.ratio(0, 10, nl))
    }

    @Test
    fun `sorting falls back to the name`() {
        fun item(name: String, size: Long) = MediaItem("/$name", name, false, MediaDetails(null, size, 0, 0, 0, 0, 0, null))
        val media = listOf(item("b10", 5), item("b9", 5), item("a", 9))
        assertEquals(listOf("b9", "b10", "a"), sortMedia(media, SortOrder(DetailColumn.Size)).map { it.name })
        assertEquals(listOf("a", "b9", "b10"), sortMedia(media, SortOrder(DetailColumn.Size, true)).map { it.name })
        assertEquals(listOf("b10", "b9", "a"), sortMedia(media, SortOrder(DetailColumn.Name, true)).map { it.name })
    }
}
