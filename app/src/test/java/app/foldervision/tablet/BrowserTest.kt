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
import androidx.compose.ui.test.hasTestTag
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1480dp-h924dp-land-xhdpi")
class BrowserTest {
    @get:Rule
    val temp = TemporaryFolder()

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private lateinit var model: BrowserViewModel
    private lateinit var settings: Settings
    private lateinit var trip: String

    @Before
    fun setUp() {
        trip = temp.newFolder("Foto", "2026", "vakantie").path
        temp.newFolder("Foto", "2025")
        temp.newFolder("Muziek")
        listOf("DJI_1.JPG", "DJI_2.JPG", "DJI_10.JPG").forEach { picture(File(trip, it)) }
        settings = Settings(compose.activity)
        model = newModel()
        compose.setContent { FolderVisionTheme { BrowserScreen(model) } }
        compose.runOnUiThread { model.refresh() }
        waitForText("Tablet", "tree")
    }

    private fun newModel() = BrowserViewModel(
        settings,
        volumes = { listOf(Volume(temp.root.path, "Tablet")) },
        mediaIndex = { folder ->
            File(folder).listFiles().orEmpty().filter { it.isFile }.associate {
                it.name to MediaDetails(Uri.parse("content://test/${it.name}"), it.length(), 0, 0, 0, 4000, 2250, "image/jpeg")
            }
        },
        renamer = { _, from, to -> check(!File(to).exists() && File(from).renameTo(File(to))) },
    ).apply { requestWrite = { mayWrite } }

    private var mayWrite = true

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
        waitUntil { model.openFile == null }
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

        val restarted = newModel()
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
        assertTrue(DetailColumn.Ratio !in newModel().columns)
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
}
