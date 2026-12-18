/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.data.rime

import org.fcitx.fcitx5.android.utils.appContext
import timber.log.Timber
import java.io.File

/**
 * User-editable 雾凇拼音自动纠错 rules (RIME `derive/...` lines, without the leading `- `).
 */
object PinyinAutoCorrectRules {

    private const val ASSET_RULES = "jianyue/pinyin_autocorrect_rules.yaml"

    private val file: File
        get() = File(appContext.filesDir, "jianyue/pinyin_autocorrect_rules.txt")

    /** Simple form: derive/^correct$/typo/ */
    private val simpleRule =
        Regex("""^derive/\^([a-z]+)\$/([a-z]+)/\s*(?:#\s*(.*))?$""", RegexOption.IGNORE_CASE)

    fun load(): List<String> {
        val f = file
        if (!f.isFile) {
            val defaults = loadDefaults()
            save(defaults)
            return defaults
        }
        return f.readLines()
            .map { it.trim() }
            .map { it.removePrefix("- ").trim() }
            .filter { it.startsWith("derive/") }
    }

    fun save(rules: List<String>) {
        val normalized = rules
            .map { it.trim().removePrefix("- ").trim() }
            .filter { it.startsWith("derive/") }
        file.parentFile?.mkdirs()
        file.writeText(normalized.joinToString("\n", postfix = "\n"))
    }

    fun loadDefaults(): List<String> {
        return try {
            appContext.assets.open(ASSET_RULES).bufferedReader().use { reader ->
                reader.lineSequence()
                    .map { it.trim().removePrefix("- ").trim() }
                    .filter { it.startsWith("derive/") }
                    .toList()
            }
        } catch (e: Exception) {
            Timber.e(e, "Failed to load default auto-correct rules")
            emptyList()
        }
    }

    fun resetToDefaults(): List<String> {
        val defaults = loadDefaults()
        save(defaults)
        return defaults
    }

    /** Build a simple typo→correct rule for RIME algebra. */
    fun fromPair(typo: String, correct: String, comment: Boolean = true): String {
        val t = typo.trim().lowercase()
        val c = correct.trim().lowercase()
        require(t.matches(Regex("[a-z]+")) && c.matches(Regex("[a-z]+"))) {
            "typo/correct must be lowercase pinyin letters"
        }
        return if (comment) "derive/^$c$/$t/  # $t → $c" else "derive/^$c$/$t/"
    }

    fun parseSimple(raw: String): Pair<String, String>? {
        val m = simpleRule.matchEntire(raw.trim().removePrefix("- ").trim()) ?: return null
        // group1 = correct, group2 = typo
        return m.groupValues[2] to m.groupValues[1]
    }

    /** Display label for list UI. */
    fun displayLabel(raw: String): String {
        val line = raw.trim().removePrefix("- ").trim()
        val comment = line.substringAfter("#", missingDelimiterValue = "").trim()
        if (comment.contains("→") || comment.contains("->")) {
            return comment.replace("->", "→")
        }
        parseSimple(line)?.let { (typo, correct) ->
            return "$typo → $correct"
        }
        return line.removePrefix("derive/").take(40).let {
            if (it.length >= 40) "$it…" else it
        }
    }

    fun isValidDerive(raw: String): Boolean {
        val line = raw.trim().removePrefix("- ").trim()
        return line.startsWith("derive/") && line.count { it == '/' } >= 3
    }
}
