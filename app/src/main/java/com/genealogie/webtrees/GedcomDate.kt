package com.genealogie.webtrees

object GedcomDate {

    private val months = listOf("JAN", "FEB", "MAR", "APR", "MAY", "JUN", "JUL", "AUG", "SEP", "OCT", "NOV", "DEC")
    private val monthGroup = months.joinToString("|")
    private val qualifiers = mapOf(
        "ABT" to "vers", "CAL" to "calculé", "EST" to "estimé", "BEF" to "avant",
        "AFT" to "après", "BET" to "entre", "AND" to "et", "FROM" to "de", "TO" to "à",
        "INT" to "interprété"
    )
    private val calendarEscape = Regex("""@#D[A-Z ]+@\s*""")
    private val isoFull = Regex("""(?<![\d-])\+?(\d{4})-(\d{2})-(\d{2})(?![\d-])""")
    private val isoMonth = Regex("""(?<![\d-])\+?(\d{4})-(\d{2})(?![\d-])""")
    private val gedcomFull = Regex("""\b(\d{1,2}) ($monthGroup) (\d{3,4})\b""")
    private val gedcomMonth = Regex("""\b($monthGroup) (\d{3,4})\b""")
    private val qualifierRegex = Regex("""\b(${qualifiers.keys.joinToString("|")})\b""")
    private val yearRegex = Regex("""\b(\d{3,4})\b""")

    // Full dates become dd-mm-yyyy (month-only dates mm-yyyy); GEDCOM qualifiers are translated
    fun format(raw: String): String {
        if (raw.isBlank()) return ""
        var s = raw.replace(calendarEscape, "").trim()
        s = isoFull.replace(s) { "${it.groupValues[3]}-${it.groupValues[2]}-${it.groupValues[1]}" }
        s = isoMonth.replace(s) { "${it.groupValues[2]}-${it.groupValues[1]}" }
        s = gedcomFull.replace(s) {
            "${it.groupValues[1].padStart(2, '0')}-${monthNumber(it.groupValues[2])}-${it.groupValues[3]}"
        }
        s = gedcomMonth.replace(s) { "${monthNumber(it.groupValues[1])}-${it.groupValues[2]}" }
        return qualifierRegex.replace(s) { qualifiers.getValue(it.value) }
    }

    fun year(raw: String): String? = yearRegex.find(raw)?.groupValues?.get(1)

    private fun monthNumber(month: String) = (months.indexOf(month) + 1).toString().padStart(2, '0')
}
