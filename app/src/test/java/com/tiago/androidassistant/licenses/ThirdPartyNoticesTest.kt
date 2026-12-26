package com.tiago.androidassistant.licenses

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Mantém os avisos de terceiros na raiz × cópia no APK, valida os textos completos de licenças e
 * avisos obrigatórios, as versões resolvidas, o ADR 0015 e a licença Apache-2.0 do código próprio
 * (com a ressalva de que ela não altera nem concede direitos sobre terceiros/modelos).
 */
class ThirdPartyNoticesTest {

    private val repoRoot = findRepoRoot()
    private val rootNotices = repoRoot.resolve("THIRD_PARTY_NOTICES.md")
    private val assetNotices = repoRoot.resolve("app/src/main/assets/third_party_notices.md")
    private val licensesDir = repoRoot.resolve("app/src/main/assets/licenses")
    private val noticesText by lazy { rootNotices.readText() }
    private val readmeText by lazy { repoRoot.resolve("README.md").readText() }

    private fun licenseText(name: String): String {
        val file = licensesDir.resolve(name)
        assertTrue("asset de licença ausente: licenses/$name", file.isFile)
        return file.readText()
    }

    @Test
    fun `copia do APK e identica aos avisos da raiz`() {
        assertTrue("THIRD_PARTY_NOTICES.md ausente", rootNotices.isFile)
        assertTrue("asset third_party_notices.md ausente", assetNotices.isFile)
        assertEquals(
            "app/src/main/assets/third_party_notices.md divergiu de THIRD_PARTY_NOTICES.md",
            rootNotices.readText(),
            assetNotices.readText(),
        )
    }

    @Test
    fun `textos completos de licencas e avisos existem e tem conteudo obrigatorio`() {
        val required = mapOf(
            "Apache-2.0.txt" to listOf(
                "Apache License",
                "Version 2.0",
                "TERMS AND CONDITIONS FOR USE, REPRODUCTION, AND DISTRIBUTION",
            ),
            "MIT-ONNX-Runtime.txt" to listOf(
                "MIT License",
                "Copyright (c) Microsoft Corporation",
                "Permission is hereby granted",
            ),
            "ONNX-Runtime-ThirdPartyNotices.txt" to listOf(
                "THIRD PARTY SOFTWARE NOTICES AND INFORMATION",
                "Intel Math Kernel Library",
            ),
            "MIT-Whisper.txt" to listOf(
                "MIT License",
                "Copyright (c) 2022 OpenAI",
                "Permission is hereby granted",
            ),
            "MIT-Silero-VAD.txt" to listOf(
                "MIT License",
                "Copyright (c) 2020-present Silero Team",
                "Permission is hereby granted",
            ),
            "LiteRT-LICENSE.txt" to listOf("Apache License", "Caffe"),
            "kissfft-BSD-3-Clause.txt" to listOf("Mark Borgerding", "Redistribution and use in source and binary forms"),
            "MicroWakeWord-oi-lume-NOTICE.txt" to listOf(
                "oi_lume_v3.tflite",
                "d54134d4b0667eb02ce2842b981059c737439cde251ae07d56b6a9bc71336706",
                "Apache License 2.0",
                "microWakeWord",
                "Kevin Ahrendt",
                "micro_frontend",
                "CC BY 4.0",
                "Nenhum áudio de usuário",
                "EXPERIMENTAL",
            ),
            "EPL-1.0.txt" to listOf("Eclipse Public License - v 1.0"),
            "Hamcrest-LICENSE.txt" to listOf(
                "BSD License",
                "Copyright (c) 2000-2006, www.hamcrest.org",
            ),
            "MPL-2.0.txt" to listOf("Mozilla Public License Version 2.0"),
            "OkHttp-PublicSuffix-NOTICE.txt" to listOf(
                "Public Suffix List",
                "Mozilla Public License, v. 2.0",
            ),
        )
        required.forEach { (name, terms) ->
            val text = licenseText(name)
            assertTrue("texto de licenses/$name curto demais (${text.length} bytes)", text.length > 200)
            terms.forEach { term ->
                assertTrue("licenses/$name sem termo obrigatório: $term", text.contains(term))
            }
        }
        // O ThirdPartyNotices do ONNX Runtime é o texto completo (não só um link).
        assertTrue(
            "ThirdPartyNotices do ONNX Runtime incompleto",
            licenseText("ONNX-Runtime-ThirdPartyNotices.txt").length > 250_000,
        )
    }

    @Test
    fun `indice de licencas cobre todos os assets e aponta para a futura tela`() {
        val index = licenseText("INDEX.md")
        assertTrue("INDEX.md não referencia third_party_notices.md", index.contains("third_party_notices.md"))
        assertTrue("INDEX.md não menciona a futura tela in-app", index.contains("futura tela in-app"))
        val files = licensesDir.listFiles()
            ?.filter { it.isFile && it.name != "INDEX.md" }
            ?.map { it.name }
            ?.sorted()
            .orEmpty()
        assertTrue("assets/licenses sem textos", files.isNotEmpty())
        files.forEach { name ->
            assertTrue("INDEX.md não lista `$name`", index.contains("`$name`"))
            assertTrue("THIRD_PARTY_NOTICES.md não referencia $name", noticesText.contains(name))
        }
    }

    @Test
    fun `inventario cobre versoes resolvidas e separa runtime teste build`() {
        val versions = parseVersions(repoRoot.resolve("gradle/libs.versions.toml"))
        val expected = listOf(
            "kotlin" to "2.2.21",
            "coreKtx" to "1.15.0",
            "lifecycle" to "2.8.7",
            "activityCompose" to "1.9.2",
            "composeBom" to "2024.09.03",
            "navigationCompose" to "2.8.1",
            "coroutines" to "1.10.2",
            "okhttp" to "4.12.0",
            "kotlinxSerializationJson" to "1.7.3",
            "datastore" to "1.1.7",
            "junit" to "4.13.2",
            "litert" to "1.4.2",
            "androidxTestRunner" to "1.6.2",
            "androidxTestExtJunit" to "1.2.1",
        )
        expected.forEach { (key, want) ->
            assertEquals("gradle/libs.versions.toml mudou: $key", want, versions[key])
            assertTrue("versão de $key ($want) ausente nos avisos", noticesText.contains(want))
        }
        val resolvedTerms = listOf(
            "1.28.2",
            "sherpa-onnx-static-link-onnxruntime-2.0.4.aar",
            "OkHttp",
            "Okio",
            "3.6.0",
            "listenablefuture",
            "23.0.0",
            "MPL-2.0",
            "Public Suffix List",
            "EPL-1.0",
            "BSD 3-Clause",
            "Hamcrest",
            "debugImplementation",
            "releaseRuntimeClasspath",
            "AndroidX Test",
            "Gradle",
            "9.6.1",
            "9.5.3",
        )
        resolvedTerms.forEach { term ->
            assertTrue("inventário/versão ausente em THIRD_PARTY_NOTICES.md: $term", noticesText.contains(term))
        }
        // ui-tooling/AndroidX Test/Gradle não podem estar na tabela de runtime do APK release.
        val runtimeSection = noticesText.substringAfter("## Runtime do APK release").substringBefore("## Modelos e dados")
        assertFalse("ui-tooling não é runtime (ui-tooling-preview pode)", Regex("""\bui-tooling(?!-preview)\b""").containsMatchIn(runtimeSection))
        assertFalse("AndroidX Test não é runtime", runtimeSection.contains("AndroidX Test"))
        assertFalse("Gradle não é runtime", runtimeSection.contains("Gradle"))
    }

    @Test
    fun `avisos cobrem a wake word oi Lume e nao sobra openWakeWord`() {
        listOf(
            "oi_lume_v3.tflite",
            "modelo próprio",
            "LiteRT",
            "microWakeWord",
            "micro_frontend",
            "kissfft",
            "CC BY 4.0",
            "só pesquisa",
            "fontes secundárias",
            "experimental",
        ).forEach { term ->
            assertTrue("aviso obrigatório ausente em THIRD_PARTY_NOTICES.md: $term", noticesText.contains(term))
        }
        // O openWakeWord só aparece como removido; nenhum catálogo/arquivo dele sobra no app.
        assertTrue(noticesText.contains("deixaram de ser usados e baixados"))
        listOf("OwwModelStore", "OpenWakeWordDetector", "KwsModelStore", "ModelScope", "CC-BY-NC-SA-4.0.txt").forEach {
            assertFalse("referência antiga em THIRD_PARTY_NOTICES.md: $it", noticesText.contains(it))
        }
        listOf("OpenWakeWord-NOTICE.txt", "CC-BY-NC-SA-4.0.txt").forEach {
            assertFalse("licença do openWakeWord ainda empacotada: $it", licensesDir.resolve(it).exists())
        }
        listOf("OpenWakeWord.kt", "OwwModelStore.kt", "KwsModelStore.kt", "SherpaKwsWakeWordDetector.kt").forEach {
            assertFalse("código do motor antigo: $it", repoRoot.resolve("app/src/main/java/com/tiago/androidassistant/audio/wake/$it").exists())
        }
        val mww = repoRoot.resolve("app/src/main/java/com/tiago/androidassistant/audio/wake/MicroFrontend.kt").readText()
        assertTrue("MicroFrontend.kt sem crédito Apache-2.0", mww.contains("Apache License, Version 2.0"))
        assertTrue("MicroFrontend.kt sem crédito ao kissfft", mww.contains("Mark Borgerding"))
        val readmeRequired = listOf(
            "## Licenças e atribuições",
            "THIRD_PARTY_NOTICES.md",
            "docs/decisions/0015-licencas-e-atribuicoes.md",
            "oi_lume_v3.tflite",
            "gpt-4o-mini-tts",
            "Tela in-app",
            "licenses/INDEX.md",
            "app/src/main/assets/licenses",
        )
        readmeRequired.forEach { term ->
            assertTrue("README sem referência esperada: $term", readmeText.contains(term, ignoreCase = true))
        }
    }

    @Test
    fun `ADR 0015 existe numerado e com links canonicos`() {
        val adr = repoRoot.resolve("docs/decisions/0015-licencas-e-atribuicoes.md")
        assertTrue("ADR 0015 ausente", adr.isFile)
        val adrText = adr.readText()
        assertTrue("título do ADR 0015 incorreto", adrText.lineSequence().first().startsWith("# ADR 0015 —"))
        assertFalse(
            "não deve existir ADR 0014 de licenças (colide com o PR #17)",
            repoRoot.resolve("docs/decisions/0014-licencas-e-atribuicoes.md").exists(),
        )
        assertTrue("ADR 0015 deve registrar a numeração dos PRs #17/#18/#20", adrText.contains("PR #17") && adrText.contains("PR #20") && adrText.contains("0016"))
        val canonical = "https://github.com/tiheat/lume-android-assistant/blob/main/docs/decisions/0015-licencas-e-atribuicoes.md"
        val links = Regex("""\[ADR 0015\]\(([^)]+)\)""").findAll(noticesText).map { it.groupValues[1] }.toList()
        assertTrue("THIRD_PARTY_NOTICES.md sem link para o ADR 0015", links.isNotEmpty())
        links.forEach { target ->
            assertEquals("link de ADR 0015 deve usar a URL canônica do ADR", canonical, target)
        }
        assertFalse(
            "link de ADR 0015 não pode apontar para o PR #18",
            noticesText.contains("[ADR 0015](https://github.com/tiheat/lume-android-assistant/pull/18)"),
        )
        val decisionsIndex = repoRoot.resolve("docs/decisions/README.md").readText()
        assertTrue(
            "índice sem a linha do ADR 0015",
            decisionsIndex.contains("| [0015](0015-licencas-e-atribuicoes.md) |"),
        )
        assertTrue(decisionsIndex.contains("0015-licencas-e-atribuicoes.md"))
        assertTrue(readmeText.contains("docs/decisions/0015-licencas-e-atribuicoes.md"))
    }

    @Test
    fun `licenca propria e apache 2 com ressalva a terceiros e modelos`() {
        fun String.flat() = replace(Regex("""\s+"""), " ")

        val licenseFile = repoRoot.resolve("LICENSE")
        assertTrue("LICENSE Apache-2.0 ausente na raiz", licenseFile.isFile)
        val license = licenseFile.readText()
        listOf(
            "Apache License",
            "Version 2.0, January 2004",
            "TERMS AND CONDITIONS FOR USE, REPRODUCTION, AND DISTRIBUTION",
            "END OF TERMS AND CONDITIONS",
            "APPENDIX: How to apply the Apache License to your work.",
            "Copyright 2026 Tiago Almeida",
        ).forEach { term ->
            assertTrue("LICENSE sem termo obrigatório: $term", license.contains(term))
        }
        assertTrue("LICENSE curto demais (${license.length} bytes)", license.length > 11_000)
        assertFalse(
            "LICENSE não pode manter o placeholder do apêndice",
            license.contains("[yyyy] [name of copyright owner]"),
        )

        val readme = readmeText.flat()
        assertTrue(
            "README deve declarar o código próprio em Apache-2.0 apontando LICENSE",
            readme.contains("Apache License 2.0") && readme.contains("(LICENSE)"),
        )
        listOf(
            "sem arquivo `LICENSE`",
            "não há licença de uso concedida",
            "todos os direitos reservados",
            "licença está pendente",
        ).forEach { stale ->
            assertFalse("README ainda afirma ausência/pendência de licença: $stale", readme.contains(stale))
        }
        listOf(
            "não altera nem concede direitos",
            "somente",
            "terceiros",
            "microWakeWord",
            "modelo próprio",
        ).forEach { term ->
            assertTrue("README deve explicitar a ressalva de terceiros/modelos: $term", readme.contains(term))
        }

        val notices = noticesText.flat()
        assertTrue("aviso de licença do código próprio ausente", notices.contains("Licença do código próprio"))
        assertTrue("aviso deve declarar Apache-2.0", notices.contains("Apache License 2.0"))
        listOf(
            "não altera nem concede direitos",
            "somente",
            "terceiros",
            "microWakeWord",
            "modelo próprio",
        ).forEach { term ->
            assertTrue(
                "ressalva de terceiros/modelos ausente em THIRD_PARTY_NOTICES.md: $term",
                notices.contains(term, ignoreCase = true),
            )
        }
        listOf(
            "sem arquivo `LICENSE`",
            "não há licença de uso concedida",
            "todos os direitos reservados",
        ).forEach { stale ->
            assertFalse("aviso ainda afirma ausência/pendência de licença: $stale", notices.contains(stale))
        }

        val adr = repoRoot.resolve("docs/decisions/0015-licencas-e-atribuicoes.md").readText().flat()
        assertTrue("ADR 0015 deve registrar Apache-2.0 e LICENSE", adr.contains("Apache-2.0") && adr.contains("LICENSE"))
        assertTrue("ADR 0015 deve registrar a ressalva de terceiros/modelos", adr.contains("não altera nem concede direitos"))
        listOf(
            "repositório continua **sem arquivo",
            "não há licença de uso concedida",
            "aviso provisório mantido",
        ).forEach { stale ->
            assertFalse("ADR 0015 ainda afirma ausência/pendência de licença: $stale", adr.contains(stale))
        }
        val decisionsIndex = repoRoot.resolve("docs/decisions/README.md").readText().flat()
        assertFalse("índice ainda aponta licença própria como pendente", decisionsIndex.contains("O repositório segue **sem `LICENSE`**"))
        assertFalse("índice ainda afirma 'sem LICENSE' no ADR 0015", decisionsIndex.contains("código sem LICENSE"))
    }

    @Test
    fun `WAVs de teste sao TTS documentado e sem vozes do macOS`() {
        fun String.flat() = replace(Regex("""\s+"""), " ")
        val assets = repoRoot.resolve("app/src/androidTest/assets")
        val expected = mapOf(
            "stt/frase1.wav" to "nova",
            "stt/frase2.wav" to "echo",
            "stt/frase3.wav" to "shimmer",
        )
        expected.keys.forEach { rel ->
            val f = assets.resolve(rel)
            assertTrue("WAV de teste ausente: $rel", f.isFile)
            val b = f.readBytes()
            fun u16(o: Int) = (b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8)
            fun u32(o: Int) = u16(o).toLong() or (u16(o + 2).toLong() shl 16)
            assertEquals("$rel: não é RIFF/WAVE", "RIFFWAVE", String(b, 0, 4) + String(b, 8, 4))
            assertEquals("$rel: formato fmt (PCM16 mono 16 kHz)", listOf(1L, 1L, 16000L, 16L), listOf(u16(20).toLong(), u16(22).toLong(), u32(24), u16(34).toLong()))
        }
        listOf("samantha", "daniel", "eddy").forEach { old ->
            assertFalse("WAV antigo do macOS ainda presente: $old", assets.resolve("wake/hey_jarvis_$old.wav").exists())
        }

        val notices = noticesText.flat()
        listOf("gpt-4o-mini-tts", "/v1/audio/speech", "23/12/2026", "afconvert -f WAVE -d LEI16@16000 -c 1",
            "Qual vai ser a previsão do tempo amanhã em São Paulo?",
            "Liga a luz da sala e coloca uma música tranquila.").forEach {
            assertTrue("aviso deve documentar a geração dos WAVs: $it", notices.contains(it))
        }
        expected.forEach { (rel, voice) ->
            assertTrue("aviso deve listar $rel com a voz $voice", notices.contains("`$rel` | `$voice`"))
        }
        // Fixtures da wake word: TTS Kokoro (Apache-2.0), cada um documentado.
        val wakeWavs = assets.resolve("wake").listFiles { f -> f.extension == "wav" }!!.map { it.name }.sorted()
        assertEquals(listOf("neg_boi_lume.wav", "neg_oi_boa_noite.wav", "neg_oi_mae.wav", "oi_lume_alex.wav", "oi_lume_dora.wav", "oi_lume_santa.wav"), wakeWavs)
        assertTrue(notices.contains("Kokoro-82M"))
        wakeWavs.forEach { assertTrue("aviso deve listar wake/$it", notices.contains("`wake/$it`")) }
        assertFalse("pendência das vozes macOS ainda no aviso", notices.contains("Pendência de licença — contrato das vozes do macOS"))
        listOf("README.md", "docs/decisions/0015-licencas-e-atribuicoes.md").forEach { rel ->
            val t = repoRoot.resolve(rel).readText().flat()
            assertTrue("$rel deve citar gpt-4o-mini-tts", t.contains("gpt-4o-mini-tts"))
            assertFalse("$rel ainda cita pendência do macOS", t.contains("confirmar o contrato das vozes macOS"))
        }
        val index = repoRoot.resolve("docs/decisions/README.md").readText().flat()
        assertFalse("índice ainda lista a pendência do macOS", index.contains("Contrato das vozes do macOS"))
    }

    private fun parseVersions(file: File): Map<String, String> =
        Regex("""^([A-Za-z0-9_]+)\s*=\s*"([^"]+)"\s*$""", RegexOption.MULTILINE)
            .findAll(file.readText())
            .associate { it.groupValues[1] to it.groupValues[2] }

    private fun findRepoRoot(): File {
        val start = System.getProperty("user.dir") ?: "."
        var current: File? = File(start).absoluteFile
        while (current != null) {
            if (File(current, "settings.gradle.kts").isFile && File(current, "app/src/main/java").isDirectory) {
                return current
            }
            current = current.parentFile
        }
        error("Não encontrei a raiz do repositório a partir de $start")
    }
}
