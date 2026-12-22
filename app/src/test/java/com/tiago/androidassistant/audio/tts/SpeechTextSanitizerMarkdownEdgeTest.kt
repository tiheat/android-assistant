package com.tiago.androidassistant.audio.tts

import org.junit.Assert.assertEquals
import org.junit.Test

class SpeechTextSanitizerMarkdownEdgeTest {

    @Test
    fun `links de referencia autolinks e tags html`() {
        assertEquals(
            "Veja manual e fim",
            SpeechTextSanitizer.sanitize("Veja [manual][1] e <https://exemplo.com/a> fim"),
        )
        assertEquals(
            "Texto em negrito aqui",
            SpeechTextSanitizer.sanitize("<b>Texto</b> em <strong>negrito</strong> aqui"),
        )
        assertEquals(
            "Texto com link",
            SpeechTextSanitizer.sanitize("Texto com [link](https://exemplo.com/x \"titulo\")"),
        )
    }

    @Test
    fun `lista ordenada tarefas e citacao`() {
        assertEquals(
            "Primeiro Segundo Feito Aberto",
            SpeechTextSanitizer.sanitize(
                "1. Primeiro\n2) Segundo\n- [x] Feito\n* [ ] Aberto",
            ),
        )
        assertEquals(
            "Resposta da citação fim",
            SpeechTextSanitizer.sanitize("> Resposta da citação\n>> fim"),
        )
    }

    @Test
    fun `titulo com cerquilhas finais e reguas horizontais`() {
        assertEquals("Título", SpeechTextSanitizer.sanitize("## Título ##"))
        assertEquals(
            "Antes Depois",
            SpeechTextSanitizer.sanitize("Antes\n---\n***\n___\nDepois"),
        )
    }

    @Test
    fun `entidades e travessoes viram espacos e e`() {
        assertEquals(
            "A e B C D E",
            SpeechTextSanitizer.sanitize("A &amp; B&nbsp;C — D – E"),
        )
        assertEquals(
            "Menor que maior",
            SpeechTextSanitizer.sanitize("Menor &lt;que&gt; maior"),
        )
    }

    @Test
    fun `tabela com alinhamento mantem apenas celulas`() {
        assertEquals(
            "Nome Valor Café 5",
            SpeechTextSanitizer.sanitize("| Nome | Valor |\n|:--|--:|\n| Café | 5 |"),
        )
    }

    @Test
    fun `normaliza espaco antes de pontuacao e crlf`() {
        assertEquals(
            "Oi, tudo bem? Sim!",
            SpeechTextSanitizer.sanitize("Oi , tudo bem ? Sim !"),
        )
        assertEquals(
            "Linha um Linha dois",
            SpeechTextSanitizer.sanitize("Linha um\r\nLinha dois"),
        )
    }
}
