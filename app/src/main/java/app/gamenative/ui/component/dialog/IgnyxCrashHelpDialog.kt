package app.gamenative.ui.component.dialog

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.gamenative.R
import app.gamenative.ui.component.RingButton
import app.gamenative.ui.component.RingTextButton
import app.gamenative.ui.theme.PluviaTheme
import app.gamenative.ui.theme.ThemedAlertDialog
import app.gamenative.ui.util.SnackbarManager
import app.gamenative.utils.IgnyxCrashHelper
import kotlinx.coroutines.launch

/** Ignyx Play: offers a setting that fixed the same crash for other Mali players. Undo stays available. */
@Composable
fun IgnyxCrashHelpDialog(
    appId: String,
    fix: IgnyxCrashHelper.Fix,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var working by remember(appId, fix.runId) { mutableStateOf(false) }
    ThemedAlertDialog(
        onDismissRequest = { if (!working) onDismiss() },
        title = { Text(stringResource(R.string.ignyx_crash_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    stringResource(R.string.ignyx_crash_text, fix.helped),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(stringResource(R.string.ignyx_crash_undo_note), style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            RingButton(
                enabled = !working,
                onClick = {
                    working = true
                    scope.launch {
                        val ok = IgnyxCrashHelper.apply(context, appId, fix)
                        SnackbarManager.show(
                            context.getString(if (ok) R.string.ignyx_crash_applied else R.string.ignyx_crash_apply_failed),
                        )
                        working = false
                        onDismiss()
                    }
                },
            ) { Text(stringResource(R.string.ignyx_crash_apply)) }
        },
        dismissButton = {
            RingTextButton(onClick = { if (!working) onDismiss() }) {
                Text(stringResource(R.string.ignyx_fb_later))
            }
        },
        containerColor = PluviaTheme.dialogContainerColor,
        titleContentColor = PluviaTheme.dialogTitleColor,
        textContentColor = PluviaTheme.dialogTextColor,
    )
}
