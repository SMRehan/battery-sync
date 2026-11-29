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
}
