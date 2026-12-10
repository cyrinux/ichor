package name.levis.ichor.ui.kubeauth

import name.levis.ichor.bringToFront
import name.levis.ichor.signInChanged
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import name.levis.ichor.ui.design.IchorButton
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import name.levis.ichor.ui.design.IchorFilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.LocalTextStyle
import name.levis.ichor.ui.design.IchorOutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import name.levis.ichor.ui.design.IchorTextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import name.levis.ichor.R
import name.levis.ichor.TalosApp
import name.levis.ichor.model.AWS_SSO_START_URL
import name.levis.ichor.model.GCP_GCLOUD_SIGN_IN
import name.levis.ichor.model.GCP_GOOGLE_SIGN_IN
import name.levis.ichor.model.GCP_LOGIN_CONFIG
import name.levis.ichor.model.GCP_OAUTH_CLIENT_ID
import name.levis.ichor.model.GCP_USER_CREDENTIALS
import name.levis.ichor.model.KubeSignInInfo
import name.levis.ichor.model.METHOD_TELEPORT
import name.levis.ichor.model.SignInPrompt
import name.levis.ichor.model.SsoRoleChoice
import name.levis.ichor.model.credentialsComplete
import name.levis.ichor.model.fieldSetLabel
import name.levis.ichor.model.renewalFields
import name.levis.ichor.ui.components.MutedText
import name.levis.ichor.ui.components.copyToClipboard
import name.levis.ichor.ui.factory
import name.levis.ichor.ui.theme.LocalStatusColors

/**
 * Signs the kubeconfig cluster [context] in, in a sheet: the credentials form, or the browser
 * or device-code sign-in. [onSignedIn] follows a sign-in that worked; the sheet then closes.
 * [renew] submits the last IAM Identity Center sign-in at once, so the AWS page opens by itself.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SignInSheet(context: String, onDismiss: () -> Unit, onSignedIn: () -> Unit, renew: Boolean = false) {
    val app = LocalContext.current.applicationContext as TalosApp
    // A Teleport proxy's other clusters open in the same sheet.
    var shown by rememberSaveable(context) { mutableStateOf(context) }
    var startWhenReady by remember { mutableStateOf(false) }
    // Once: a renewal that failed shows its form and error, not the AWS page again.
    var renewWhenReady by remember { mutableStateOf(renew) }
    val vm: SignInViewModel = viewModel(key = "kube-sign-in-$shown", factory = factory { SignInViewModel(app.kubeAuthRepository, shown, onBrowserDone = app::bringToFront) })
    val state by vm.state.collectAsStateWithLifecycle()

    LaunchedEffect(shown) { vm.load() }
    val signInWithGoogle = rememberGoogleSignIn(app.googleNativeSignIn, onAnswer = { answer, failedText -> vm.googleAnswer(answer, failedText) })
    // Closing the sheet stops waiting for the browser; the next one starts afresh.
    DisposableEffect(vm) { onDispose { vm.close() } }
    LaunchedEffect(state) {
        if (state is SignInUi.Done) {
            app.signInChanged()
            onSignedIn()
        }
        // A cluster just added by name signs in at once.
        if (startWhenReady && state is SignInUi.Ready) {
            startWhenReady = false
            vm.startSignIn()
        }
        val ready = state as? SignInUi.Ready
        if (renewWhenReady && ready != null) {
            renewWhenReady = false
            ready.info.renewalFields()?.let { vm.submit(it, ready.info.values) }
        }
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when (val s = state) {
                SignInUi.Loading, SignInUi.Done -> Box(Modifier.fillMaxWidth().padding(24.dp), Alignment.Center) { CircularProgressIndicator() }
                is SignInUi.Failed -> {
                    Text(s.message, color = LocalStatusColors.current.bad)
                    IchorTextButton(onClick = onDismiss) { Text(stringResource(R.string.common_close)) }
                }
                is SignInUi.Ready -> {
                    SignInTitle(s.info)
                    if (s.info.kind == KubeSignInInfo.KIND_CREDENTIALS) {
                        CredentialsForm(s.info, s.checking, onSubmit = vm::submit, onGoogle = signInWithGoogle)
                    } else {
                        if (s.info.method == METHOD_TELEPORT) TeleportDetails(s.info)
                        MutedText(stringResource(R.string.kube_signin_browser_hint))
                        IchorButton(onClick = vm::startSignIn, modifier = Modifier.fillMaxWidth()) { Text(browserSignInText(s.info)) }
                        if (s.info.method == METHOD_TELEPORT) {
                            TeleportClusters(
                                context = shown,
                                onOpen = { shown = it },
                                onAdded = {
                                    startWhenReady = true
                                    shown = it
                                },
                                onSignedOut = vm::load,
                            )
                        }
                    }
                    s.error?.let { Text(it, color = LocalStatusColors.current.bad, style = MaterialTheme.typography.bodyMedium) }
                }
                is SignInUi.Waiting -> {
                    SignInTitle(s.info)
                    Waiting(s.prompt, onCancel = vm::cancel, onCode = vm::completeWithCode)
                }
            }
        }
    }
}

@Composable
private fun SignInTitle(info: KubeSignInInfo) {
    Text(stringResource(R.string.kube_signin_title, signInMethodText(info.method)), style = MaterialTheme.typography.titleMedium)
}

/** The fields to enter; EKS first asks which kind of credentials. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CredentialsForm(info: KubeSignInInfo, checking: Boolean, onSubmit: (List<String>, Map<String, String>) -> Unit, onGoogle: () -> Unit) {
    // Not saveable: secrets never go into saved instance state. Starts with what the last
    // sign-in entered (never a secret), so renewing a session is one tap.
    val values = remember(info.method) { mutableStateMapOf<String, String>().apply { putAll(info.values) } }
    var option by remember(info.method) { mutableIntStateOf(info.rememberedOption) }
    val sets = info.fieldSets
    val fields = sets.getOrElse(option) { sets.first() }
    if (sets.size > 1) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            sets.forEachIndexed { index, set ->
                IchorFilterChip(selected = option == index, onClick = { option = index }, label = { Text(stringResource(fieldSetLabel(set))) }, enabled = !checking)
            }
        }
    }
    // Sign in with Google (Play build): Google's own picker, nothing to type.
    if (fields == listOf(GCP_GOOGLE_SIGN_IN)) {
        MutedText(stringResource(R.string.kube_signin_google_hint))
        IchorButton(onClick = onGoogle, enabled = !checking, modifier = Modifier.fillMaxWidth()) {
            if (checking) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            } else {
                Text(stringResource(R.string.kube_signin_option_google))
            }
        }
        return
    }
    // Your Google account like gcloud: nothing to type, the browser does the rest.
    if (fields == listOf(GCP_GCLOUD_SIGN_IN)) {
        MutedText(stringResource(R.string.kube_signin_gcp_gcloud_hint))
        SignInButton(checking) { onSubmit(fields, values.toMap()) }
        return
    }
    // Signed in to IAM Identity Center with several accounts and roles: one tap picks one.
    if (AWS_SSO_START_URL in fields && info.choices.isNotEmpty()) {
        RoleChoices(info, checking, onSubmit)
        return
    }
    MutedText(stringResource(R.string.kube_signin_credentials_hint))
    CredentialFields(fields, values, onValue = { name, value -> values[name] = value }, enabled = !checking)
    if (AWS_SSO_START_URL in fields) MutedText(stringResource(R.string.kube_signin_aws_sso_hint))
    if (GCP_USER_CREDENTIALS in fields) {
        MutedText(stringResource(R.string.kube_signin_gcp_user_hint))
        MutedText(stringResource(R.string.kube_signin_gcp_workforce_hint))
    }
    if (GCP_OAUTH_CLIENT_ID in fields) {
        MutedText(stringResource(R.string.kube_signin_gcp_oauth_hint))
        MutedText(stringResource(R.string.kube_signin_gcp_oauth_web_hint))
    }
    if (GCP_LOGIN_CONFIG in fields) {
        MutedText(stringResource(R.string.kube_signin_gcp_workforce_config_hint))
    }
    SignInButton(checking, enabled = credentialsComplete(fields, values)) { onSubmit(fields, values.toMap()) }
}

/** The accounts and roles IAM Identity Center offers, as a radio list; Sign in sends the one picked. */
@Composable
private fun RoleChoices(info: KubeSignInInfo, checking: Boolean, onSubmit: (List<String>, Map<String, String>) -> Unit) {
    var picked by remember(info.choices) { mutableStateOf<SsoRoleChoice?>(null) }
    Text(stringResource(R.string.kube_signin_aws_choose_role), style = MaterialTheme.typography.titleSmall)
    Column(Modifier.selectableGroup()) {
        info.choices.forEach { choice ->
            Row(
                Modifier.fillMaxWidth()
                    .selectable(selected = picked == choice, enabled = !checking, role = Role.RadioButton, onClick = { picked = choice })
                    .padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                RadioButton(selected = picked == choice, onClick = null, enabled = !checking)
                Column {
                    Text(choice.label, style = MaterialTheme.typography.bodyLarge)
                    MutedText(choice.accountId)
                }
            }
        }
    }
    SignInButton(checking, enabled = picked != null) {
        picked?.let { choice ->
            val credentials = choice.credentials(info.values)
            onSubmit(credentials.keys.toList(), credentials)
        }
    }
}

/** The sheet's Sign in button, a spinner while [checking]. */
@Composable
private fun SignInButton(checking: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
    IchorButton(onClick = onClick, enabled = !checking && enabled, modifier = Modifier.fillMaxWidth()) {
        if (checking) {
            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
        } else {
            Text(stringResource(R.string.kube_signin_action))
        }
    }
}

/**
 * A sign-in in progress: the browser opens by itself and comes back on its own; a device
 * code is shown big, to copy, with a button opening the page to enter it.
 */
@Composable
internal fun Waiting(prompt: SignInPrompt?, onCancel: () -> Unit, onCode: (String) -> Unit) {
    val context = LocalContext.current
    val noBrowser = stringResource(R.string.kube_signin_no_browser)
    val open = { url: String -> if (!openInBrowser(context, url)) Toast.makeText(context, noBrowser, Toast.LENGTH_LONG).show() }
    // Once per page: the prompt comes again only for a new one.
    LaunchedEffect(prompt?.url) {
        if (prompt != null && !prompt.isDevice && prompt.url.isNotEmpty()) open(prompt.url)
    }
    when {
        prompt == null -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            Text(stringResource(R.string.kube_signin_starting))
        }
        prompt.isDevice -> DeviceCode(prompt, onOpen = { open(prompt.url.ifEmpty { prompt.verificationUrl }) })
        else -> {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                Text(stringResource(R.string.kube_signin_waiting_browser))
            }
            IchorOutlinedButton(onClick = { open(prompt.url) }) { Text(stringResource(R.string.kube_signin_open_again)) }
            // A web redirect page (not Go's loopback address): it shows a code when the
            // browser cannot bring the app back by itself.
            if (prompt.redirectPrefix.startsWith("https://")) PasteSignInCode(onCode)
        }
    }
    IchorTextButton(onClick = onCancel) { Text(stringResource(R.string.common_cancel)) }
}

/** The sign-in code a web redirect page shows, pasted when the browser did not come back. */
@Composable
private fun PasteSignInCode(onCode: (String) -> Unit) {
    var code by remember { mutableStateOf("") }
    MutedText(stringResource(R.string.kube_signin_paste_code_hint))
    OutlinedTextField(
        value = code,
        onValueChange = { code = it },
        label = { Text(stringResource(R.string.kube_signin_paste_code_label)) },
        singleLine = true,
        textStyle = LocalTextStyle.current.copy(fontFamily = FontFamily.Monospace),
        modifier = Modifier.fillMaxWidth(),
    )
    IchorButton(onClick = { onCode(code) }, enabled = code.isNotBlank()) { Text(stringResource(R.string.kube_signin_paste_code_action)) }
}

@Composable
private fun DeviceCode(prompt: SignInPrompt, onOpen: () -> Unit) {
    val context = LocalContext.current
    Text(stringResource(R.string.kube_signin_device_hint, prompt.verificationUrl.ifEmpty { prompt.url }), style = MaterialTheme.typography.bodyMedium)
    SelectionContainer {
        Text(
            prompt.userCode,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold,
            fontSize = 32.sp,
            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
        )
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        IchorOutlinedButton(onClick = { copyToClipboard(context, context.getString(R.string.kube_signin_code), prompt.userCode) }) {
            Icon(Icons.Outlined.ContentCopy, contentDescription = null, modifier = Modifier.padding(end = 8.dp).size(18.dp))
            Text(stringResource(R.string.kube_signin_copy_code))
        }
        IchorButton(onClick = onOpen) { Text(stringResource(R.string.kube_signin_open_page)) }
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
        MutedText(stringResource(R.string.kube_signin_waiting_device))
    }
}

/** The method's short name ("AWS EKS"), or the core's name for one the app does not know. */
@Composable
internal fun signInMethodText(method: String): String =
    name.levis.ichor.model.signInMethodName(method)?.let { stringResource(it) } ?: method
