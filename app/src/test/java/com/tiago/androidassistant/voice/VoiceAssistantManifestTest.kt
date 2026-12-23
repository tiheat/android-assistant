package com.tiago.androidassistant.voice

import org.junit.Assert.assertEquals
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * P2-1: até o Android 11 o `recognitionService` do assistente vira o reconhecedor padrão; o stub
 * quebraria o ditado por voz dos outros apps. Confere que os componentes de assistente digital
 * ficam desligados por qualificador (`values` = false, `values-v31` = true) e que o resto do app
 * (wake word, escuta em FGS, painel, restauração) não depende disso.
 */
class VoiceAssistantManifestTest {

    private val android = "http://schemas.android.com/apk/res/android"

    private fun xml(path: String): Element =
        DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
            .newDocumentBuilder().parse(File(path)).documentElement

    private fun components(): Map<String, Element> {
        val app = xml("src/main/AndroidManifest.xml").getElementsByTagName("application").item(0) as Element
        val nodes = app.childNodes
        return (0 until nodes.length).mapNotNull { nodes.item(it) as? Element }
            .associateBy { it.getAttributeNS(android, "name") }
    }

    private fun bool(dir: String, name: String): String? {
        val file = File("src/main/res/$dir/bools.xml")
        if (!file.exists()) return null
        val list = xml(file.path).getElementsByTagName("bool")
        return (0 until list.length).map { list.item(it) as Element }
            .firstOrNull { it.getAttribute("name") == name }?.textContent?.trim()
    }

    @Test
    fun `componentes de assistente digital ligados so pelo recurso`() {
        val all = components()
        for (name in listOf(".voice.AssistantInteractionService", ".voice.AssistantSessionService", ".voice.AssistantRecognitionService")) {
            val element = requireNotNull(all[name]) { "$name não está no manifest" }
            assertEquals(name, "@bool/voice_assistant_supported", element.getAttributeNS(android, "enabled"))
        }
    }

    @Test
    fun `recurso desligado ate o Android 11 e ligado no 12+`() {
        assertEquals("false", bool("values", "voice_assistant_supported"))
        assertEquals("true", bool("values-v31", "voice_assistant_supported"))
        // nenhum outro qualificador de versão pode religar antes do 31
        val others = File("src/main/res").listFiles().orEmpty()
            .filter { it.name.matches(Regex("values-v(\\d+)")) && it.name.removePrefix("values-v").toInt() < 31 }
            .mapNotNull { bool(it.name, "voice_assistant_supported") }
        assertEquals(emptyList<String>(), others)
    }

    @Test
    fun `wake word, escuta e painel nao dependem da versao`() {
        val all = components()
        for (name in listOf(".MainActivity", ".voice.AssistActivity", ".service.AssistantService", ".service.ListeningRestoreReceiver")) {
            val element = requireNotNull(all[name]) { "$name não está no manifest" }
            assertEquals(name, "", element.getAttributeNS(android, "enabled"))
        }
    }
}
