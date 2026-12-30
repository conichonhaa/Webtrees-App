package com.genealogie.webtrees

// Media of one person. As on the site, the portrait is the first image linked to the person itself;
// the other media come from events, sources and weddings and are never used as a portrait
data class PersonPhotos(val portraits: List<String> = emptyList(), val others: List<String> = emptyList()) {

    val all: List<String> get() = portraits + others

    companion object {
        private val mediaLink = Regex("""^(\d+) OBJE @([^@]+)@""")
        private val ownFamily = Regex("""^1 FAMS @([^@]+)@""")

        // The API adds the records of the relatives to the one of the person: only the person and
        // the families founded by the person are read, not the family of the parents
        fun of(gedcom: String, xref: String): PersonPhotos {
            val records = TreeStatistics.parseRecords(gedcom).associateBy { it.xref }
            val person = records[xref] ?: return PersonPhotos()
            val links = person.lines.mapNotNull { mediaLink.find(it)?.destructured }
            val portraits = links.filter { (level, _) -> level == "1" }.map { (_, media) -> media }.distinct()
            val families = person.lines.mapNotNull { ownFamily.find(it)?.let { m -> records[m.groupValues[1]] } }
            val others = links.map { (_, media) -> media } +
                families.flatMap { it.lines }.mapNotNull { mediaLink.find(it)?.groupValues?.get(2) }
            return PersonPhotos(portraits, others.distinct() - portraits.toSet())
        }
    }
}
