package io.github.wahdanz.intelligence

/**
 * Cleans raw Whisper outputs: strips control tokens, rejects common silence hallucinations,
 * and deduplicates repeated consecutive phrases without altering Arabic/German/English script.
 */
object TranscriptPostProcessor {
    private val SPECIAL_TOKEN_RE = Regex("""<\|[^|>]+\|>""")
    private val BRACKET_NOISE_RE = Regex("""^\s*[\[(](?:music|applause|laughter|silence|blank_audio|inaudible|noise|musik|beifall|stille|موسيقى)[\])]\s*$""", RegexOption.IGNORE_CASE)
    private val MULTI_SPACE_RE = Regex("""\s+""")

    // Well-known Whisper YouTube/subtitle hallucinations on near-silent chunks.
    private val HALLUCINATION_EXACT = setOf(
        "thank you.",
        "thank you",
        "thanks for watching.",
        "thanks for watching!",
        "thank you for watching.",
        "thank you for watching!",
        "you",
        "bye.",
        "bye",
        "subtitles by the amara.org community",
        "untertitel der amara.org-community",
        "vielen dank fürs zuschauen.",
        "vielen dank fürs zuschauen!",
        "danke fürs zuschauen.",
        "اشتركوا في القناة",
        "شكرا للمشاهدة",
        "شكراً للمشاهدة",
        "ترجمة نانسي قنقر",
    )

    fun clean(raw: String): String {
        val stripped = SPECIAL_TOKEN_RE.replace(raw, " ")
            .replace('\u200B', ' ')
            .let { MULTI_SPACE_RE.replace(it, " ") }
            .trim()
        if (stripped.isEmpty()) return ""
        if (BRACKET_NOISE_RE.matches(stripped)) return ""
        if (stripped.all { !it.isLetterOrDigit() }) return ""
        if (stripped.lowercase() in HALLUCINATION_EXACT) return ""
        return stripped
    }

    /** True if the segment is effectively identical to the previous finalized caption. */
    fun isDuplicate(candidate: String, previousFinal: String?): Boolean {
        if (candidate.isEmpty() || previousFinal.isNullOrEmpty()) return false
        return candidate.equals(previousFinal, ignoreCase = true)
    }

    /** Detects whether text contains primarily Arabic/RTL characters for UI layout direction. */
    fun isRtlText(text: String): Boolean {
        var rtl = 0
        var ltr = 0
        for (ch in text) {
            val dir = Character.getDirectionality(ch)
            when (dir) {
                Character.DIRECTIONALITY_RIGHT_TO_LEFT,
                Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC -> rtl++
                Character.DIRECTIONALITY_LEFT_TO_RIGHT -> ltr++
            }
        }
        return rtl > ltr
    }
}
