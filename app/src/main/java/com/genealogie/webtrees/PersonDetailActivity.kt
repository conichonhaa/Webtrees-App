package com.genealogie.webtrees

import android.app.Dialog
import android.content.Intent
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
import androidx.appcompat.app.AppCompatActivity
import androidx.cardview.widget.CardView
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import com.google.android.material.appbar.MaterialToolbar
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

class PersonDetailActivity : AppCompatActivity() {

    private class CardLine(val text: String, val xref: String? = null)

    private class PhotoHolder(val image: ImageView) : RecyclerView.ViewHolder(image) {
        var job: Job? = null
    }

    private lateinit var progressBar: ProgressBar
    private lateinit var imagePhoto: ImageView
    private lateinit var textName: TextView
    private lateinit var textGender: TextView
    private lateinit var textBirth: TextView
    private lateinit var textDeath: TextView
    private lateinit var textXref: TextView
    private lateinit var containerMarriages: LinearLayout
    private lateinit var containerParents: LinearLayout
    private lateinit var containerChildren: LinearLayout
    private lateinit var cardPhotos: CardView
    private lateinit var textPhotosTitle: TextView
    private lateinit var rowPhotos: LinearLayout
    private lateinit var prefsManager: PreferencesManager
    private lateinit var api: WebtreesApi
    private lateinit var tree: String
    private lateinit var currentXref: String

    private val images = mutableListOf<MediaImage>()
    private val fullImages = object : LruCache<Int, Bitmap>((Runtime.getRuntime().maxMemory() / 8).toInt()) {
        override fun sizeOf(key: Int, value: Bitmap) = value.byteCount
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_person_detail)

        val toolbar = findViewById<MaterialToolbar>(R.id.toolbar)
        setSupportActionBar(toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        toolbar.setNavigationOnClickListener { finish() }

        progressBar         = findViewById(R.id.progressBar)
        imagePhoto          = findViewById(R.id.imagePhoto)
        textName            = findViewById(R.id.textName)
        textGender          = findViewById(R.id.textGender)
        textBirth           = findViewById(R.id.textBirth)
        textDeath           = findViewById(R.id.textDeath)
        textXref            = findViewById(R.id.textXref)
        containerMarriages  = findViewById(R.id.containerMarriages)
        containerParents    = findViewById(R.id.containerParents)
        containerChildren   = findViewById(R.id.containerChildren)
        cardPhotos          = findViewById(R.id.cardPhotos)
        textPhotosTitle     = findViewById(R.id.textPhotosTitle)
        rowPhotos           = findViewById(R.id.rowPhotos)

        tree        = intent.getStringExtra("tree") ?: return
        currentXref = intent.getStringExtra("xref") ?: return

        prefsManager = PreferencesManager(this)
        val siteUrl      = prefsManager.getSiteUrl() ?: return
        val clientId     = prefsManager.getOAuthClientId() ?: return
        val clientSecret = prefsManager.getOAuthClientSecret() ?: return
        api = WebtreesApi(siteUrl, clientId, clientSecret,
            username = prefsManager.getUsername() ?: "",
            password = prefsManager.getPassword() ?: "")

        imagePhoto.setOnClickListener { openViewer(0) }

        progressBar.visibility = View.VISIBLE
        lifecycleScope.launch {
            val person = try {
                api.getPersonDetail(tree, currentXref)
            } catch (e: Exception) {
                textName.text = "Erreur : ${e.message}"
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
            }
            rowPhotos.addView(buildThumbnail(image, index))
            if (images.size > 1) {
                cardPhotos.visibility = View.VISIBLE
                textPhotosTitle.text = "Photos (${images.size})"
            }
        }
    }

    private fun buildThumbnail(image: MediaImage, index: Int): ImageView {
        val size = dp(96)
        val corner = dp(6).toFloat()
        return ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(size, size).apply { marginEnd = dp(8) }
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

    private fun openViewer(start: Int) {
        if (images.isEmpty()) return
        val items = images.toList()
        val dialog = Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen)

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
            setOnClickListener { dialog.dismiss() }
        }
        val pager = ViewPager2(this).apply {
            adapter = PhotoPagerAdapter(items) { dialog.dismiss() }
            registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
                override fun onPageSelected(position: Int) {
                    counter.text = "${position + 1} / ${items.size}"
                }
            })
        }
        val wrap = ViewGroup.LayoutParams.WRAP_CONTENT
        val match = ViewGroup.LayoutParams.MATCH_PARENT
        val root = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            addView(pager, FrameLayout.LayoutParams(match, match))
            addView(counter, FrameLayout.LayoutParams(wrap, wrap, Gravity.TOP or Gravity.CENTER_HORIZONTAL))
            addView(close, FrameLayout.LayoutParams(wrap, wrap, Gravity.TOP or Gravity.END))
        }
        dialog.setContentView(root)
        pager.setCurrentItem(start, false)
        dialog.show()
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
            .putExtra("xref", xref))
    }

    private fun displayPerson(person: Person) {
        supportActionBar?.title = person.fullName.ifEmpty { person.xref }
        textName.text   = person.fullName.ifEmpty { "Nom inconnu" }
        textGender.text = person.gender.ifEmpty { "Non renseigné" }
        textXref.text   = "${person.xref} — ${person.tree}"

        textBirth.text = buildString {
            if (person.birthDate.isNotEmpty())  append(person.birthDate)
            if (person.birthPlace.isNotEmpty()) append(" à ${person.birthPlace}")
        }.ifEmpty { "Non renseigné" }

        textDeath.text = buildString {
            if (person.deathDate.isNotEmpty())  append(person.deathDate)
            if (person.deathPlace.isNotEmpty()) append(" à ${person.deathPlace}")
        }.ifEmpty { "Non renseigné" }

        if (person.marriages.isNotEmpty()) {
            containerMarriages.visibility = View.VISIBLE
            for (marriage in person.marriages) {
                containerMarriages.addView(buildSectionCard(
                    title = "Mariage",
                    lines = buildList {
                        add(CardLine("Conjoint : ${marriage.spouseName.ifEmpty { marriage.spouseXref }}", marriage.spouseXref))
                        if (marriage.date.isNotEmpty())  add(CardLine("Date : ${marriage.date}"))
                        if (marriage.place.isNotEmpty()) add(CardLine("Lieu : ${marriage.place}"))
                    }
                ))
            }
        }

        if (person.parents.isNotEmpty()) {
            containerParents.visibility = View.VISIBLE
            containerParents.addView(buildSectionCard(
                title = "Parents",
                lines = person.parents.map { CardLine(it.name.ifEmpty { it.xref }, it.xref) }
            ))
        }

        if (person.children.isNotEmpty()) {
            containerChildren.visibility = View.VISIBLE
            containerChildren.addView(buildSectionCard(
                title = "Enfants (${person.children.size})",
                lines = person.children.map { CardLine(it.name.ifEmpty { it.xref }, it.xref) }
            ))
        }
    }

    private fun buildSectionCard(title: String, lines: List<CardLine>): CardView {
        val dp8  = dp(8)
        val dp16 = dp(16)

        val innerLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp16, dp16, dp16, dp16)
        }

        innerLayout.addView(TextView(this).apply {
            text = title.uppercase()
            textSize = 12f
            setTextColor(Color.GRAY)
            setPadding(0, 0, 0, dp8)
        })

        for (line in lines) {
            val target = line.xref?.takeIf { it.isNotEmpty() }
            innerLayout.addView(TextView(this).apply {
                textSize = 16f
                if (target != null) {
                    text = "${line.text}  ›"
                    setTextColor(ContextCompat.getColor(context, R.color.purple_500))
                    minHeight = dp(40)
                    gravity = Gravity.CENTER_VERTICAL
                    background = selectableBackground()
                    setOnClickListener { openPerson(target) }
                } else {
                    text = line.text
                    setTextColor(Color.BLACK)
                    setPadding(0, 0, 0, dp8 / 2)
                }
            })
        }

        val params = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { setMargins(0, 0, 0, dp(12)) }

        return CardView(this).apply {
            radius = dp8.toFloat()
            cardElevation = dp8 * 0.375f
            layoutParams = params
            addView(innerLayout)
        }
    }

    private fun selectableBackground(): Drawable? {
        val value = TypedValue()
        theme.resolveAttribute(android.R.attr.selectableItemBackground, value, true)
        return ContextCompat.getDrawable(this, value.resourceId)
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
}
