package io.github.wahdanz.intelligence

import java.text.Normalizer

/**
 * Standard Word Error Rate (WER) calculator using Levenshtein edit distance on normalized tokens.
 * Supports Latin (EN/DE) and Arabic (normalizing Alef variants, Teh Marbuta, and stripping Tashkeel).
 */
object WerCalculator {
    private val ARABIC_DIACRITICS_RE = Regex("""[\u064B-\u065F\u0670]""")
    private val PUNCT_RE = Regex("""[^\p{L}\p{N}\s]""")
    private val SPACE_RE = Regex("""\s+""")

    data class WerResult(
        val wer: Double,
        val substitutions: Int,
        val deletions: Int,
        val insertions: Int,
        val referenceWords: Int,
    )

    fun normalize(text: String): List<String> {
        var s = Normalizer.normalize(text, Normalizer.Form.NFKC).lowercase()
        s = ARABIC_DIACRITICS_RE.replace(s, "")
        // Standard Arabic ASR normalization (Alef forms, Alif Maksura)
        s = s.replace('أ', 'ا')
            .replace('إ', 'ا')
            .replace('آ', 'ا')
            .replace('ى', 'ي')
            .replace('ة', 'ه')
        s = PUNCT_RE.replace(s, " ")
        s = SPACE_RE.replace(s, " ").trim()
        return if (s.isEmpty()) emptyList() else s.split(' ')
    }

    fun compute(reference: String, hypothesis: String): WerResult {
        val ref = normalize(reference)
        val hyp = normalize(hypothesis)
        if (ref.isEmpty()) {
            return WerResult(
                wer = if (hyp.isEmpty()) 0.0 else 1.0,
                substitutions = 0,
                deletions = 0,
                insertions = hyp.size,
                referenceWords = 0,
            )
        }
        val m = ref.size
        val n = hyp.size
        val dp = Array(m + 1) { IntArray(n + 1) }
        val op = Array(m + 1) { ByteArray(n + 1) } // 0=ok, 1=sub, 2=del, 3=ins

        for (i in 1..m) {
            dp[i][0] = i
            op[i][0] = 2
        }
        for (j in 1..n) {
            dp[0][j] = j
            op[0][j] = 3
        }
        for (i in 1..m) {
            for (j in 1..n) {
                val cost = if (ref[i - 1] == hyp[j - 1]) 0 else 1
                val sub = dp[i - 1][j - 1] + cost
                val del = dp[i - 1][j] + 1
                val ins = dp[i][j - 1] + 1
                val best = minOf(sub, del, ins)
                dp[i][j] = best
                op[i][j] = when (best) {
                    sub -> if (cost == 0) 0 else 1
                    del -> 2
                    else -> 3
                }
            }
        }

        var i = m
        var j = n
        var subs = 0
        var dels = 0
        var ins = 0
        while (i > 0 || j > 0) {
            when (op[i][j].toInt()) {
                0 -> { i--; j-- }
                1 -> { subs++; i--; j-- }
                2 -> { dels++; i-- }
                3 -> { ins++; j-- }
            }
        }
        val wer = (subs + dels + ins).toDouble() / m.toDouble()
        return WerResult(wer, subs, dels, ins, m)
    }
}
