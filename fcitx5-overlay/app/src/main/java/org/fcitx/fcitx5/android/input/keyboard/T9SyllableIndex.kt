/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.keyboard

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

    fun encode(syllable: String): String {
        val out = StringBuilder(syllable.length)
        for (c in syllable) {
            val d = digitOf.getOrElse(c.code) { '\u0000' }
            if (d == '\u0000') return ""
            out.append(d)
        }
        return out.toString()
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
        var best = 0
        for (enc in encoded) {
            if (enc.length > best && enc.length <= digits.length && digits.startsWith(enc)) {
                best = enc.length
            }
        }
        return best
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
        val letters = lettersForDigit(digits[0])
        val best = longestEncodedPrefixLen(digits)
        if (best <= 0) {
            return letters.take(limit)
        }
        val syl = match(digits.take(best), limit)
        // 音节（多）在前、单字母（少）在后；o/a/e 等去重
        return (syl + letters).distinct().take(limit)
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

        val hits = ArrayList<Hit>(32)
        for (i in syllables.indices) {
            val enc = encoded[i]
            if (enc.isEmpty()) continue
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
                .thenBy { it.syllable }
        )
        return hits.asSequence().map { it.syllable }.distinct().take(limit).toList()
    }

    /**
     * Turn raw T9 digit preedit (e.g. `9464` / `64'46`) into a pinyin hint
     * (`xing` / `ni'hao`) so the composing bar does not show bare numbers.
     */
    fun toPinyinHint(raw: String): String {
        if (raw.isEmpty()) return raw
        if (raw.none { it in '2'..'9' }) return raw
        val out = StringBuilder(raw.length + 4)
        var i = 0
        while (i < raw.length) {
            val c = raw[i]
            when {
                c == '\'' || c == ' ' -> {
                    out.append(c)
                    i++
                }
                c in '2'..'9' -> {
                    var j = i + 1
                    while (j < raw.length && raw[j] in '2'..'9') j++
                    out.append(decodeDigitRun(raw.substring(i, j)))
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

    private fun decodeDigitRun(run: String): String {
        if (run.isEmpty()) return run
        val hits = match(run, 48)
        val exact = hits.firstOrNull { encode(it) == run }
        if (exact != null) return exact
        // 已能切出完整音节前缀时，余下数字继续解码（5454→ji'ji）.
        val prefix = hits
            .map { it to encode(it) }
            .filter { (_, enc) -> enc.isNotEmpty() && enc.length < run.length && run.startsWith(enc) }
            .maxByOrNull { it.second.length }
            ?.first
        if (prefix != null) {
            val enc = encode(prefix)
            return "$prefix'${decodeDigitRun(run.substring(enc.length))}"
        }
        // 尚未成音节：简拼 5→j、55→j'j（不强行补全成 ji / ji'ji）.
        return abbreviateDigits(run)
    }
}
