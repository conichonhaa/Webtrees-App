package com.genealogie.webtrees

import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.appbar.MaterialToolbar
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.text.NumberFormat
import java.util.Locale

class StatisticsActivity : AppCompatActivity() {

    private lateinit var api: WebtreesApi
    private lateinit var tree: String
    private lateinit var content: View
    private lateinit var progressBar: ProgressBar
    private lateinit var textMessage: TextView
    private var loading: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_statistics)

        content     = findViewById(R.id.content)
        progressBar = findViewById(R.id.progressBar)
        textMessage = findViewById(R.id.textMessage)

        val toolbar = findViewById<MaterialToolbar>(R.id.toolbar)
        toolbar.setNavigationOnClickListener { finish() }
        AppNavigation.attach(this, findViewById(R.id.bottomNavigation), R.id.nav_stats)

        val prefs = PreferencesManager(this)
        val siteUrl = prefs.getSiteUrl()
        val clientId = prefs.getOAuthClientId()
        val clientSecret = prefs.getOAuthClientSecret()
        val defaultTree = prefs.getDefaultTree()
        if (siteUrl.isNullOrEmpty() || clientId.isNullOrEmpty() || clientSecret.isNullOrEmpty() || defaultTree.isNullOrEmpty()) {
            showMessage("Configurez le site, l'arbre et les identifiants API pour voir les statistiques")
            return
        }
        api = WebtreesApi(siteUrl, clientId, clientSecret)
        tree = defaultTree

        toolbar.setOnMenuItemClickListener { item ->
            if (item.itemId == R.id.action_refresh) load(refresh = true)
            item.itemId == R.id.action_refresh
        }
        load(refresh = false)
    }

    private fun load(refresh: Boolean) {
        if (loading?.isActive == true) return
        progressBar.visibility = View.VISIBLE
        showMessage("Lecture de l'arbre…")
        loading = lifecycleScope.launch {
            try {
                val stats = api.getTreeStatistics(tree, refresh)
                if (stats.individuals == 0) {
                    content.visibility = View.GONE
                    showMessage("Aucun individu visible dans cet arbre")
                } else {
                    textMessage.visibility = View.GONE
                    show(stats)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                showMessage("Impossible de charger les statistiques : ${e.message}")
            } finally {
                progressBar.visibility = View.GONE
            }
        }
    }

    private fun showMessage(message: String) {
        textMessage.text = message
        textMessage.visibility = View.VISIBLE
    }

    private fun show(stats: TreeStats) {
        setText(R.id.textIndividuals, number(stats.individuals))
        findViewById<TextView>(R.id.textUpdated).apply {
            text = "Mis à jour le ${GedcomDate.format(stats.lastUpdated ?: "")}"
            visibility = if (stats.lastUpdated == null) View.GONE else View.VISIBLE
        }

        setText(R.id.valueFamilies, number(stats.families))
        setText(R.id.valueSurnames, number(stats.surnames))
        setText(R.id.valueEvents, number(stats.events))
        setText(R.id.valueMedia, number(stats.media))
        setText(R.id.valueSources, stats.sources?.let(::number) ?: "–")
        setText(R.id.valueRepositories, stats.repositories?.let(::number) ?: "–")

        showGenders(stats)
        showRecords(stats)
        showAverages(stats)
        showSurnames(stats.topSurnames)
        content.visibility = View.VISIBLE
    }

    private fun showGenders(stats: TreeStats) {
        val genders = listOf(
            Triple("Hommes", stats.males, R.color.avatar_male),
            Triple("Femmes", stats.females, R.color.avatar_female),
            Triple("Non précisé", stats.unknownSex, R.color.avatar_unknown)
        ).filter { it.second > 0 }

        val bar = findViewById<LinearLayout>(R.id.genderBar)
        val container = emptied(R.id.containerGender)
        bar.removeAllViews()
        genders.forEachIndexed { index, (label, count, colorRes) ->
            val color = ContextCompat.getColor(this, colorRes)
            val segment = View(this).apply {
                background = roundedRect(color, left = index == 0, right = index == genders.lastIndex)
            }
            // At least 1 % wide, so that a single person is still visible
            val weight = maxOf(count.toFloat(), stats.individuals * 0.01f)
            bar.addView(segment, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, weight).apply {
                if (index > 0) marginStart = dp(2)
            })
            val percent = String.format(Locale.FRANCE, "%.1f %%", count * 100.0 / stats.individuals)
            addRow(container, label, number(count), percent, color)
        }
    }

    private fun showRecords(stats: TreeStats) {
        val container = emptied(R.id.containerRecords)
        fun add(icon: Int, title: String, person: StatPerson?, detail: (StatPerson) -> String) {
            if (person != null) addRecord(container, icon, title, person.name, detail(person), person.xref)
        }
        fun withAge(date: String, age: Int?) =
            listOfNotNull(GedcomDate.format(date), age?.let(::years)).joinToString(" · ")

        add(R.drawable.ic_birth, "Première naissance", stats.firstBirth) { GedcomDate.format(it.birth) }
        add(R.drawable.ic_birth, "Dernière naissance", stats.lastBirth) { GedcomDate.format(it.birth) }
        add(R.drawable.ic_death, "Premier décès", stats.firstDeath) { withAge(it.death, it.age) }
        add(R.drawable.ic_death, "Dernier décès", stats.lastDeath) { withAge(it.death, it.age) }
        add(R.drawable.ic_event, "Plus longue vie", stats.longestLived) {
            "${years(it.age ?: 0)} · ${GedcomDate.format(it.birth)} – ${GedcomDate.format(it.death)}"
        }
        stats.largestFamily?.takeIf { it.partners.isNotEmpty() }?.let { family ->
            val children = if (family.children > 1) "${family.children} enfants" else "1 enfant"
            val marriage = GedcomDate.format(family.marriage)
            addRecord(
                container, R.drawable.ic_family, "Famille la plus nombreuse",
                family.partners.joinToString(" + ") { it.name },
                if (marriage.isEmpty()) children else "$children · mariage : $marriage",
                family.partners.first().xref
            )
        }
    }

    private fun showAverages(stats: TreeStats) {
        val container = emptied(R.id.containerAverages)
        stats.averageAge?.let { addRow(container, "Âge moyen au décès", years(it)) }
        stats.averageAgeMale?.let { addRow(container, "Âge moyen des hommes", years(it)) }
        stats.averageAgeFemale?.let { addRow(container, "Âge moyen des femmes", years(it)) }
        addRow(container, "Enfants par famille", String.format(Locale.FRANCE, "%.1f", stats.averageChildren))
    }

    private fun showSurnames(surnames: List<Pair<String, Int>>) {
        val container = emptied(R.id.containerSurnames)
        val max = surnames.maxOfOrNull { it.second } ?: return
        val color = ContextCompat.getColor(this, R.color.purple_500)
        for ((name, count) in surnames) {
            val row = layoutInflater.inflate(R.layout.item_surname_bar, container, false)
            row.findViewById<TextView>(R.id.name).text = name
            row.findViewById<TextView>(R.id.count).text = number(count)
            row.findViewById<View>(R.id.bar).apply {
                background = roundedRect(color, left = false, right = true)
                setWeight(this, count.toFloat())
            }
            setWeight(row.findViewById(R.id.spacer), (max - count).toFloat())
            container.addView(row)
        }
    }

    private fun addRow(container: LinearLayout, label: String, value: String, detail: String = "", dotColor: Int? = null) {
        val row = layoutInflater.inflate(R.layout.item_stat_row, container, false)
        row.findViewById<TextView>(R.id.label).text = label
        row.findViewById<TextView>(R.id.value).text = value
        if (detail.isNotEmpty()) row.findViewById<TextView>(R.id.detail).apply {
            text = detail
            visibility = View.VISIBLE
        }
        if (dotColor != null) row.findViewById<View>(R.id.dot).apply {
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(dotColor) }
            visibility = View.VISIBLE
        }
        container.addView(row)
    }

    private fun addRecord(container: LinearLayout, icon: Int, title: String, name: String, detail: String, xref: String) {
        val row = layoutInflater.inflate(R.layout.item_event_row, container, false)
        row.findViewById<ImageView>(R.id.icon).setImageResource(icon)
        row.findViewById<TextView>(R.id.title).text = title
        row.findViewById<TextView>(R.id.subtitle).apply {
            text = name
            setTextColor(ContextCompat.getColor(context, R.color.text_primary))
            visibility = View.VISIBLE
        }
        row.findViewById<TextView>(R.id.place).apply {
            text = detail
            setCompoundDrawablesRelative(null, null, null, null)
            visibility = if (detail.isEmpty()) View.GONE else View.VISIBLE
        }
        row.findViewById<View>(R.id.chevron).visibility = View.VISIBLE
        val background = TypedValue()
        theme.resolveAttribute(android.R.attr.selectableItemBackground, background, true)
        row.setBackgroundResource(background.resourceId)
        row.setOnClickListener {
            startActivity(Intent(this, PersonDetailActivity::class.java)
                .putExtra("tree", tree)
                .putExtra("xref", xref)
                .putExtra(AppNavigation.EXTRA_TAB, R.id.nav_stats))
        }
        container.addView(row)
    }

    private fun emptied(id: Int) = findViewById<LinearLayout>(id).apply { removeAllViews() }

    private fun setText(id: Int, value: String) { findViewById<TextView>(id).text = value }

    private fun setWeight(view: View, value: Float) {
        view.layoutParams = (view.layoutParams as LinearLayout.LayoutParams).apply { weight = value }
    }

    private fun roundedRect(color: Int, left: Boolean, right: Boolean) = GradientDrawable().apply {
        val l = if (left) dp(4).toFloat() else 0f
        val r = if (right) dp(4).toFloat() else 0f
        cornerRadii = floatArrayOf(l, l, r, r, r, r, l, l)
        setColor(color)
    }

    private fun number(value: Int): String = NumberFormat.getIntegerInstance(Locale.FRANCE).format(value)

    private fun years(age: Int) = if (age > 1) "$age ans" else "$age an"

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
}
