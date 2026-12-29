package app.foldervision.tablet

import android.content.Context
import android.net.Uri
import android.os.Looper
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

/**
 * fragmented.mp4: zes stukken van één seconde, zonder inhoudstafel en zonder duur.
 * fragmented-mfra.mp4: hetzelfde, met een inhoudstafel achteraan maar ook zonder duur.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FragmentedVideoTest {
    @get:Rule
    val temp = TemporaryFolder()

    private fun video(name: String = "fragmented.mp4", bytes: Int = Int.MAX_VALUE) = temp.newFile().apply {
        val all = FragmentedVideoTest::class.java.getResourceAsStream("/$name")!!.readBytes()
        writeBytes(all.copyOf(minOf(bytes, all.size)))
    }

    @Test
    fun `finds every fragment and the duration`() {
        val index = FragmentIndex.read(video())!!
        assertArrayEquals(LongArray(6) { it * 1_000_000L }, index.timesUs)
        assertArrayEquals(longArrayOf(1222, 3695, 5264, 6740, 8455, 10170), index.positions)
        assertEquals(6_000_000L, index.durationUs)
    }

    @Test
    fun `an interrupted recording keeps its complete fragments`() {
        assertEquals(2_000_000L, FragmentIndex.read(video(bytes = 5300))!!.durationUs)
    }

    @Test
    fun `other files have no fragments`() {
        assertNull(FragmentIndex.read(video(bytes = 1222)))
        assertNull(FragmentIndex.read(temp.newFile().apply { writeText("geen video, wel een bestand") }))
        assertNull(FragmentIndex.read(temp.newFile()))
    }

    @Test
    fun `the player can seek and knows the duration`() {
        assertEquals(6_000L, playerDuration(video()))
        assertEquals(6_000L, playerDuration(video("fragmented-mfra.mp4")))
    }

    /** De duur die de speler kent zodra hij kan spoelen. */
    private fun playerDuration(file: File): Long {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val player = ExoPlayer.Builder(context, DefaultMediaSourceFactory(context, SeekableExtractors(file))).build()
        try {
            player.setMediaItem(MediaItem.fromUri(Uri.fromFile(file)))
            player.prepare()
            val deadline = System.currentTimeMillis() + 10_000
            while (player.duration == C.TIME_UNSET && System.currentTimeMillis() < deadline) {
                shadowOf(Looper.getMainLooper()).idle()
                Thread.sleep(10)
            }
            assertTrue(player.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM))
            return player.duration
        } finally {
            player.release()
        }
    }
}
