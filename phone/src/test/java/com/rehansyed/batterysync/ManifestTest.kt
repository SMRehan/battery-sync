package com.rehansyed.batterysync

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Play and sideload builds have the same features: both may reach the network (the Home Assistant source), so INTERNET
 * is in the main manifest. Only the self-updater is sideload-only: REQUEST_INSTALL_PACKAGES and the install receiver
 * must never reach the Play build.
 */
class ManifestTest {
    private val main = File("src/main/AndroidManifest.xml").readText()
    private val sideload = File("src/sideload/AndroidManifest.xml").readText()

    @Test fun internetInMainManifest() {
        assertTrue(main.contains("""<uses-permission android:name="android.permission.INTERNET" />"""))
    }

    @Test fun updaterStaysSideloadOnly() {
        assertFalse(main.contains("REQUEST_INSTALL_PACKAGES"))
        assertFalse(main.contains("InstallResultReceiver"))
        assertTrue(sideload.contains("REQUEST_INSTALL_PACKAGES"))
        assertFalse(File("src/play/AndroidManifest.xml").takeIf { it.exists() }?.readText()?.contains("REQUEST_INSTALL_PACKAGES") ?: false)
    }

    @Test fun networkSecurityConfigTrustsSystemAndUserOnly() {
        assertTrue(main.contains("""android:networkSecurityConfig="@xml/network_security_config""""))
        val nsc = File("src/main/res/xml/network_security_config.xml").readText()
        assertTrue(nsc.contains("""<certificates src="system" />"""))
        assertFalse(nsc.contains("""overridePins"""))
    }

    /**
     * The demo seeder and the other debug receivers live in src/sideloadDebug only: no shipped variant (release, play) may
     * declare them, and the seeder must be guarded by the permission only the adb shell holds.
     */
    @Test fun debugReceiversStayInSideloadDebug() {
        val shipped = listOf(main, sideload, File("src/play/AndroidManifest.xml").takeIf { it.exists() }?.readText().orEmpty())
        shipped.forEach {
            assertFalse(it.contains("DemoSeedReceiver"))
            assertFalse(it.contains("DebugSendReceiver"))
            assertFalse(it.contains("debug.SEED"))
        }
        val debug = File("src/sideloadDebug/AndroidManifest.xml").readText()
        val seeder = Regex("""<receiver[^>]*DemoSeedReceiver[^>]*>""", RegexOption.DOT_MATCHES_ALL).find(debug)?.value.orEmpty()
        assertTrue(seeder.contains("""android:permission="android.permission.DUMP""""))
        assertTrue(debug.contains("com.rehansyed.batterysync.debug.SEED"))
        // Nothing in the shipped source sets mentions the seeder either.
        listOf("src/main", "src/play", "src/sideload", "src/debug").forEach { dir ->
            File(dir).walkTopDown().filter { it.isFile && (it.extension == "kt" || it.extension == "xml") }
                .forEach { assertFalse(it.path, it.readText().contains("DemoSeed")) }
        }
    }
}
