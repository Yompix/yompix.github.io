package app.gamenative.ui.component.dialog

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarOutline
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.gamenative.R
import app.gamenative.api.IgnyxCloud
import app.gamenative.ui.component.NoExtractOutlinedTextField
import app.gamenative.ui.component.RingButton
import app.gamenative.ui.component.RingTextButton
import app.gamenative.ui.component.dialog.state.GameFeedbackDialogState
import app.gamenative.ui.component.focusOnOpen
import app.gamenative.ui.component.focusRing
import app.gamenative.ui.component.ringClickable
import app.gamenative.ui.theme.ThemedDialogSurface
import timber.log.Timber

@OptIn(
    ExperimentalLayoutApi::class,
    ExperimentalMaterial3Api::class
)
@Composable
fun GameFeedbackDialog(
    state: GameFeedbackDialogState,
    onStateChange: (GameFeedbackDialogState) -> Unit,
    onSubmit: (GameFeedbackDialogState) -> Unit,
    onDismiss: () -> Unit,
    onDiscordSupport: () -> Unit,
) {
    if (!state.visible) return
    val context = LocalContext.current
    var signedIn by remember { mutableStateOf(IgnyxCloud.isSignedIn) }
    var showLogin by remember { mutableStateOf(false) }
    val gpuName = remember {
        runCatching { com.winlator.core.GPUInformation.getRenderer(context) }.getOrNull()
            ?.takeIf { it.isNotBlank() } ?: "Mali"
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(dismissOnBackPress = true, dismissOnClickOutside = true)
    ) {
        ThemedDialogSurface(
            modifier = Modifier
                .fillMaxWidth()
                .wrapContentHeight(),
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.surface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState()),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = stringResource(R.string.game_feedback_game_run),
                        style = MaterialTheme.typography.headlineSmall,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(bottom = 16.dp)
                    )

                    // Ignyx Play: three plain answers instead of stars (works / playable / broken).
                    val verdicts = listOf(
                        5 to R.string.ignyx_fb_works,
                        3 to R.string.ignyx_fb_playable,
                        1 to R.string.ignyx_fb_broken,
                    )
                    verdicts.forEachIndexed { index, (rating, label) ->
                        val selected = state.rating == rating
                        val interaction = remember { MutableInteractionSource() }
                        FilterChip(
                            selected = selected,
                            onClick = { onStateChange(state.copy(rating = rating)) },
                            label = {
                                Text(
                                    text = stringResource(label),
                                    style = MaterialTheme.typography.bodyLarge,
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                                    textAlign = TextAlign.Center,
                                )
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 6.dp)
                                .then(if (index == 0) Modifier.focusOnOpen() else Modifier)
                                .focusRing(interaction, FilterChipDefaults.shape, width = 2.dp),
                            interactionSource = interaction,
                        )
                    }

                    Text(
                        text = stringResource(R.string.game_feedback_issues_question),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier
                            .align(Alignment.Start)
                            .padding(top = 10.dp, bottom = 8.dp)
                    )

                    FlowRow(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 12.dp)
                    ) {
                        for (tag in GameFeedbackDialogState.AVAILABLE_TAGS) {
                            val isSelected = tag in state.selectedTags
                            val chipInteraction = remember { MutableInteractionSource() }
                            FilterChip(
                                selected = isSelected,
                                onClick = {
                                    val newTags = if (isSelected) state.selectedTags - tag else state.selectedTags + tag
                                    onStateChange(state.copy(selectedTags = newTags))
                                },
                                label = {
                                    Text(text = tagLabel(tag), style = MaterialTheme.typography.bodySmall)
                                },
                                modifier = Modifier
                                    .padding(end = 8.dp, bottom = 8.dp)
                                    .focusRing(chipInteraction, FilterChipDefaults.shape, width = 2.dp),
                                interactionSource = chipInteraction,
                            )
                        }
                    }

                    NoExtractOutlinedTextField(
                        value = state.feedbackText,
                        onValueChange = { onStateChange(state.copy(feedbackText = it.take(200))) },
                        label = { Text(stringResource(R.string.describe_what_happened)) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 72.dp)
                            .padding(bottom = 12.dp),
                        maxLines = 3,
                    )

                    Text(
                        text = if (signedIn) {
                            stringResource(R.string.ignyx_fb_share_on, gpuName)
                        } else {
                            stringResource(R.string.ignyx_fb_share_off)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 8.dp),
                    )

                    RingTextButton(
                        onClick = onDiscordSupport,
                        modifier = Modifier.padding(bottom = 8.dp)
                    ) {
                        Text(stringResource(R.string.get_support_on_discord))
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    RingTextButton(onClick = onDismiss) {
                        Text(stringResource(R.string.ignyx_fb_later))
                    }
                    RingButton(
                        onClick = {
                            if (signedIn) onSubmit(state) else showLogin = true
                        },
                        modifier = Modifier.padding(start = 8.dp),
                        enabled = state.rating > 0
                    ) {
                        Text(
                            stringResource(if (signedIn) R.string.ignyx_fb_share else R.string.ignyx_fb_signin_share)
                        )
                    }
                }
            }
        }
    }

    if (showLogin) {
        IgnyxLoginDialog(
            onDismiss = { showLogin = false },
            onSignedIn = {
                showLogin = false
                signedIn = true
                onSubmit(state)
            },
        )
    }
}

@Composable
private fun tagLabel(tag: String): String = stringResource(
    when (tag) {
        "stutter" -> R.string.ignyx_tag_stutter
        "crash" -> R.string.ignyx_tag_crash
        "graphics_issue" -> R.string.ignyx_tag_graphics_issue
        "audio_issue" -> R.string.ignyx_tag_audio_issue
        "controls_issue" -> R.string.ignyx_tag_controls_issue
        "slow_start" -> R.string.ignyx_tag_slow_start
        else -> R.string.ignyx_tag_battery_saver
    },
)
