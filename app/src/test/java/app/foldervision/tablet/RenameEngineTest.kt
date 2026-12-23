package app.foldervision.tablet

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.time.LocalDateTime

class RenameEngineTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val shot = LocalDateTime.of(2026, 12, 22, 14, 5, 9)
    private val two = listOf(photo("DSC_1.JPG"), photo("DSC_2.mov"))

    private fun photo(name: String, folder: String = "/photos") = RenameItem("$folder/$name", modified = 0, taken = shot)
    private fun text(value: String) = RenameElement(ElementKind.Text, text = value)
    private fun names(items: List<RenameItem>, vararg elements: RenameElement) =
        RenameEngine.newNames(items, elements.toList()).map { it.first }

    @Test
    fun `date, text and padded number`() = assertEquals(
        listOf("20261222_holiday-001.JPG", "20261222_holiday-002.mov"),
        names(two, RenameElement(ElementKind.DateTime), text("_holiday-"), RenameElement(ElementKind.SequenceNumber)),
    )

    @Test
    fun `numbers start anywhere and grow beyond their digits`() {
        fun number(start: Int, digits: Int) = RenameElement(ElementKind.SequenceNumber, start = start, digits = digits)
        assertEquals(listOf("9.JPG", "10.mov"), names(two, number(9, 1)))
        assertEquals(listOf("99.JPG", "100.mov"), names(two, number(99, 2)))
        assertEquals(listOf("000000.JPG", "000001.mov"), names(two, number(0, 6)))
    }

    @Test
    fun `letters continue after z`() {
        assertEquals(listOf("y", "z", "aa", "ab"), (0..3).map { RenameEngine.letters(it, "y") })
        assertEquals("a", RenameEngine.letters(0, "?"))
    }

    @Test
    fun `case, extension and folder name`() {
        val lower = RenameElement(ElementKind.CurrentName, letterCase = LetterCase.Lower)
        assertEquals(
            listOf("dsc_1.jpg", "dsc_2.mov"),
            names(two, lower, RenameElement(ElementKind.NewExtension, letterCase = LetterCase.Lower)),
        )
        assertEquals("DSC_1.jpeg", names(two, RenameElement(ElementKind.CurrentName), RenameElement(ElementKind.NewExtension, text = ".jpeg"))[0])
        assertEquals("photos.JPG", names(two, RenameElement(ElementKind.FolderName))[0])
    }

    @Test
    fun `every offered date format works`() = dateFormats.forEach {
        assertFalse(names(two, RenameElement(ElementKind.DateTime, dateFormat = it))[0].startsWith("."))
    }

    @Test
    fun `substitution, plain and with a regular expression`() {
        fun replace(find: String, by: String) = RenameElement(ElementKind.Substitution, find = find, replacement = by)
        val dotted = listOf(photo("a.b.A.jpg"))
        assertEquals("$1.b.A.jpg", names(dotted, replace("a", "$1"))[0])
        assertEquals("x.b.x.jpg", names(dotted, replace("a", "x").copy(ignoreCase = true))[0])
        assertEquals("a-b.A.jpg", names(dotted, replace(".", "-").copy(replaceAll = false))[0])
        assertEquals("1-DSC.JPG", names(two, replace("([A-Z]+)_(\\d)", "$2-$1").copy(regex = true))[0])
        assertEquals("trip 1.JPG", names(two, text("trip "), RenameElement(ElementKind.CurrentName), replace("DSC_", "").copy(source = SubstitutionSource.NewName))[0])
        assertTrue(RenameEngine.isInvalid(replace("(", "").copy(regex = true)))
        assertTrue(RenameEngine.isInvalid(replace("a", "$3").copy(regex = true)))
        assertFalse(RenameEngine.isInvalid(replace("(a)|b", "$1").copy(regex = true)))
        assertFalse(RenameEngine.isInvalid(replace("(", "")))
    }

    @Test
    fun `names are safe`() {
        assertEquals("a-b-c-d.JPG", names(two, text("a/b:c?d"))[0])
        assertEquals("hidden.JPG", names(two, text(" .hidden "))[0])
        assertEquals("", names(two, text(" . "))[0])
    }

    @Test
    fun `problems are found before renaming`() {
        fun problems(elements: List<RenameElement>, items: List<RenameItem> = two, existing: List<String> = emptyList()) =
            RenameEngine.plan(items, elements) { existing }.map { it.problem }
        assertEquals(RenameProblem.EmptyName, problems(listOf(RenameElement(ElementKind.Metadata)))[0])
        assertEquals(RenameProblem.TooLong, problems(listOf(text("x".repeat(260))))[0])
        assertEquals(List(2) { RenameProblem.Duplicate }, problems(listOf(text("x")), listOf(photo("a.jpg"), photo("b.JPG"))))
        assertEquals(RenameProblem.Exists, problems(listOf(text("X")), listOf(photo("a.jpg")), listOf("a.jpg", "x.jpg"))[0])
        // De naam komt vrij omdat dat bestand zelf ook hernoemd wordt.
        assertNull(problems(listOf(RenameElement(ElementKind.CurrentName, letterCase = LetterCase.Lower)), existing = listOf("DSC_1.JPG"))[0])
        assertEquals(RenameProblem.NoCaptureDate, problems(listOf(RenameElement(ElementKind.DateTime)), listOf(RenameItem("/a/b.jpg", 0)))[0])
    }

    private fun files(vararg names: String) = names.map { name -> temp.newFile(name).apply { writeText(name) }.path }
    private fun contents() = temp.root.listFiles().orEmpty().associate { it.name to it.readText() }
    private fun move(from: String, to: String) {
        if (File(to).exists() || !File(from).renameTo(File(to))) throw IOException(to)
    }

    @Test
    fun `files can swap names`() {
        val (a, b, c) = files("1.jpg", "2.jpg", "3.jpg")
        RenameEngine.execute(listOf(a to b, b to a, c to c.replace("3.jpg", "4.jpg")), { _, from, to -> move(from, to) })
        assertEquals(mapOf("1.jpg" to "2.jpg", "2.jpg" to "1.jpg", "4.jpg" to "3.jpg"), contents())
    }

    @Test
    fun `a failure puts everything back`() {
        val (a, b, c) = files("1.jpg", "2.jpg", "3.jpg")
        val before = contents()
        val bad = c.replace("3.jpg", "stuk.jpg")
        val failure = runCatching {
            RenameEngine.execute(listOf(a to b, b to a, c to bad), { _, from, to -> if (to == bad) throw IOException() else move(from, to) })
        }.exceptionOrNull() as RenameFailure
        assertEquals(c, failure.file)
        assertTrue(failure.stranded.isEmpty())
        assertEquals(before, contents())
    }

    @Test
    fun `video dates are read, the 1904 default is ignored`() {
        assertEquals(2026, MetadataReader.parseVideoDate("20260419T101530.000Z")?.year)
        assertNull(MetadataReader.parseVideoDate("19040101T000000.000Z"))
        assertNull(MetadataReader.parseVideoDate("onzin"))
    }
}
