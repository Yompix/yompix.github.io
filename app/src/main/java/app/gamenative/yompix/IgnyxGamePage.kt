package app.gamenative.yompix

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.gamenative.R
import app.gamenative.ui.theme.PluviaTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Ignyx Play, on an installed game's page: tells honestly that this Steam version of the game
 * works poorly for now, because it needs Steam's own per-account preparing, which only Valve's
 * Steam client does and which often fails on a phone. Any game flagged that way, not one title. (The
 * background download of launch files starts when an install finishes, not on a page visit, so
 * opening a page never starts a big download or delays another game's launch.)
 */
@Composable
fun IgnyxGamePageExtras(appId: String, isInstalled: Boolean) {
    if (isInstalled) IgnyxSpeedCard(appId)
    val needsSteam by produceState(initialValue = false, appId, isInstalled) {
        value = isInstalled && withContext(Dispatchers.IO) { IgnyxLaunchWarmup.steamVersionWorksPoorly(appId) }
    }
    if (!needsSteam) return
    Column {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = PluviaTheme.shape(12.dp),
            color = MaterialTheme.colorScheme.secondaryContainer,
        ) {
            Row(
                modifier = Modifier.padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(
                    imageVector = Icons.Default.Info,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSecondaryContainer,
                )
                Text(
                    text = stringResource(R.string.ignyx_needs_steam_label),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                )
            }
        }
        Spacer(modifier = Modifier.height(16.dp))
    }
}

/**
 * How fast this game really ran here, by app version, with the change against the version before. Shows nothing
 * until the game was played for a few minutes: only measured numbers.
 */
@Composable
private fun IgnyxSpeedCard(appId: String) {
    val context = LocalContext.current
    val entries by produceState(initialValue = emptyList<IgnyxPerfHistory.Entry>(), appId) {
        value = withContext(Dispatchers.IO) { IgnyxPerfHistory.of(context, appId) }
    }
    if (entries.isEmpty()) return
    Column {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = PluviaTheme.shape(16.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(Icons.Default.Speed, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Text(
                        text = stringResource(R.string.ignyx_speed_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                entries.forEachIndexed { i, e ->
                    val before = entries.getOrNull(i + 1)
                    val change = if (before != null && before.fps > 0) (e.fps - before.fps) * 100 / before.fps else 0
                    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = e.version,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(0.25f),
                        )
                        Text(
                            text = stringResource(R.string.ignyx_speed_row, e.fps, e.smoothPercent, e.minutes),
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(0.6f),
                        )
                        Text(
                            text = if (change > 0) "+$change %" else if (change < 0) "−${-change} %" else "",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = if (change > 0) PluviaTheme.colors.accentSuccess else PluviaTheme.colors.accentWarning,
                        )
                    }
                }
                Text(
                    text = stringResource(R.string.ignyx_speed_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Spacer(modifier = Modifier.height(16.dp))
    }
}
