package app.foldervision.tablet

import android.Manifest.permission.ACCESS_MEDIA_LOCATION
import android.Manifest.permission.READ_EXTERNAL_STORAGE
import android.Manifest.permission.READ_MEDIA_IMAGES
import android.Manifest.permission.READ_MEDIA_VIDEO
import android.Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.storage.StorageManager
import android.provider.MediaStore
import android.os.Process
import android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS
import android.provider.Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION
import android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION
import android.provider.Settings.ACTION_REQUEST_MANAGE_MEDIA
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult
import androidx.activity.result.contract.ActivityResultContracts.StartIntentSenderForResult
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import kotlinx.coroutines.CompletableDeferred
import java.io.File

private enum class Access { None, Partial, Full }

class MainActivity : ComponentActivity() {
    private var access by mutableStateOf(Access.None)

    private val viewModel: PanesViewModel by viewModels {
        viewModelFactory {
            initializer {
                val context = applicationContext
                PanesViewModel(
                    Settings(context),
                    volumes = { findVolumes(context) },
                    mediaIndex = AndroidMediaIndex(context),
                    renamer = AndroidFileRenamer(context),
                    ratings = AndroidRatingStore(context),
                    trash = AndroidTrashIndex(context),
                    copies = AndroidCleanCopies(context),
                    dates = TakenDates(File(context.noBackupFilesDir, "dates")),
                )
            }
        }
    }

    // Na het antwoord volgt onResume, dat de toegang opnieuw bekijkt.
    private val request = registerForActivityResult(RequestMultiplePermissions()) {}

    private var answer: CompletableDeferred<Boolean>? = null
    private val question = registerForActivityResult(StartIntentSenderForResult()) {
        answer?.complete(it.resultCode == RESULT_OK)
    }

    /** Stelt een vraag van Android zelf, en wacht op je antwoord. */
    private suspend fun ask(request: PendingIntent): Boolean {
        val waiting = CompletableDeferred<Boolean>().also { answer = it }
        question.launch(IntentSenderRequest.Builder(request.intentSender).build())
        return waiting.await()
    }

    /** Meer dan 2000 bestanden in één vraag weigert Android. Stopt bij de eerste weigering. */
    private suspend fun askInParts(uris: List<Uri>, request: (List<Uri>) -> PendingIntent): List<Uri> =
        uris.chunked(2000).takeWhile { ask(request(it)) }.flatten()

    private suspend fun requestTrash(uris: List<Uri>, trashed: Boolean) =
        askInParts(uris) { MediaStore.createTrashRequest(contentResolver, it, trashed) }

    private suspend fun requestDelete(uris: List<Uri>) =
        askInParts(uris) { MediaStore.createDeleteRequest(contentResolver, it) }

    private fun openShare(uris: List<Uri>, type: String): Boolean {
        val intent = if (uris.size == 1) {
            Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris.single())
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
        }
        intent.setType(type).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        return runCatching { startActivity(Intent.createChooser(intent, null)) }.isSuccess
    }

    private suspend fun requestWrite(uris: List<Uri>): Boolean {
        if (uris.isEmpty()) return false
        val wanted = uris.filter {
            checkUriPermission(it, Process.myPid(), Process.myUid(), Intent.FLAG_GRANT_WRITE_URI_PERMISSION) != PERMISSION_GRANTED
        }
        return askInParts(wanted) { MediaStore.createWriteRequest(contentResolver, it) }.size == wanted.size
    }

    private var locationAnswer: CompletableDeferred<Boolean>? = null
    private val locationRequest = registerForActivityResult(RequestPermission()) { locationAnswer?.complete(it) }

    /** Zichtbaar zolang je nog niet koos of je telkens wilt bevestigen. */
    private var manageQuestion by mutableStateOf<CompletableDeferred<Boolean>?>(null)
    private var manageAnswer: CompletableDeferred<Unit>? = null
    private val manageRequest = registerForActivityResult(StartActivityForResult()) { manageAnswer?.complete(Unit) }

    private var allFilesQuestion by mutableStateOf(false)

    /** Na het terugkeren leest onResume de mappen opnieuw. */
    private fun openAllFilesSettings() {
        runCatching { startActivity(Intent(ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.fromParts("package", packageName, null))) }
            .recoverCatching { startActivity(Intent(ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) }
    }

    private fun mayReadLocation() = checkSelfPermission(ACCESS_MEDIA_LOCATION) == PERMISSION_GRANTED

    private suspend fun requestLocation(): Boolean {
        if (mayReadLocation()) return true
        val answer = CompletableDeferred<Boolean>().also { locationAnswer = it }
        locationRequest.launch(ACCESS_MEDIA_LOCATION)
        return answer.await()
    }

    /** Zonder toegang tot locaties zou Android de plaats uit een foto weglaten bij het bewaren. */
    private suspend fun prepareRating(): Boolean {
        if (!requestLocation()) return false
        val settings = Settings(this)
        if (!settings.manageMediaAsked && !MediaStore.canManageMedia(this)) {
            val question = CompletableDeferred<Boolean>().also { manageQuestion = it }
            val open = question.await()
            manageQuestion = null
            settings.manageMediaAsked = true
            if (open) {
                val answer = CompletableDeferred<Unit>().also { manageAnswer = it }
                runCatching { manageRequest.launch(Intent(ACTION_REQUEST_MANAGE_MEDIA, Uri.fromParts("package", packageName, null))) }
                    .onSuccess { answer.await() }
            }
        }
        return true
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        viewModel.requestWrite = ::requestWrite
        viewModel.prepareRating = ::prepareRating
        viewModel.requestTrash = ::requestTrash
        viewModel.requestDelete = ::requestDelete
        viewModel.asksBeforeDelete = { !MediaStore.canManageMedia(this) }
        viewModel.openShare = ::openShare
        viewModel.seesAllFiles = Environment::isExternalStorageManager
        viewModel.requestAllFiles = { allFilesQuestion = true }
        viewModel.mayReadLocation = ::mayReadLocation
        viewModel.requestLocation = ::requestLocation
        setContent {
            FolderVisionTheme {
                Surface(Modifier.fillMaxSize()) {
                    if (access == Access.Full) {
                        BrowserScreen(viewModel)
                        manageQuestion?.let { ManageMediaDialog(it::complete) }
                        if (allFilesQuestion) {
                            AllFilesDialog { open ->
                                allFilesQuestion = false
                                if (open) openAllFilesSettings()
                            }
                        }
                    } else {
                        PermissionScreen(
                            partial = access == Access.Partial,
                            onRequest = { request.launch(permissions()) },
                            onSettings = ::openSettings,
                        )
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        access = currentAccess()
        if (access == Access.Full) viewModel.refresh()
    }

    private fun permissions() = when {
        Build.VERSION.SDK_INT >= 34 ->
            arrayOf(READ_MEDIA_IMAGES, READ_MEDIA_VIDEO, READ_MEDIA_VISUAL_USER_SELECTED)
        Build.VERSION.SDK_INT >= 33 -> arrayOf(READ_MEDIA_IMAGES, READ_MEDIA_VIDEO)
        else -> arrayOf(READ_EXTERNAL_STORAGE)
    }

    private fun currentAccess(): Access {
        fun granted(name: String) = checkSelfPermission(name) == PERMISSION_GRANTED
        return when {
            permissions().filter { it != READ_MEDIA_VISUAL_USER_SELECTED }.all(::granted) -> Access.Full
            permissions().any(::granted) -> Access.Partial
            else -> Access.None
        }
    }

    private fun openSettings() = startActivity(
        Intent(ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)),
    )
}

@Composable
private fun ManageMediaDialog(answer: (Boolean) -> Unit) = AlertDialog(
    onDismissRequest = { answer(false) },
    title = { Text(stringResource(R.string.manage_media_title)) },
    text = { Text(stringResource(R.string.manage_media_text)) },
    confirmButton = { TextButton({ answer(true) }) { Text(stringResource(R.string.permission_settings)) } },
    dismissButton = { TextButton({ answer(false) }) { Text(stringResource(R.string.manage_media_no)) } },
)

@Composable
private fun AllFilesDialog(answer: (Boolean) -> Unit) = AlertDialog(
    onDismissRequest = { answer(false) },
    title = { Text(stringResource(R.string.all_files_title)) },
    text = { Text(stringResource(R.string.all_files_text)) },
    confirmButton = { TextButton({ answer(true) }) { Text(stringResource(R.string.permission_settings)) } },
    dismissButton = { TextButton({ answer(false) }) { Text(stringResource(R.string.cancel)) } },
)

private fun findVolumes(context: Context): List<Volume> =
    context.getSystemService(StorageManager::class.java).storageVolumes
        .filter { it.state == Environment.MEDIA_MOUNTED || it.state == Environment.MEDIA_MOUNTED_READ_ONLY }
        .mapNotNull { volume ->
            val label = if (volume.isPrimary) context.getString(if (context.isPhone) R.string.phone else R.string.tablet) else volume.getDescription(context)
            volume.directory?.let { Volume(it.path, label) }
        }

@Composable
private fun PermissionScreen(partial: Boolean, onRequest: () -> Unit, onSettings: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(stringResource(R.string.permission_title), style = MaterialTheme.typography.headlineSmall)
        Text(
            stringResource(if (partial) R.string.permission_partial else R.string.permission_text),
            Modifier.widthIn(max = 480.dp),
            textAlign = TextAlign.Center,
        )
        Button(onRequest) { Text(stringResource(R.string.permission_button)) }
        TextButton(onSettings) { Text(stringResource(R.string.permission_settings)) }
    }
}
