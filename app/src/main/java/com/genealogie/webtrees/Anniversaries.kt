package com.genealogie.webtrees

import java.util.GregorianCalendar
import java.util.TimeZone

data class Anniversary(val event: TreeEvent, val years: Int, val daysUntil: Int)

object Anniversaries {

    private const val DAY_MS = 24 * 60 * 60 * 1000L

    // Without a recorded death, someone older than this is not described as living
    private const val MAX_LIVING_AGE = 100

    // Next occurrence of every event, closest first; month is 1-12
    fun next(events: List<TreeEvent>, year: Int, month: Int, day: Int): List<Anniversary> {
        val today = time(year, month, day)
        return events.map { event ->
            val passed = time(year, event.month, event.day) < today
            val nextYear = if (passed) year + 1 else year
            val days = (time(nextYear, event.month, event.day) - today) / DAY_MS
            Anniversary(event, nextYear - event.year, days.toInt())
        }
            .filter { it.years >= 0 }
            .sortedWith(compareBy({ it.daysUntil }, { it.event.year }))
    }

    fun sentence(anniversary: Anniversary): String {
        val years = anniversary.years
        val span = if (years > 1) "$years ans" else "$years an"
        val today = anniversary.daysUntil == 0
        val person = anniversary.event.people.first()
        return when (anniversary.event.type) {
            EventType.BIRTH -> when {
                years == 0 -> "Naissance aujourd'hui"
                !person.deceased && years <= MAX_LIVING_AGE -> (if (today) "Fête " else "Fêtera ") +
                    if (years == 1) "son premier anniversaire" else "ses $span"
                today -> "${agree("Né", person)} il y a $span"
                else  -> "$span de sa naissance"
            }
            EventType.DEATH -> when {
                years == 0 -> "Décès aujourd'hui"
                today -> "${agree("Décédé", person)} il y a $span"
                else  -> "$span de son décès"
            }
            EventType.MARRIAGE -> when {
                years == 0 -> "Mariage aujourd'hui"
                today -> "Mariage il y a $span"
                else  -> "$span de mariage"
            }
        }
    }

    fun delay(daysUntil: Int): String = when (daysUntil) {
        0    -> "Aujourd'hui"
        1    -> "Demain"
        else -> "Dans $daysUntil jours"
    }

    private fun agree(word: String, person: StatPerson) = when (person.sex) {
        "M"  -> word
        "F"  -> "${word}e"
        else -> "$word(e)"
    }

    // UTC, so that a day always lasts 24 hours
    private fun time(year: Int, month: Int, day: Int): Long =
        GregorianCalendar(TimeZone.getTimeZone("UTC")).apply {
            clear()
            set(year, month - 1, day)
        }.timeInMillis
}
