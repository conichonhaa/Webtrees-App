package com.genealogie.webtrees

import java.util.GregorianCalendar
import java.util.TimeZone

data class Anniversary(val event: TreeEvent, val years: Int, val daysUntil: Int)

// Birthdays and wedding anniversaries of the living
object Anniversaries {

    private const val DAY_MS = 24 * 60 * 60 * 1000L

    // Many old records have no death date: past this age the person is not considered living
    private const val MAX_LIVING_AGE = 100

    // Used when the birth date of a spouse is unknown
    private const val ASSUMED_WEDDING_AGE = 20

    // Next occurrence of every event, closest first; month is 1-12
    fun next(events: List<TreeEvent>, year: Int, month: Int, day: Int): List<Anniversary> {
        val today = time(year, month, day)
        return events.map { event ->
            val passed = time(year, event.month, event.day) < today
            val nextYear = if (passed) year + 1 else year
            val days = (time(nextYear, event.month, event.day) - today) / DAY_MS
            Anniversary(event, nextYear - event.year, days.toInt())
        }
            .filter { it.years >= 0 && it.event.people.all { person -> isLiving(person, it) } }
            .sortedWith(compareBy({ it.daysUntil }, { it.event.year }))
    }

    private fun isLiving(person: StatPerson, anniversary: Anniversary): Boolean {
        if (person.deceased) return false
        val birthYear = GedcomDate.year(person.birth)?.toInt() ?: (anniversary.event.year - ASSUMED_WEDDING_AGE)
        return anniversary.event.year + anniversary.years - birthYear <= MAX_LIVING_AGE
    }

    fun sentence(anniversary: Anniversary): String {
        val years = anniversary.years
        val span = if (years > 1) "$years ans" else "$years an"
        return when (anniversary.event.type) {
            EventType.BIRTH -> when {
                years == 0 -> "Naissance aujourd'hui"
                else -> (if (anniversary.daysUntil == 0) "Fête " else "Fêtera ") +
                    if (years == 1) "son premier anniversaire" else "ses $span"
            }
            EventType.MARRIAGE -> if (years == 0) "Mariage aujourd'hui" else "$span de mariage"
        }
    }

    fun delay(daysUntil: Int): String = when (daysUntil) {
        0    -> "Aujourd'hui"
        1    -> "Demain"
        else -> "Dans $daysUntil jours"
    }

    // UTC, so that a day always lasts 24 hours
    private fun time(year: Int, month: Int, day: Int): Long =
        GregorianCalendar(TimeZone.getTimeZone("UTC")).apply {
            clear()
            set(year, month - 1, day)
        }.timeInMillis
}
