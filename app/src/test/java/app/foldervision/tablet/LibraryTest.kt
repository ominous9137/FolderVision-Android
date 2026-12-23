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
    fun `reader keeps only visible folders, photos and videos`() {
        temp.newFolder("map", "sub")
        temp.newFolder("map", ".verborgen")
        listOf("b.MP4", "a.JPG", "notitie.txt", ".c.jpg").forEach { temp.newFile("map/$it") }
        val path = temp.root.resolve("map").path
        assertEquals(listOf("sub"), FolderReader.children(path).map { it.name })
        assertEquals(listOf("a.JPG" to false, "b.MP4" to true), FolderReader.media(path).map { it.name to it.isVideo })
        assertTrue(FolderReader.folder(path).hasChildren)
        assertFalse(FolderReader.folder("$path/sub").hasChildren)
    }
}
