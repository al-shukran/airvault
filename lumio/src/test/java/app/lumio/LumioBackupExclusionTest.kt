package app.lumio

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Test
import org.w3c.dom.Document
import org.w3c.dom.Element

/**
 * Backup Exclusion of Lumio. The manifest sets allowBackup to false and names the rules file, and the rules exclude every app domain
 * from cloud backup and from device transfer. The manifest and the rules are read from the module source, which is what gets packaged.
 */
class LumioBackupExclusionTest {

    private val appDomains =
        setOf("root", "file", "database", "sharedpref", "device_root", "device_file", "device_database", "device_sharedpref")

    @Test
    fun thePackagedManifestSetsAllowBackupToFalseAndNamesTheRules() {
        val application = application(xml("src/main/AndroidManifest.xml"))

        assertEquals("false", application.getAttribute("android:allowBackup"))
        assertEquals("@xml/data_extraction_rules", application.getAttribute("android:dataExtractionRules"))
    }

    @Test
    fun cloudBackupAndDeviceTransferExcludeEveryAppDomain() {
        val rules = xml("src/main/res/xml/data_extraction_rules.xml").documentElement

        for (section in listOf("cloud-backup", "device-transfer")) {
            val scope = rules.getElementsByTagName(section).item(0) as Element
            assertTrue(excludedDomains(scope).containsAll(appDomains), "$section excludes ${excludedDomains(scope)}")
        }
    }

    /** The domains that a rule section excludes for the whole app, that is with path ".". */
    private fun excludedDomains(scope: Element): Set<String> {
        val excludes = scope.getElementsByTagName("exclude")
        return (0 until excludes.length)
            .map { excludes.item(it) as Element }
            .filter { it.getAttribute("path") == "." }
            .map { it.getAttribute("domain") }
            .toSet()
    }

    private fun application(manifest: Document): Element = manifest.getElementsByTagName("application").item(0) as Element

    private fun xml(path: String): Document = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File(path))
}
