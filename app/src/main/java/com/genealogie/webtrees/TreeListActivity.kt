package com.genealogie.webtrees

import android.graphics.Bitmap
import android.os.Bundle
import android.util.LruCache
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.appbar.MaterialToolbar
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.text.NumberFormat
import java.util.Locale

// Shows one page of TreeContents: a list, or the details of one of its items
class TreeListActivity : AppCompatActivity() {

    private companion object {
        const val COLUMNS = 3 // of the photo grid

        // A null image is a media without a picture (PDF, sound...)
        class LoadedMedia(val image: MediaImage?)

        // Shared, so that a photo of the grid shows at once on its own page
        val mediaCache = object : LruCache<String, LoadedMedia>((Runtime.getRuntime().maxMemory() / 8).toInt()) {
            override fun sizeOf(key: String, value: LoadedMedia) = value.image?.thumbnail?.byteCount ?: 1
        }
    }

    private lateinit var api: WebtreesApi
    private lateinit var tree: String
    private lateinit var account: String
    private lateinit var textMessage: TextView
    private val permits = Semaphore(4)
    private var fullImage: Bitmap? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_tree_list)
        textMessage = findViewById(R.id.textMessage)
        val progressBar = findViewById<View>(R.id.progressBar)
        val toolbar = findViewById<MaterialToolbar>(R.id.toolbar)
        toolbar.setNavigationOnClickListener { finish() }
        AppNavigation.attach(this, findViewById(R.id.bottomNavigation))

        val prefs = PreferencesManager(this)
        val configuredApi = WebtreesApi.from(prefs)
        val page = intent.getStringExtra("page")
        val treeName = intent.getStringExtra("tree")
        if (configuredApi == null || page == null || treeName == null) {
            finish()
            return
        }
        api = configuredApi
        tree = treeName
        account = "${prefs.getSiteUrl()}|${prefs.getUsername()}"

        lifecycleScope.launch {
            try {
                val contents = api.getTreeData(tree).contents
                val content = withContext(Dispatchers.Default) { contents.page(page) }
                if (content == null) {
                    showMessage("Cet élément n'est plus dans l'arbre")
                } else {
                    toolbar.title = content.title
                    toolbar.subtitle = content.subtitle
                    show(content.rows)
                    if (content.rows.isEmpty()) showMessage("Aucun détail enregistré dans l'arbre")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                showMessage("Impossible de charger la liste : ${e.message}")
            } finally {
                progressBar.visibility = View.GONE
            }
        }
    }

    private fun showMessage(message: String) {
        textMessage.text = message
        textMessage.visibility = View.VISIBLE
    }

    private fun show(rows: List<ListRow>) {
        findViewById<RecyclerView>(R.id.recyclerView).apply {
            layoutManager = GridLayoutManager(context, COLUMNS).apply {
                spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
                    override fun getSpanSize(position: Int) = if (rows[position].kind == RowKind.MEDIA) 1 else COLUMNS
                }
            }
            adapter = RowAdapter(rows)
        }
    }

    private suspend fun loadMedia(id: String): Result<MediaImage?> {
        val key = "$account|$tree|$id"
        mediaCache.get(key)?.let { return Result.success(it.image) }
        return permits.withPermit { api.downloadMediaImage(tree, id) }
            .onSuccess { mediaCache.put(key, LoadedMedia(it)) }
    }

    private class RowHolder(view: View) : RecyclerView.ViewHolder(view) {
        var job: Job? = null
    }

    private inner class RowAdapter(private val rows: List<ListRow>) : RecyclerView.Adapter<RowHolder>() {

        override fun getItemCount() = rows.size

        override fun getItemViewType(position: Int) = when (rows[position].kind) {
            RowKind.HEADER -> R.layout.item_list_header
            RowKind.PERSON -> R.layout.item_person_link
            RowKind.RECORD -> R.layout.item_event_row
            RowKind.MEDIA  -> R.layout.item_media_tile
            RowKind.PHOTO  -> R.layout.item_photo
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            RowHolder(layoutInflater.inflate(viewType, parent, false))

        override fun onViewRecycled(holder: RowHolder) {
            holder.job?.cancel()
        }

        override fun onBindViewHolder(holder: RowHolder, position: Int) {
            holder.job?.cancel()
            val row = rows[position]
            val view = holder.itemView
            when (row.kind) {
                RowKind.HEADER -> (view as TextView).text = row.title
                RowKind.PERSON -> view.bindPersonRow(row.title, row.detail, row.sex)
                RowKind.RECORD -> bindRecord(view, row)
                RowKind.MEDIA  -> bindMedia(holder, row)
                RowKind.PHOTO  -> bindPhoto(holder, row.target)
            }
            if (row.target.isNotEmpty() && row.kind != RowKind.PHOTO) {
                view.setOnClickListener { AppNavigation.openTreePage(this@TreeListActivity, tree, row.target) }
            } else {
                view.setOnClickListener(null)
                view.isClickable = false
            }
        }
    }

    private fun bindRecord(view: View, row: ListRow) {
        view.findViewById<ImageView>(R.id.icon).setImageResource(iconOf(row.icon))
        view.findViewById<TextView>(R.id.title).text = row.title
        view.findViewById<TextView>(R.id.subtitle).showText(row.detail)
        view.findViewById<TextView>(R.id.count)
            .showText(row.count?.let { NumberFormat.getIntegerInstance(Locale.FRANCE).format(it) }.orEmpty())
        val opens = row.target.isNotEmpty()
        view.findViewById<View>(R.id.chevron).visibility = if (opens) View.VISIBLE else View.GONE
        if (opens) view.setSelectableBackground() else view.background = null
    }

    private fun bindMedia(holder: RowHolder, row: ListRow) {
        val view = holder.itemView
        val image = view.findViewById<ImageView>(R.id.image)
        view.findViewById<TextView>(R.id.title).showText(row.title)
        view.contentDescription = "Média ${row.title}"
        showIcon(image, R.drawable.ic_photos)
        holder.job = lifecycleScope.launch {
            val result = loadMedia(row.target.substringAfter(":"))
            val media = result.getOrNull()
            if (media != null) {
                image.scaleType = ImageView.ScaleType.CENTER_CROP
                image.imageTintList = null
                image.setImageBitmap(media.thumbnail)
            } else if (result.isSuccess) {
                showIcon(image, R.drawable.ic_document)
            }
        }
    }

    private fun showIcon(image: ImageView, icon: Int) {
        image.scaleType = ImageView.ScaleType.CENTER
        image.imageTintList = ContextCompat.getColorStateList(this, R.color.text_hint)
        image.setImageResource(icon)
    }

    // Shows the thumbnail first, then the full-size file
    private fun bindPhoto(holder: RowHolder, id: String) {
        val image = holder.itemView.findViewById<ImageView>(R.id.image)
        val status = holder.itemView.findViewById<TextView>(R.id.title)
        status.showText(if (fullImage == null) "Chargement…" else "")
        image.setImageBitmap(fullImage)
        if (fullImage != null) return
        holder.job = lifecycleScope.launch {
            val result = loadMedia(id)
            val media = result.getOrNull()
            if (media == null) {
                status.showText(if (result.isSuccess) "Ce média n'est pas une image" else "Impossible de charger cette image")
                return@launch
            }
            status.showText("")
            image.setImageBitmap(media.thumbnail)
            val metrics = resources.displayMetrics
            val maxSize = maxOf(metrics.widthPixels, metrics.heightPixels).coerceAtMost(2560)
            val full = media.fullUrl?.let { api.downloadFullImage(it, maxSize) } ?: return@launch
            fullImage = full
            image.setImageBitmap(full)
        }
    }

    private fun TextView.showText(value: String) {
        text = value
        visibility = if (value.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun iconOf(icon: RowIcon) = when (icon) {
        RowIcon.BIRTH      -> R.drawable.ic_birth
        RowIcon.DEATH      -> R.drawable.ic_death
        RowIcon.WEDDING    -> R.drawable.ic_heart
        RowIcon.EVENT      -> R.drawable.ic_event
        RowIcon.FAMILY     -> R.drawable.ic_family
        RowIcon.NAME       -> R.drawable.ic_person
        RowIcon.SOURCE     -> R.drawable.ic_document
        RowIcon.REPOSITORY -> R.drawable.ic_repository
        RowIcon.INFO       -> R.drawable.ic_document
    }
}
