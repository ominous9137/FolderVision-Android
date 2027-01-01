package app.foldervision.tablet

import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.unit.dp
import androidx.exifinterface.media.ExifInterface
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.time.LocalDate
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1480dp-h924dp-land-xhdpi")
class BrowserTest {
    @get:Rule
    val temp = TemporaryFolder()

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private lateinit var panes: PanesViewModel
    private val model get() = panes.panes.first()
    private lateinit var settings: Settings
    private lateinit var trip: String

    @Before
    fun setUp() {
        trip = temp.newFolder("Foto", "2026", "vakantie").path
        temp.newFolder("Foto", "2025")
        temp.newFolder("Muziek")
        listOf("DJI_1.JPG", "DJI_2.JPG", "DJI_10.JPG").forEach { picture(File(trip, it)) }
        settings = Settings(compose.activity)
        panes = newPanes()
        compose.setContent { FolderVisionTheme { BrowserScreen(panes) } }
        compose.runOnUiThread { panes.refresh() }
        waitForText("Tablet", "tree")
    }

    private fun newPanes() = PanesViewModel(
        settings,
        volumes = { listOf(Volume(temp.root.path, "Tablet")) },
        mediaIndex = { folder, _ ->
            File(folder).walk().filter { it.isFile }.associate {
                val taken = days[it.name]?.atTime(12, 0)?.atZone(ZoneId.systemDefault())?.toInstant()?.toEpochMilli() ?: 0
                it.path.lowercase() to MediaDetails(Uri.parse("content://test/${it.name}"), it.length(), 0, 0, 0, 4000, 2250, "image/jpeg", taken)
            }
        },
        renamer = { _, from, to -> check(!File(to).exists() && File(from).renameTo(File(to))) },
        ratings = TestRatings,
        trash = { trashed.map { TrashedItem(Uri.parse("content://test/${it.name}"), it.name, false, System.currentTimeMillis() + 86_500_000L * 30) } },
        copies = { item, remove, number -> Uri.parse("content://copy/$number/${item.name}/${remove.size}") },
    ).apply {
        requestTrash = { uris, trash -> if (mayWrite) uris.onEach { move(it, trash) } else emptyList() }
        requestDelete = { uris -> uris.onEach { uri -> trashed.single { it.name == uri.lastPathSegment }.delete() } }
        openShare = { uris, type -> shared += uris.map { it.toString() } to type; true }
        requestWrite = { mayWrite }
        prepareRating = { true }
        seesAllFiles = { allFiles }
        requestAllFiles = { asked++ }
    }

    /** Bewaart echt in het bestand, zonder de mediabibliotheek van Android. */
    private object TestRatings : RatingStore {
        override fun read(path: String) = runCatching { RatedCopy.read(File(path)) }.getOrNull() ?: 0

        override fun write(uri: Uri, path: String, rating: Int) {
            val copy = File("$path.tmp")
            RatedCopy.create(File(path), copy, File(path).extension, rating)
            check(copy.renameTo(File(path)))
        }
    }

    private var mayWrite = true
    private var allFiles = false
    private var asked = 0
    private val days = mutableMapOf<String, LocalDate>()
    private val shared = mutableListOf<Pair<List<String>, String>>()
    private val bin get() = File(temp.root, ".bin").apply { mkdirs() }
    private val trashed get() = bin.listFiles().orEmpty().sorted()

    private fun move(uri: Uri, trash: Boolean) {
        val name = uri.lastPathSegment!!
        val (from, to) = if (trash) File(trip, name) to File(bin, name) else File(bin, name) to File(trip, name)
        check(from.renameTo(to))
    }

    private fun picture(file: File) = file.outputStream().use {
        Bitmap.createBitmap(60, 40, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.BLUE) }
            .compress(Bitmap.CompressFormat.JPEG, 90, it)
    }

    private fun inside(text: String, tag: String): SemanticsMatcher =
        hasText(text) and hasAnyAncestor(hasTestTag(tag))

    /** Laat ook het lezen van mappen op de achtergrond afronden. */
    private fun waitUntil(condition: () -> Boolean) = compose.waitUntil(5_000) {
        compose.waitForIdle()
        condition()
    }

    private fun waitForText(text: String, tag: String) = waitUntil {
        compose.onAllNodes(inside(text, tag)).fetchSemanticsNodes().isNotEmpty()
    }

    private fun tap(text: String, tag: String) {
        waitForText(text, tag)
        compose.onNode(inside(text, tag)).performClick()
    }

    private fun openTrip() {
        tap("Foto", "tree")
        tap("2026", "tree")
        tap("vakantie", "tree")
        waitForText("DJI_1.JPG", "grid")
    }

    @Test
    fun `folders stay visible next to an open photo`() {
        openTrip()
        tap("DJI_1.JPG", "grid")
        compose.onNodeWithTag("viewer").assertIsDisplayed()
        compose.onNodeWithText("1/3").assertIsDisplayed()
        compose.onNodeWithTag("tree").assertIsDisplayed()
        val sidebar = compose.onNodeWithTag("sidebar").getUnclippedBoundsInRoot()
        val viewer = compose.onNodeWithTag("viewer").getUnclippedBoundsInRoot()
        assertTrue(viewer.left >= sidebar.right)

        compose.onNodeWithTag("viewer").performTouchInput { swipeLeft() }
        waitUntil { model.openFile?.endsWith("DJI_2.JPG") == true }
        compose.onNodeWithText("2/3").assertIsDisplayed()

        tap("2025", "tree")
        waitUntil { model.openFile == null && model.contents != null }
        compose.onNodeWithText("Geen foto's of video's in deze map").assertIsDisplayed()
    }

    @Test
    fun `full screen hides the folders and back returns step by step`() {
        openTrip()
        tap("DJI_1.JPG", "grid")
        compose.onNodeWithContentDescription("Volledig scherm").performClick()
        compose.onNodeWithTag("sidebar").assertDoesNotExist()
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithTag("sidebar").assertIsDisplayed()
        compose.onNodeWithTag("viewer").assertIsDisplayed()
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithTag("grid").assertIsDisplayed()
    }

    @Test
    fun `a favorite becomes the only folder in the tree and is remembered`() {
        openTrip()
        compose.onNode(inside("2026", "tree")).performTouchInput { longClick() }
        compose.onNodeWithText("Toevoegen aan favorieten").performClick()
        tap("2026", "favorites")
        waitUntil { model.tree.first().folder.name == "2026" }
        compose.onNode(inside("Muziek", "tree")).assertDoesNotExist()
        compose.onNode(inside("vakantie", "tree")).assertIsDisplayed()

        val restarted = newPanes().panes.single()
        assertEquals(listOf("${temp.root.path}/Foto/2026"), restarted.favorites)
        assertEquals("${temp.root.path}/Foto/2026", restarted.root)

        compose.onNodeWithText("Alle mappen").performClick()
        waitForText("Muziek", "tree")
        assertNull(settings.root)
    }

    private fun files() = File(trip).list().orEmpty().toSet()

    @Test
    fun `all selected files are renamed, and undo restores them`() {
        openTrip()
        settings.renameSettings = RenameSettings(
            listOf(RenameElement(ElementKind.Text, text = "trip-"), RenameElement(ElementKind.SequenceNumber)),
        )
        val before = files()
        compose.onNodeWithContentDescription("Selecteren").performClick()
        compose.onNodeWithText("Alles selecteren").performClick()
        compose.onNodeWithText("3 geselecteerd").assertIsDisplayed()
        compose.onNodeWithText("Hernoemen").performClick()
        waitForText("trip-003.JPG", "preview")
        compose.onNodeWithTag("tree").assertIsDisplayed()

        // Zonder toestemming gebeurt er niets.
        mayWrite = false
        compose.onNodeWithText("Hernoemen").performClick()
        waitUntil { !model.busy }
        assertEquals(before, files())
        mayWrite = true
        compose.onNodeWithText("Hernoemen").performClick()
        waitForText("trip-001.JPG", "grid")
        assertEquals(setOf("trip-001.JPG", "trip-002.JPG", "trip-003.JPG"), files())

        compose.onNodeWithText("Ongedaan maken").performClick()
        waitForText("DJI_1.JPG", "grid")
        assertEquals(before, files())
    }

    @Test
    fun `columns can be turned off and are remembered`() {
        openTrip()
        compose.onNodeWithContentDescription("Details tonen").performClick()
        waitForText("DJI_1.JPG", "list")
        compose.onAllNodes(inside("4000 × 2250", "list")).assertCountEquals(3)
        compose.onAllNodes(inside("16:9", "list")).assertCountEquals(3)
        compose.onNodeWithContentDescription("Kolommen kiezen").performClick()
        compose.onAllNodes(hasText("Verhouding")).onLast().performClick()
        compose.onAllNodes(inside("16:9", "list")).assertCountEquals(0)
        assertTrue(DetailColumn.Ratio !in newPanes().panes.single().columns)
    }

    private fun stored(name: String) = RatedCopy.read(File(trip, name))

    private fun closeMenu() = compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }

    @Test
    fun `an open photo gets stars, and the filter leaves it open until you close it`() {
        openTrip()
        compose.runOnUiThread { model.changeFilter(MediaFilter(minimumRating = 3)) }
        waitUntil { model.contents?.media?.isEmpty() == true && !model.readingRatings }
        compose.onNodeWithText("Niets in deze map past bij de filter").assertIsDisplayed()
        compose.onNodeWithText("Filter wissen").performClick()

        tap("DJI_2.JPG", "grid")
        compose.onNodeWithContentDescription("4 sterren").performClick()
        waitUntil { stored("DJI_2.JPG") == 4 }
        compose.runOnUiThread { model.changeFilter(MediaFilter(minimumRating = 3)) }
        compose.onNodeWithContentDescription("2 sterren").performClick()
        waitUntil { stored("DJI_2.JPG") == 2 }
        compose.onNodeWithTag("viewer").assertIsDisplayed()
        compose.onNodeWithContentDescription("Sluiten").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Niets in deze map past bij de filter").assertIsDisplayed()

        // Zonder toestemming komt de oude waarde terug.
        compose.onNodeWithText("Filter wissen").performClick()
        mayWrite = false
        tap("DJI_2.JPG", "grid")
        compose.onNodeWithContentDescription("5 sterren").performClick()
        waitUntil { model.contents!!.media.single { it.name == "DJI_2.JPG" }.rating == 2 }
        assertEquals(2, stored("DJI_2.JPG"))
    }

    @Test
    fun `a selection is rated at once, and a second tap clears it`() {
        File(trip, "film.mp4").writeText("x")
        openTrip()
        compose.onNodeWithContentDescription("Selecteren").performClick()
        compose.onNodeWithText("Alles selecteren").performClick()
        compose.onNodeWithContentDescription("5 sterren").performClick()
        waitUntil { listOf("DJI_1.JPG", "DJI_2.JPG", "DJI_10.JPG").all { stored(it) == 5 } }
        compose.onNodeWithText("1 bestand kan geen sterren krijgen", substring = true).assertIsDisplayed()
        compose.onNodeWithText("4 geselecteerd").assertIsDisplayed()
        compose.onNode(hasContentDescription("5 sterren") and hasAnyAncestor(hasTestTag("rating"))).performClick()
        waitUntil { stored("DJI_10.JPG") == 0 && stored("DJI_1.JPG") == 0 }
    }

    @Test
    fun `the filter menu shows videos, stars and subfolders`() {
        File(trip, "film.mp4").writeText("x")
        TestRatings.write(Uri.EMPTY, "$trip/DJI_10.JPG", 4)
        openTrip()
        compose.onNodeWithContentDescription("Filteren").performClick()
        compose.onNodeWithText("Alleen video's").performClick()
        waitUntil { model.contents!!.media.map { it.name } == listOf("film.mp4") }
        compose.onNodeWithText("Alleen foto's").performClick()
        waitUntil { model.contents!!.media.size == 3 }
        compose.onNode(hasContentDescription("4 sterren") and hasAnyAncestor(hasTestTag("filter")), useUnmergedTree = true).performClick()
        waitUntil { model.contents!!.media.map { it.name } == listOf("DJI_10.JPG") }
        compose.onNodeWithText("Submappen mee tonen").performClick()
        closeMenu()
        compose.onNodeWithText("1 foto, 3 verborgen, andere bestanden niet zichtbaar").assertIsDisplayed()

        compose.runOnUiThread { model.select(temp.root.path) }
        waitForText("DJI_10.JPG", "grid")
        compose.onNode(inside("Foto/2026/vakantie", "grid")).assertExists()
        compose.onNode(inside("Muziek", "grid")).assertDoesNotExist()
    }

    @Test
    fun `dragging the divider changes the width and keeps it`() {
        compose.onNodeWithTag("divider").performTouchInput {
            down(center)
            moveBy(androidx.compose.ui.geometry.Offset(100.dp.toPx(), 0f))
            up()
        }
        compose.waitForIdle()
        assertEquals(420f, settings.sidebarWidth, 1f)
    }

    private fun pane(index: Int, matcher: SemanticsMatcher) =
        compose.onNode(matcher and hasAnyAncestor(hasTestTag("pane$index")), useUnmergedTree = true)

    private fun tapIn(index: Int, text: String, tag: String) {
        waitUntil { runCatching { pane(index, inside(text, tag)).assertExists() }.isSuccess }
        pane(index, inside(text, tag)).performClick()
    }

    private fun openSecond() {
        compose.onNodeWithContentDescription("Venster splitsen").performClick()
        waitUntil { panes.split && panes.panes[1].selected == model.selected && panes.panes[1].contents != null }
    }

    private fun systemBack() = compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }

    @Test
    fun `each half has its own root folder, and both come back after a restart`() {
        openTrip()
        openSecond()
        compose.runOnUiThread {
            panes.panes[0].useAsRoot("${temp.root.path}/Foto")
            panes.panes[1].useAsRoot("${temp.root.path}/Muziek")
        }
        waitUntil { panes.panes.map { it.tree.first().folder.name } == listOf("Foto", "Muziek") }
        pane(1, inside("Muziek", "tree")).assertIsDisplayed()
        val left = compose.onNodeWithTag("pane0").getUnclippedBoundsInRoot()
        val right = compose.onNodeWithTag("pane1").getUnclippedBoundsInRoot()
        assertTrue(right.left >= left.right)

        val restarted = newPanes()
        assertEquals(listOf("Foto", "Muziek"), restarted.panes.map { File(it.root!!).name })

        // Sluit je links, dan blijft rechts over, ook de volgende keer.
        pane(0, hasContentDescription("Dit venster sluiten")).performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("pane1").assertDoesNotExist()
        assertEquals("Muziek", File(newPanes().panes.single().root!!).name)
    }

    @Test
    fun `back works in the half you touched last, and full screen keeps the other half`() {
        openTrip()
        openSecond()
        tapIn(0, "DJI_1.JPG", "grid")
        tapIn(1, "DJI_2.JPG", "grid")
        waitUntil { panes.panes.map { File(it.openFile.orEmpty()).name } == listOf("DJI_1.JPG", "DJI_2.JPG") }
        pane(0, hasContentDescription("Volledig scherm")).performClick()
        compose.waitForIdle()
        val whole = compose.onNodeWithTag("pane0").getUnclippedBoundsInRoot()
        assertEquals(1480f, (whole.right - whole.left).value, 1f)
        systemBack()
        pane(1, hasTestTag("viewer")).assertIsDisplayed()
        systemBack()
        waitUntil { panes.panes[0].openFile == null }
        assertTrue(panes.panes[1].openFile != null)
    }

    @Test
    fun `stars and new names show up in the other half`() {
        openTrip()
        openSecond()
        tapIn(0, "DJI_1.JPG", "grid")
        waitUntil { model.openFile != null }
        pane(0, hasContentDescription("4 sterren") and hasAnyAncestor(hasTestTag("rating"))).performClick()
        waitUntil { stored("DJI_1.JPG") == 4 }
        waitUntil { panes.panes[1].contents!!.media.single { it.name == "DJI_1.JPG" }.rating == 4 }

        settings.renameSettings = RenameSettings(
            listOf(RenameElement(ElementKind.Text, text = "trip-"), RenameElement(ElementKind.SequenceNumber)),
        )
        compose.runOnUiThread {
            // Links staat hetzelfde bestand klaar om te hernoemen; dat vervalt.
            model.closeFile()
            model.toggleSelectAll()
            model.startRename()
            panes.panes[1].toggleSelectAll()
            panes.panes[1].startRename()
        }
        waitUntil { panes.panes[1].renaming?.ready == true }
        compose.runOnUiThread { panes.panes[1].performRename() }
        waitUntil { panes.panes.all { pane -> pane.contents!!.media.map { it.name } == listOf("trip-001.JPG", "trip-002.JPG", "trip-003.JPG") } }
        assertNull(model.renaming)
    }

    @Test
    @Config(qualifiers = "w924dp-h1480dp-port-xhdpi")
    fun `upright the halves are stacked, and the bar between them moves`() {
        openTrip()
        openSecond()
        val top = compose.onNodeWithTag("pane0").getUnclippedBoundsInRoot()
        val bottom = compose.onNodeWithTag("pane1").getUnclippedBoundsInRoot()
        assertTrue(bottom.top >= top.bottom)
        compose.onNodeWithTag("paneDivider").performTouchInput {
            down(center)
            moveBy(androidx.compose.ui.geometry.Offset(0f, 148.dp.toPx()))
            up()
        }
        compose.waitForIdle()
        assertEquals(0.6f, settings.splitFraction, 0.01f)
    }

    @Test
    fun `the folder column of each half can be made wider and narrower`() {
        openTrip()
        openSecond()
        fun drag(index: Int, by: Int) {
            pane(index, hasTestTag("divider")).performTouchInput {
                down(center)
                repeat(10) { moveBy(androidx.compose.ui.geometry.Offset((by / 10).dp.toPx(), 0f)) }
                up()
            }
            compose.waitForIdle()
        }
        drag(0, 100)
        drag(1, 60)
        assertEquals(listOf(340f, 300f), panes.panes.map { it.sidebarWidth })
        drag(1, -80)
        assertEquals(listOf(340f, 220f), panes.panes.map { it.sidebarWidth })
        val sidebar = pane(1, hasTestTag("sidebar")).getUnclippedBoundsInRoot()
        assertEquals(220f, (sidebar.right - sidebar.left).value, 1f)
    }

    @Test
    fun `long folder names can be read by sliding the folders sideways`() {
        // De testomgeving tekent heel smalle letters.
        val name = "lange mapnaam ".repeat(17).trim()
        val deep = temp.newFolder("Foto", "a", "b", "c", "d", "e", "f", "g", "h", name).path
        openTrip()
        openSecond()
        compose.runOnUiThread { panes.panes[1].select(deep) }
        waitUntil { runCatching { pane(1, inside(name, "tree")).assertExists() }.isSuccess }
        val label = pane(1, inside(name, "tree"))
        val sidebar = pane(1, hasTestTag("sidebar")).getUnclippedBoundsInRoot()
        fun menu() = pane(1, hasContentDescription("Opties voor deze map") and hasAnyAncestor(hasTestTag("tree"))).getUnclippedBoundsInRoot()
        val before = label.getUnclippedBoundsInRoot()
        assertTrue(before.right > sidebar.right)
        assertTrue(menu().right <= sidebar.right)
        pane(1, hasTestTag("tree")).performTouchInput {
            down(androidx.compose.ui.geometry.Offset(230.dp.toPx(), 100.dp.toPx()))
            repeat(20) { moveBy(androidx.compose.ui.geometry.Offset(-50.dp.toPx(), 0f)) }
            up()
        }
        compose.waitForIdle()
        assertTrue(label.getUnclippedBoundsInRoot().right <= menu().left + 1.dp)
        assertTrue(menu().right <= sidebar.right)
    }

    private fun names() = model.contents?.media.orEmpty().map { it.name }

    @Test
    @Config(qualifiers = "w411dp-h914dp-port-xxhdpi")
    fun `on a phone you see the folders or the photos, and back returns to the folders`() {
        compose.onNodeWithTag("content").assertDoesNotExist()
        compose.onNodeWithTag("tree").assertIsDisplayed()
        compose.onNodeWithContentDescription("Openklappen").performClick()
        tap("2026", "tree")
        compose.onNodeWithTag("tree").assertDoesNotExist()
        tap("vakantie", "grid")
        waitForText("DJI_1.JPG", "grid")
        val grid = compose.onNodeWithTag("grid").getUnclippedBoundsInRoot()
        assertEquals(411f, (grid.right - grid.left).value, 1f)
        // Drie miniaturen naast elkaar.
        val tops = listOf("DJI_1.JPG", "DJI_2.JPG", "DJI_10.JPG").map { compose.onNode(inside(it, "grid")).getUnclippedBoundsInRoot().top }
        assertEquals(1, tops.distinct().size)

        tap("DJI_1.JPG", "grid")
        compose.onNodeWithTag("viewer").assertIsDisplayed()
        compose.onNodeWithContentDescription("Delen").assertIsDisplayed()
        compose.onNodeWithContentDescription("Diavoorstelling").assertIsDisplayed()
        // De mappen even bekijken, en dan terug naar de foto.
        compose.onNodeWithContentDescription("Mappenvenster tonen of verbergen").performClick()
        compose.onNodeWithTag("tree").assertIsDisplayed()
        systemBack()
        compose.onNodeWithTag("viewer").assertIsDisplayed()
        systemBack()
        compose.onNodeWithTag("grid").assertIsDisplayed()
        systemBack()
        waitForText("vakantie", "grid")
        systemBack()
        compose.onNodeWithTag("tree").assertIsDisplayed()
        compose.waitForIdle()
        assertTrue(!model.handlesBack)
    }

    @Test
    fun `searching looks in subfolders and ends where it began`() {
        picture(File(temp.root, "Foto/2025/Strand.jpg"))
        days["DJI_1.JPG"] = LocalDate.of(2024, 7, 12)
        days["DJI_2.JPG"] = LocalDate.of(2024, 8, 1)
        days["Strand.jpg"] = LocalDate.of(2025, 7, 3)
        tap("Foto", "tree")
        waitForText("2026", "grid")
        compose.onNodeWithContentDescription("Zoeken").performClick()
        compose.onNodeWithTag("search").performTextInput("strand")
        waitUntil { names() == listOf("Strand.jpg") }
        compose.onNodeWithTag("search").performTextClearance()
        waitUntil { names().size == 4 }

        compose.onNodeWithText("Datum").performClick()
        compose.onNode(inside("2025", "dates")).assertExists()
        compose.onNode(inside("2024", "dates")).performClick()
        compose.onNode(inside("jul", "dates")).performClick()
        compose.onNode(hasText("Zoeken") and hasClickAction()).performClick()
        waitUntil { names() == listOf("DJI_1.JPG") }
        compose.onNodeWithText("juli 2024").assertIsDisplayed()

        systemBack()
        waitForText("2026", "grid")
        assertTrue(!model.includeSubfolders && !model.searching)
    }

    @Test
    fun `on this day shows earlier years, the last one first`() {
        val today = LocalDate.now()
        // Op 29 februari bestaat dezelfde dag vorig jaar niet.
        org.junit.Assume.assumeTrue(today.dayOfYear != 60)
        days["DJI_1.JPG"] = today.minusYears(3)
        days["DJI_2.JPG"] = today.minusYears(1)
        days["DJI_10.JPG"] = today
        // Deze datum kent Android niet; ze staat enkel in de foto zelf.
        picture(File(trip, "oud.jpg"))
        ExifInterface(File(trip, "oud.jpg")).run {
            setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, java.time.format.DateTimeFormatter.ofPattern("yyyy:MM:dd 12:00:00").format(today.minusYears(2)))
            saveAttributes()
        }
        compose.onNodeWithText("Op deze dag").performClick()
        waitUntil { names() == listOf("DJI_2.JPG", "oud.jpg", "DJI_1.JPG") }
        compose.onNodeWithText("3 jaar geleden").assertIsDisplayed()
        // Vanuit een lege map kun je overal zoeken.
        compose.runOnUiThread { model.select("${temp.root.path}/Muziek"); model.openSearch(); model.changeFilter(MediaFilter(query = "dji")) }
        waitUntil { !model.loading && model.contents != null }
        compose.onNodeWithText("In alle mappen zoeken").performClick()
        waitUntil { names().size == 3 }
    }

    @Test
    fun `a deleted photo makes place for the next, and comes back`() {
        openTrip()
        tap("DJI_2.JPG", "grid")
        mayWrite = false
        compose.onNodeWithContentDescription("Verwijderen").performClick()
        waitUntil { !model.busy }
        assertTrue(model.openFile!!.endsWith("DJI_2.JPG"))
        mayWrite = true
        compose.onNodeWithContentDescription("Verwijderen").performClick()
        waitUntil { model.openFile?.endsWith("DJI_10.JPG") == true && !model.busy }
        compose.onNodeWithText("2/2").assertIsDisplayed()
        compose.onNodeWithTag("viewer").assertIsDisplayed()
        // Ook de laatste, dan komt die ervoor.
        compose.onNodeWithContentDescription("Verwijderen").performClick()
        waitUntil { model.openFile?.endsWith("DJI_1.JPG") == true && !model.busy }
        compose.onNodeWithText("1 bestand in de prullenbak").assertIsDisplayed()
        compose.onNodeWithText("Ongedaan maken").performClick()
        waitUntil { names() == listOf("DJI_1.JPG", "DJI_10.JPG") }

        compose.onNodeWithText("Prullenbak").performClick()
        waitForText("DJI_2.JPG", "trash")
        tap("DJI_2.JPG", "trash")
        compose.onNodeWithText("Terugzetten").performClick()
        waitUntil { names().size == 3 && model.trash?.isEmpty() == true }
        systemBack()
        waitForText("DJI_2.JPG", "grid")
    }

    @Test
    fun `deleting forever asks first`() {
        openTrip()
        compose.runOnUiThread { model.moveToTrash(model.contents!!.media.take(2)) }
        waitUntil { trashed.size == 2 && !model.busy }
        compose.onNodeWithText("Prullenbak").performClick()
        tap("DJI_1.JPG", "trash")
        compose.onNodeWithText("Definitief wissen").performClick()
        compose.onNodeWithText("1 bestand definitief wissen?").assertIsDisplayed()
        compose.onNodeWithText("Annuleren").performClick()
        assertEquals(2, trashed.size)
        compose.onNodeWithText("Definitief wissen").performClick()
        compose.onAllNodes(hasText("Definitief wissen")).onLast().performClick()
        waitUntil { trashed.map { it.name } == listOf("DJI_2.JPG") }
    }

    @Test
    fun `sharing asks what to remove and remembers it`() {
        openTrip()
        tap("DJI_1.JPG", "grid")
        compose.onNodeWithContentDescription("Delen").performClick()
        compose.onNode(hasText("Locatie") and isToggleable()).assertIsOn()
        compose.onNode(hasText("Locatie") and isToggleable()).performClick()
        compose.onNodeWithText("Je deelt de bestanden zoals ze zijn, met alle gegevens erin.").assertIsDisplayed()
        fun confirm() = compose.onNode(hasText("Delen") and hasClickAction()).performClick()
        confirm()
        waitUntil { shared.size == 1 }
        assertEquals(listOf("content://test/DJI_1.JPG") to "image/*", shared[0])

        compose.onNodeWithContentDescription("Delen").performClick()
        compose.onNode(hasText("Alles verwijderen") and isToggleable()).performClick()
        compose.onNode(hasText("Datum en tijd") and isToggleable()).assertIsOn()
        confirm()
        waitUntil { shared.size == 2 }
        assertEquals(listOf("content://copy/1/DJI_1.JPG/4"), shared[1].first)
        assertEquals(Personal.entries.toSet(), settings.shareRemoves)
    }

    @Test
    fun `a slideshow fills the screen, goes round and returns to its photo`() {
        openTrip()
        tap("DJI_2.JPG", "grid")
        compose.onNodeWithContentDescription("Diavoorstelling").performClick()
        compose.onNodeWithTag("slideshow").assertIsDisplayed()
        compose.onNodeWithTag("sidebar").assertDoesNotExist()
        compose.runOnUiThread { model.slideshow!!.togglePlaying() }
        compose.waitForIdle()
        assertEquals("DJI_2.JPG", model.slideshow!!.current.name)
        repeat(2) { compose.onNodeWithContentDescription("Volgende").performClick() }
        assertEquals("DJI_1.JPG", model.slideshow!!.current.name)
        compose.onNodeWithContentDescription("Willekeurige volgorde").performClick()
        assertEquals("DJI_1.JPG", model.slideshow!!.current.name)
        systemBack()
        compose.waitForIdle()
        compose.onNodeWithTag("viewer").assertIsDisplayed()
        assertTrue(model.openFile!!.endsWith("DJI_1.JPG"))
        compose.onNodeWithTag("sidebar").assertIsDisplayed()
    }

    @Test
    fun `information stays open while you go to the next photo`() {
        ExifInterface(File(trip, "DJI_1.JPG")).run { setLatLong(50.5, 4.25); setAttribute(ExifInterface.TAG_MODEL, "Testcamera"); saveAttributes() }
        openTrip()
        tap("DJI_1.JPG", "grid")
        compose.onNodeWithContentDescription("Informatie").performClick()
        waitForText("Testcamera", "info")
        compose.onNode(inside("50.50000, 4.25000", "info")).assertExists()
        compose.onNodeWithTag("viewer").performTouchInput { swipeLeft() }
        waitForText("DJI_2.JPG", "info")
        waitForText("Geen locatie in dit bestand", "info")
    }

    @Test
    fun `a folder never looks empty while other files may be in it`() {
        openTrip()
        compose.onNodeWithText("3 foto's, andere bestanden niet zichtbaar").assertIsDisplayed()
        tap("Muziek", "tree")
        waitForText("Geen foto's of video's in deze map", "content")
        compose.onNodeWithText("Er kunnen wel andere bestanden in staan", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Andere bestanden tonen").performClick()
        assertEquals(1, asked)

        File(temp.root, "Muziek/lied.mp3").writeText("x")
        allFiles = true
        compose.runOnUiThread { panes.refresh() }
        waitForText("lied.mp3", "grid")
        compose.onNodeWithText("1 ander bestand").assertIsDisplayed()

        compose.runOnUiThread { model.toggleOthers() }
        compose.onNodeWithText("Geen foto's of video's in deze map, wel 1 ander bestand").assertIsDisplayed()
        assertEquals(false, settings.showOthers)
        compose.onNodeWithText("Andere bestanden tonen").performClick()
        waitForText("lied.mp3", "grid")

        tap("2025", "tree")
        waitForText("Geen bestanden in deze map", "content")
        File(temp.root, "Foto/2025/.nomedia").writeText("")
        compose.runOnUiThread { panes.refresh() }
        waitForText("In deze map staan enkel verborgen bestanden of mappen", "content")
    }

    @Test
    fun `other files are shown but never selected, filtered by stars or trashed`() {
        allFiles = true
        File(trip, "route.pdf").writeText("pdf")
        openTrip()
        waitForText("route.pdf", "grid")
        compose.onNodeWithText("3 foto's, 1 ander bestand").assertIsDisplayed()
        compose.onNode(inside("route.pdf", "grid") and hasClickAction()).assertDoesNotExist()
        compose.runOnUiThread { model.startSelection(); model.toggleSelectAll() }
        assertEquals(3, model.selectedMedia().size)
        compose.runOnUiThread { model.moveToTrash(model.selectedMedia()) }
        waitUntil { model.contents?.media?.isEmpty() == true }
        // De map is haar foto's kwijt, maar niet leeg.
        compose.onNode(inside("route.pdf", "grid")).assertIsDisplayed()
        compose.runOnUiThread { model.changeFilter(MediaFilter(MediaKind.Photos)) }
        compose.onNodeWithText("Niets in deze map past bij de filter").assertIsDisplayed()
        compose.runOnUiThread { model.changeFilter(MediaFilter()); model.toggleListView() }
        waitForText("route.pdf", "list")
        compose.onNode(inside("PDF", "list")).assertIsDisplayed()
    }
}
