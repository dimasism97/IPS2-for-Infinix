// SPDX-License-Identifier: GPL-3.0+
package com.armsx2.data.library

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.provider.Settings
import android.system.Os
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import androidx.core.content.IntentCompat
import com.armsx2.arcade.Arcade
import com.armsx2.i18n.str
import com.armsx2.runtime.MainActivityRuntime
import org.json.JSONArray
import java.io.File
import java.io.FileInputStream
import java.nio.channels.SeekableByteChannel
import java.util.concurrent.Executors

/**
 * Imports the games another app shares to this one ("Share" or "Open with" on an ISO, CHD, ZIP, 7z...),
 * or those picked here when it is opened from the library's menu. See [GameImporter].
 *
 * It is a screen of its own, in a task of its own, so a share does not disturb a game that is running.
 * What it changes in the library is only noted down ([ImportedGames]), and done by the main screen.
 */
class ImportActivity : ComponentActivity() {

    private val picker = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty()) {
            if (ImportJob.idle) finish()
        } else {
            take(uris)
        }
    }

    private val access = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { proceed() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContent { MaterialTheme(colorScheme = darkColorScheme()) { Screen() } }
        // Made again after a rotation, or after Android closed it: the files were already taken.
        if (savedInstanceState == null) start(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        start(intent)
    }

    private fun start(intent: Intent) {
        val uris = urisOf(intent)
        if (uris.isEmpty()) runCatching { picker.launch(arrayOf("*/*")) } else take(uris)
    }

    private fun take(uris: List<Uri>) {
        ImportJob.waiting += uris.filter { it !in ImportJob.waiting }
        proceed()
    }

    private fun proceed() {
        ImportJob.needsAccess.value = AutoLibrary.offered && !AutoLibrary.granted()
        if (!ImportJob.needsAccess.value) ImportJob.run(applicationContext)
    }

    private fun askForAccess() {
        val own = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName"))
        runCatching { access.launch(own) }.onFailure {
            runCatching { access.launch(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) }
        }
    }

    private fun openLibrary() {
        packageManager.getLaunchIntentForPackage(packageName)?.let(::startActivity)
        ImportJob.clear()
        finish()
    }

    private fun close() {
        if (ImportJob.running.value) ImportJob.cancel() else ImportJob.clear()
        ImportJob.waiting.clear()
        finish()
    }

    @Composable
    private fun Screen() {
        Surface(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp), contentAlignment = Alignment.Center) {
                Column(
                    Modifier.widthIn(max = 560.dp).fillMaxWidth().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Text(str("import.title"), style = MaterialTheme.typography.headlineSmall)
                    when {
                        ImportJob.needsAccess.value -> {
                            Text(str("import.access"))
                            Actions(str("import.allow"), ::askForAccess)
                        }
                        ImportJob.running.value -> {
                            val now = ImportJob.progress.value
                            Text(now.name.ifBlank { str("import.reading") }, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            LinearProgressIndicator(
                                progress = { if (now.total > 0) now.done.toFloat() / now.total else 0f },
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Text(
                                str("import.keepOpen"), style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Outcomes()
                            OutlinedButton(onClick = ::close) { Text(str("action.cancel")) }
                        }
                        ImportJob.outcomes.isNotEmpty() -> {
                            Outcomes()
                            Actions(str("import.openLibrary"), ::openLibrary)
                        }
                        else -> Text(str("import.reading"))
                    }
                }
            }
        }
    }

    @Composable
    private fun Actions(label: String, onClick: () -> Unit) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(onClick = onClick) { Text(label) }
            OutlinedButton(onClick = ::close) { Text(str("action.close")) }
        }
    }

    @Composable
    private fun Outcomes() {
        for (outcome in ImportJob.outcomes) {
            val good = outcome.status in GOOD
            Column {
                Text((if (good) "✓ " else "✕ ") + outcome.name, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(
                    str("import.status.${outcome.status.name.lowercase()}"),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (good) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                )
            }
        }
    }

    companion object {
        private val GOOD = setOf(
            GameImporter.Status.IMPORTED, GameImporter.Status.ALREADY_THERE, GameImporter.Status.BIOS,
        )

        /** From the library's menu: asks for the files itself. */
        fun open(context: Context) {
            context.startActivity(Intent(context, ImportActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }

        /** An archive opened with the app as if it were a disc: imports it, and returns true. */
        fun takesLaunch(context: Context, uri: Uri): Boolean {
            if (uri.scheme != "content" && uri.scheme != "file") return false
            if (!GameImporter.isArchiveName(nameOf(context, uri))) return false
            return runCatching {
                context.startActivity(
                    Intent(context, ImportActivity::class.java).apply {
                        action = Intent.ACTION_SEND
                        clipData = ClipData.newRawUri(null, uri)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    },
                )
            }.isSuccess
        }

        private fun urisOf(intent: Intent): List<Uri> {
            val clip = intent.clipData
            return buildList {
                intent.data?.let(::add)
                if (clip != null) for (i in 0 until clip.itemCount) clip.getItemAt(i).uri?.let(::add)
                if (intent.action == Intent.ACTION_SEND_MULTIPLE) {
                    IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)?.let(::addAll)
                } else {
                    IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)?.let(::add)
                }
            }.filter { it.scheme == "content" || it.scheme == "file" }.distinct()
        }

        internal fun nameOf(context: Context, uri: Uri): String {
            val listed = if (uri.scheme != "content") null else runCatching {
                context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                    if (it.moveToFirst()) it.getString(0) else null
                }
            }.getOrNull()
            return listed?.ifBlank { null } ?: uri.lastPathSegment?.substringAfterLast('/')?.ifBlank { null } ?: "game"
        }
    }
}

/** The import under way. Outlives the screen, so turning the phone does not start it again. */
internal object ImportJob {
    data class Progress(val name: String = "", val done: Long = 0, val total: Long = 0)

    val waiting = mutableStateListOf<Uri>()
    val outcomes = mutableStateListOf<GameImporter.Outcome>()
    val running = mutableStateOf(false)
    val needsAccess = mutableStateOf(false)
    val progress = mutableStateOf(Progress())

    private val worker = Executors.newSingleThreadExecutor()
    private val main = android.os.Handler(android.os.Looper.getMainLooper())

    @Volatile
    private var cancelled = false

    val idle: Boolean get() = !running.value && waiting.isEmpty() && outcomes.isEmpty()

    fun cancel() {
        cancelled = true
    }

    fun clear() {
        if (!running.value) outcomes.clear()
    }

    /** Imports what is [waiting], and what is added meanwhile. Call on the main thread. */
    fun run(context: Context) {
        if (running.value || waiting.isEmpty()) return
        running.value = true
        cancelled = false
        next(context, first = true)
    }

    private fun next(context: Context, first: Boolean = false) {
        val uri = if (cancelled) null else waiting.removeFirstOrNull()
        if (uri == null) {
            running.value = false
            progress.value = Progress()
            // Cancelled by leaving the screen: nothing to show the next time.
            if (cancelled) outcomes.clear()
            return
        }
        progress.value = Progress(ImportActivity.nameOf(context, uri))
        worker.execute {
            val found = runCatching { importOne(context, uri, first) }
                .getOrElse { listOf(GameImporter.Outcome(uri.lastPathSegment.orEmpty(), GameImporter.Status.FAILED)) }
            main.post {
                outcomes += found
                next(context)
            }
        }
    }

    private fun importOne(context: Context, uri: Uri, first: Boolean): List<GameImporter.Outcome> {
        val folder = AutoLibrary.importFolder()
        if (first) GameImporter.cleanUp(folder)
        val name = ImportActivity.nameOf(context, uri)
        if (uri.scheme == "file" && isOwnFile(context, File(uri.path.orEmpty()))) {
            return listOf(GameImporter.Outcome(name, GameImporter.Status.FAILED))
        }
        val descriptor = context.contentResolver.openFileDescriptor(uri, "r")
            ?: return listOf(GameImporter.Outcome(name, GameImporter.Status.FAILED))
        descriptor.use {
            if (alreadyInLibrary(context, descriptor, name)) {
                ImportedGames.note(context)
                return listOf(GameImporter.Outcome(name, GameImporter.Status.ALREADY_THERE))
            }
            var lastShown = 0L
            val importer = GameImporter(
                folder = folder,
                takeBios = { file, wanted -> takeBios(context, file, wanted) },
                onProgress = { file, done, total ->
                    val now = System.nanoTime()
                    if (now - lastShown > 100_000_000L || done == total) {
                        lastShown = now
                        main.post { progress.value = Progress(file, done, total) }
                    }
                },
                cancelled = { cancelled },
            )
            val outcomes = withSeekable(descriptor, folder) { open -> importer.import(GameImporter.Source(name, open)) }
            if (outcomes.any { it.status == GameImporter.Status.IMPORTED || it.status == GameImporter.Status.ALREADY_THERE }) {
                ImportedGames.note(context)
            }
            return outcomes
        }
    }

    /** Another app may name a file of this one's own private storage, to have it copied out. */
    private fun isOwnFile(context: Context, file: File): Boolean =
        file.canonicalPath.startsWith(context.dataDir.canonicalPath + File.separator)

    /** Some apps hand a file over as a stream that cannot be read out of order, as an archive has to be. */
    private fun <T> withSeekable(descriptor: ParcelFileDescriptor, folder: File, use: (() -> SeekableByteChannel) -> T): T {
        val seekable = runCatching { Os.lseek(descriptor.fileDescriptor, 0, android.system.OsConstants.SEEK_SET) }.isSuccess
        if (seekable) return use { FileInputStream(descriptor.fileDescriptor).channel }
        folder.mkdirs()
        val copy = File(folder, ".shared.part")
        try {
            copy.outputStream().use { out ->
                val buffer = ByteArray(1 shl 20)
                FileInputStream(descriptor.fileDescriptor).use { input ->
                    while (!cancelled) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        out.write(buffer, 0, read)
                    }
                }
            }
            return use { FileInputStream(copy).channel }
        } finally {
            copy.delete()
        }
    }

    /** A disc image on the phone, which the "Whole phone" library lists where it is: a copy would only
     *  take its space twice. */
    private fun alreadyInLibrary(context: Context, descriptor: ParcelFileDescriptor, name: String): Boolean {
        if (GameImporter.kindOf(name, descriptor.statSize) != GameImporter.Kind.GAME) return false
        if (!ImportedGames.wholePhone(context)) return false
        val path = runCatching { Os.readlink("/proc/self/fd/${descriptor.fd}") }.getOrNull() ?: return false
        val root = AutoLibrary.roots(context).firstOrNull { path.startsWith(it.path + "/") } ?: return false
        val folders = path.removePrefix(root.path + "/").split('/').dropLast(1)
        return folders.withIndex().none { (depth, folder) -> AutoLibrary.skips(folder, depth) }
    }

    private fun takeBios(context: Context, file: File, name: String): Boolean {
        val info = AutoLibrary.biosInfo(file) ?: return false
        if (Arcade.isArcadeBios(info)) return false
        val target = MainActivityRuntime.internalBiosDir(context).apply { mkdirs() }
        val stored = File(target, AutoLibrary.safeName(name))
        file.copyTo(stored, overwrite = true)
        ImportedGames.noteBios(context, stored)
        return true
    }
}

/**
 * What an import changed, written down for the main screen: it owns the list of game folders and the
 * chosen BIOS, and may not be running while something is shared to the app.
 */
internal object ImportedGames {
    private const val KEY_GAMES = "import.pendingGames"
    private const val KEY_BIOS = "import.pendingBios"

    private fun prefs(context: Context) = context.getSharedPreferences("ARMSX2", Context.MODE_PRIVATE)

    fun note(context: Context) = prefs(context).edit(commit = true) { putBoolean(KEY_GAMES, true) }

    fun noteBios(context: Context, file: File) = prefs(context).edit(commit = true) { putString(KEY_BIOS, file.absolutePath) }

    fun wholePhone(context: Context): Boolean = runCatching {
        val folders = JSONArray(prefs(context).getString("romsDirs", null) ?: return false)
        (0 until folders.length()).any { folders.getString(it) == AutoLibrary.FOLDER }
    }.getOrDefault(false)

    /** Brings the library up to date with the imports since the last call. Main screen only. */
    fun adopt(context: Context) {
        if (!MainActivityRuntime.setupComplete.value) return
        val prefs = prefs(context)
        val games = prefs.getBoolean(KEY_GAMES, false)
        val bios = prefs.getString(KEY_BIOS, null)
        if (!games && bios == null) return
        prefs.edit { remove(KEY_GAMES).remove(KEY_BIOS) }
        // One already chosen stays chosen.
        if (bios != null && File(bios).isFile && !hasBios(prefs.getString("bios", null)) &&
            MainActivityRuntime.biosDir.value.isNullOrBlank()
        ) {
            MainActivityRuntime.bios.value = bios
            MainActivityRuntime.biosDir.value = null
            prefs.edit { putString("bios", bios).remove("biosDir") }
        }
        if (!games) return
        if (!AutoLibrary.isOn()) {
            val folder = Uri.fromFile(AutoLibrary.importFolder()).toString()
            val folders = MainActivityRuntime.romsDirs.value
            if (folder !in folders) MainActivityRuntime.setRomsDirs(folders + folder)
        }
        LibraryRefresh.request()
    }

    private fun hasBios(path: String?): Boolean =
        !path.isNullOrBlank() && (path.startsWith("content:") || File(path).isFile)
}
