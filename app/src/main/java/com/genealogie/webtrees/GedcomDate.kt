package com.genealogie.webtrees

object GedcomDate {

    private val words = mapOf(
        "JAN" to "janvier", "FEB" to "février", "MAR" to "mars", "APR" to "avril",
        "MAY" to "mai", "JUN" to "juin", "JUL" to "juillet", "AUG" to "août",
        "SEP" to "septembre", "OCT" to "octobre", "NOV" to "novembre", "DEC" to "décembre",
        "ABT" to "vers", "CAL" to "calculé", "EST" to "estimé", "BEF" to "avant",
        "AFT" to "après", "BET" to "entre", "AND" to "et", "FROM" to "de", "TO" to "à",
        "INT" to "interprété"
    )
    private val tokenRegex = Regex("""\b(${words.keys.joinToString("|")})\b""")
    private val firstOfMonth = Regex("""\b1 (janvier|février|mars|avril|mai|juin|juillet|août|septembre|octobre|novembre|décembre)\b""")
    private val calendarEscape = Regex("""@#D[A-Z ]+@\s*""")
    private val yearRegex = Regex("""\b(\d{3,4})\b""")

    // Uppercase GEDCOM keywords only, so dates already written in French are left untouched
    fun format(raw: String): String {
        if (raw.isBlank()) return ""
        val translated = tokenRegex.replace(raw.replace(calendarEscape, "").trim()) { words.getValue(it.value) }
        return firstOfMonth.replace(translated) { "1er ${it.groupValues[1]}" }
    }

    fun year(raw: String): String? = yearRegex.find(raw)?.groupValues?.get(1)
}
