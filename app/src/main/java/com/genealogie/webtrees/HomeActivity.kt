package com.genealogie.webtrees

import android.content.Intent
import android.os.Bundle
import android.util.Log
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.material.appbar.MaterialToolbar
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Calendar

class HomeActivity : AppCompatActivity() {

    private lateinit var prefs: PreferencesManager
    private lateinit var toolbar: MaterialToolbar
    private lateinit var searchInput: EditText
    private lateinit var progressBar: View
    private lateinit var textMessage: TextView
    private var loading: Job? = null
    private var shown = ""

    private val tree: String get() = prefs.getDefaultTree().orEmpty()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = PreferencesManager(this)
        if (!prefs.isSetupCompleted()) {
            startActivity(Intent(this, SetupActivity::class.java))
            finish()
            return
        }
        setContentView(R.layout.activity_home)

        toolbar     = findViewById(R.id.toolbar)
        searchInput = findViewById(R.id.searchInput)
        progressBar = findViewById(R.id.progressBar)
        textMessage = findViewById(R.id.textMessage)

        toolbar.setOnClickListener { chooseTree() }
        toolbar.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                R.id.action_refresh     -> load(refresh = true)
                R.id.action_change_tree -> chooseTree()
                R.id.action_settings    -> AppNavigation.openWeb(this, AppNavigation.SECTION_SETTINGS)
            }
            true
        }
        AppNavigation.attach(this, findViewById(R.id.bottomNavigation), R.id.nav_home)
        findViewById<View>(R.id.buttonSite).setOnClickListener {
            AppNavigation.openWeb(this, AppNavigation.SECTION_SITE)
        }
        searchInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) search()
            actionId == EditorInfo.IME_ACTION_SEARCH
        }
    }

    // The tree, the credentials or the day may have changed while another screen was in front
    override fun onResume() {
        super.onResume()
        if (isFinishing) return
        showRecentPersons()
        if (shown != contentKey()) load(refresh = false)
    }

    private fun contentKey(): String {
        val today = Calendar.getInstance()
        return listOf(prefs.getSiteUrl(), prefs.getOAuthClientId(), prefs.getOAuthClientSecret(), tree,
            today.get(Calendar.YEAR), today.get(Calendar.DAY_OF_YEAR)).joinToString("|")
    }

    private fun search() {
        val query = searchInput.text.toString().trim()
        if (query.isEmpty()) return
        searchInput.text.clear()
        searchInput.clearFocus()
        startActivity(Intent(this, IndividualsActivity::class.java)
            .putExtra(IndividualsActivity.EXTRA_QUERY, query))
    }

    private fun load(refresh: Boolean) {
        loading?.cancel()
        shown = contentKey()
        showTitle()
        for (id in listOf(R.id.cardEvents, R.id.cardModified, R.id.cardPhoto)) {
            findViewById<View>(id).visibility = View.GONE
        }
        textMessage.visibility = View.GONE

        val api = WebtreesApi.from(prefs)
        if (api == null) {
            progressBar.visibility = View.GONE
            showMessage("Ajoutez vos identifiants API pour voir les anniversaires, les fiches et les photos.\nAppuyez ici.") {
                AppNavigation.openWeb(this, AppNavigation.SECTION_API)
            }
            return
        }
        progressBar.visibility = View.VISIBLE
        loading = lifecycleScope.launch {
            try {
                // Right after the setup the real tree is only known once the list is read
                if (tree.isEmpty() || tree == PreferencesManager.PLACEHOLDER_TREE) refreshTrees(api)
                else launch { refreshTrees(api) }
                val name = tree
                val overview = api.getTreeData(name, refresh).overview
                showEvents(overview.events)
                showModified(overview.modified)
                progressBar.visibility = View.GONE
                showPhoto(api, name, overview.media)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                showMessage("Impossible de lire l'arbre : ${e.message}\nAppuyez ici pour réessayer.") { load(refresh = false) }
            } finally {
                if (isActive) progressBar.visibility = View.GONE
            }
        }
    }

    private suspend fun refreshTrees(api: WebtreesApi) {
        try {
            val trees = api.getTrees()
            if (trees.isEmpty()) return
            prefs.saveCachedTrees(trees)
            if (tree.isEmpty() || tree == PreferencesManager.PLACEHOLDER_TREE) {
                if (trees.none { it.name == tree }) prefs.saveDefaultTree(trees.first().name)
                shown = contentKey()
                showRecentPersons()
            }
            showTitle()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("HomeActivity", "Could not refresh trees: ${e.message}")
        }
    }

    private fun showTitle() {
        val title = prefs.getCachedTrees().find { it.name == tree }?.title ?: tree
        toolbar.title = "$title ▼"
    }

    private fun chooseTree() {
        val trees = prefs.getCachedTrees()
        if (trees.isEmpty()) return
        AlertDialog.Builder(this)
            .setTitle("Choisir un arbre généalogique")
            .setSingleChoiceItems(trees.map { it.title }.toTypedArray(), trees.indexOfFirst { it.name == tree }) { dialog, which ->
                dialog.dismiss()
                if (trees[which].name != tree) {
                    prefs.saveDefaultTree(trees[which].name)
                    showRecentPersons()
                    load(refresh = false)
                }
            }
            .setNegativeButton("Annuler", null)
            .show()
    }

    private fun showMessage(message: String, onClick: () -> Unit) {
        textMessage.text = message
        textMessage.setOnClickListener { onClick() }
        textMessage.visibility = View.VISIBLE
    }

    private fun showEvents(events: List<TreeEvent>) {
        val now = Calendar.getInstance()
        val next = Anniversaries.next(events, now.get(Calendar.YEAR), now.get(Calendar.MONTH) + 1, now.get(Calendar.DAY_OF_MONTH))
        val today = next.filter { it.daysUntil == 0 }
        val container = findViewById<LinearLayout>(R.id.containerEvents)
        container.removeAllViews()
        findViewById<TextView>(R.id.textEventsTitle).text = if (today.isEmpty()) "Prochains anniversaires" else "Ce jour-là"
        for (anniversary in today.ifEmpty { next.take(3) }) {
            val event = anniversary.event
            val icon = when (event.type) {
                EventType.BIRTH    -> R.drawable.ic_birth
                EventType.MARRIAGE -> R.drawable.ic_heart
                EventType.DEATH    -> R.drawable.ic_death
            }
            val date = GedcomDate.format(event.date)
            container.addRecordRow(
                icon,
                event.people.joinToString(" + ") { it.name },
                Anniversaries.sentence(anniversary),
                if (anniversary.daysUntil == 0) date else "${Anniversaries.delay(anniversary.daysUntil)} · $date"
            ) { openPerson(event.people.first().xref) }
        }
        showCard(R.id.cardEvents, next.isNotEmpty())
    }

    private fun showRecentPersons() {
        val persons = prefs.getRecentPersons(tree).take(5)
        val container = findViewById<LinearLayout>(R.id.containerRecent)
        container.removeAllViews()
        for (person in persons) {
            container.addPersonRow(person.name, person.lifespan, person.gender) { openPerson(person.xref) }
        }
        showCard(R.id.cardRecent, persons.isNotEmpty())
    }

    private fun showModified(modified: List<ModifiedPerson>) {
        val container = findViewById<LinearLayout>(R.id.containerModified)
        container.removeAllViews()
        for ((person, date) in modified) {
            container.addPersonRow(person.name, "Modifiée le ${GedcomDate.format(date)}", person.sex) { openPerson(person.xref) }
        }
        showCard(R.id.cardModified, modified.isNotEmpty())
    }

    // Some media are not images or cannot be opened, so a few are tried
    private suspend fun showPhoto(api: WebtreesApi, treeName: String, media: List<PersonMedia>) {
        for ((person, xrefs) in media.shuffled().take(4)) {
            val image = api.downloadMediaImage(treeName, xrefs.random()) ?: continue
            val photo = image.fullUrl?.let { api.downloadFullImage(it, 1200) } ?: image.thumbnail
            findViewById<ImageView>(R.id.imagePhoto).apply {
                setImageBitmap(photo)
                contentDescription = "Photo de ${person.name}"
            }
            findViewById<TextView>(R.id.textPhotoName).text = person.name
            findViewById<View>(R.id.cardPhoto).setOnClickListener { openPerson(person.xref) }
            showCard(R.id.cardPhoto, true)
            return
        }
    }

    private fun showCard(id: Int, visible: Boolean) {
        findViewById<View>(id).visibility = if (visible) View.VISIBLE else View.GONE
    }

    private fun openPerson(xref: String) = AppNavigation.openPerson(this, tree, xref, R.id.nav_home)
}
