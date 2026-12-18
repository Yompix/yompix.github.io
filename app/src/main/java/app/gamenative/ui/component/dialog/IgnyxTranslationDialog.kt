package app.gamenative.ui.component.dialog

import android.net.Uri
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.gamenative.R
import app.gamenative.mods.IgnyxTranslation
import app.gamenative.ui.component.RingButton
import app.gamenative.ui.component.RingFilledTonalButton
import app.gamenative.ui.component.RingTextButton
import java.io.File
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

private sealed interface TrState {
    data object Idle : TrState
    data class Working(val text: String, val fraction: Float?, val cancelling: Boolean = false) : TrState
    data class Ready(val plan: IgnyxTranslation.Plan) : TrState
    data class Done(val text: String) : TrState
    data class Failed(val text: String) : TrState
}

/**
 * Ignyx Play: «Перевод и озвучка». One place for a player's own translation or voice-over,
 * separate from mods: pick a ZIP/7z/RAR, a folder or files, see what will change, install with
 * a kept copy of every replaced game file, undo in one tap. Every step and error shows here,
 * inside the window, never only as a short pop-up behind it.
 */
@Composable
fun IgnyxTranslationDialog(
    appId: String,
    gameName: String,
    gameRootDir: File?,
    onDismissRequest: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var state by remember(appId) { mutableStateOf<TrState>(TrState.Idle) }
    var job by remember { mutableStateOf<Job?>(null) }
    var token by remember { mutableStateOf<Any?>(null) }
    var revision by remember { mutableIntStateOf(0) }
    val installed = remember(appId, revision) { IgnyxTranslation.installed(context, appId) }
    val busy = state is TrState.Working

    DisposableEffect(appId) {
        onDispose {
            // A run that ends after the window is gone must not hand back a plan nobody will see.
            token = null
            job?.cancel()
            (state as? TrState.Ready)?.let { IgnyxTranslation.discard(it.plan) }
        }
    }

    fun startWork(
        uses: IgnyxTranslation.Plan? = null,
        block: suspend (onProgress: (IgnyxTranslation.Progress) -> Unit) -> TrState,
    ) {
        // One run at a time: a cancelled run keeps the waiting screen until it has cleaned up.
        if (job != null) return
        val root = gameRootDir
        if (root == null || !root.isDirectory) {
            state = TrState.Failed(context.getString(R.string.ignyx_tr_err_no_game))
            return
        }
        // An unused plan is dropped; the plan this run installs keeps its files until install ends.
        (state as? TrState.Ready)?.plan?.takeIf { it !== uses }?.let(IgnyxTranslation::discard)
        state = TrState.Working(context.getString(R.string.ignyx_tr_starting), null)
        val mine = Any()
        token = mine
        var lastText = ""
        var lastShownAt = 0L
        val started = scope.launch {
            val result = try {
                block { p ->
                    // A late progress line from a cancelled run must never bring the waiting screen
                    // back, and fast progress is shown at most ten times a second.
                    val now = SystemClock.uptimeMillis()
                    if (token === mine && (p.text != lastText || now - lastShownAt >= 100L)) {
                        lastText = p.text
                        lastShownAt = now
                        state = TrState.Working(p.text, p.fraction)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                TrState.Failed(e.message?.takeIf { it.isNotBlank() } ?: context.getString(R.string.ignyx_tr_err_read))
            }
            if (token === mine) {
                state = result
            } else {
                (result as? TrState.Ready)?.let { IgnyxTranslation.discard(it.plan) }
            }
        }
        job = started
        started.invokeOnCompletion {
            // Finished, failed or cancelled (even before it began): the window never stays on the
            // waiting screen without a running job, and Close works again.
            if (job === started) job = null
            if (token === mine) token = null
            if (state is TrState.Working) state = TrState.Idle
            revision++
        }
    }

    fun cancelWork() {
        val running = job ?: return
        token = null
        state = TrState.Working(context.getString(R.string.ignyx_tr_cancelling), null, cancelling = true)
        running.cancel()
    }

    val archivePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        startWork { onProgress -> TrState.Ready(IgnyxTranslation.prepareArchive(context, appId, gameRootDir!!, uri, onProgress)) }
    }
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        startWork { onProgress -> TrState.Ready(IgnyxTranslation.prepareFolder(context, appId, gameRootDir!!, uri, onProgress)) }
    }
    val filesPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris: List<Uri> ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        startWork { onProgress -> TrState.Ready(IgnyxTranslation.prepareFiles(context, appId, gameRootDir!!, uris, onProgress)) }
    }

    val dismiss = {
        if (!busy) {
            (state as? TrState.Ready)?.let { IgnyxTranslation.discard(it.plan) }
            onDismissRequest()
        }
    }

    Dialog(
        onDismissRequest = dismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false),
    ) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(modifier = Modifier.fillMaxSize()) {
                ContainerFilesDialogHeader(
                    icon = Icons.Default.Translate,
                    title = stringResource(R.string.ignyx_tr_title),
                    gameName = gameName,
                    closeEnabled = !busy,
                    onClose = dismiss,
                )
                HorizontalDivider()
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    AnimatedContent(targetState = state, contentKey = { it::class }, label = "translation") { current ->
                        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                            when (current) {
                                is TrState.Working -> ContainerFilesSection(
                                    icon = Icons.Default.Translate,
                                    title = current.text,
                                    description = stringResource(R.string.ignyx_tr_wait),
                                ) {
                                    val fraction = current.fraction
                                    if (fraction != null) {
                                        LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
                                    } else {
                                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                                    }
                                    if (!current.cancelling) {
                                        RingTextButton(onClick = { cancelWork() }) {
                                            Text(stringResource(R.string.cancel))
                                        }
                                    }
                                }

                                is TrState.Ready -> {
                                    val plan = current.plan
                                    ContainerFilesSection(
                                        icon = Icons.Default.Translate,
                                        title = plan.sourceName,
                                        description = stringResource(R.string.ignyx_tr_plan, plan.replaced, plan.added),
                                    ) {
                                        if (plan.unmatched > 0) {
                                            Text(stringResource(R.string.ignyx_tr_plan_unmatched, plan.unmatched), style = MaterialTheme.typography.bodySmall)
                                        }
                                        if (plan.skippedPrograms > 0) {
                                            Text(stringResource(R.string.ignyx_tr_plan_programs, plan.skippedPrograms), style = MaterialTheme.typography.bodySmall)
                                        }
                                        Text(
                                            stringResource(R.string.ignyx_tr_plan_examples) + "\n" + plan.examples.joinToString("\n") +
                                                if (plan.moves.size > plan.examples.size) "\n…" else "",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                        Text(stringResource(R.string.ignyx_tr_plan_backup), style = MaterialTheme.typography.bodySmall)
                                        RingButton(
                                            onClick = {
                                                startWork(uses = plan) { onProgress ->
                                                    val r = IgnyxTranslation.install(context, appId, plan, onProgress)
                                                    TrState.Done(context.getString(R.string.ignyx_tr_done, r.replaced, r.added))
                                                }
                                            },
                                            modifier = Modifier.fillMaxWidth(),
                                        ) { Text(stringResource(R.string.ignyx_tr_install)) }
                                        RingTextButton(onClick = { IgnyxTranslation.discard(plan); state = TrState.Idle }) {
                                            Text(stringResource(R.string.cancel))
                                        }
                                    }
                                }

                                is TrState.Done -> ContainerFilesSection(
                                    icon = Icons.Default.Translate,
                                    title = stringResource(R.string.ignyx_tr_done_title),
                                    description = current.text,
                                ) {
                                    RingTextButton(onClick = { state = TrState.Idle }) { Text(stringResource(R.string.ignyx_tr_ok)) }
                                }

                                is TrState.Failed -> ContainerFilesSection(
                                    icon = Icons.Default.Translate,
                                    title = stringResource(R.string.ignyx_tr_failed_title),
                                    description = null,
                                ) {
                                    Text(current.text, color = MaterialTheme.colorScheme.error)
                                    RingTextButton(onClick = { state = TrState.Idle }) { Text(stringResource(R.string.ignyx_tr_try_again)) }
                                }

                                TrState.Idle -> ContainerFilesSection(
                                    icon = Icons.Default.Translate,
                                    title = stringResource(R.string.ignyx_tr_pick_title),
                                    description = stringResource(R.string.ignyx_tr_intro),
                                ) {
                                    RingButton(onClick = { archivePicker.launch(arrayOf("*/*")) }, modifier = Modifier.fillMaxWidth()) {
                                        Icon(Icons.Default.Archive, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.size(8.dp))
                                        Text(stringResource(R.string.ignyx_tr_pick_archive))
                                    }
                                    Text(
                                        stringResource(R.string.ignyx_tr_hold_hint),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    RingFilledTonalButton(onClick = { folderPicker.launch(null) }, modifier = Modifier.fillMaxWidth()) {
                                        Icon(Icons.Default.Folder, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.size(8.dp))
                                        Text(stringResource(R.string.ignyx_tr_pick_folder))
                                    }
                                    RingFilledTonalButton(onClick = { filesPicker.launch(arrayOf("*/*")) }, modifier = Modifier.fillMaxWidth()) {
                                        Icon(Icons.Default.UploadFile, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.size(8.dp))
                                        Text(stringResource(R.string.ignyx_tr_pick_files))
                                    }
                                }
                            }
                        }
                    }

                    if (!busy && installed.isNotEmpty()) {
                        val latest = installed.first()
                        ContainerFilesSection(
                            icon = Icons.Default.Restore,
                            title = stringResource(R.string.ignyx_tr_installed_title),
                            description = stringResource(
                                if (latest.unfinished) R.string.ignyx_tr_installed_unfinished else R.string.ignyx_tr_installed,
                                latest.name,
                                DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(latest.createdAt)),
                            ) + if (installed.size > 1) "\n" + stringResource(R.string.ignyx_tr_installed_more, installed.size - 1) else "",
                        ) {
                            RingFilledTonalButton(
                                onClick = {
                                    startWork { onProgress ->
                                        val r = IgnyxTranslation.undoLatest(context, appId, gameRootDir!!, latest.id, onProgress)
                                        val base = context.getString(R.string.ignyx_tr_undone, r.restored, r.removed)
                                        TrState.Done(if (r.keptNewer > 0) base + "\n" + context.getString(R.string.ignyx_tr_undone_newer, r.keptNewer) else base)
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Icon(Icons.Default.Restore, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.size(8.dp))
                                Text(stringResource(R.string.ignyx_tr_undo))
                            }
                        }
                    }

                    Text(
                        stringResource(R.string.ignyx_tr_footer),
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Normal,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
