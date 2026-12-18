/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.data.rime

import org.fcitx.fcitx5.android.utils.appContext
import timber.log.Timber
import java.io.File

/**
 * Syncs the in-app「拼音自动纠错」toggle + bundled rules into RIME user data:
 * - strips inline auto-correct rules from [rime_ice.schema.yaml] (legacy installs)
 * - writes/clears `speller/algebra/+` in [rime_ice.custom.yaml]
 *
 * Caller should trigger RIME deploy when [Result.Changed] is returned.
 */
object RimePinyinAutoCorrect {

    enum class Result { Changed, Unchanged, NoRimeData }

    private const val SCHEMA_FILE = "rime_ice.schema.yaml"
    private const val CUSTOM_FILE = "rime_ice.custom.yaml"
    private const val BEGIN = "# BEGIN_JIANYUE_AUTOCORRECT"
    private const val END = "# END_JIANYUE_AUTOCORRECT"
    private const val SECTION_HEADER = "### 自动纠错"

    private val rimeDir: File?
        get() {
            val base = appContext.getExternalFilesDir(null) ?: return null
            return File(base, "data/rime")
        }

    fun apply(enabled: Boolean, rules: List<String> = PinyinAutoCorrectRules.loadActive()): Result {
        val dir = rimeDir
        if (dir == null || !dir.isDirectory) {
            Timber.w("RIME data dir missing; skip auto-correct sync")
            return Result.NoRimeData
        }
        val schemaChanged = stripInlineSchemaRules(File(dir, SCHEMA_FILE))
        val customChanged = writeCustomPatch(File(dir, CUSTOM_FILE), enabled, rules)
        return if (schemaChanged || customChanged) Result.Changed else Result.Unchanged
    }

    /**
     * Comment out active algebra items under ### 自动纠错 so they are not applied twice
     * when rules are instead injected via custom.yaml.
     */
    private fun stripInlineSchemaRules(schema: File): Boolean {
        if (!schema.isFile) return false
        val lines = schema.readLines().toMutableList()
        val start = lines.indexOfFirst { it.contains(SECTION_HEADER) }
        if (start < 0) return false
        var changed = false
        for (i in (start + 1) until lines.size) {
            val line = lines[i]
            if (line.isNotEmpty() && !line.startsWith(" ") && !line.startsWith("#") && !line.startsWith("-")) {
                break
            }
            if (line.matches(Regex("""^\s+- .+"""))) {
                lines[i] = line.replaceFirst(Regex("""^(\s*)- """), "$1# - ")
                changed = true
            }
        }
        val note = "    # 规则由键月设置「拼音自动纠错」控制（rime_ice.custom.yaml）"
        if (start + 1 >= lines.size || !lines[start + 1].contains("键月")) {
            lines.add(start + 1, note)
            changed = true
        }
        if (changed) {
            schema.writeText(lines.joinToString("\n") + "\n")
        }
        return changed
    }

    private fun writeCustomPatch(custom: File, enabled: Boolean, rules: List<String>): Boolean {
        val existing = if (custom.isFile) custom.readText() else ""
        var body = existing
            .replace(
                Regex("""\r?\n[ \t]*# BEGIN_JIANYUE_AUTOCORRECT[\s\S]*?# END_JIANYUE_AUTOCORRECT\r?\n?"""),
                "\n"
            )
            .trimEnd()

        if (body.isBlank()) {
            body = """
                |patch:
                |  "schema/name": 雾凇拼音
            """.trimMargin()
        } else if (!body.contains(Regex("""(?m)^patch:\s*$"""))) {
            body = "patch:\n  \"schema/name\": 雾凇拼音\n" + body
        } else if (!body.contains("schema/name")) {
            body = body.replaceFirst(
                Regex("""(?m)^patch:\s*$"""),
                "patch:\n  \"schema/name\": 雾凇拼音"
            )
        }

        if (enabled) {
            val yamlRules = rules
                .map { it.trim().removePrefix("- ").trim() }
                .filter { it.startsWith("derive/") }
                .map { "- $it" }
            if (yamlRules.isEmpty()) {
                Timber.w("No auto-correct rules to write")
            } else {
                val block = buildString {
                    appendLine("  $BEGIN")
                    appendLine("  \"speller/algebra/+\":")
                    yamlRules.forEach { appendLine("    $it") }
                    append("  $END")
                }
                body = body.trimEnd() + "\n" + block + "\n"
            }
        } else if (!body.endsWith("\n")) {
            body += "\n"
        }

        val previous = if (custom.isFile) custom.readText() else ""
        if (previous == body) return false
        custom.parentFile?.mkdirs()
        custom.writeText(body)
        return true
    }
}
