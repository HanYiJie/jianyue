/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.data.rime

import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.utils.appContext
import timber.log.Timber

/**
 * Built-in 拼音自动纠错 rules (RIME `derive/...` lines) shipped in assets.
 *
 * Default (= basic): sections 1–2 only (手滑 + 正字法/vu).
 * Full: all sections including 模糊音 + 邻键 (~1300 rules).
 */
object PinyinAutoCorrectRules {

    private const val ASSET_RULES = "jianyue/pinyin_autocorrect_rules.yaml"

    /** Load rules according to the「完整纠错」toggle. */
    fun loadActive(): List<String> {
        val full = AppPrefs.getInstance().keyboard.pinyinAutoCorrectFull.getValue()
        return loadBundled(full = full)
    }

    /**
     * @param full when false, keep only sections before `# ===== 3.` (手滑+正字法).
     */
    fun loadBundled(full: Boolean = false): List<String> {
        return try {
            appContext.assets.open(ASSET_RULES).bufferedReader().use { reader ->
                var include = true
                reader.lineSequence().mapNotNull { raw ->
                    val line = raw.trim()
                    if (line.startsWith("# =====")) {
                        // Sections 3+ are optional / noisy; skip unless full.
                        val section = line.removePrefix("# =====").trim().take(1).toIntOrNull()
                        include = full || section == null || section <= 2
                        return@mapNotNull null
                    }
                    if (!include) return@mapNotNull null
                    val rule = line.removePrefix("- ").trim()
                    rule.takeIf { it.startsWith("derive/") }
                }.toList()
            }
        } catch (e: Exception) {
            Timber.e(e, "Failed to load bundled auto-correct rules")
            emptyList()
        }
    }
}
