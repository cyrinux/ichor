package name.levis.ichor.ui.pod

import androidx.compose.foundation.combinedClickable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import name.levis.ichor.R
import name.levis.ichor.model.KubePod

/**
 * A pod named "namespace/name" (an image scan report's pods): split on the first "/"; null when
 * a side is empty or the name holds another "/" (no pod is named so), which stays plain text.
 */
fun podRef(value: String): Pair<String, String>? {
    val namespace = value.substringBefore('/', missingDelimiterValue = "")
    val name = value.substringAfter('/', missingDelimiterValue = "")
    return if (namespace.isEmpty() || name.isEmpty() || '/' in name) null else namespace to name
}

/**
 * The pod of a log line (a log search hit) from its labels: `pod` or `kubernetes_pod_name`, with
 * `namespace` or `kubernetes_namespace_name` beside it; null when either is missing (the name
 * then stays plain text: a pod cannot be opened without its namespace).
 */
fun logLinePod(labels: Map<String, String>): Pair<String, String>? {
    val name = labels["pod"] ?: labels["kubernetes_pod_name"]
    val namespace = labels["namespace"] ?: labels["kubernetes_namespace_name"]
    return if (name.isNullOrEmpty() || namespace.isNullOrEmpty()) null else namespace to name
}

/**
 * Makes what it modifies a pod named on another screen (a row, a box, a card): a tap opens the
 * pod sheet over the current screen, a long press the pod actions menu (the whole catalogue),
 * without leaving the screen or closing the sheet it sits in. TalkBack reads "Open pod" and gets
 * "Actions". Nothing where no pod component is composed (a preview). [pod] when the screen has
 * it (its restarts and status then show before the core reads it).
 */
@Composable
fun Modifier.podTarget(namespace: String, name: String, pod: KubePod? = null): Modifier {
    val actions = LocalPodActions.current ?: return this
    val haptics = LocalHapticFeedback.current
    val menuLabel = stringResource(R.string.row_actions)
    val menu = { actions.menu(namespace, name, pod) }
    return this
        .combinedClickable(
            role = Role.Button,
            onClickLabel = stringResource(R.string.pod_open),
            onClick = { actions.open(namespace, name, pod) },
            onLongClickLabel = menuLabel,
            onLongClick = {
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                menu()
            },
        )
        .semantics { customActions = listOf(CustomAccessibilityAction(menuLabel) { menu(); true }) }
}

/**
 * A pod's name ([label], the name by default) on the pod component ([podTarget]): tap for its
 * sheet, long press for its actions; plain text where no pod component is composed.
 */
@Composable
fun PodLinkText(
    namespace: String,
    name: String,
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.bodySmall,
    label: String = name,
) {
    val linked = LocalPodActions.current != null
    Text(
        label,
        modifier = modifier.podTarget(namespace, name),
        style = style,
        fontFamily = FontFamily.Monospace,
        color = if (linked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}
