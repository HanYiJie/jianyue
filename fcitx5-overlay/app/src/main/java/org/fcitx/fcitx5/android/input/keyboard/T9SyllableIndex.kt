/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.keyboard

import org.fcitx.fcitx5.android.core.FormattedText
import org.fcitx.fcitx5.android.core.TextFormatFlag

/**
 * Maps T9 digit sequences (2–9) to valid Hanyu Pinyin syllables for the left 选音栏.
 */
object T9SyllableIndex {

    private val digitOf = CharArray(128).also { table ->
        fun map(chars: String, digit: Char) {
            chars.forEach { table[it.code] = digit }
        }
        map("abc", '2')
        map("def", '3')
        map("ghi", '4')
        map("jkl", '5')
        map("mno", '6')
        map("pqrs", '7')
        map("tuv", '8')
        map("wxyz", '9')
    }

    /** Complete toneless Mandarin syllables (ü as v). */
    private val syllables: Array<String> = """
        a ai an ang ao
        ba bai ban bang bao bei ben beng bi bian biao bie bin bing bo bu
        ca cai can cang cao ce cen ceng cha chai chan chang chao che chen cheng
        chi chong chou chu chua chuai chuan chuang chui chun chuo ci cong cou cu
        cuan cui cun cuo
        da dai dan dang dao de dei den deng di dia dian diao die ding diu dong
        dou du duan dui dun duo
        e ei en eng er
        fa fan fang fei fen feng fo fou fu
        ga gai gan gang gao ge gei gen geng gong gou gu gua guai guan guang gui
        gun guo
        ha hai han hang hao he hei hen heng hong hou hu hua huai huan huang hui
        hun huo
        ji jia jian jiang jiao jie jin jing jiong jiu ju juan jue jun
        ka kai kan kang kao ke ken keng kong kou ku kua kuai kuan kuang kui kun kuo
        la lai lan lang lao le lei leng li lia lian liang liao lie lin ling liu lo
        long lou lu lv luan lve lun luo
        ma mai man mang mao me mei men meng mi mian miao mie min ming miu mo mou mu
        na nai nan nang nao ne nei nen neng ni nian niang niao nie nin ning niu
        nong nou nu nv nuan nve nuo
        o ou
        pa pai pan pang pao pei pen peng pi pian piao pie pin ping po pou pu
        qi qia qian qiang qiao qie qin qing qiong qiu qu quan que qun
        ran rang rao re ren reng ri rong rou ru ruan rui run ruo
        sa sai san sang sao se sen seng sha shai shan shang shao she shei shen
        sheng shi shou shu shua shuai shuan shuang shui shun shuo si song sou su
        suan sui sun suo
        ta tai tan tang tao te teng ti tian tiao tie ting tong tou tu tuan tui
        tun tuo
        wa wai wan wang wei wen weng wo wu
        xi xia xian xiang xiao xie xin xing xiong xiu xu xuan xue xun
        ya yan yang yao ye yi yin ying yo yong you yu yuan yue yun
        za zai zan zang zao ze zei zen zeng zha zhai zhan zhang zhao zhe zhei
        zhen zheng zhi zhong zhou zhu zhua zhuai zhuan zhuang zhui zhun zhuo zi
        zong zou zu zuan zui zun zuo
    """.trimIndent()
        .split(Regex("\\s+"))
        .filter { it.isNotEmpty() }
        .toTypedArray()

    private val encoded: Array<String> = Array(syllables.size) { i ->
        encode(syllables[i])
    }

    private val encodedSet: Set<String> = encoded.toHashSet()
    private val maxEncodedLen: Int = encoded.maxOfOrNull { it.length } ?: 0

    /** Syllable indices grouped by first T9 digit ('2'..'9' → 0..7). */
    private val indicesByFirstDigit: Array<IntArray> = Array(8) { d ->
        val digit = ('2'.code + d).toChar()
        syllables.indices
            .filter { i -> encoded[i].isNotEmpty() && encoded[i][0] == digit }
            .toIntArray()
    }

    @Volatile
    private var matchActiveCacheDigits: String = ""
    @Volatile
    private var matchActiveCacheResult: List<String> = emptyList()

    /** Soft-split separators the engine inserts between unfinished T9 digits. */
    private val DIGIT_SOFT_SPLIT = Regex("(?<=[2-9])[ ']+(?=[2-9])")


    /**
     * Rough syllable frequency for 选音排序 (lower = more common).
     * First listed = higher priority among same encode length.
     */
    private val frequencyRank: Map<String, Int> = buildMap {
        listOf(
            "de", "shi", "yi", "bu", "le", "zai", "you", "ren", "wo", "ta",
            "zhe", "he", "dao", "zhong", "da", "lai", "shang", "di", "wei", "men",
            "ge", "ni", "ne", "me", "ba", "ma", "a", "o", "e",
            "ji", "qi", "xia", "hui", "guo", "chu", "ye", "hao", "kan", "shuo",
            "xiang", "neng", "yao", "dui", "mei", "zi", "jie", "fa", "xin", "hou",
            "ran", "er", "yu", "li", "ming", "sheng", "qing", "zuo", "kai", "guan",
            "dian", "hua", "zhi", "chi", "che", "chang", "bie", "ben", "bei", "ban",
            "an", "ai", "ao", "ang", "en", "eng", "ou",
            "na", "nei", "nian", "niao", "nin", "ning", "nong", "nu", "nv", "nve",
            "mi", "mie", "mian", "miao", "min", "mo", "mou", "mu",
            "la", "lan", "lang", "lao", "lei", "leng", "lia", "lian",
            "liang", "liao", "lie", "lin", "ling", "liu", "long", "lou", "lu", "lv",
            "luan", "lve", "lun", "luo",
            "ha", "hai", "han", "hang", "hei", "hen", "heng", "hong",
            "hou", "hu", "hua", "huai", "huan", "huang", "hun", "huo",
            "ga", "gai", "gan", "gang", "gao", "gei", "gen", "geng", "gong",
            "gou", "gu", "gua", "guai", "guan", "guang", "gui", "gun",
            "ka", "kan", "kang", "kao", "ke", "ken", "keng", "kong", "kou",
            "ku", "kua", "kuai", "kuan", "kuang", "kui", "kun", "kuo",
            "bai", "bang", "bao", "beng", "bi", "bian", "biao", "bin", "bing", "bo",
            "pa", "pai", "pan", "pang", "pao", "pei", "pen", "peng", "pi", "pian",
            "piao", "pie", "pin", "ping", "po", "pou", "pu",
            "dai", "dan", "dang", "dei", "deng", "dia", "diao", "die",
            "ding", "diu", "dong", "dou", "du", "duan", "dun", "duo",
            "tai", "tan", "tang", "tao", "te", "teng", "ti", "tian", "tiao",
            "tie", "ting", "tong", "tou", "tu", "tuan", "tui", "tun", "tuo",
            "za", "zan", "zang", "zao", "ze", "zei", "zen", "zeng", "zha",
            "zhai", "zhan", "zhang", "zhao", "zhen", "zheng", "zhou", "zhu",
            "zhua", "zhuai", "zhuan", "zhuang", "zhui", "zhun", "zhuo",
            "zong", "zou", "zu", "zuan", "zui", "zun",
            "ca", "cai", "can", "cang", "cao", "ce", "cen", "ceng", "cha", "chai",
            "chan", "chao", "chen", "cheng", "chong", "chou", "chua", "chuai",
            "chuan", "chuang", "chui", "chun", "chuo", "ci", "cong", "cou", "cu",
            "cuan", "cui", "cun", "cuo",
            "sa", "sai", "san", "sang", "sao", "se", "sen", "seng", "sha", "shai",
            "shan", "shao", "she", "shei", "shen", "shou", "shu", "shua", "shuai",
            "shuan", "shuang", "shui", "shun", "shuo", "si", "song", "sou", "su",
            "suan", "sui", "sun", "suo",
            "rang", "rao", "re", "reng", "ri", "rong", "rou", "ru", "ruan",
            "rui", "run", "ruo",
            "wa", "wai", "wan", "wang", "wen", "weng", "wu",
            "ya", "yan", "yang", "yin", "ying", "yo", "yong", "yuan", "yue", "yun",
            "xi", "xian", "xiao", "xie", "xing", "xiong", "xiu", "xu", "xuan",
            "xue", "xun",
            "jia", "jian", "jiang", "jiao", "jin", "jing", "jiong", "jiu", "ju",
            "juan", "jue", "jun",
            "qia", "qian", "qiang", "qiao", "qie", "qin", "qiong", "qiu", "qu",
            "quan", "que", "qun",
            "fan", "fang", "fei", "fen", "feng", "fo", "fou", "fu",
        ).forEachIndexed { i, s -> putIfAbsent(s, i) }
    }

    private fun freq(syl: String): Int = frequencyRank[syl] ?: (10_000 + syl.length)

    /**
     * Merge client letters + panel digits for display and digit-buffer sync.
     * Prefer panel digits when they cover the same letters (digit buffer authoritative).
     */
    fun mergeClientPanelPreedit(client: String, panel: String): String {
        if (client.isEmpty()) return panel
        if (panel.isEmpty()) return client
        if (panel.startsWith(client) || client.contains(panel)) {
            return if (panel.length >= client.length) panel else client
        }
        if (client.startsWith(panel)) return client
        if (panel.any { it in '2'..'9' }) {
            val cFlat = client.filter { it in 'a'..'z' }
            val hFlat = toPinyinHint(panel).filter { it in 'a'..'z' }
            if (cFlat.isNotEmpty() && hFlat.isNotEmpty()) {
                if (cFlat == hFlat || cFlat.contains(hFlat)) return panel
                if (!hFlat.startsWith(cFlat)) return panel
            }
        }
        val head = client.trimEnd('\'', ' ')
        val tail = panel.trimStart('\'', ' ')
        return if (tail.isEmpty()) head else "$head'$tail"
    }

    /**
     * Style 拼音栏 by syllable list:
     * - underline = local 选音 [confirmedRaw] only (never engine client alone)
     * - if hint already starts with those syllables, underline that prefix
     * - if hint is only the remainder, show confirmed'hint with confirmed underlined
     * - never underline when confirmed is empty
     */
    fun toStyledPinyinPreedit(mergedRaw: String, confirmedRaw: String = ""): FormattedText {
        fun partsOf(s: String): List<String> =
            s.filter { it in 'a'..'z' || it == '\'' }
                .trim('\'', ' ')
                .split('\'')
                .filter { it.isNotEmpty() }

        fun join(parts: List<String>): String = parts.joinToString("'")

        fun plain(text: String): FormattedText =
            if (text.isEmpty()) FormattedText.Empty
            else FormattedText(arrayOf(text), intArrayOf(0), text.length)

        fun underlined(conf: String, rest: String): FormattedText {
            val ul = TextFormatFlag.Underline.flag
            if (rest.isEmpty()) {
                return FormattedText(arrayOf(conf), intArrayOf(ul), conf.length)
            }
            return FormattedText(
                arrayOf(conf, "'", rest),
                intArrayOf(ul, 0, 0),
                conf.length + 1 + rest.length,
            )
        }

        if (mergedRaw.isEmpty() && confirmedRaw.isEmpty()) return FormattedText.Empty

        val confParts = partsOf(confirmedRaw)
        val hintRaw = when {
            mergedRaw.isEmpty() -> ""
            mergedRaw.any { it in '2'..'9' } -> toPinyinHintInternal(mergedRaw)
            else -> mergedRaw
        }
        val hintParts = partsOf(hintRaw)

        if (confParts.isEmpty()) {
            return plain(join(hintParts))
        }

        val conf = join(confParts)

        // Hint already begins with confirmed syllables → underline that prefix only.
        if (hintParts.size >= confParts.size &&
            hintParts.take(confParts.size) == confParts
        ) {
            val rest = join(hintParts.drop(confParts.size))
            return underlined(conf, rest)
        }

        // Remainder-only after 选音 (panel lost confirmed letters) → conf'hint.
        val rest = join(hintParts)
        return underlined(conf, rest)
    }


    fun encode(syllable: String): String {
        val out = StringBuilder(syllable.length)
        for (c in syllable) {
            val d = digitOf.getOrElse(c.code) { '\u0000' }
            if (d == '\u0000') return ""
            out.append(d)
        }
        return out.toString()
    }

    /** True if [syl] is a real pinyin syllable in the index (not an unsegmented blob like `nizhidaobu`). */
    fun isKnownSyllable(syl: String): Boolean {
        if (syl.isEmpty() || syl.any { it !in 'a'..'z' }) return false
        val enc = encode(syl)
        if (enc.isEmpty()) return false
        return match(enc, 32).contains(syl)
    }

    /**
     * Selectable in 选音栏: full syllables, or 简拼 single letters (t/u/v for key 8).
     * Letters are listed by [matchActiveSegment] but are not [isKnownSyllable].
     */
    fun isSelectableSyllable(syl: String): Boolean {
        if (isKnownSyllable(syl)) return true
        return syl.length == 1 && syl[0] in 'a'..'z' && encode(syl).length == 1
    }

    /** Keep only a leading run of selectable syllables; drop trailing garbage. */
    fun takeValidConfirmedPrefix(s: String): String {
        val parts = s.split('\'').filter { it.isNotEmpty() }
        val valid = parts.takeWhile { isSelectableSyllable(it) }
        return valid.joinToString("'")
    }

    /** Letters on a T9 digit key (5 → j/k/l), for 简拼选音. */
    fun lettersForDigit(d: Char): List<String> = when (d) {
        '2' -> listOf("a", "b", "c")
        '3' -> listOf("d", "e", "f")
        '4' -> listOf("g", "h", "i")
        '5' -> listOf("j", "k", "l")
        '6' -> listOf("m", "n", "o")
        '7' -> listOf("p", "q", "r", "s")
        '8' -> listOf("t", "u", "v")
        '9' -> listOf("w", "x", "y", "z")
        else -> emptyList()
    }

    /** Longest syllable encoding that is a prefix of [digits], or 0. */
    fun longestEncodedPrefixLen(digits: String): Int {
        if (digits.isEmpty() || digits.any { it !in '2'..'9' }) return 0
        val max = minOf(digits.length, maxEncodedLen)
        for (len in max downTo 1) {
            // digit prefixes are short; HashSet beat full syllable scan.
            if (digits.substring(0, len) in encodedSet) return len
        }
        return 0
    }

    /**
     * Narrow [digits] to the active first-syllable window so a long run like
     * `93663` still offers wen/zen/ye/ze instead of every prefix of the whole string.
     *
     * - 已有完整音节前缀时列同码音节（54→ji/li），再附首键字母（6→m/n/o）
     * - 整体按音素多少降序（jian → ji → j）
     * - 不预支未按键上的补全（54 不出 jia）
     */
    fun matchActiveSegment(digits: String, limit: Int = 16): List<String> {
        if (digits.isEmpty() || digits.any { it !in '2'..'9' }) return emptyList()
        if (digits == matchActiveCacheDigits) return matchActiveCacheResult
        val letters = lettersForDigit(digits[0])
        val best = longestEncodedPrefixLen(digits)
        val result = if (best <= 0) {
            letters.take(limit)
        } else {
            val syl = match(digits.take(best), limit)
            // 音节（多）在前、单字母（少）在后；o/a/e 等去重
            (syl + letters).distinct().take(limit)
        }
        matchActiveCacheDigits = digits
        matchActiveCacheResult = result
        return result
    }

    /**
     * Syllables covered by already-typed [digits] only:
     * - exact encode match（54→ji）
     * - shorter syllable fully inside the run（542→ji 也可选）
     *
     * 不包含需要后续按键的补全（54 不出 jia/jie，a/e 在 2/3）.
     */
    fun match(digits: String, limit: Int = 16): List<String> {
        if (digits.isEmpty() || digits.any { it !in '2'..'9' }) return emptyList()
        data class Hit(val syllable: String, val enc: String, val rank: Int)

        val bucket = indicesByFirstDigit[digits[0] - '2']
        val hits = ArrayList<Hit>(bucket.size.coerceAtMost(64))
        for (i in bucket) {
            val enc = encoded[i]
            val rank = when {
                enc == digits -> 0
                digits.startsWith(enc) -> 1
                else -> continue
            }
            hits.add(Hit(syllables[i], enc, rank))
        }
        hits.sortWith(
            compareBy<Hit> { it.rank }
                .thenByDescending { it.enc.length }
                .thenBy { freq(it.syllable) }
                .thenBy { it.syllable }
        )
        return hits.asSequence().map { it.syllable }.distinct().take(limit).toList()
    }

    /**
     * Turn raw T9 digit preedit (e.g. `9464` / `64'46`) into a pinyin hint
     * (`xing` / `ni'hao`) so the composing bar does not show bare numbers.
     *
     * Engine soft-split often inserts spaces/`'` between unfinished digits
     * (`ni'9'4'4'3'2'6'2'8`). Those must be joined before decode — otherwise each
     * lone digit becomes 简拼 (`w'g'g'...`) and `选 ni` looks like `nigwgdamat`.
     */
    fun toPinyinHint(raw: String): String {
        if (raw.isEmpty()) return raw
        if (raw.none { it in '2'..'9' }) return raw
        return toPinyinHintInternal(raw)
    }

    /**
     * When client letters (`lv`) and panel digits (`58`) are merged as `lv'58`,
     * drop the digit echo that re-decodes to the same syllables (avoids `lü'lü`).
     */
    private fun dedupeLetterDigitEcho(s: String): String {
        if (s.isEmpty() || s.none { it in '2'..'9' } || s.none { it in 'a'..'z' }) return s
        val out = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val c = s[i]
            when {
                c in 'a'..'z' || c == '\'' -> {
                    out.append(c)
                    i++
                }
                c in '2'..'9' -> {
                    var j = i + 1
                    while (j < s.length && s[j] in '2'..'9') j++
                    var digits = s.substring(i, j)
                    val letterPart = out.toString().trim('\'')
                    if (letterPart.isNotEmpty() && letterPart.all { it in 'a'..'z' || it == '\'' }) {
                        val parts = letterPart.split('\'').filter { it.isNotEmpty() }
                        if (parts.isNotEmpty() && parts.all { isKnownSyllable(it) }) {
                            val enc = parts.joinToString("") { encode(it) }
                            if (enc.isNotEmpty() && digits.startsWith(enc)) {
                                digits = digits.substring(enc.length)
                            }
                        }
                    }
                    if (digits.isNotEmpty()) {
                        if (out.isNotEmpty() && out.last() in 'a'..'z') out.append('\'')
                        out.append(digits)
                    }
                    i = j
                }
                else -> {
                    out.append(c)
                    i++
                }
            }
        }
        return out.toString()
    }

    private fun toPinyinHintInternal(raw: String): String {
        // Join soft-split digit separators only.
        val collapsed = dedupeLetterDigitEcho(DIGIT_SOFT_SPLIT.replace(raw, ""))
        val out = StringBuilder(collapsed.length + 4)
        var i = 0
        while (i < collapsed.length) {
            val c = collapsed[i]
            when {
                c == '\'' || c == ' ' -> {
                    out.append(c)
                    i++
                }
                c in '2'..'9' -> {
                    var j = i + 1
                    while (j < collapsed.length && collapsed[j] in '2'..'9') j++
                    out.append(decodeDigitRun(collapsed.substring(i, j)))
                    i = j
                }
                else -> {
                    out.append(c)
                    i++
                }
            }
        }
        return out.toString()
    }

    /** T9 键位首字母：2→a … 9→w，用于未成音节时的简拼提示（55→j'j）. */
    private fun digitInitial(d: Char): Char = when (d) {
        '2' -> 'a'
        '3' -> 'd'
        '4' -> 'g'
        '5' -> 'j'
        '6' -> 'm'
        '7' -> 'p'
        '8' -> 't'
        '9' -> 'w'
        else -> d
    }

    private fun abbreviateDigits(run: String): String =
        run.map { digitInitial(it) }.joinToString("'")

    /**
     * Greedy longest-syllable decode: `94432628` → `zhi'dao'bu`.
     * Falls back to 简拼 only for a trailing incomplete digit tail.
     */
    private fun decodeDigitRun(run: String): String {
        if (run.isEmpty()) return run
        val out = StringBuilder()
        var i = 0
        while (i < run.length) {
            val rest = run.substring(i)
            val len = longestEncodedPrefixLen(rest)
            if (len <= 0) {
                if (out.isNotEmpty()) out.append('\'')
                out.append(abbreviateDigits(rest))
                break
            }
            val chunk = rest.take(len)
            val hits = match(chunk, 32)
            val syl = hits.firstOrNull { encode(it) == chunk } ?: hits.firstOrNull()
            if (syl == null) {
                if (out.isNotEmpty()) out.append('\'')
                out.append(abbreviateDigits(rest))
                break
            }
            if (out.isNotEmpty()) out.append('\'')
            out.append(syl)
            i += encode(syl).length
        }
        return out.toString()
    }
}
