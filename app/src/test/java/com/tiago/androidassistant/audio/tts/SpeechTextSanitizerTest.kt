package com.tiago.androidassistant.audio.tts

import org.junit.Assert.assertEquals
import org.junit.Test

class SpeechTextSanitizerTest {

    @Test
    fun `preserva texto normal em pt-BR e pontuacao de prosodia`() {
        val text = "Olá, tudo bem? Sim! O valor é 3,14; pode conferir: obrigado."
        assertEquals(text, SpeechTextSanitizer.sanitize(text))
    }

    @Test
    fun `remove markdown de enfase titulo e listas mantendo o conteúdo`() {
        val input = """
            # Resumo
            **Importante:** use *isto* e __aquilo__.
            - Primeiro item
            * Segundo item
            + Terceiro item
        """.trimIndent()
        assertEquals(
            "Resumo Importante: use isto e aquilo. Primeiro item Segundo item Terceiro item",
            SpeechTextSanitizer.sanitize(input),
        )
    }

    @Test
    fun `remove crases e code fences mantendo o texto`() {
        val input = "Veja `código`:\n```kotlin\nval x = 1\n```\nFim."
        assertEquals("Veja código: val x = 1 Fim.", SpeechTextSanitizer.sanitize(input))
    }

    @Test
    fun `remove links URLs e imagens mantendo o rotulo`() {
        val input = "Veja [a documentação](https://exemplo.com/docs) e acesse https://exemplo.com/guia para mais. " +
            "Foto ![gráfico](https://exemplo.com/x.png) pronta."
        assertEquals(
            "Veja a documentação e acesse para mais. Foto pronta.",
            SpeechTextSanitizer.sanitize(input),
        )
    }

    @Test
    fun `remove emojis comuns incluindo variacao tom de pele e bandeira`() {
        assertEquals(
            "Olá! Tudo bem? Sim",
            SpeechTextSanitizer.sanitize("Olá 😊! Tudo bem? 👍🏽 Sim ❤️ 🏳️‍🌈 🚀"),
        )
    }

    @Test
    fun `remove simbolos decorativos e marcas restantes`() {
        assertEquals(
            "Use negrito, itálico, crase e riscado.",
            SpeechTextSanitizer.sanitize("Use **negrito**, *itálico*, `crase` e ~~riscado~~."),
        )
        assertEquals(
            "Ok e feito",
            SpeechTextSanitizer.sanitize("Ok ✅ e → feito ★"),
        )
        assertEquals("Oi tudo bem?", SpeechTextSanitizer.sanitize("Oi😊tudo bem?"))
    }

    @Test
    fun `remove keycaps emoji-only e texto só com decoração`() {
        assertEquals("", SpeechTextSanitizer.sanitize("1️⃣ 2️⃣ #️⃣ *️⃣"))
        assertEquals("", SpeechTextSanitizer.sanitize("   \n**###** 😊✨\n```\n---\n•"))
        assertEquals("", SpeechTextSanitizer.sanitize("   \n\t"))
        assertEquals("", SpeechTextSanitizer.sanitize("..."))
    }

    @Test
    fun `normaliza espacos quebras e tabelas`() {
        assertEquals(
            "Linha um Linha dois fim",
            SpeechTextSanitizer.sanitize("Linha um\n\nLinha   dois\tfim"),
        )
        assertEquals(
            "Nome Valor Café 5",
            SpeechTextSanitizer.sanitize("| Nome | Valor |\n| --- | --- |\n| Café | 5 |"),
        )
    }
}
