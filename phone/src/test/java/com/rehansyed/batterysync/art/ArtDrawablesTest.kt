package com.rehansyed.batterysync.art

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Art-only checks: the data-path glyph set and the state badges exist, are well-formed vectors and keep their geometry contract. */
class ArtDrawablesTest {
    private val phoneRes = File("src/main/res/drawable")
    private val wearRes = File("../wear/src/main/res/drawable")

    private fun parse(f: File) = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
        .newDocumentBuilder().parse(f).documentElement

    private fun attr(f: File, name: String) = parse(f).getAttributeNS("http://schemas.android.com/apk/res/android", name)

    @Test
    fun dataPathGlyphsExistAsFourteenDpVectorsOn24Grid() {
        for (n in listOf("sync", "bluetooth", "laptop", "desktop", "home", "phone")) {
            val f = File(phoneRes, "ic_src_$n.xml")
            assertTrue("missing ${f.path}", f.isFile)
            assertEquals("vector", parse(f).tagName)
            assertEquals("14dp", attr(f, "width"))
            assertEquals("24", attr(f, "viewportWidth"))
            assertEquals("24", attr(f, "viewportHeight"))
        }
    }

    @Test
    fun stateBadgeVariantsExistForEveryDeviceKind() {
        val kinds = listOf("phone", "watch", "buds", "headphones", "speaker", "car", "controller", "stylus", "bluetooth", "laptop", "keyboard", "mouse")
        for (k in kinds) for (s in listOf("charging", "full", "low")) {
            val f = File(wearRes, "ic_bs_${k}_$s.xml")
            assertTrue("missing ${f.path}", f.isFile)
            assertEquals("vector", parse(f).tagName)
            assertEquals("24", attr(f, "viewportWidth"))
            assertTrue("${f.name} needs a transparent knock-out", f.readText().contains("<clip-path"))
        }
    }

    @Test
    fun keyboardAndMouseHaveTheirPlainGlyphOnPhoneAndWatch() {
        for (res in listOf(phoneRes, wearRes)) for (k in listOf("keyboard", "mouse")) {
            val f = File(res, "ic_bs_$k.xml")
            assertTrue("missing ${f.path}", f.isFile)
            assertEquals("vector", parse(f).tagName)
            assertEquals("960", attr(f, "viewportWidth"))
        }
    }

    @Test
    fun plugBadgesAndStatusIconAreWellFormed() {
        for (f in listOf(File(phoneRes, "ic_bs_full.xml"), File(wearRes, "ic_bs_full.xml"), File(phoneRes, "ic_stat_phone_full.xml"))) {
            assertTrue("missing ${f.path}", f.isFile)
            assertEquals("vector", parse(f).tagName)
        }
    }
}
