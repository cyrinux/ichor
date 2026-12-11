package name.levis.ichor.data

import name.levis.ichor.model.isCaptureFileName
import name.levis.ichor.model.isSupportBundleName
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SavedFilesTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun aMissingOrEmptyFolderHasNothingToShow() {
        assertFalse(hasSavedFiles(File(tmp.root, "captures"), ::isCaptureFileName))
        assertFalse(hasSavedFiles(tmp.newFolder("empty"), ::isCaptureFileName))
    }

    @Test
    fun partialFilesAndOtherKindsDoNotCount() {
        val dir = tmp.newFolder("captures")
        File(dir, "node-a-eth0-20261211-080000.pcap.part").writeText("x")
        File(dir, "support-lab-20261211.zip").writeText("x")
        File(dir, "nested.pcap").mkdir()
        assertFalse(hasSavedFiles(dir, ::isCaptureFileName))
    }

    @Test
    fun aFinishedCaptureOrBundleShowsTheRow() {
        val captures = tmp.newFolder("captures")
        File(captures, "node-a-eth0-20261211-080000.pcap").writeText("x")
        assertTrue(hasSavedFiles(captures, ::isCaptureFileName))

        val bundles = tmp.newFolder("support")
        File(bundles, "support-lab-20261211.zip.part").writeText("x")
        assertFalse(hasSavedFiles(bundles, ::isSupportBundleName))
        File(bundles, "support-lab-20261211.zip").writeText("x")
        assertTrue(hasSavedFiles(bundles, ::isSupportBundleName))
    }
}
