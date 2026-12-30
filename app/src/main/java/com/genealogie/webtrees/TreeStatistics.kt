package com.genealogie.webtrees

import java.text.Normalizer
import java.util.Locale

data class GedcomRecord(val xref: String, val type: String, val lines: List<String>)

data class StatPerson(
    val xref: String,
    val name: String,
    val sex: String,
    val birth: String = "",
    val death: String = "",
    val age: Int? = null,
    val deceased: Boolean = false
)

data class StatFamily(val partners: List<StatPerson>, val marriage: String, val children: Int)

data class TreeStats(
    val individuals: Int,
    val males: Int,
    val females: Int,
    val surnames: Int,
    val families: Int,
    val sources: Int?,
    val repositories: Int?,
    val media: Int,
    val events: Int,
    val lastUpdated: String?,
    val firstBirth: StatPerson?,
    val lastBirth: StatPerson?,
    val firstDeath: StatPerson?,
    val lastDeath: StatPerson?,
    val longestLived: StatPerson?,
    val averageAge: Int?,
    val averageAgeMale: Int?,
    val averageAgeFemale: Int?,
    val largestFamily: StatFamily?,
    val averageChildren: Double,
    val topSurnames: List<Pair<String, Int>>
) {
    val unknownSex: Int get() = individuals - males - females
}

enum class EventType { BIRTH, MARRIAGE }

data class TreeEvent(
    val type: EventType, val day: Int, val month: Int, val year: Int,
    val date: String, val people: List<StatPerson>
)

data class ModifiedPerson(val person: StatPerson, val date: String)

data class PersonMedia(val person: StatPerson, val mediaXrefs: List<String>)

data class TreeOverview(
    val events: List<TreeEvent>,
    val modified: List<ModifiedPerson>,
    val media: List<PersonMedia>
)

data class TreeData(val stats: TreeStats, val overview: TreeOverview, val contents: TreeContents)

object TreeStatistics {

    private val months = listOf("JAN", "FEB", "MAR", "APR", "MAY", "JUN", "JUL", "AUG", "SEP", "OCT", "NOV", "DEC")
    private val recordStart = Regex("""^0 @([^@]+)@ (\w+)""")
    private val gedcomDate = Regex("""(?:\b(\d{1,2}) )?(?:\b(${months.joinToString("|")}) )?\b(\d{3,4})\b""")
    private val exactDate = Regex("""(\d{1,2}) (${months.joinToString("|")}) (\d{3,4})""")
    private val deathTags = setOf("DEAT", "BURI", "CREM")
    internal val pointer = Regex("""^\d+ OBJE @([^@]+)@""")
    internal val unknownSurnames = setOf("", "@N.N.", "N.N.", "?", "...", "…")

    internal class GDate(val year: Int, val month: Int, val day: Int) {
        val key get() = year * 10000 + month * 100 + day
        val days get() = year * 365.25 + month * 30.44 + day
    }

    internal class Fact(val tag: String, val value: String, val sub: List<String>) {
        val date: String? get() = sub("DATE")
        fun sub(name: String): String? = sub.firstOrNull { it.startsWith("2 $name ") }?.substring(name.length + 3)?.trim()

        // Dated facts are the events counted by the statistics and shown in their list
        val isEvent: Boolean get() = tag != "CHAN" && date != null
    }

    internal class Indi(
        val xref: String, val name: String, val surnames: List<String>, val sex: String,
        val birthRaw: String?, val birth: GDate?, val deathRaw: String?, val death: GDate?,
        val deceased: Boolean
    ) {
        val lifespan: Double get() = if (birth != null && death != null) death.days - birth.days else 0.0
        val age: Int? get() = if (birth != null && death != null) TreeStatistics.ageBetween(birth, death) else null
        fun toStat(withAge: Boolean = false) =
            StatPerson(xref, name, sex, birthRaw ?: "", deathRaw ?: "", if (withAge) age else null, deceased)
    }

    fun parseRecords(text: String): List<GedcomRecord> {
        val records = mutableListOf<GedcomRecord>()
        var xref: String? = null
        var type = ""
        var lines = mutableListOf<String>()
        fun flush() {
            xref?.let { records.add(GedcomRecord(it, type, lines)) }
        }
        for (raw in text.lineSequence()) {
            val line = raw.trimEnd('\r').trimStart()
            if (line.startsWith("0 ")) {
                flush()
                val match = recordStart.find(line)
                xref = match?.groupValues?.get(1)
                type = match?.groupValues?.get(2) ?: ""
                lines = mutableListOf()
            } else if (xref != null && line.isNotEmpty()) {
                lines.add(line)
            }
        }
        flush()
        return records.distinctBy { it.xref }
    }

    fun compute(records: List<GedcomRecord>, sources: Int?, repositories: Int?): TreeStats {
        val indiRecords = records.filter { it.type == "INDI" }
        val famRecords = records.filter { it.type == "FAM" }
        val people = indiRecords.map(::toIndi)
        val byXref = people.associateBy { it.xref }

        val males = people.count { it.sex == "M" }
        val females = people.count { it.sex == "F" }
        val allSurnames = people.flatMap { it.surnames }
            .filter { it !in unknownSurnames }
            .map(::surnameKey)
            .toSet()

        val media = records.flatMap { r -> r.lines.mapNotNull { pointer.find(it)?.groupValues?.get(1) } }.toMutableSet()
        records.filter { it.type == "OBJE" }.forEach { media.add(it.xref) }

        val events = (indiRecords + famRecords).sumOf { r -> facts(r).count { it.isEvent } }

        val lastUpdated = records.mapNotNull { r ->
            facts(r).firstOrNull { it.tag == "CHAN" }?.date?.let { raw -> parseDate(raw)?.let { raw to it } }
        }.maxByOrNull { it.second.key }?.first

        val born = people.filter { it.birth != null }
        val dead = people.filter { it.death != null }
        val aged = people.filter { it.age != null && it.age!! in 0..130 }

        val families = famRecords.map { r ->
            val fs = facts(r)
            val partners = fs.filter { it.tag == "HUSB" || it.tag == "WIFE" }
                .mapNotNull { byXref[it.value.trim('@', ' ')]?.toStat() }
            StatFamily(partners, fs.firstOrNull { it.tag == "MARR" }?.date ?: "", childCount(fs))
        }
        val largest = families.filter { it.children > 0 }.maxByOrNull { it.children }

        val surnameCounts = people.mapNotNull { p -> p.surnames.firstOrNull()?.takeIf { it !in unknownSurnames } }
            .groupBy(::surnameKey)
            .map { (_, spellings) -> prettySurname(spellings.groupingBy { it }.eachCount().maxByOrNull { it.value }!!.key) to spellings.size }
            .sortedWith(compareByDescending<Pair<String, Int>> { it.second }.thenBy { it.first })
            .take(10)

        return TreeStats(
            individuals = people.size,
            males = males,
            females = females,
            surnames = allSurnames.size,
            families = famRecords.size,
            sources = sources,
            repositories = repositories,
            media = media.size,
            events = events,
            lastUpdated = lastUpdated,
            firstBirth = born.minByOrNull { it.birth!!.key }?.toStat(),
            lastBirth = born.maxByOrNull { it.birth!!.key }?.toStat(),
            firstDeath = dead.minByOrNull { it.death!!.key }?.toStat(withAge = true),
            lastDeath = dead.maxByOrNull { it.death!!.key }?.toStat(withAge = true),
            longestLived = aged.maxByOrNull { it.lifespan }?.toStat(withAge = true),
            averageAge = average(aged),
            averageAgeMale = average(aged.filter { it.sex == "M" }),
            averageAgeFemale = average(aged.filter { it.sex == "F" }),
            largestFamily = largest,
            averageChildren = if (families.isEmpty()) 0.0 else families.sumOf { it.children }.toDouble() / families.size,
            topSurnames = surnameCounts
        )
    }

    // Dated births and weddings, last modified persons and linked media, for the home screen
    fun overview(records: List<GedcomRecord>): TreeOverview {
        val indiRecords = records.filter { it.type == "INDI" }
        val people = indiRecords.associate { it.xref to toIndi(it).toStat() }

        val events = mutableListOf<TreeEvent>()
        fun addEvent(type: EventType, raw: String?, persons: List<StatPerson>) {
            if (raw == null || persons.isEmpty()) return
            val date = parseExactDate(raw) ?: return
            events.add(TreeEvent(type, date.day, date.month, date.year, raw, persons))
        }
        for (person in people.values) addEvent(EventType.BIRTH, person.birth, listOf(person))
        for (family in records.filter { it.type == "FAM" }) {
            val fs = facts(family)
            if (fs.any { it.tag == "DIV" }) continue
            val partners = fs.filter { it.tag == "HUSB" || it.tag == "WIFE" }
                .mapNotNull { people[it.value.trim('@', ' ')] }
            addEvent(EventType.MARRIAGE, fs.firstOrNull { it.tag == "MARR" }?.date, partners)
        }

        val modified = indiRecords.mapNotNull { record ->
            val change = facts(record).firstOrNull { it.tag == "CHAN" } ?: return@mapNotNull null
            val raw = change.date ?: return@mapNotNull null
            val date = parseDate(raw) ?: return@mapNotNull null
            val time = change.sub.firstOrNull { it.startsWith("3 TIME ") }?.substring(7).orEmpty()
            Triple(date.key, time, ModifiedPerson(people.getValue(record.xref), raw))
        }
            .sortedWith(compareByDescending<Triple<Int, String, ModifiedPerson>> { it.first }.thenByDescending { it.second })
            .take(5)
            .map { it.third }

        val media = indiRecords.mapNotNull { record ->
            val xrefs = record.lines.mapNotNull { pointer.find(it)?.groupValues?.get(1) }.distinct()
            if (xrefs.isEmpty()) null else PersonMedia(people.getValue(record.xref), xrefs)
        }
        return TreeOverview(events, modified, media)
    }

    // "ABT", "BEF" or month-only dates have no anniversary, nor do other calendars
    private fun parseExactDate(raw: String): GDate? {
        val m = exactDate.matchEntire(raw.removePrefix("@#DGREGORIAN@").trim()) ?: return null
        return GDate(m.groupValues[3].toInt(), months.indexOf(m.groupValues[2]) + 1, m.groupValues[1].toInt())
    }

    private fun average(people: List<Indi>): Int? =
        if (people.isEmpty()) null else Math.round(people.sumOf { it.age!! }.toDouble() / people.size).toInt()

    internal fun facts(record: GedcomRecord): List<Fact> {
        val facts = mutableListOf<Fact>()
        var tag: String? = null
        var value = ""
        var sub = mutableListOf<String>()
        for (line in record.lines) {
            if (line.startsWith("1 ")) {
                tag?.let { facts.add(Fact(it, value, sub)) }
                val parts = line.split(" ", limit = 3)
                tag = parts.getOrNull(1) ?: ""
                value = parts.getOrNull(2) ?: ""
                sub = mutableListOf()
            } else if (tag != null) {
                sub.add(line)
            }
        }
        tag?.let { facts.add(Fact(it, value, sub)) }
        return facts
    }

    internal fun toIndi(record: GedcomRecord): Indi {
        val fs = facts(record)
        val names = fs.filter { it.tag == "NAME" }.map { it.value }
        val display = names.firstOrNull()?.replace("/", " ")?.replace(Regex("\\s+"), " ")?.trim().orEmpty()
        val surnames = names.map { Regex("/([^/]*)/").find(it)?.groupValues?.get(1)?.trim() ?: "" }
        val birthRaw = fs.firstOrNull { it.tag == "BIRT" }?.date
        val deathRaw = fs.firstOrNull { it.tag == "DEAT" }?.date
        return Indi(
            xref = record.xref,
            name = display.ifEmpty { record.xref },
            surnames = surnames,
            sex = fs.firstOrNull { it.tag == "SEX" }?.value?.trim().orEmpty(),
            birthRaw = birthRaw,
            birth = birthRaw?.let(::parseDate),
            deathRaw = deathRaw,
            death = deathRaw?.let(::parseDate),
            deceased = fs.any { it.tag in deathTags }
        )
    }

    // Gregorian and Julian dates only; other calendars would sort as nonsense years
    internal fun parseDate(raw: String): GDate? {
        if (raw.contains("@#D") && !raw.contains("@#DGREGORIAN@") && !raw.contains("@#DJULIAN@")) return null
        val m = gedcomDate.find(raw) ?: return null
        val year = m.groupValues[3].toInt()
        val month = months.indexOf(m.groupValues[2]) + 1
        val day = if (month > 0) m.groupValues[1].toIntOrNull() ?: 0 else 0
        return GDate(year, month, day)
    }

    private fun ageBetween(birth: GDate, death: GDate): Int {
        var age = death.year - birth.year
        if (birth.month > 0 && death.month > 0) {
            val beforeBirthday = death.month < birth.month ||
                (death.month == birth.month && birth.day > 0 && death.day > 0 && death.day < birth.day)
            if (beforeBirthday) age--
        }
        return age
    }

    // The declared count (NCHI) can exceed the children actually recorded in the tree
    internal fun childCount(facts: List<Fact>): Int = maxOf(
        facts.count { it.tag == "CHIL" },
        facts.firstOrNull { it.tag == "NCHI" }?.value?.trim()?.toIntOrNull() ?: 0
    )

    // Same surname whatever the case or accents: ETIENNE, Etienne, Étienne
    internal fun surnameKey(surname: String): String =
        Normalizer.normalize(surname, Normalizer.Form.NFD)
            .replace(Regex("\\p{M}+"), "")
            .uppercase(Locale.ROOT)

    // ROUVRAIS -> Rouvrais, LE GOFF -> Le Goff, D'ARC -> D'Arc
    internal fun prettySurname(surname: String): String {
        if (surname != surname.uppercase(Locale.ROOT)) return surname
        val lower = surname.lowercase(Locale.ROOT)
        val sb = StringBuilder()
        var capitalize = true
        for (c in lower) {
            sb.append(if (capitalize) c.titlecaseChar() else c)
            capitalize = c == ' ' || c == '-' || c == '\''
        }
        return sb.toString()
    }
}
