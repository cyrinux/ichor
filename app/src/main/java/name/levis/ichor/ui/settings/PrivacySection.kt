package name.levis.ichor.ui.settings

import name.levis.ichor.ui.pro.ProLockBadge
import name.levis.ichor.data.ProFeature
import name.levis.ichor.setPrivacyMask
import name.levis.ichor.setOfflineCache
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import name.levis.ichor.ui.design.IchorCard
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import name.levis.ichor.ui.design.IchorSwitch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import name.levis.ichor.R
import name.levis.ichor.TalosApp
import name.levis.ichor.data.hasSavedFiles
import name.levis.ichor.model.isCaptureFileName
import name.levis.ichor.model.isSupportBundleName
import name.levis.ichor.ui.design.IchorOutlinedButton
import name.levis.ichor.ui.components.MutedText
import name.levis.ichor.ui.components.SectionTitle

/** Typing pauses this long before the extra words apply (each change refetches everything). */
private const val WORDS_DEBOUNCE_MS = 800L

/**
 * Screenshot mode: the Go core masks addresses, names and extra words in all it returns. Then the
 * files the app keeps on the phone that can hold secrets (packet captures, support bundles): a
 * door to each list once there is one, whatever cluster is on screen or was removed since.
 */
@Composable
fun PrivacySection(app: TalosApp, onCaptures: () -> Unit, onSupportBundle: () -> Unit) {
    val mask by app.uiPreferences.privacyMask.collectAsStateWithLifecycle()
    // No second flip while the first one is switching names.
    val switching by app.maskTransition.collectAsStateWithLifecycle()
    var words by rememberSaveable { mutableStateOf(mask.extraWords) }
    fun applyWords() = app.setPrivacyMask(mask.copy(extraWords = words))

    LaunchedEffect(words) {
        delay(WORDS_DEBOUNCE_MS)
        applyWords()
    }

    SectionTitle(stringResource(R.string.settings_section_privacy))
    IchorCard(Modifier.fillMaxWidth()) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.settings_screenshot_mode), style = MaterialTheme.typography.titleMedium)
                MutedText(stringResource(R.string.settings_screenshot_mode_desc))
            }
            IchorSwitch(
                checked = mask.enabled,
                onCheckedChange = { app.setPrivacyMask(mask.copy(enabled = it, extraWords = words)) },
                enabled = !switching,
                modifier = Modifier.padding(start = 12.dp),
            )
        }
        if (mask.enabled) {
            OutlinedTextField(
                value = words,
                onValueChange = { words = it },
                label = { Text(stringResource(R.string.settings_screenshot_mode_words)) },
                supportingText = { Text(stringResource(R.string.settings_screenshot_mode_words_hint)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { applyWords() }),
                modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
            )
        }
    }
    RemoteAppIconsSetting(app)
    OfflineCacheSetting(app)
    SavedFilesRows(app, onCaptures, onSupportBundle)
}

/** "Saved captures" and "Saved bundles", each only when its folder holds a finished file. */
@Composable
private fun SavedFilesRows(app: TalosApp, onCaptures: () -> Unit, onSupportBundle: () -> Unit) {
    val captures by produceState(false) {
        value = withContext(Dispatchers.IO) { hasSavedFiles(app.captureRepository.dir, ::isCaptureFileName) }
    }
    val bundles by produceState(false) {
        value = withContext(Dispatchers.IO) { hasSavedFiles(app.supportBundleRepository.dir, ::isSupportBundleName) }
    }
    if (captures) {
        IchorOutlinedButton(onClick = onCaptures, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.captures_title))
            ProLockBadge(ProFeature.CAPTURE)
        }
    }
    if (bundles) {
        IchorOutlinedButton(onClick = onSupportBundle, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.support_bundle_files))
        }
    }
}

/** Opt-in: icons the app does not bundle are downloaded by their public name only. */
@Composable
private fun RemoteAppIconsSetting(app: TalosApp) {
    val enabled by app.uiPreferences.remoteAppIcons.collectAsStateWithLifecycle()
    IchorCard(Modifier.fillMaxWidth()) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.settings_remote_icons), style = MaterialTheme.typography.titleMedium)
                MutedText(stringResource(R.string.settings_remote_icons_desc))
            }
            IchorSwitch(checked = enabled, onCheckedChange = app.uiPreferences::setRemoteAppIcons, modifier = Modifier.padding(start = 12.dp))
        }
    }
}

/** Opt-in: the last data of each cluster is kept on the phone, encrypted, to show it offline. */
@Composable
private fun OfflineCacheSetting(app: TalosApp) {
    val enabled by app.uiPreferences.offlineCache.collectAsStateWithLifecycle()
    IchorCard(Modifier.fillMaxWidth()) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.settings_offline_cache), style = MaterialTheme.typography.titleMedium)
                MutedText(stringResource(R.string.settings_offline_cache_desc))
            }
            IchorSwitch(checked = enabled, onCheckedChange = app::setOfflineCache, modifier = Modifier.padding(start = 12.dp))
        }
    }
}
