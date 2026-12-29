package app.foldervision.tablet

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.IndexSeekMap
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.mp4.FragmentedMp4Extractor
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer

/**
 * Sommige camera's en apps bewaren een MP4 in losse stukken, zonder inhoudstafel. De speler kent dan de duur niet en
 * kan niet spoelen. Hier maken we die inhoudstafel zelf, uit de koppen van de stukken.
 */
@OptIn(UnstableApi::class)
class SeekableExtractors(private val file: File) : ExtractorsFactory {
    override fun createExtractors(): Array<Extractor> = DefaultExtractorsFactory().createExtractors()
        .map { if (it is FragmentedMp4Extractor) IndexedExtractor(it) else it }
        .toTypedArray()

    private inner class IndexedExtractor(private val original: Extractor) : Extractor by original {
        override fun init(output: ExtractorOutput) = original.init(
            object : ExtractorOutput by output {
                override fun seekMap(seekMap: SeekMap) {
                    val index = runCatching { FragmentIndex.read(file) }.getOrNull()
                    output.seekMap(index?.run { IndexSeekMap(positions, timesUs, durationUs) } ?: seekMap)
                }
            },
        )
    }
}

/** Waar je in een MP4 in stukken kunt beginnen met afspelen, en hoelang de video duurt. */
class FragmentIndex(val positions: LongArray, val timesUs: LongArray, val durationUs: Long) {
    private class Track(val id: Int, val timescale: Long, val isVideo: Boolean)

    /** Duur en vlaggen van een beeld als een stuk ze zelf niet vermeldt. */
    private class Defaults(val duration: Long, val flags: Int)

    /** Een box uit een MP4: [start] en [end] begrenzen de inhoud, zonder kop. */
    private class Box(val type: String, val start: Int, val end: Int)

    companion object {
        private const val MAX_HEADER_BOX = 64L * 1024 * 1024
        private const val NOT_A_KEY_FRAME = 0x10000

        /** Geeft null als het bestand niet uit stukken bestaat of er geen beginpunt in staat. */
        fun read(file: File): FragmentIndex? = RandomAccessFile(file, "r").use { input ->
            val length = input.length()
            var track: Track? = null
            var defaults = Defaults(0, 0)
            val positions = mutableListOf<Long>()
            val times = mutableListOf<Long>()
            var end = 0L
            var position = 0L
            while (position + 8 <= length) {
                input.seek(position)
                val shortSize = input.readInt().toLong() and 0xFFFFFFFFL
                val type = ByteArray(4).also(input::readFully).toString(Charsets.ISO_8859_1)
                val header = if (shortSize == 1L) 16 else 8
                val size = when (shortSize) {
                    0L -> length - position
                    1L -> if (position + 16 <= length) input.readLong() else break
                    else -> shortSize
                }
                // Een afgebroken opname kan eindigen met een half stuk.
                if (size < header || size > length - position) break
                if (type == "moov" || type == "moof") {
                    if (size > MAX_HEADER_BOX) return null
                    val data = ByteBuffer.wrap(ByteArray((size - header).toInt()).also(input::readFully))
                    val content = data.boxes(0, data.limit())
                    if (type == "moov") {
                        track = data.mainTrack(content) ?: return null
                        defaults = data.defaults(content, track.id)
                    } else {
                        val current = track ?: return null
                        for (part in content.filter { it.type == "traf" }) {
                            val boxes = data.boxes(part.start, part.end)
                            end = data.readPart(boxes, current.id, defaults, end) { keyFrame ->
                                if (positions.lastOrNull() != position) {
                                    positions += position
                                    times += keyFrame
                                }
                            }
                        }
                    }
                }
                position += size
            }
            val scale = track?.timescale ?: return null
            if (positions.isEmpty() || end <= 0) return null
            FragmentIndex(positions.toLongArray(), LongArray(times.size) { toUs(times[it], scale) }, toUs(end, scale))
        }

        private fun toUs(time: Long, scale: Long) = time / scale * 1_000_000 + time % scale * 1_000_000 / scale

        private fun ByteBuffer.boxes(start: Int, end: Int): List<Box> = buildList {
            var at = start
            while (at + 8 <= end) {
                val size = getInt(at).let { if (it == 0) end - at else it }
                if (size < 8 || size > end - at) break
                val type = String(ByteArray(4) { i -> this@boxes.get(at + 4 + i) }, Charsets.ISO_8859_1)
                add(Box(type, at + 8, at + size))
                at += size
            }
        }

        private fun ByteBuffer.boxes(parent: Box) = boxes(parent.start, parent.end)

        /** Het beeld, of het geluid als er geen beeld is. */
        private fun ByteBuffer.mainTrack(moov: List<Box>): Track? {
            val tracks = moov.filter { it.type == "trak" }.mapNotNull { trak ->
                val content = boxes(trak)
                val tkhd = content.find { it.type == "tkhd" } ?: return@mapNotNull null
                val mdia = boxes(content.find { it.type == "mdia" } ?: return@mapNotNull null)
                val mdhd = mdia.find { it.type == "mdhd" } ?: return@mapNotNull null
                val hdlr = mdia.find { it.type == "hdlr" } ?: return@mapNotNull null
                // Versie 1 bewaart de twee datums ervoor in 8 in plaats van 4 bytes.
                val id = getInt(tkhd.start + if (get(tkhd.start).toInt() == 1) 20 else 12)
                val timescale = getInt(mdhd.start + if (get(mdhd.start).toInt() == 1) 20 else 12)
                if (timescale <= 0) return@mapNotNull null
                Track(id, timescale.toLong(), isVideo = getInt(hdlr.start + 8) == 0x76696465) // "vide"
            }
            return tracks.find { it.isVideo } ?: tracks.firstOrNull()
        }

        private fun ByteBuffer.defaults(moov: List<Box>, trackId: Int): Defaults {
            val trex = moov.find { it.type == "mvex" }?.let { boxes(it) }
                ?.find { it.type == "trex" && getInt(it.start + 4) == trackId } ?: return Defaults(0, 0)
            return Defaults(unsigned(trex.start + 12), getInt(trex.start + 20))
        }

        /** Leest een stuk van één spoor, meldt het eerste sleutelbeeld en geeft de eindtijd. */
        private fun ByteBuffer.readPart(
            boxes: List<Box>, trackId: Int, defaults: Defaults, previousEnd: Long, onKeyFrame: (Long) -> Unit,
        ): Long {
            val tfhd = boxes.find { it.type == "tfhd" } ?: return previousEnd
            if (getInt(tfhd.start + 4) != trackId) return previousEnd
            val present = getInt(tfhd.start)
            var at = tfhd.start + 8
            if (present and 0x01 != 0) at += 8
            if (present and 0x02 != 0) at += 4
            val duration = if (present and 0x08 != 0) unsigned(at).also { at += 4 } else defaults.duration
            if (present and 0x10 != 0) at += 4
            val flags = if (present and 0x20 != 0) getInt(at) else defaults.flags

            var time = boxes.find { it.type == "tfdt" }?.let {
                if (get(it.start).toInt() == 1) getLong(it.start + 4) else unsigned(it.start + 4)
            } ?: previousEnd
            var found = false
            for (trun in boxes.filter { it.type == "trun" }) {
                val fields = getInt(trun.start)
                val count = getInt(trun.start + 4)
                at = trun.start + 8
                if (fields and 0x01 != 0) at += 4
                val firstFlags = if (fields and 0x04 != 0) getInt(at).also { at += 4 } else null
                for (sample in 0 until count) {
                    val sampleDuration = if (fields and 0x100 != 0) unsigned(at).also { at += 4 } else duration
                    if (fields and 0x200 != 0) at += 4
                    val ownFlags = if (fields and 0x400 != 0) getInt(at).also { at += 4 } else flags
                    if (fields and 0x800 != 0) at += 4
                    val sampleFlags = if (sample == 0 && firstFlags != null) firstFlags else ownFlags
                    if (!found && sampleFlags and NOT_A_KEY_FRAME == 0) {
                        found = true
                        onKeyFrame(time)
                    }
                    time += sampleDuration
                }
            }
            return maxOf(time, previousEnd)
        }

        private fun ByteBuffer.unsigned(at: Int) = getInt(at).toLong() and 0xFFFFFFFFL
    }
}
