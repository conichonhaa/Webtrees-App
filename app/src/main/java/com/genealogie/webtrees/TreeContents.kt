package com.genealogie.webtrees

import com.genealogie.webtrees.TreeStatistics.Fact
import com.genealogie.webtrees.TreeStatistics.Indi

enum class RowKind { HEADER, PERSON, RECORD, MEDIA, PHOTO }

enum class RowIcon { BIRTH, DEATH, WEDDING, EVENT, FAMILY, NAME, SOURCE, REPOSITORY, INFO }

// "target" is the page opened by the row, or the media to show for MEDIA and PHOTO rows
data class ListRow(
    val kind: RowKind,
    val title: String,
    val detail: String = "",
    val icon: RowIcon = RowIcon.INFO,
    val sex: String = "",
    val count: Int? = null,
    val target: String = ""
)

data class ListPage(val title: String, val subtitle: String, val rows: List<ListRow>)

// Lists behind the "contents of the tree" figures of the statistics, down to the person pages.
// Pages are named "families", "family:F1", "surname:DUPONT"... and "person:I1" is the person screen
class TreeContents(
    private val records: List<GedcomRecord>,
    private val sources: List<GedcomRecord>,
    private val repositories: List<GedcomRecord>
) {
    companion object {
        const val FAMILIES = "families"
        const val SURNAMES = "surnames"
        const val EVENTS = "events"
        const val MEDIA = "media"
        const val SOURCES = "sources"
        const val REPOSITORIES = "repositories"
        const val PERSON = "person"
        private const val FAMILY = "family"
        private const val SURNAME = "surname"
        private const val EVENT = "event"
        private const val MEDIUM = "medium"
        private const val SOURCE = "source"
        private const val REPOSITORY = "repository"

        private const val UNKNOWN = "\uFFFF" // sorts after every name

        // Lists exist in every tree, unlike the pages of a single record
        fun isList(page: String) = page.substringBefore(":") in
            setOf(FAMILIES, SURNAMES, SURNAME, EVENTS, EVENT, MEDIA, SOURCES, REPOSITORIES)

        private val sourceLink = Regex("""^\d+ SOUR @([^@]+)@""")

        // Singular and plural
        private val eventNames = mapOf(
            "BIRT" to ("Naissance" to "Naissances"),
            "CHR" to ("Baptême" to "Baptêmes"),
            "BAPM" to ("Baptême" to "Baptêmes"),
            "CONF" to ("Confirmation" to "Confirmations"),
            "FCOM" to ("Première communion" to "Premières communions"),
            "ADOP" to ("Adoption" to "Adoptions"),
            "ENGA" to ("Fiançailles" to "Fiançailles"),
            "MARB" to ("Publication des bans" to "Publications des bans"),
            "MARC" to ("Contrat de mariage" to "Contrats de mariage"),
            "MARR" to ("Mariage" to "Mariages"),
            "DIV" to ("Divorce" to "Divorces"),
            "_SEPR" to ("Séparation" to "Séparations"),
            "ANUL" to ("Annulation du mariage" to "Annulations de mariage"),
            "DEAT" to ("Décès" to "Décès"),
            "BURI" to ("Inhumation" to "Inhumations"),
            "CREM" to ("Crémation" to "Crémations"),
            "OCCU" to ("Profession" to "Professions"),
            "RESI" to ("Domicile" to "Domiciles"),
            "EDUC" to ("Études" to "Études"),
            "GRAD" to ("Diplôme" to "Diplômes"),
            "RETI" to ("Retraite" to "Retraites"),
            "CENS" to ("Recensement" to "Recensements"),
            "EMIG" to ("Émigration" to "Émigrations"),
            "IMMI" to ("Immigration" to "Immigrations"),
            "NATU" to ("Naturalisation" to "Naturalisations"),
            "WILL" to ("Testament" to "Testaments"),
            "PROB" to ("Succession" to "Successions"),
            "TITL" to ("Titre" to "Titres"),
            "RELI" to ("Religion" to "Religions"),
            "PROP" to ("Biens" to "Biens"),
            "_MILI" to ("Service militaire" to "Services militaires"),
            "EVEN" to ("Autre événement" to "Autres événements"),
            "FACT" to ("Autre fait" to "Autres faits")
        )
        private val weddingTags = setOf("MARR", "MARB", "MARC", "ENGA")
        private val deathTags = setOf("DEAT", "BURI", "CREM")
        private val birthTags = setOf("BIRT", "CHR", "BAPM", "ADOP")
    }

    private class Family(val xref: String, val facts: List<Fact>, val partners: List<Indi>, val children: List<Indi>)

    // A person or a family, with its facts
    private inner class Owner(val person: Indi?, val family: Family?, val facts: List<Fact>) {
        val name = person?.name ?: familyName(family!!)
        val sortKey = person?.let(::personKey) ?: familyKey(family!!)
        val target = if (person != null) "$PERSON:${person.xref}" else "$FAMILY:${family!!.xref}"

        fun row(detail: String) =
            if (person != null) ListRow(RowKind.PERSON, name, detail, sex = person.sex, target = target)
            else ListRow(RowKind.RECORD, name, detail, RowIcon.FAMILY, target = target)
    }

    private class Link(val owner: Owner, val context: String)

    private val people: Map<String, Indi> by lazy {
        records.filter { it.type == "INDI" }.associate { it.xref to TreeStatistics.toIndi(it) }
    }

    private val owners: List<Owner> by lazy {
        records.mapNotNull { record ->
            val facts = TreeStatistics.facts(record)
            fun persons(tag: String) = facts.filter { it.tag == tag }.mapNotNull { people[it.value.trim('@', ' ')] }
            when (record.type) {
                "INDI" -> Owner(people.getValue(record.xref), null, facts)
                "FAM"  -> Owner(null, Family(record.xref, facts, persons("HUSB") + persons("WIFE"), persons("CHIL")), facts)
                else   -> null
            }
        }
    }

    // Same media as the figure of the statistics, with the people and families that use them
    private val mediaLinks: Map<String, List<Link>> by lazy { links(TreeStatistics.pointer) }
    private val sourceLinks: Map<String, List<Link>> by lazy { links(sourceLink) }

    private fun links(pointer: Regex): Map<String, List<Link>> {
        val links = linkedMapOf<String, MutableList<Link>>()
        for (owner in owners) for (fact in owner.facts) {
            val direct = pointer.find("1 ${fact.tag} ${fact.value}")?.groupValues?.get(1)
            if (direct != null) links.getOrPut(direct) { mutableListOf() }.add(Link(owner, ""))
            fact.sub.mapNotNull { pointer.find(it)?.groupValues?.get(1) }.forEach {
                links.getOrPut(it) { mutableListOf() }.add(Link(owner, eventName(fact)))
            }
        }
        return links
    }

    // null when the record is no longer in the tree
    fun page(name: String): ListPage? {
        val id = name.substringAfter(":", "")
        return when (name.substringBefore(":")) {
            FAMILIES     -> families()
            FAMILY       -> family(id)
            SURNAMES     -> surnames()
            SURNAME      -> surname(id)
            EVENTS       -> events()
            EVENT        -> eventsOf(id)
            MEDIA        -> media()
            MEDIUM       -> medium(id)
            SOURCES      -> sources()
            SOURCE       -> source(id)
            REPOSITORIES -> repositories()
            REPOSITORY   -> repository(id)
            else         -> null
        }
    }

    private fun families(): ListPage {
        val families = owners.filter { it.family != null }.sortedBy { it.sortKey }
        return ListPage("Familles", counted(families.size, "famille"), byLetter(families, { it.sortKey }) { owner ->
            val family = owner.family!!
            val wedding = family.facts.firstOrNull { it.tag == "MARR" }?.date?.let { "Mariage : ${GedcomDate.format(it)}" }
            val children = TreeStatistics.childCount(family.facts)
            owner.row(joined(wedding, if (children > 0) counted(children, "enfant") else null))
        })
    }

    private fun family(xref: String): ListPage? {
        val family = owners.firstOrNull { it.family?.xref == xref }?.family ?: return null
        val rows = mutableListOf<ListRow>()
        section(rows, "Couple", family.partners.map { personRow(it, bySex(it, "Époux", "Épouse", "Conjoint")) })
        val events = family.facts.filter { it.isEvent || it.tag in eventNames }
        section(rows, "Événements", events.map {
            ListRow(RowKind.RECORD, eventName(it), eventDetail(it), eventIcon(it.tag))
        })
        section(rows, "Enfants (${family.children.size})", family.children.map { personRow(it, bySex(it, "Fils", "Fille", "Enfant")) })
        val media = mediaLinks.filterValues { links -> links.any { it.owner.family === family } }
        section(rows, "Photos et documents", media.map { (id, links) ->
            ListRow(RowKind.MEDIA, links.first { it.owner.family === family }.context, target = "$MEDIUM:$id")
        })
        return ListPage("Famille", familyName(family), rows)
    }

    private fun surnames(): ListPage {
        val names = bearers.entries.sortedBy { it.key }
        return ListPage("Noms de famille", counted(names.size, "nom"), byLetter(names, { it.key }) { (key, bearers) ->
            ListRow(RowKind.RECORD, spelling(bearers), icon = RowIcon.NAME,
                count = bearers.distinctBy { it.second.xref }.size, target = "$SURNAME:$key")
        })
    }

    private fun surname(key: String): ListPage? {
        val bearers = bearers[key] ?: return null
        val persons = bearers.map { it.second }.distinctBy { it.xref }.sortedBy(::personKey)
        return ListPage(spelling(bearers), counted(persons.size, "personne"), persons.map { personRow(it) })
    }

    // Spelling and person, by surname; a person with several names appears under each of them
    private val bearers: Map<String, List<Pair<String, Indi>>> by lazy {
        people.values.flatMap { person -> person.surnames.map { it to person } }
            .filter { (surname, _) -> surname !in TreeStatistics.unknownSurnames }
            .groupBy { (surname, _) -> TreeStatistics.surnameKey(surname) }
    }

    private fun spelling(bearers: List<Pair<String, Indi>>): String =
        TreeStatistics.prettySurname(bearers.groupingBy { it.first }.eachCount().maxByOrNull { it.value }!!.key)

    private fun events(): ListPage {
        val counts = owners.flatMap { it.facts }.filter { it.isEvent }.groupingBy { it.tag }.eachCount()
        // Two tags can have the same name (CHR and BAPM), they share one line. The page keeps
        // both, even if this tree has only one: it can then be filtered on another tree
        val rows = counts.entries.groupBy { pluralName(it.key) }.map { (name, entries) ->
            val tags = eventNames.filterValues { it.second == name }.keys.ifEmpty { entries.map { it.key } }
            ListRow(RowKind.RECORD, name, icon = eventIcon(entries.first().key),
                count = entries.sumOf { it.value }, target = "$EVENT:${tags.joinToString(",")}")
        }
        return ListPage("Événements", counted(counts.values.sum(), "événement"),
            rows.sortedWith(compareByDescending<ListRow> { it.count }.thenBy { it.title }))
    }

    private fun eventsOf(tags: String): ListPage? {
        val wanted = tags.split(",")
        val events = owners.flatMap { owner ->
            owner.facts.filter { it.isEvent && it.tag in wanted }.map { Triple(TreeStatistics.parseDate(it.date!!), it, owner) }
        }.sortedWith(compareBy({ it.first?.key ?: Int.MAX_VALUE }, { it.third.sortKey }))
        if (events.isEmpty()) return null
        val rows = grouped(events, { (date, _, _) -> date?.let { "Années ${it.year / 10 * 10}" } ?: "Autres dates" }) { (_, fact, owner) ->
            owner.row(eventDetail(fact))
        }
        return ListPage(pluralName(wanted.first()), counted(events.size, "événement"), rows)
    }

    private fun media(): ListPage {
        val rows = mediaLinks.entries
            .sortedBy { (_, links) -> links.first().owner.sortKey }
            .map { (id, links) -> ListRow(RowKind.MEDIA, links.first().owner.name, target = "$MEDIUM:$id") }
        return ListPage("Médias", counted(rows.size, "média"), rows)
    }

    private fun medium(id: String): ListPage? {
        val links = mediaLinks[id] ?: return null
        val rows = mutableListOf(ListRow(RowKind.PHOTO, "", target = id))
        section(rows, "Lié à", linkRows(links))
        return ListPage("Média", "Réf. $id", rows)
    }

    private fun sources(): ListPage {
        val rows = sources.sortedBy { TreeStatistics.surnameKey(title(it)) }.map { sourceRow(it) }
        return ListPage("Sources", counted(rows.size, "source"), rows)
    }

    private fun sourceRow(record: GedcomRecord): ListRow {
        val author = TreeStatistics.facts(record).firstOrNull { it.tag == "AUTH" }?.let(::fullText).orEmpty()
        return ListRow(RowKind.RECORD, title(record), author, RowIcon.SOURCE, target = "$SOURCE:${record.xref}")
    }

    private fun source(xref: String): ListPage? {
        val record = sources.firstOrNull { it.xref == xref } ?: return null
        val facts = TreeStatistics.facts(record)
        val rows = mutableListOf<ListRow>()
        section(rows, "Description", info(facts,
            "TITL" to "Titre", "AUTH" to "Auteur", "PUBL" to "Publication", "ABBR" to "Abréviation", "TEXT" to "Texte"))
        section(rows, "Dépôt", facts.filter { it.tag == "REPO" }
            .mapNotNull { fact -> repositories.firstOrNull { it.xref == fact.value.trim('@', ' ') } }
            .map(::repositoryRow))
        section(rows, "Citée par", linkRows(sourceLinks[xref].orEmpty()))
        return ListPage("Source", title(record), rows)
    }

    private fun repositories(): ListPage {
        val rows = repositories.sortedBy { TreeStatistics.surnameKey(title(it)) }.map(::repositoryRow)
        return ListPage("Dépôts", counted(rows.size, "dépôt"), rows)
    }

    private fun repositoryRow(record: GedcomRecord) =
        ListRow(RowKind.RECORD, title(record), icon = RowIcon.REPOSITORY, target = "$REPOSITORY:${record.xref}")

    private fun repository(xref: String): ListPage? {
        val record = repositories.firstOrNull { it.xref == xref } ?: return null
        val rows = mutableListOf<ListRow>()
        section(rows, "Coordonnées", info(TreeStatistics.facts(record),
            "NAME" to "Nom", "ADDR" to "Adresse", "PHON" to "Téléphone", "EMAIL" to "Courriel", "WWW" to "Site web"))
        section(rows, "Sources", sources.filter { source ->
            TreeStatistics.facts(source).any { it.tag == "REPO" && it.value.trim('@', ' ') == xref }
        }.map(::sourceRow))
        return ListPage("Dépôt", title(record), rows)
    }

    private fun info(facts: List<Fact>, vararg labels: Pair<String, String>): List<ListRow> =
        labels.flatMap { (tag, label) ->
            facts.filter { it.tag == tag }.map(::fullText).filter { it.isNotEmpty() }
                .map { ListRow(RowKind.RECORD, label, it) }
        }

    // One line per person or family, with the events that carry the link
    private fun linkRows(links: List<Link>): List<ListRow> =
        links.groupBy { it.owner }.entries.sortedBy { it.key.sortKey }.map { (owner, uses) ->
            owner.row(joined(owner.person?.let(::lifespan), *uses.map { it.context }.distinct().toTypedArray()))
        }

    private fun title(record: GedcomRecord): String =
        TreeStatistics.facts(record).firstOrNull { it.tag == "TITL" || it.tag == "NAME" }
            ?.let(::fullText)?.ifEmpty { null } ?: record.xref

    // Long texts go on in CONC and CONT lines
    private fun fullText(fact: Fact): String = buildString {
        append(fact.value)
        for (line in fact.sub) {
            if (line.startsWith("2 CONT")) append("\n").append(line.drop(7))
            if (line.startsWith("2 CONC")) append(line.drop(7))
        }
    }.trim()

    private fun personRow(person: Indi, relation: String? = null) =
        ListRow(RowKind.PERSON, person.name, joined(relation, lifespan(person)), sex = person.sex, target = "$PERSON:${person.xref}")

    private fun lifespan(person: Indi): String {
        val born = person.birth?.year
        val died = person.death?.year
        return when {
            born != null && died != null -> "$born – $died"
            born != null -> "${bySex(person, "Né", "Née", "Né(e)")} en $born"
            died != null -> "† $died"
            else -> ""
        }
    }

    private fun familyName(family: Family): String = when {
        family.partners.isNotEmpty() -> family.partners.joinToString(" + ") { it.name }
        family.children.isNotEmpty() -> "Parents inconnus de ${family.children.first().name}"
        else -> "Famille ${family.xref}"
    }

    private fun familyKey(family: Family): String =
        (family.partners.firstOrNull() ?: family.children.firstOrNull())?.let(::personKey) ?: UNKNOWN

    // Surname first; unknown surnames go last
    private fun personKey(person: Indi): String {
        val surname = person.surnames.firstOrNull().orEmpty()
        val key = if (surname in TreeStatistics.unknownSurnames) UNKNOWN else TreeStatistics.surnameKey(surname)
        return "$key ${TreeStatistics.surnameKey(person.name)}"
    }

    private fun eventName(fact: Fact): String {
        val type = fact.sub("TYPE")?.takeIf { fact.tag == "EVEN" || fact.tag == "FACT" || fact.tag !in eventNames }
        return type ?: eventNames[fact.tag]?.first ?: "Autre (${fact.tag})"
    }

    private fun pluralName(tag: String) = eventNames[tag]?.second ?: "Autres ($tag)"

    private fun eventDetail(fact: Fact): String {
        val type = fact.sub("TYPE").takeIf { fact.tag == "EVEN" || fact.tag == "FACT" }
        val value = fact.value.takeIf { it != "Y" && !it.startsWith("@") }
        return joined(fact.date?.let(GedcomDate::format), type, value, fact.sub("PLAC"))
    }

    private fun eventIcon(tag: String) = when (tag) {
        in birthTags   -> RowIcon.BIRTH
        in deathTags   -> RowIcon.DEATH
        in weddingTags -> RowIcon.WEDDING
        else           -> RowIcon.EVENT
    }

    private fun bySex(person: Indi, male: String, female: String, other: String) = when (person.sex) {
        "M"  -> male
        "F"  -> female
        else -> other
    }

    private fun joined(vararg parts: String?) = parts.filter { !it.isNullOrBlank() }.joinToString(" · ")

    private fun counted(count: Int, noun: String) = if (count > 1) "$count ${noun}s" else "$count $noun"

    private fun section(rows: MutableList<ListRow>, title: String, content: List<ListRow>) {
        if (content.isEmpty()) return
        rows.add(ListRow(RowKind.HEADER, title))
        rows.addAll(content)
    }

    private fun <T> byLetter(items: List<T>, key: (T) -> String, row: (T) -> ListRow): List<ListRow> =
        grouped(items, { key(it).firstOrNull()?.takeIf(Char::isLetter)?.toString() ?: "Autres" }, row)

    // Items are already sorted, a header starts each group
    private fun <T> grouped(items: List<T>, group: (T) -> String, row: (T) -> ListRow): List<ListRow> {
        val rows = mutableListOf<ListRow>()
        items.groupBy(group).forEach { (title, content) -> section(rows, title, content.map(row)) }
        return rows
    }
}
