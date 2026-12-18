package app.gamenative.ui.component.dialog

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import app.gamenative.R
import app.gamenative.api.IgnyxCloud
import app.gamenative.ui.component.RingButton
import app.gamenative.ui.component.RingTextButton
import app.gamenative.ui.theme.ThemedDialogSurface
import kotlinx.coroutines.delay

/**
 * Optional yompix sign-in (same account as the site and «Друзья»). The phone gets a one-time
 * token, the person approves it on the yompix site or in the yompix Telegram bot, and the app
 * picks the account up. No password is typed here; Steam is never involved.
 */
@Composable
fun IgnyxLoginDialog(
    onDismiss: () -> Unit,
    onSignedIn: () -> Unit,
) {
    val context = LocalContext.current
    var token by remember { mutableStateOf<String?>(null) }
    var status by remember { mutableIntStateOf(R.string.ignyx_login_wait) }
    var failed by remember { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }

    LaunchedEffect(attempt) {
        failed = false
        status = R.string.ignyx_login_wait
        val t = IgnyxCloud.startLogin()
        if (t == null) {
            status = R.string.ignyx_login_error
            failed = true
            return@LaunchedEffect
        }
        token = t
        // The server forgets a login token after a few minutes; stop polling after 10.
        val until = System.currentTimeMillis() + 10 * 60 * 1000L
        while (System.currentTimeMillis() < until) {
            delay(2000)
            when (IgnyxCloud.pollLogin(t)) {
                IgnyxCloud.LoginState.DONE -> {
                    status = R.string.ignyx_login_ok
                    onSignedIn()
                    return@LaunchedEffect
                }
                IgnyxCloud.LoginState.EXPIRED -> {
                    status = R.string.ignyx_login_expired
                    failed = true
                    token = null
                    return@LaunchedEffect
                }
                else -> Unit
            }
        }
        status = R.string.ignyx_login_expired
        failed = true
        token = null
    }

    fun open(url: String) {
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: ActivityNotFoundException) {
            status = R.string.ignyx_login_error
        }
    }

    Dialog(onDismissRequest = onDismiss) {
        ThemedDialogSurface(
            modifier = Modifier.fillMaxWidth().wrapContentHeight(),
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.surface,
        ) {
            Column(modifier = Modifier.fillMaxWidth().padding(24.dp)) {
                Text(
                    text = stringResource(R.string.ignyx_login_title),
                    style = MaterialTheme.typography.headlineSmall,
                    modifier = Modifier.padding(bottom = 12.dp),
                )
                Text(
                    text = stringResource(R.string.ignyx_login_text),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(bottom = 16.dp),
                )
                val t = token
                RingButton(
                    onClick = { if (t != null) open(IgnyxCloud.YOMPIX_SITE_LOGIN + t) },
                    enabled = t != null,
                    modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                ) { Text(stringResource(R.string.ignyx_login_site)) }
                RingButton(
                    onClick = { if (t != null) open(IgnyxCloud.YOMPIX_BOT_LOGIN + t) },
                    enabled = t != null,
                    modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
                ) { Text(stringResource(R.string.ignyx_login_tg)) }
                Text(
                    text = stringResource(status),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 4.dp),
                )
                Text(
                    text = stringResource(R.string.ignyx_login_safety),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 12.dp),
                )
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    if (failed) {
                        RingTextButton(onClick = { attempt++ }) { Text(stringResource(R.string.ignyx_login_again)) }
                    }
                    RingTextButton(onClick = onDismiss) { Text(stringResource(R.string.ignyx_login_cancel)) }
                }
            }
        }
    }
}
