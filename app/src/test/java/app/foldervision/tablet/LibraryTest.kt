package app.foldervision.tablet

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LibraryTest {
    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun `numbers sort by value`() {
        val names = listOf("DJI_10.JPG", "dji_9.jpg", "DJI_0100.JPG", "a.jpg")
        assertEquals(listOf("a.jpg", "dji_9.jpg", "DJI_10.JPG", "DJI_0100.JPG"), names.sortedWith(NaturalOrder))
    }

    @Test
    fun `a sibling with the same prefix is not inside`() {
        assertTrue(isInside("/a/2026/x", "/a/2026"))
        assertFalse(isInside("/a/2026-04", "/a/2026"))
    }

    @Test
    fun `path chain runs from root to folder`() {
        assertEquals(listOf("/s", "/s/a", "/s/a/b"), pathChain("/s", "/s/a/b"))
        assertEquals(listOf("/s"), pathChain("/s", "/s"))
        assertEquals(emptyList<String>(), pathChain("/s", "/t"))
    }

    @Test
    fun `reader splits visible folders, media and other files`() {
        temp.newFolder("map", "sub")
        temp.newFolder("map", ".verborgen")
        listOf("b.MP4", "a.JPG", "notitie.txt", ".c.jpg").forEach { temp.newFile("map/$it") }
        val path = temp.root.resolve("map").path
        assertEquals(listOf("sub"), FolderReader.children(path).map { it.name })
        assertEquals(listOf("a.JPG" to false, "b.MP4" to true), sortMedia(FolderReader.files(path).media, SortOrder()).map { it.name to it.isVideo })
        assertEquals(listOf("notitie.txt"), FolderReader.files(path).others.map { it.name })
        assertTrue(FolderReader.files(path).dotNames)
        assertTrue(FolderReader.files("$path/weg").blocked)
        assertTrue(FolderReader.folder(path).hasChildren)
        assertFalse(FolderReader.folder("$path/sub").hasChildren)
    }

    @Test
    fun `subfolders are read along, except hidden ones`() {
        temp.newFolder("map", "sub", "diep")
        temp.newFolder("map", ".verborgen")
        listOf("b.jpg", "sub/a.jpg", "sub/diep/c.mp4", ".verborgen/d.jpg").forEach { temp.newFile("map/$it") }
        val found = FolderReader.files(temp.root.resolve("map").path, subfolders = true).media
        assertEquals(listOf("" to "b.jpg", "sub" to "a.jpg", "sub/diep" to "c.mp4"), sortMedia(found, SortOrder()).map { it.folder to it.name })
        assertTrue(FolderReader.files(temp.root.path, subfolders = true) { false }.media.isEmpty())
    }

    @Test
    fun `natural order is consistent`() {
        val names = listOf("a", "a1", "a01", "a-1", "A1b", "a10", "a9", "b", "1", "01", "10a", "", "a1-2", "a1-10")
        names.forEach { a -> names.forEach { b -> assertEquals(NaturalOrder.compare(a, b), -NaturalOrder.compare(b, a)) } }
        names.forEach { a -> names.forEach { b -> names.forEach { c ->
            if (NaturalOrder.compare(a, b) < 0 && NaturalOrder.compare(b, c) < 0) assertTrue("$a $b $c", NaturalOrder.compare(a, c) < 0)
        } } }
    }

    @Test
    fun `stars sort and filter`() {
        val media = listOf(null, 5, 2).mapIndexed { i, stars -> MediaItem("/$i.jpg", "$i.jpg", isVideo = false, rating = stars) }
        assertEquals(listOf(5, 2, null), sortMedia(media, SortOrder(DetailColumn.Rating, descending = true)).map { it.rating })
        assertEquals(listOf(5), media.filter(MediaFilter(minimumRating = 3)::matches).map { it.rating })
        assertTrue(media.none(MediaFilter(MediaKind.Videos)::matches))
    }
}
