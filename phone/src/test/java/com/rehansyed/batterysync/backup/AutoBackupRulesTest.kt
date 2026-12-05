package com.rehansyed.batterysync.backup

import com.rehansyed.batterysync.shared.AutoBackupLogic
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The Auto Backup rule files, the manifest and AutoBackupLogic agree, and the Mac keys only travel encrypted. */
class AutoBackupRulesTest {
    private val manifest = File("src/main/AndroidManifest.xml").readText()
    private val extraction = File("src/main/res/xml/data_extraction_rules.xml").readText()
    private val legacy = File("src/main/res/xml/backup_rules.xml").readText()

    private fun excluded(xml: String) = Regex("""<exclude domain="sharedpref" path="([^"]+)\.xml"""").findAll(xml).map { it.groupValues[1] }.toList()
    private fun block(xml: String, tag: String) = xml.substringAfter("<$tag").substringBefore("</$tag>")

    @Test fun manifestPointsAtTheRulesAndAgent() {
        assertTrue(manifest.contains("""android:allowBackup="true""""))
        assertTrue(manifest.contains("""android:dataExtractionRules="@xml/data_extraction_rules""""))
        assertTrue(manifest.contains("""android:fullBackupContent="@xml/backup_rules""""))
        assertTrue(manifest.contains("""android:backupAgent=".backup.AutoBackupAgent""""))
        assertTrue(manifest.contains("""android:fullBackupOnly="true""""))
    }

    @Test fun bothRuleFilesExcludeTheSameStores() {
        for (tag in listOf("cloud-backup", "device-transfer")) assertEquals(AutoBackupLogic.PHONE_EXCLUDED_PREFS.sorted(), excluded(block(extraction, tag)).sorted())
        assertEquals(AutoBackupLogic.PHONE_EXCLUDED_PREFS.sorted(), excluded(legacy).sorted())
    }

    @Test fun databaseSettingsAndDatastoreAreIn() {
        for (xml in listOf(block(extraction, "cloud-backup"), block(extraction, "device-transfer"), legacy)) {
            assertTrue(xml.contains("""<include domain="database" path="battery-sync.db""""))
            assertTrue(xml.contains("""<include domain="sharedpref" path=".""""))
            assertTrue(xml.contains("""<include domain="file" path="datastore""""))
        }
    }

    @Test fun keysAreBackedUpButOnlyEncrypted() {
        // Pairing keys and the Automate token are included (not in any exclude list) ...
        for (name in listOf("mac-pairing", "privileged")) assertFalse(name in AutoBackupLogic.PHONE_EXCLUDED_PREFS)
        // ... so the cloud copy needs end-to-end encryption, and the pre-Android-12 rules need the same flags.
        assertTrue(extraction.substringAfter("<cloud-backup").substringBefore(">").contains("""disableIfNoEncryptionCapabilities="true""""))
        assertTrue(Regex("""<include [^>]*requireFlags="clientSideEncryption\|deviceToDeviceTransfer"""").findAll(legacy).count() == 3)
    }

    @Test fun staleOrUnrestorableStateIsOut() {
        for (name in listOf("app-update", "home_assistant", "widget-config")) assertTrue(name in excluded(legacy))
    }

    @Test fun watchRulesMatchToo() {
        val wExtraction = File("../wear/src/main/res/xml/data_extraction_rules.xml").readText()
        val wLegacy = File("../wear/src/main/res/xml/backup_rules.xml").readText()
        val wManifest = File("../wear/src/main/AndroidManifest.xml").readText()
        for (tag in listOf("cloud-backup", "device-transfer")) assertEquals(AutoBackupLogic.WEAR_EXCLUDED_PREFS.sorted(), excluded(block(wExtraction, tag)).sorted())
        assertEquals(AutoBackupLogic.WEAR_EXCLUDED_PREFS.sorted(), excluded(wLegacy).sorted())
        assertTrue(wManifest.contains("""android:dataExtractionRules="@xml/data_extraction_rules""""))
        assertTrue(wManifest.contains("""android:fullBackupContent="@xml/backup_rules""""))
    }
}
