package app.foldervision.tablet

import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.provider.MediaStore
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest

private val jpegExtensions = setOf("jpg", "jpeg")
private val rateableExtensions = jpegExtensions + "png"

/** Video's, HEIC, WebP en RAW kunnen nog geen sterren krijgen. */
val MediaItem.canRate get() = File(name).extension.lowercase() in rateableExtensions

interface RatingStore {
    /** Nul als er geen sterren zijn. */
    fun read(path: String): Int

    fun write(uri: Uri, path: String, rating: Int)

    /** Foto's waarvan het bewaren onderbroken werd, bijvoorbeeld door een lege batterij. */
    fun interrupted(): List<Uri> = emptyList()

    fun restore(uri: Uri) = Unit
}

/** Maakt van [original] een versie met sterren in [result]. */
object RatedCopy {
    fun create(original: File, result: File, extension: String, rating: Int) {
        if (extension.lowercase() in jpegExtensions) {
            val header = original.inputStream().use(Jpeg::readHeader)
            result.outputStream().use { output ->
                output.write(Jpeg.withRating(header, rating))
                original.inputStream().use { input ->
                    input.channel.position(header.size.toLong())
                    input.copyTo(output)
                }
            }
        } else {
            Png.copyWithRating(original, result, rating)
        }
        if (read(result, extension) != rating) throw IOException("The rating was not stored")
    }

    fun read(file: File, extension: String = file.extension): Int? = when (extension.lowercase()) {
        in jpegExtensions -> file.inputStream().use(Jpeg::rating)
        "png" -> Png.rating(file)
        else -> ExifInterface(file).getAttributeBytes(ExifInterface.TAG_XMP)?.let { Xmp.rating(it.decodeToString()) } ?: 0
    }
}

/**
 * Bewaart sterren in de foto zelf, zodat ze ook op de Mac en in Adobe Bridge te zien zijn.
 * Tijdens het schrijven staat er een kopie van de foto in de app, voor als er iets misgaat.
 */
class AndroidRatingStore(private val context: Context) : RatingStore {
    private val folder get() = File(context.noBackupFilesDir, "ratings").apply { mkdirs() }
    private val backup get() = File(folder, "original")
    private val changed get() = File(folder, "changed")

    /** Bestaat enkel zolang een foto half geschreven kan zijn. */
    private val journal get() = File(folder, "journal")

    override fun read(path: String): Int = runCatching { RatedCopy.read(File(path)) }.getOrNull() ?: 0

    override fun write(uri: Uri, path: String, rating: Int) {
        if (journal.exists()) throw IOException("An earlier photo has to be restored first")
        val file = File(path)
        val modified = file.lastModified()
        try {
            openOriginal(uri).use { it.copyDurably(backup) }
            RatedCopy.create(backup, changed, file.extension, rating)
            val expected = changed.inputStream().use(::digest)
            if (expected.contentEquals(backup.inputStream().use(::digest))) return
            File(folder, "journal.new").run {
                uri.toString().byteInputStream().copyDurably(this)
                if (!renameTo(journal)) throw IOException("Cannot write the journal")
            }
            try {
                overwrite(uri, changed)
                if (!openOriginal(uri).use(::digest).contentEquals(expected)) throw IOException("The photo was not stored correctly")
            } catch (error: Exception) {
                restore(uri)
                throw error
            }
            journal.delete()
        } finally {
            changed.delete()
            if (!journal.exists()) backup.delete()
            // Lukt niet overal, maar waar het kan blijft de wijzigingsdatum die van de foto.
            if (modified > 0 && file.setLastModified(modified)) MediaScannerConnection.scanFile(context, arrayOf(path), null, null)
        }
    }

    override fun interrupted(): List<Uri> {
        if (!journal.exists()) return emptyList()
        val uri = Uri.parse(journal.readText())
        // Is de foto intussen gewist, dan valt er niets meer te herstellen.
        val gone = runCatching {
            context.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns._ID), null, null, null)?.use { it.count == 0 }
        }.getOrNull() == true
        if (backup.exists() && !gone) return listOf(uri)
        journal.delete()
        backup.delete()
        return emptyList()
    }

    override fun restore(uri: Uri) {
        overwrite(uri, backup)
        val expected = backup.inputStream().use(::digest)
        if (!openOriginal(uri).use(::digest).contentEquals(expected)) throw IOException("The photo could not be restored")
        journal.delete()
        backup.delete()
    }

    /**
     * Zonder toegang tot locaties geeft Android een foto terug waaruit de plaats gewist is.
     * Dan mislukt dit, zodat we die plaats nooit uit de foto zelf wissen.
     */
    private fun openOriginal(uri: Uri): InputStream =
        context.contentResolver.openInputStream(MediaStore.setRequireOriginal(uri)) ?: throw IOException("Cannot read $uri")

    private fun overwrite(uri: Uri, source: File) {
        val target = context.contentResolver.openFileDescriptor(uri, "rw") ?: throw IOException("Cannot write $uri")
        target.use {
            FileOutputStream(it.fileDescriptor).use { output ->
                source.inputStream().use { input -> input.copyTo(output, 1 shl 20) }
                output.channel.truncate(source.length())
                output.fd.sync()
            }
        }
    }

    private fun InputStream.copyDurably(target: File) = FileOutputStream(target).use {
        copyTo(it, 1 shl 20)
        it.fd.sync()
    }

    private fun digest(input: InputStream): ByteArray {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(1 shl 20)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) return digest.digest()
            digest.update(buffer, 0, count)
        }
    }
}
