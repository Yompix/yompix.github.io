package app.gamenative.ui.screen.settings

import android.content.res.Configuration
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import app.gamenative.PrefManager
import app.gamenative.R
import app.gamenative.ui.component.dialog.Box64PresetsDialog
import app.gamenative.ui.component.dialog.ContainerConfigDialog
import app.gamenative.ui.component.dialog.FEXCorePresetsDialog
import app.gamenative.ui.component.dialog.OrientationDialog
import app.gamenative.ui.theme.PluviaTheme
import app.gamenative.ui.theme.settingsTileColors
import app.gamenative.ui.theme.settingsTileColorsAlt
import app.gamenative.utils.ContainerUtils
import com.alorma.compose.settings.ui.SettingsGroup
import app.gamenative.ui.component.settings.SettingsMenuLink
import app.gamenative.ui.component.settings.SettingsSwitch

@Composable
fun SettingsGroupEmulation() {
    SettingsGroup(
    ) {
        var showConfigDialog by rememberSaveable { mutableStateOf(false) }
        var showOrientationDialog by rememberSaveable { mutableStateOf(false) }
        var showBox64PresetsDialog by rememberSaveable { mutableStateOf(false) }

        OrientationDialog(
            openDialog = showOrientationDialog,
            onDismiss = { showOrientationDialog = false },
        )

        ContainerConfigDialog(
            visible = showConfigDialog,
            title = stringResource(R.string.settings_emulation_default_config_dialog_title),
            default = true,
            initialConfig = ContainerUtils.getDefaultContainerData(),
            onDismissRequest = { showConfigDialog = false },
            onSave = {
                showConfigDialog = false
                ContainerUtils.setDefaultContainerData(it)
            },
        )

        Box64PresetsDialog(
            visible = showBox64PresetsDialog,
            onDismissRequest = { showBox64PresetsDialog = false },
        )
        var showFexcorePresetsDialog by rememberSaveable { mutableStateOf(false) }
        if (showFexcorePresetsDialog) {
            FEXCorePresetsDialog(
                visible = showFexcorePresetsDialog,
                onDismissRequest = { showFexcorePresetsDialog = false },
            )
        }

        var showDriverManager by rememberSaveable { mutableStateOf(false) }
        if (showDriverManager) {
            // Lazy-load dialog composable to avoid cyclic imports
            DriverManagerDialog(open = showDriverManager, onDismiss = { showDriverManager = false })
        }

        var showContentsManager by rememberSaveable { mutableStateOf(false) }
        if (showContentsManager) {
            ContentsManagerDialog(open = showContentsManager, onDismiss = { showContentsManager = false })
        }

        var showWineProtonManager by rememberSaveable { mutableStateOf(false) }
        if (showWineProtonManager) {
            WineProtonManagerDialog(open = showWineProtonManager, onDismiss = { showWineProtonManager = false })
        }

        SettingsMenuLink(
            colors = settingsTileColors(),
            title = { Text(text = stringResource(R.string.settings_emulation_orientations_title)) },
            subtitle = { Text(text = stringResource(R.string.settings_emulation_orientations_subtitle)) },
            onClick = { showOrientationDialog = true },
        )

        SettingsMenuLink(
            colors = settingsTileColors(),
            title = { Text(text = stringResource(R.string.settings_emulation_default_config_title)) },
            subtitle = { Text(text = stringResource(R.string.settings_emulation_default_config_subtitle)) },
            onClick = { showConfigDialog = true },
        )
        var autoApplyKnownConfig by rememberSaveable { mutableStateOf(PrefManager.autoApplyKnownConfig) }
        SettingsSwitch(
            colors = settingsTileColorsAlt(),
            state = autoApplyKnownConfig,
            title = { Text(text = stringResource(R.string.settings_emulation_auto_apply_known_config_title)) },
            subtitle = { Text(text = stringResource(R.string.settings_emulation_auto_apply_known_config_subtitle)) },
            onCheckedChange = {
                autoApplyKnownConfig = it
                PrefManager.autoApplyKnownConfig = it
            },
        )
        var ignyxFitScreen by remember { mutableStateOf(PrefManager.ignyxFitScreen) }
        SettingsSwitch(
            colors = settingsTileColorsAlt(),
            state = ignyxFitScreen,
            title = { Text(text = stringResource(R.string.ignyx_fit_screen_title)) },
            subtitle = { Text(text = stringResource(R.string.ignyx_fit_screen_subtitle)) },
            onCheckedChange = {
                ignyxFitScreen = it
                PrefManager.ignyxFitScreen = it
            },
        )
        var ignyxRenderScale by remember { mutableStateOf(PrefManager.ignyxRenderScale) }
        SettingsMenuLink(
            colors = settingsTileColorsAlt(),
            title = { Text(text = stringResource(R.string.ignyx_render_scale_title)) },
            subtitle = {
                Text(
                    text = if (ignyxRenderScale >= 100) {
                        stringResource(R.string.ignyx_render_scale_off)
                    } else {
                        stringResource(R.string.ignyx_render_scale_on, ignyxRenderScale)
                    },
                )
            },
            onClick = {
                val scales = app.gamenative.utils.IgnyxScreenFit.RENDER_SCALES
                val next = scales[(scales.indexOf(ignyxRenderScale).coerceAtLeast(0) + 1) % scales.size]
                ignyxRenderScale = next
                PrefManager.ignyxRenderScale = next
            },
        )
        var ignyxSafeCount by remember { mutableIntStateOf(PrefManager.ignyxSafeLaunchIds.size) }
        SettingsMenuLink(
            colors = settingsTileColorsAlt(),
            title = { Text(text = stringResource(R.string.ignyx_safe_launch_title)) },
            subtitle = {
                Text(
                    text = if (ignyxSafeCount == 0) {
                        stringResource(R.string.ignyx_safe_launch_none)
                    } else {
                        stringResource(R.string.ignyx_safe_launch_some, ignyxSafeCount)
                    },
                )
            },
            onClick = {
                if (ignyxSafeCount > 0) {
                    PrefManager.ignyxSafeLaunchIds = emptySet()
                    ignyxSafeCount = 0
                }
            },
        )
        var ignyxDiagnostics by remember { mutableStateOf(PrefManager.ignyxDiagnostics) }
        SettingsSwitch(
            colors = settingsTileColorsAlt(),
            state = ignyxDiagnostics,
            title = { Text(text = stringResource(R.string.ignyx_diagnostics_title)) },
            subtitle = { Text(text = stringResource(R.string.ignyx_diagnostics_subtitle)) },
            onCheckedChange = {
                ignyxDiagnostics = it
                PrefManager.ignyxDiagnostics = it
            },
        )
        val ignyxLiveContext = androidx.compose.ui.platform.LocalContext.current
        var ignyxLive by remember { mutableStateOf(app.gamenative.yompix.IgnyxLive.isOn(ignyxLiveContext)) }
        SettingsSwitch(
            colors = settingsTileColorsAlt(),
            state = ignyxLive,
            title = { Text(text = stringResource(R.string.ignyx_live_title)) },
            subtitle = { Text(text = stringResource(R.string.ignyx_live_subtitle)) },
            onCheckedChange = {
                ignyxLive = it
                app.gamenative.yompix.IgnyxLive.set(ignyxLiveContext, it)?.let { code ->
                    val clipboard = ignyxLiveContext.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                    clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Ignyx Play", code))
                    app.gamenative.ui.util.SnackbarManager.show(ignyxLiveContext.getString(R.string.ignyx_live_code, code))
                }
            },
        )
        var ignyxPadKeyboard by remember { mutableStateOf(PrefManager.ignyxPadKeyboardForOldGames) }
        SettingsSwitch(
            colors = settingsTileColorsAlt(),
            state = ignyxPadKeyboard,
            title = { Text(text = stringResource(R.string.ignyx_pad_keyboard_title)) },
            subtitle = { Text(text = stringResource(R.string.ignyx_pad_keyboard_subtitle)) },
            onCheckedChange = {
                ignyxPadKeyboard = it
                PrefManager.ignyxPadKeyboardForOldGames = it
            },
        )
        var ignyxPadInvertY by remember { mutableStateOf(PrefManager.ignyxPadInvertY) }
        SettingsSwitch(
            colors = settingsTileColorsAlt(),
            state = ignyxPadInvertY,
            title = { Text(text = stringResource(R.string.ignyx_pad_invert_y_title)) },
            subtitle = { Text(text = stringResource(R.string.ignyx_pad_invert_y_subtitle)) },
            onCheckedChange = {
                ignyxPadInvertY = it
                PrefManager.ignyxPadInvertY = it
            },
        )
        var ignyxSignedIn by remember { mutableStateOf(app.gamenative.api.IgnyxCloud.isSignedIn) }
        if (ignyxSignedIn) SettingsMenuLink(
            colors = settingsTileColors(),
            title = { Text(text = stringResource(R.string.ignyx_signout_title)) },
            subtitle = { Text(text = stringResource(R.string.ignyx_signout_subtitle)) },
            onClick = {
                app.gamenative.api.IgnyxCloud.signOut()
                ignyxSignedIn = false
            },
        )
        var fexCodeMapUploadEnabled by rememberSaveable { mutableStateOf(PrefManager.fexCodeMapUploadEnabled) }
        var fexCodeCacheUseEnabled by rememberSaveable { mutableStateOf(PrefManager.fexCodeCacheUseEnabled) }
        if (app.gamenative.BuildConfig.SHARE_DATA) SettingsSwitch(
            colors = settingsTileColorsAlt(),
            state = fexCodeMapUploadEnabled,
            title = { Text(text = stringResource(R.string.settings_emulation_fex_code_map_upload_title)) },
            subtitle = { Text(text = stringResource(R.string.settings_emulation_fex_code_map_upload_subtitle)) },
            onCheckedChange = {
                fexCodeMapUploadEnabled = it
                PrefManager.fexCodeMapUploadEnabled = it
                // The preference writes are asynchronous; reading them back here could return the old value.
                if (!it) fexCodeCacheUseEnabled = false
            },
        )
        if (app.gamenative.BuildConfig.SHARE_DATA) SettingsSwitch(
            colors = settingsTileColorsAlt(),
            enabled = fexCodeMapUploadEnabled,
            state = fexCodeCacheUseEnabled,
            title = { Text(text = stringResource(R.string.settings_emulation_fex_code_cache_use_title)) },
            subtitle = { Text(text = stringResource(R.string.settings_emulation_fex_code_cache_use_subtitle)) },
            onCheckedChange = {
                PrefManager.fexCodeCacheUseEnabled = it
                fexCodeCacheUseEnabled = it && fexCodeMapUploadEnabled
            },
        )
        SettingsMenuLink(
            colors = settingsTileColors(),
            title = { Text(text = stringResource(R.string.settings_emulation_box64_presets_title)) },
            subtitle = { Text(stringResource(R.string.settings_emulation_box64_presets_subtitle)) },
            onClick = { showBox64PresetsDialog = true },
        )
        SettingsMenuLink(
            colors = settingsTileColors(),
            title = { Text(text = stringResource(R.string.fexcore_presets)) },
            subtitle = { Text(text = stringResource(R.string.fexcore_presets_description)) },
            onClick = { showFexcorePresetsDialog = true },
        )
        if (app.gamenative.BuildConfig.SHARE_DATA) SettingsMenuLink(
            colors = settingsTileColors(),
            title = { Text(text = stringResource(R.string.settings_emulation_driver_manager_title)) },
            subtitle = { Text(text = stringResource(R.string.settings_emulation_driver_manager_subtitle)) },
            onClick = { showDriverManager = true },
        )
        SettingsMenuLink(
            colors = settingsTileColors(),
            title = { Text(text = stringResource(R.string.settings_emulation_contents_manager_title)) },
            subtitle = { Text(text = stringResource(R.string.settings_emulation_contents_manager_subtitle)) },
            onClick = { showContentsManager = true },
        )
        SettingsMenuLink(
            colors = settingsTileColors(),
            title = { Text(text = stringResource(R.string.settings_emulation_wine_proton_manager_title)) },
            subtitle = { Text(text = stringResource(R.string.settings_emulation_wine_proton_manager_subtitle)) },
            onClick = { showWineProtonManager = true },
        )
    }
}

@Preview(uiMode = Configuration.UI_MODE_NIGHT_YES or Configuration.UI_MODE_TYPE_NORMAL)
@Composable
private fun Preview_SettingsGroupEmulation() {
    val isPreview = LocalInspectionMode.current
    if (!isPreview) {
        val context = LocalContext.current
        PrefManager.init(context)
    }
    PluviaTheme {
        SettingsGroupEmulation()
    }
}
