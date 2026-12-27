package com.genealogie.webtrees

import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Outline
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.util.LruCache
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import com.google.android.material.appbar.AppBarLayout
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.card.MaterialCardView
import com.google.android.material.imageview.ShapeableImageView
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

class PersonDetailActivity : AppCompatActivity() {

    private class PhotoHolder(val image: ImageView) : RecyclerView.ViewHolder(image) {
        var job: Job? = null
    }

    private lateinit var toolbar: MaterialToolbar
    private lateinit var hero: View
    private lateinit var progressBar: ProgressBar
    private lateinit var textError: TextView
    private lateinit var imagePhoto: ShapeableImageView
    private lateinit var textInitials: TextView
    private lateinit var textName: TextView
    private lateinit var textLifespan: TextView
    private lateinit var chipGender: TextView
    private lateinit var textXref: TextView
    private lateinit var cardEvents: MaterialCardView
    private lateinit var containerEvents: LinearLayout
    private lateinit var cardFamily: MaterialCardView
    private lateinit var containerFamily: LinearLayout
    private lateinit var cardPhotos: MaterialCardView
    private lateinit var textPhotosTitle: TextView
    private lateinit var rowPhotos: LinearLayout
    private lateinit var viewerOverlay: FrameLayout
    private lateinit var api: WebtreesApi
    private lateinit var tree: String
    private lateinit var currentXref: String
    private var personName = ""

    // Back closes the photo viewer before leaving the page
    private val viewerBack = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() = closeViewer()
    }

    private val images = mutableListOf<MediaImage>()
    private val fullImages = object : LruCache<Int, Bitmap>((Runtime.getRuntime().maxMemory() / 8).toInt()) {
        override fun sizeOf(key: Int, value: Bitmap) = value.byteCount
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_person_detail)

        toolbar         = findViewById(R.id.toolbar)
        hero            = findViewById(R.id.hero)
        progressBar     = findViewById(R.id.progressBar)
        textError       = findViewById(R.id.textError)
        imagePhoto      = findViewById(R.id.imagePhoto)
        textInitials    = findViewById(R.id.textInitials)
        textName        = findViewById(R.id.textName)
        textLifespan    = findViewById(R.id.textLifespan)
        chipGender      = findViewById(R.id.chipGender)
        textXref        = findViewById(R.id.textXref)
        cardEvents      = findViewById(R.id.cardEvents)
        containerEvents = findViewById(R.id.containerEvents)
        cardFamily      = findViewById(R.id.cardFamily)
        containerFamily = findViewById(R.id.containerFamily)
        cardPhotos      = findViewById(R.id.cardPhotos)
        textPhotosTitle = findViewById(R.id.textPhotosTitle)
        rowPhotos       = findViewById(R.id.rowPhotos)
        viewerOverlay   = findViewById(R.id.viewerOverlay)
        onBackPressedDispatcher.addCallback(this, viewerBack)

        toolbar.setNavigationOnClickListener { finish() }
        AppNavigation.attach(this, findViewById(R.id.bottomNavigation))
        // Fade the hero out while it collapses; the name moves to the toolbar once it is gone
        findViewById<AppBarLayout>(R.id.appBar).addOnOffsetChangedListener(
            AppBarLayout.OnOffsetChangedListener { bar, offset ->
                val range = bar.totalScrollRange
                if (range == 0) return@OnOffsetChangedListener
                val fraction = -offset / range.toFloat()
                hero.alpha = (1f - fraction * 1.3f).coerceIn(0f, 1f)
                toolbar.title = if (fraction > 0.85f) personName else ""
            }
        )
        imagePhoto.setOnClickListener { openViewer(0) }

        tree        = intent.getStringExtra("tree") ?: return
        currentXref = intent.getStringExtra("xref") ?: return

        val prefs        = PreferencesManager(this)
        val siteUrl      = prefs.getSiteUrl() ?: return
        val clientId     = prefs.getOAuthClientId() ?: return
        val clientSecret = prefs.getOAuthClientSecret() ?: return
        api = WebtreesApi(siteUrl, clientId, clientSecret,
            username = prefs.getUsername() ?: "",
            password = prefs.getPassword() ?: "")

        progressBar.visibility = View.VISIBLE
        lifecycleScope.launch {
            val person = try {
                api.getPersonDetail(tree, currentXref)
            } catch (e: Exception) {
                textError.text = "Impossible de charger la fiche.\n${e.message ?: ""}"
                textError.visibility = View.VISIBLE
                null
            } finally {
                progressBar.visibility = View.GONE
            }
            if (person != null) {
                displayPerson(person)
                loadMedia(person)
            }
        }
    }

    private fun displayPerson(person: Person) {
        personName = person.fullName.ifEmpty { "Nom inconnu" }
        textName.text = personName
        textInitials.text = initials(personName)
        textXref.text = "Réf. ${person.xref} · ${person.tree}"

        val born = GedcomDate.year(person.birthDate)
        val died = GedcomDate.year(person.deathDate)
        val lifespan = when {
            born != null && died != null -> "$born – $died"
            born != null -> "${byGender(person.gender, "Né", "Née", "Né(e)")} en $born"
            died != null -> "† $died"
            else -> null
        }
        if (lifespan != null) {
            textLifespan.text = lifespan
            textLifespan.visibility = View.VISIBLE
        }
        if (person.gender.isNotEmpty()) {
            chipGender.text = "${byGender(person.gender, "♂", "♀", "")}  ${person.gender}"
            chipGender.visibility = View.VISIBLE
        }

        showEvents(person)
        showFamily(person)
    }

    private fun showEvents(person: Person) {
        if (person.birthDate.isNotEmpty() || person.birthPlace.isNotEmpty()) {
            addEvent(R.drawable.ic_birth, "Naissance", person.birthDate, person.birthPlace)
        }
        for (marriage in person.marriages) {
            val spouse = marriage.spouseName.ifEmpty { marriage.spouseXref }
            val title = if (spouse.isNotEmpty()) "Mariage avec $spouse" else "Mariage"
            addEvent(R.drawable.ic_heart, title, marriage.date, marriage.place, marriage.spouseXref)
        }
        if (person.deathDate.isNotEmpty() || person.deathPlace.isNotEmpty()) {
            addEvent(R.drawable.ic_death, "Décès", person.deathDate, person.deathPlace)
        }
        if (containerEvents.childCount > 0) cardEvents.visibility = View.VISIBLE
    }

    private fun addEvent(icon: Int, title: String, date: String, place: String, target: String? = null) {
        val row = layoutInflater.inflate(R.layout.item_event_row, containerEvents, false)
        row.findViewById<ImageView>(R.id.icon).setImageResource(icon)
        row.findViewById<TextView>(R.id.title).text = title
        val formatted = GedcomDate.format(date)
        row.findViewById<TextView>(R.id.subtitle).apply {
            text = formatted
            visibility = if (formatted.isEmpty()) View.GONE else View.VISIBLE
        }
        row.findViewById<TextView>(R.id.place).apply {
            text = place
            visibility = if (place.isEmpty()) View.GONE else View.VISIBLE
        }
        if (!target.isNullOrEmpty() && target != currentXref) {
            row.findViewById<View>(R.id.chevron).visibility = View.VISIBLE
            row.background = selectableBackground()
            row.setOnClickListener { openPerson(target) }
        }
        containerEvents.addView(row)
    }

    private fun showFamily(person: Person) {
        val parents = person.parents.filter { it.xref.isNotEmpty() }
        val spouses = person.marriages
            .filter { it.spouseXref.isNotEmpty() }
            .distinctBy { it.spouseXref }
            .map { PersonRef(it.spouseXref, it.spouseName, it.spouseGender) }
        val children = person.children.filter { it.xref.isNotEmpty() }

        if (parents.isNotEmpty()) {
            addFamilyLabel("Parents")
            parents.forEach { addPersonRow(it, byGender(it.gender, "Père", "Mère", "Parent")) }
        }
        if (spouses.isNotEmpty()) {
            addFamilyLabel(if (spouses.size > 1) "Conjoints" else "Conjoint")
            spouses.forEach { addPersonRow(it, byGender(it.gender, "Époux", "Épouse", "Conjoint")) }
        }
        if (children.isNotEmpty()) {
            addFamilyLabel(if (children.size > 1) "Enfants (${children.size})" else "Enfant")
            children.forEach { addPersonRow(it, byGender(it.gender, "Fils", "Fille", "Enfant")) }
        }
        if (containerFamily.childCount > 0) cardFamily.visibility = View.VISIBLE
    }

    private fun addFamilyLabel(label: String) {
        containerFamily.addView(TextView(this).apply {
            text = label
            textSize = 12f
            isAllCaps = true
            letterSpacing = 0.05f
            setTextColor(ContextCompat.getColor(context, R.color.text_hint))
            setPadding(dp(16), dp(10), dp(16), dp(2))
        })
    }

    private fun addPersonRow(ref: PersonRef, relation: String) {
        val row = layoutInflater.inflate(R.layout.item_person_link, containerFamily, false)
        val display = ref.name.ifEmpty { ref.xref }
        row.findViewById<TextView>(R.id.avatar).apply {
            text = initials(display)
            backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(context,
                when (ref.gender) {
                    "Homme" -> R.color.avatar_male
                    "Femme" -> R.color.avatar_female
                    else    -> R.color.avatar_unknown
                }))
        }
        row.findViewById<TextView>(R.id.name).text = display
        row.findViewById<TextView>(R.id.relation).text = relation
        row.contentDescription = "$relation : $display"
        row.setOnClickListener { openPerson(ref.xref) }
        containerFamily.addView(row)
    }

    private suspend fun loadMedia(person: Person) = coroutineScope {
        val permits = Semaphore(4)
        val jobs = person.mediaXrefs.map { obje ->
            async { permits.withPermit { api.downloadMediaImage(person.tree, obje) } }
        }
        for (job in jobs) {
            val image = job.await() ?: continue
            val index = images.size
            images.add(image)
            if (index == 0) {
                imagePhoto.setImageBitmap(image.thumbnail)
                imagePhoto.visibility = View.VISIBLE
                textInitials.visibility = View.INVISIBLE
            }
            rowPhotos.addView(buildThumbnail(image, index))
            if (images.size > 1) {
                cardPhotos.visibility = View.VISIBLE
                textPhotosTitle.text = "Photos (${images.size})"
            }
        }
    }

    private fun buildThumbnail(image: MediaImage, index: Int): ImageView {
        val size = dp(104)
        val corner = dp(12).toFloat()
        return ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(size, size).apply { marginEnd = dp(10) }
            scaleType = ImageView.ScaleType.CENTER_CROP
            setImageBitmap(image.thumbnail)
            contentDescription = "Photo ${index + 1}"
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, corner)
                }
            }
            clipToOutline = true
            foreground = selectableBackground()
            setOnClickListener { openViewer(index) }
        }
    }

    private fun closeViewer() {
        viewerOverlay.visibility = View.GONE
        viewerOverlay.removeAllViews()
        viewerBack.isEnabled = false
    }

    private fun openViewer(start: Int) {
        if (images.isEmpty()) return
        val items = images.toList()

        val counter = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 14f
            setPadding(dp(16), dp(16), dp(16), dp(16))
            text = "${start + 1} / ${items.size}"
            visibility = if (items.size > 1) View.VISIBLE else View.GONE
        }
        val close = TextView(this).apply {
            text = "✕"
            setTextColor(Color.WHITE)
            textSize = 22f
            setPadding(dp(16), dp(8), dp(16), dp(8))
            contentDescription = "Fermer"
            background = selectableBackground()
            setOnClickListener { closeViewer() }
        }
        val pager = ViewPager2(this).apply {
            adapter = PhotoPagerAdapter(items) { closeViewer() }
            registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
                override fun onPageSelected(position: Int) {
                    counter.text = "${position + 1} / ${items.size}"
                }
            })
        }
        val wrap = ViewGroup.LayoutParams.WRAP_CONTENT
        val match = ViewGroup.LayoutParams.MATCH_PARENT
        viewerOverlay.removeAllViews()
        viewerOverlay.addView(pager, FrameLayout.LayoutParams(match, match))
        viewerOverlay.addView(counter, FrameLayout.LayoutParams(wrap, wrap, Gravity.TOP or Gravity.CENTER_HORIZONTAL))
        viewerOverlay.addView(close, FrameLayout.LayoutParams(wrap, wrap, Gravity.TOP or Gravity.END))
        pager.setCurrentItem(start, false)
        viewerOverlay.visibility = View.VISIBLE
        viewerBack.isEnabled = true
    }

    private inner class PhotoPagerAdapter(
        private val items: List<MediaImage>,
        private val onTap: () -> Unit
    ) : RecyclerView.Adapter<PhotoHolder>() {

        private val maxSize = maxOf(resources.displayMetrics.widthPixels, resources.displayMetrics.heightPixels)
            .coerceAtMost(2560)

        override fun getItemCount() = items.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = PhotoHolder(
            ImageView(parent.context).apply {
                layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                scaleType = ImageView.ScaleType.FIT_CENTER
                setOnClickListener { onTap() }
            }
        )

        // Shows the thumbnail at once, then swaps in the full-size file
        override fun onBindViewHolder(holder: PhotoHolder, position: Int) {
            holder.job?.cancel()
            holder.image.tag = position
            val item = items[position]
            val cached = fullImages.get(position)
            holder.image.setImageBitmap(cached ?: item.thumbnail)
            val url = item.fullUrl
            if (cached != null || url == null) return
            holder.job = lifecycleScope.launch {
                val full = api.downloadFullImage(url, maxSize) ?: return@launch
                fullImages.put(position, full)
                if (holder.image.tag == position) holder.image.setImageBitmap(full)
            }
        }
    }

    private fun openPerson(xref: String) {
        if (xref == currentXref) return
        startActivity(Intent(this, PersonDetailActivity::class.java)
            .putExtra("tree", tree)
            .putExtra("xref", xref)
            .putExtra(AppNavigation.EXTRA_TAB, AppNavigation.currentTab(this)))
    }

    private fun byGender(gender: String, male: String, female: String, other: String) = when (gender) {
        "Homme" -> male
        "Femme" -> female
        else    -> other
    }

    private fun initials(name: String): String {
        val words = name.split(Regex("\\s+")).filter { it.isNotEmpty() && it[0].isLetter() }
        return when (words.size) {
            0 -> "?"
            1 -> words[0].take(1).uppercase()
            else -> (words.first().take(1) + words.last().take(1)).uppercase()
        }
    }

    private fun selectableBackground(): Drawable? {
        val value = TypedValue()
        theme.resolveAttribute(android.R.attr.selectableItemBackground, value, true)
        return ContextCompat.getDrawable(this, value.resourceId)
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
}
