package com.tiago.androidassistant.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

class ManifestCleartextTest {

    private fun repoRoot(): File {
        val cwd = File(System.getProperty("user.dir")!!)
        return listOf(cwd, cwd.parentFile)
            .filterNotNull()
            .firstOrNull { File(it, "app/src/main/AndroidManifest.xml").isFile }
            ?: error("não encontrei app/src/main/AndroidManifest.xml a partir de $cwd")
    }

    private fun applicationAttributes(relativePath: String): Map<String, String> {
        val file = File(repoRoot(), relativePath)
        assertTrue("manifest ausente: $file", file.isFile)
        val doc = DocumentBuilderFactory.newInstance()
            .apply { isNamespaceAware = true }
            .newDocumentBuilder()
            .parse(file)
        val application = doc.getElementsByTagName("application").item(0) as Element
        return mapOf(
            "usesCleartextTraffic" to application.getAttributeNS(ANDROID_NS, "usesCleartextTraffic"),
            "replace" to application.getAttributeNS(TOOLS_NS, "replace"),
        )
    }

    @Test
    fun `manifest principal bloqueia cleartext em release`() {
        val attrs = applicationAttributes("app/src/main/AndroidManifest.xml")
        assertEquals("false", attrs["usesCleartextTraffic"])
        assertFalse(attrs["usesCleartextTraffic"] == "true")
    }

    @Test
    fun `manifest debug libera cleartext apenas como override`() {
        val attrs = applicationAttributes("app/src/debug/AndroidManifest.xml")
        assertEquals("true", attrs["usesCleartextTraffic"])
        val replace = attrs["replace"].orEmpty()
        assertNotNull(replace)
        assertTrue(
            "debug deve declarar tools:replace de usesCleartextTraffic",
            replace.contains("android:usesCleartextTraffic"),
        )
    }

    private companion object {
        const val ANDROID_NS = "http://schemas.android.com/apk/res/android"
        const val TOOLS_NS = "http://schemas.android.com/tools"
    }
}
