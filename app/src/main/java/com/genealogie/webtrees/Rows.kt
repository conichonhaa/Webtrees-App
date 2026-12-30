package com.genealogie.webtrees

import android.content.res.ColorStateList
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat

// Rows shared by the home, statistics and person screens

fun LinearLayout.addPersonRow(name: String, detail: String, gender: String, onClick: () -> Unit): View {
    val row = LayoutInflater.from(context).inflate(R.layout.item_person_link, this, false)
    row.bindPersonRow(name, detail, gender)
    row.setOnClickListener { onClick() }
    addView(row)
    return row
}

fun View.bindPersonRow(name: String, detail: String, gender: String) {
    findViewById<TextView>(R.id.avatar).apply {
        text = initials(name)
        backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(context, avatarColor(gender)))
    }
    findViewById<TextView>(R.id.name).text = name
    findViewById<TextView>(R.id.relation).apply {
        text = detail
        visibility = if (detail.isEmpty()) View.GONE else View.VISIBLE
    }
}

fun LinearLayout.addRecordRow(icon: Int, title: String, subtitle: String, detail: String, onClick: () -> Unit) {
    val row = LayoutInflater.from(context).inflate(R.layout.item_event_row, this, false)
    row.findViewById<ImageView>(R.id.icon).setImageResource(icon)
    row.findViewById<TextView>(R.id.title).text = title
    row.findViewById<TextView>(R.id.subtitle).apply {
        text = subtitle
        setTextColor(ContextCompat.getColor(context, R.color.text_primary))
        visibility = View.VISIBLE
    }
    row.findViewById<TextView>(R.id.place).apply {
        text = detail
        setCompoundDrawablesRelative(null, null, null, null)
        visibility = if (detail.isEmpty()) View.GONE else View.VISIBLE
    }
    row.findViewById<View>(R.id.chevron).visibility = View.VISIBLE
    row.setSelectableBackground()
    row.setOnClickListener { onClick() }
    addView(row)
}

fun View.setSelectableBackground() {
    val background = TypedValue()
    context.theme.resolveAttribute(android.R.attr.selectableItemBackground, background, true)
    setBackgroundResource(background.resourceId)
}

// Accepts both the labels of the person page and the GEDCOM codes
private fun avatarColor(gender: String) = when (gender) {
    "Homme", "M" -> R.color.avatar_male
    "Femme", "F" -> R.color.avatar_female
    else         -> R.color.avatar_unknown
}

fun initials(name: String): String {
    val words = name.split(Regex("\\s+")).filter { it.isNotEmpty() && it[0].isLetter() }
    return when (words.size) {
        0 -> "?"
        1 -> words[0].take(1).uppercase()
        else -> (words.first().take(1) + words.last().take(1)).uppercase()
    }
}
