package com.tiago.androidassistant.process

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Valida a skill versionada `desenvolver-lume` e as regras de issue em AGENTS.md e no template de PR. */
class DesenvolverLumeSkillTest {
    private val root: File by lazy {
        var current: File? = File(System.getProperty("user.dir") ?: ".").absoluteFile
        while (current != null) {
            if (File(current, "settings.gradle.kts").isFile && File(current, "app/src/main/java").isDirectory) return@lazy current
            current = current.parentFile
        }
        error("raiz do projeto não encontrada")
    }

    private val skillFile get() = File(root, ".opencode/skills/desenvolver-lume/SKILL.md")
    private val skill get() = skillFile.readText()

    private fun frontmatter(): Map<String, String> {
        val lines = skill.lines()
        assertEquals("---", lines.first())
        val end = lines.drop(1).indexOfFirst { it == "---" }
        assertTrue("frontmatter sem fechamento", end >= 0)
        return lines.subList(1, end + 1).associate {
            it.substringBefore(":").trim() to it.substringAfter(":").trim()
        }
    }

    @Test
    fun `skill existe e tem frontmatter valido`() {
        assertTrue(skillFile.isFile)
        val fm = frontmatter()
        assertEquals("desenvolver-lume", fm["name"])
        assertEquals("desenvolver-lume", skillFile.parentFile?.name)
        assertTrue(Regex("^[a-z0-9]+(-[a-z0-9]+)*$").matches(fm["name"]!!))
        val description = fm["description"].orEmpty()
        assertTrue("description curta demais", description.length >= 80)
        assertTrue("description longa demais", description.length <= 1024)
        assertTrue(description.contains("lume-android-assistant"))
        assertTrue("skill grande demais", skill.lines().size <= 200)
    }

    @Test
    fun `skill tem as etapas obrigatorias`() {
        listOf(
            "Passo 0 — Issue primeiro",
            "Plano e decisões",
            "Branch e worktree",
            "Design System",
            "ADR",
            "## Validação",
            "## PR e fechamento",
            "## Release",
            "Referências vivas",
            "gh issue create",
            "Fixes #N",
        ).forEach { assertTrue("faltando na skill: $it", skill.contains(it)) }
    }

    @Test
    fun `caminhos e comandos referenciados existem`() {
        val pathRegex = Regex("`((?:docs|config|\\.github|app)/[^`\\s]+|AGENTS\\.md|README\\.md|mise\\.toml|version\\.properties)`")
        val paths = pathRegex.findAll(skill).map { it.groupValues[1] }.toSet()
        assertTrue(paths.isNotEmpty())
        paths.forEach { assertTrue("caminho inexistente: $it", File(root, it.trimEnd('/')).exists()) }

        val mise = File(root, "mise.toml").readText()
        Regex("mise run ([a-z0-9-]+)").findAll(skill).map { it.groupValues[1] }.toSet().forEach {
            assertTrue("task mise inexistente: $it", mise.contains("[tasks.$it]"))
        }
    }

    @Test
    fun `agents e template de pr exigem issue`() {
        val agents = File(root, "AGENTS.md").readText()
        assertTrue(agents.contains("Issue antes de código e skill de desenvolvimento"))
        assertTrue(agents.contains("desenvolver-lume"))
        val template = File(root, ".github/pull_request_template.md").readText()
        assertTrue(template.contains("## Issue vinculada"))
        assertTrue(template.contains("Fixes #"))
    }
}
