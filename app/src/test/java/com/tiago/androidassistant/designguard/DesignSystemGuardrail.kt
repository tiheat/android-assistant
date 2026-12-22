package com.tiago.androidassistant.designguard

import java.io.File

/**
 * Regra do guardrail de Design System.
 *
 * Cada regra procura no código Kotlin (fora da camada `ui/designsystem`) um uso de
 * token hardcoded que deveria vir do Design System. O texto é sanitizado antes:
 * comentários e strings são substituídos por espaços, mantendo as linhas.
 */
enum class DesignRule(val id: String, val message: String, val pattern: Regex) {
    COLOR_LITERAL(
        "color-literal",
        "cor hardcoded com Color(...); use um token de cor do Design System",
        Regex("""\bColor\s*\("""),
    ),
    COLOR_STATIC(
        "color-static",
        "cor estática do Compose (Color.*); use um token de cor do Design System",
        Regex("""\bColor\.[A-Z][A-Za-z0-9_]*"""),
    ),
    DIMENSION_LITERAL(
        "dimension-literal",
        "dimensão dp/sp hardcoded; use um token de espaçamento/tamanho do Design System",
        Regex("""\b\d+(?:\.\d+)?[fF]?\.(?:dp|sp)\b|\b(?:Dp|TextUnit)\s*\("""),
    ),
    TYPOGRAPHY(
        "typography",
        "tipografia hardcoded; use um token de tipografia do Design System",
        Regex(
            """\bTextStyle\s*\(|\bTextStyle\.|\bTypography\s*\(|\bfontFamily\s*=|""" +
                """\bFontFamily\.[A-Za-z]|\bFontWeight\.[A-Za-z]|\bfontSize\s*=|""" +
                """\bletterSpacing\s*=|\blineHeight\s*=""",
        ),
    ),
    SHAPE(
        "shape",
        "raio/forma hardcoded; use um token de raio do Design System",
        Regex("""\bRoundedCornerShape\s*\(|\bCutCornerShape\s*\(|\bCircleShape\b|\bGenericShape\s*\("""),
    ),
    MOTION(
        "motion",
        "movimento hardcoded; use um token de movimento do Design System",
        Regex(
            """\btween\s*\(|\bspring\s*\(|\bkeyframes\s*\(|\brepeatable\s*\(|""" +
                """\binfiniteRepeatable\s*\(|\bsnap\s*\(|\bAnimationSpec\b|\bEasing\s*[({.]|""" +
                """\b(?:FastOutSlowInEasing|LinearOutSlowInEasing|LinearEasing|CubicBezierEasing|""" +
                """EaseInOut\w*|Ease\w*Easing)\b|\bdurationMillis\s*=|\banimationSpec\s*=|""" +
                """\b\d+(?:\.\d+)?\.(?:milliseconds|seconds)\b""",
        ),
    ),
    MATERIAL_THEME_DIRECT(
        "material-theme-direct",
        "acesso direto a MaterialTheme.colorScheme/typography/shapes; use os tokens do Design System",
        Regex("""\bMaterialTheme\.(?:colorScheme|typography|shapes)\b"""),
    ),
    THEME_CONSTRUCTION(
        "theme-construction",
        "construção de tema/ColorScheme fora do Design System",
        Regex(
            """\b(?:darkColorScheme|lightColorScheme|dynamicDarkColorScheme|""" +
                """dynamicLightColorScheme|MaterialTheme)\s*\(""",
        ),
    ),
}

data class DesignViolation(
    val rule: DesignRule,
    val relativePath: String,
    val line: Int,
    val sourceLine: String,
)

data class GuardrailReport(
    val violations: List<DesignViolation>,
    val staleBaseline: List<String>,
    val baselineErrors: List<String>,
) {
    val isClean: Boolean get() = violations.isEmpty() && staleBaseline.isEmpty() && baselineErrors.isEmpty()
}

object DesignSystemGuardrail {
    const val SOURCES_DIR = "app/src/main/java"
    const val DESIGN_SYSTEM_PACKAGE_DIR = "com/tiago/androidassistant/ui/designsystem"
    const val DESIGN_SYSTEM_PREFIX = "$SOURCES_DIR/$DESIGN_SYSTEM_PACKAGE_DIR/"
    const val BASELINE_FILE = "config/design-system-baseline.txt"

    private val rulesById = DesignRule.entries.associateBy { it.id }

    /** Escaneia um trecho Kotlin como se fosse um arquivo do app. */
    fun scanSource(relativePath: String, source: String): List<DesignViolation> {
        if (relativePath.startsWith(DESIGN_SYSTEM_PREFIX)) return emptyList()
        val sanitized = sanitizeKotlin(source).blankImportLines()
        val originalLines = source.lines()
        val violations = mutableListOf<DesignViolation>()
        for (rule in DesignRule.entries) {
            for (match in rule.pattern.findAll(sanitized)) {
                val line = sanitized.lineNumberAt(match.range.first)
                val sourceLine = originalLines.getOrElse(line - 1) { "" }.trim()
                violations += DesignViolation(rule, relativePath, line, sourceLine)
            }
        }
        return violations.sortedWith(compareBy({ it.line }, { it.rule.ordinal }))
    }

    /** Escaneia o repositório inteiro e aplica a baseline explícita. */
    fun scan(repoRoot: File): GuardrailReport {
        val sourcesDir = repoRoot.resolve(SOURCES_DIR)
        val baselineFile = repoRoot.resolve(BASELINE_FILE)
        val baselineText = if (baselineFile.isFile) baselineFile.readText() else ""
        val parsedBaseline = parseBaseline(baselineText)
        val violations = mutableListOf<DesignViolation>()
        val staleBaseline = mutableListOf<String>()
        val scannedPaths = mutableSetOf<String>()

        val kotlinFiles = if (sourcesDir.isDirectory) {
            sourcesDir.walkTopDown()
                .filter { it.isFile && it.extension == "kt" }
                .map { it.relativeTo(repoRoot).invariantSeparatorsPath }
                .sorted()
                .toList()
        } else {
            emptyList()
        }

        for (relativePath in kotlinFiles) {
            scannedPaths += relativePath
            if (relativePath.startsWith(DESIGN_SYSTEM_PREFIX)) continue
            val fileViolations = scanSource(relativePath, repoRoot.resolve(relativePath).readText())
            val allowed = parsedBaseline.entries[relativePath]
            if (allowed == null) {
                violations += fileViolations
                continue
            }
            val byRule = fileViolations.groupBy { it.rule.id }
            for ((ruleId, limit) in allowed) {
                val found = byRule[ruleId].orEmpty()
                if (found.size < limit) {
                    staleBaseline += "$relativePath: baseline permite $limit uso(s) de '$ruleId', mas há ${found.size}; reduza/remova a baseline"
                } else if (found.size > limit) {
                    violations += found.drop(limit)
                }
            }
            for ((ruleId, found) in byRule) {
                if (ruleId !in allowed) {
                    violations += found
                }
            }
        }

        for (path in parsedBaseline.entries.keys) {
            if (path !in scannedPaths) {
                staleBaseline += "$path: entrada da baseline não corresponde a nenhum arquivo Kotlin em $SOURCES_DIR"
            } else if (path.startsWith(DESIGN_SYSTEM_PREFIX)) {
                staleBaseline += "$path: arquivo da camada do Design System não precisa de baseline"
            }
        }

        return GuardrailReport(
            violations = violations.sortedWith(compareBy({ it.relativePath }, { it.line }, { it.rule.ordinal })),
            staleBaseline = staleBaseline.sorted(),
            baselineErrors = parsedBaseline.errors,
        )
    }

    /** Gera o texto de baseline correspondente às violações atuais (para atualizar a allowlist). */
    fun suggestBaseline(repoRoot: File): String {
        val sourcesDir = repoRoot.resolve(SOURCES_DIR)
        if (!sourcesDir.isDirectory) return ""
        val lines = mutableListOf(
            "# Baseline explícita do guardrail de Design System.",
            "# Formato: caminho relativo | regra=quantidade [regra=quantidade ...]",
            "# Só cobre telas legadas em migração. Remova entradas conforme migrar para ui/designsystem.",
        )
        val files = sourcesDir.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .map { it.relativeTo(repoRoot).invariantSeparatorsPath }
            .sorted()
            .toList()
        for (path in files) {
            if (path.startsWith(DESIGN_SYSTEM_PREFIX)) continue
            val violations = scanSource(path, repoRoot.resolve(path).readText())
            if (violations.isEmpty()) continue
            val counts = violations.groupingBy { it.rule.id }.eachCount()
            val spec = DesignRule.entries
                .mapNotNull { rule -> counts[rule.id]?.let { "${rule.id}=$it" } }
                .joinToString(" ")
            lines += "$path | $spec"
        }
        return lines.joinToString("\n") + "\n"
    }

    internal data class ParsedBaseline(
        val entries: Map<String, Map<String, Int>>,
        val errors: List<String>,
    )

    internal fun parseBaseline(text: String): ParsedBaseline {
        val entries = linkedMapOf<String, Map<String, Int>>()
        val errors = mutableListOf<String>()
        text.lines().forEachIndexed { index, rawLine ->
            val lineNumber = index + 1
            val line = rawLine.substringBefore('#').trim()
            if (line.isEmpty()) return@forEachIndexed
            val parts = line.split('|')
            if (parts.size != 2) {
                errors += "linha $lineNumber: esperado 'caminho | regra=quantidade ...'"
                return@forEachIndexed
            }
            val path = parts[0].trim()
            if (path.isEmpty()) {
                errors += "linha $lineNumber: caminho vazio"
                return@forEachIndexed
            }
            if (path in entries) {
                errors += "linha $lineNumber: caminho duplicado '$path'"
                return@forEachIndexed
            }
            val tokens = parts[1].trim().split(Regex("""\s+""")).filter { it.isNotEmpty() }
            if (tokens.isEmpty()) {
                errors += "linha $lineNumber: nenhuma regra informada para '$path'"
                return@forEachIndexed
            }
            val limits = linkedMapOf<String, Int>()
            for (token in tokens) {
                val match = Regex("""^([a-z][a-z0-9-]*)=(\d+)$""").matchEntire(token)
                if (match == null) {
                    errors += "linha $lineNumber: token inválido '$token' (use regra=quantidade)"
                    continue
                }
                val ruleId = match.groupValues[1]
                val count = match.groupValues[2].toIntOrNull()
                if (ruleId !in rulesById) {
                    errors += "linha $lineNumber: regra desconhecida '$ruleId' (válidas: ${DesignRule.entries.joinToString { it.id }})"
                    continue
                }
                if (count == null || count <= 0) {
                    errors += "linha $lineNumber: quantidade inválida em '$token'"
                    continue
                }
                if (ruleId in limits) {
                    errors += "linha $lineNumber: regra repetida '$ruleId'"
                    continue
                }
                limits[ruleId] = count
            }
            entries[path] = limits
        }
        return ParsedBaseline(entries, errors)
    }

    /** Remove comentários e literais de string/caractere, preservando offsets e quebras de linha. */
    internal fun sanitizeKotlin(source: String): String {
        val out = StringBuilder(source.length)
        var i = 0
        var blockCommentDepth = 0
        while (i < source.length) {
            val c = source[i]
            if (blockCommentDepth > 0) {
                when {
                    c == '/' && i + 1 < source.length && source[i + 1] == '*' -> {
                        blockCommentDepth++
                        out.append("  ")
                        i += 2
                    }
                    c == '*' && i + 1 < source.length && source[i + 1] == '/' -> {
                        blockCommentDepth--
                        out.append("  ")
                        i += 2
                    }
                    else -> {
                        out.append(if (c == '\n') '\n' else ' ')
                        i++
                    }
                }
                continue
            }
            when {
                c == '/' && i + 1 < source.length && source[i + 1] == '/' -> {
                    while (i < source.length && source[i] != '\n') {
                        out.append(' ')
                        i++
                    }
                }
                c == '/' && i + 1 < source.length && source[i + 1] == '*' -> {
                    blockCommentDepth = 1
                    out.append("  ")
                    i += 2
                }
                c == '"' && i + 2 < source.length && source[i + 1] == '"' && source[i + 2] == '"' -> {
                    out.append("   ")
                    i += 3
                    while (i < source.length) {
                        if (i + 2 < source.length && source[i] == '"' && source[i + 1] == '"' && source[i + 2] == '"') {
                            out.append("   ")
                            i += 3
                            break
                        }
                        out.append(if (source[i] == '\n') '\n' else ' ')
                        i++
                    }
                }
                c == '"' -> {
                    out.append(' ')
                    i++
                    while (i < source.length) {
                        val ch = source[i]
                        if (ch == '\\' && i + 1 < source.length) {
                            out.append("  ")
                            i += 2
                        } else if (ch == '"') {
                            out.append(' ')
                            i++
                            break
                        } else {
                            out.append(if (ch == '\n') '\n' else ' ')
                            i++
                        }
                    }
                }
                c == '\'' -> {
                    out.append(' ')
                    i++
                    while (i < source.length) {
                        val ch = source[i]
                        if (ch == '\\' && i + 1 < source.length) {
                            out.append("  ")
                            i += 2
                        } else if (ch == '\'') {
                            out.append(' ')
                            i++
                            break
                        } else {
                            out.append(if (ch == '\n') '\n' else ' ')
                            i++
                        }
                    }
                }
                else -> {
                    out.append(c)
                    i++
                }
            }
        }
        return out.toString()
    }

    private fun String.blankImportLines(): String {
        if (!contains("import ")) return this
        return lineSequence().joinToString("\n") { line ->
            if (line.trimStart().startsWith("import ")) " ".repeat(line.length) else line
        }
    }

    private fun String.lineNumberAt(offset: Int): Int {
        var line = 1
        for (index in 0 until offset) {
            if (this[index] == '\n') line++
        }
        return line
    }
}
