package name.levis.ichor.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class OfflineTextTest {
    @Test
    fun aDialFailureKeepsItsReason() {
        assertEquals(
            UiText.Unreachable("connection refused"),
            RuntimeException("unreachable: connection refused").uiText(),
        )
        assertEquals(
            UiText.Unreachable("no answer (timed out)"),
            RuntimeException("unreachable: no answer (timed out)").uiText(),
        )
    }

    @Test
    fun aKubernetesHostFailureIsAnUnreachableReason() {
        assertEquals(
            UiText.Unreachable("unknown host name"),
            RuntimeException("Kubernetes API not reachable from this device (kity.tedomum.fr: unknown host name)").uiText(),
        )
    }

    @Test
    fun aClusterRefusalStaysARawFailure() {
        assertEquals(
            UiText.Raw("permission denied (talosconfig role too limited): nope"),
            RuntimeException("permission denied (talosconfig role too limited): nope").uiText(),
        )
        assertEquals(UiText.Raw("TLS error: x509: certificate expired"), RuntimeException("TLS error: x509: certificate expired").uiText())
    }

    @Test
    fun thePrefixIsStrippedForTheReason() {
        assertEquals("connection refused", unreachableMessage("unreachable: connection refused"))
        assertEquals(null, unreachableMessage("permission denied"))
    }
}
