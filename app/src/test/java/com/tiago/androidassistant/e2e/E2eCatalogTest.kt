package com.tiago.androidassistant.e2e

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Mantém o catálogo de cenários (`docs/e2e-roteiro-device.md`) e as categorias dos testes
 * instrumentados honestos, sem precisar de aparelho:
 *
 * - toda classe de teste em `src/androidTest` tem exatamente uma categoria de classe
 *   (`@Smoke`, `@Full` ou `@DeviceOnly`), senão ela some do filtro do CI sem ninguém notar;
 * - todo teste citado no catálogo (`` `Classe#metodo` ``) existe em `src/androidTest` ou `src/test`;
 * - todo cenário com ID nos testes e2e (`v01_…` → `V-01`) aparece no catálogo;
 * - os IDs do catálogo não se repetem;
 * - todo cenário do catálogo é automatizado: categoria Smoke/Full/DeviceOnly/Host/JVM e um teste
 *   ou script citado (validação humana fica em `docs/validacao-manual-aparelho.md`, fora do e2e).
 */
class E2eCatalogTest {

    private val root: File by lazy {
        var current: File? = File(System.getProperty("user.dir") ?: ".").absoluteFile
        while (current != null) {
            if (File(current, "settings.gradle.kts").isFile && File(current, "app/src/main/java").isDirectory) return@lazy current
            current = current.parentFile
        }
        error("raiz do projeto não encontrada")
    }

    private val androidTestDir get() = File(root, "app/src/androidTest/java")
    private val unitTestDir get() = File(root, "app/src/test/java")
    private val doc get() = File(root, "docs/e2e-roteiro-device.md").readText()

    /** Só a seção "## Catálogo" (o roteiro repete IDs de propósito). */
    private val catalog get() = doc.substringAfter("## Catálogo").substringBefore("## Roteiro")

    private fun testFiles(dir: File) = dir.walkTopDown().filter { it.isFile && it.name.endsWith("Test.kt") }.toList()

    private val categories = listOf("Smoke", "Full", "DeviceOnly")

    @Test
    fun `toda classe instrumentada tem exatamente uma categoria de classe`() {
        val problems = testFiles(androidTestDir).mapNotNull { file ->
            val text = file.readText()
            val header = text.substringBefore("class ${file.nameWithoutExtension}")
            // Anotações logo antes da declaração da classe (depois do KDoc/imports).
            val found = categories.filter { Regex("^@$it\\s*$", RegexOption.MULTILINE).containsMatchIn(header) }
            if (found.size == 1) null else "${file.name}: ${found.ifEmpty { listOf("nenhuma") }}"
        }
        assertTrue("categorias inválidas: $problems", problems.isEmpty())
    }

    @Test
    fun `testes citados no catalogo existem`() {
        val sources = (testFiles(androidTestDir) + testFiles(unitTestDir)).associateBy { it.nameWithoutExtension }
        val refs = Regex("`([A-Z][A-Za-z0-9]+Test)(?:#([A-Za-z0-9_]+))?`").findAll(catalog).toList()
        assertTrue("catálogo sem referências a testes", refs.size >= 30)
        val missing = refs.mapNotNull { m ->
            val (cls, method) = m.destructured
            val file = sources[cls] ?: return@mapNotNull "classe $cls"
            if (method.isNotEmpty() && !Regex("fun `?${Regex.escape(method)}`?\\(").containsMatchIn(file.readText())) {
                "$cls#$method"
            } else {
                null
            }
        }.distinct()
        assertTrue("referências quebradas no catálogo: $missing", missing.isEmpty())
    }

    @Test
    fun `todo cenario e2e com ID esta no catalogo`() {
        val ids = testFiles(File(androidTestDir, "com/tiago/androidassistant/e2e")).flatMap { file ->
            Regex("fun ([a-z])(\\d{2})_").findAll(file.readText()).map { "${it.groupValues[1].uppercase()}-${it.groupValues[2]}" }.toList()
        }.distinct()
        assertTrue("nenhum cenário com ID encontrado", ids.isNotEmpty())
        val missing = ids.filter { "| $it |" !in catalog }
        assertTrue("cenários fora do catálogo: $missing", missing.isEmpty())
    }

    @Test
    fun `ids do catalogo sao unicos`() {
        val ids = Regex("^\\| ([A-Z]{1,2}-\\d{2}) \\|", RegexOption.MULTILINE).findAll(catalog).map { it.groupValues[1] }.toList()
        assertTrue("catálogo sem tabela de IDs", ids.size >= 30)
        assertEquals("IDs repetidos: ${ids.groupBy { it }.filterValues { it.size > 1 }.keys}", ids.size, ids.toSet().size)
    }

    @Test
    fun `todo cenario do catalogo e automatizado`() {
        val allowed = setOf("Smoke", "Full", "DeviceOnly", "Host", "JVM")
        val rows = Regex("^\\| ([A-Z]{1,2}-\\d{2}) \\|(.*)\\|\\s*$", RegexOption.MULTILINE).findAll(catalog).toList()
        assertTrue("catálogo sem tabela de IDs", rows.size >= 30)
        val problems = rows.mapNotNull { m ->
            val id = m.groupValues[1]
            val cells = m.groupValues[2].split(" | ").map { it.trim().trim('|').trim() }
            val category = cells.first()
            val test = cells.last()
            when {
                category !in allowed -> "$id: categoria '$category'"
                !test.contains('`') -> "$id: sem teste/script ('$test')"
                else -> null
            }
        }
        assertTrue("cenários não automatizados no catálogo: $problems", problems.isEmpty())
    }
}
