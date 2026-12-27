package com.kurotv.app.ui

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.StateListDrawable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.kurotv.app.KuroApp
import com.kurotv.app.R
import com.kurotv.app.data.AnimeItem
import com.kurotv.app.data.EpisodeItem
import com.kurotv.app.data.GenreDef

fun View.applyTvFocusScale(lowRam: Boolean, scale: Float = 1.045f) {
    setOnFocusChangeListener { v, hasFocus ->
        if (lowRam) {
            v.scaleX = 1f
            v.scaleY = 1f
        } else {
            v.animate()
                .scaleX(if (hasFocus) scale else 1f)
                .scaleY(if (hasFocus) scale else 1f)
                .setDuration(110L)
                .start()
        }
        v.elevation = if (hasFocus && !lowRam) 6f else 0f
    }
}

class PosterAdapter(
    private val items: List<AnimeItem>,
    private val progressMap: Map<String, Int> = emptyMap(),
    private val metaOverrideMap: Map<String, String> = emptyMap(),
    private val fillWidth: Boolean = false,
    private val onClick: (AnimeItem) -> Unit
) : RecyclerView.Adapter<PosterAdapter.VH>() {

    class VH(view: View) : RecyclerView.ViewHolder(view) {
        val image: ImageView = view.findViewById(R.id.posterImage)
        val badge: TextView = view.findViewById(R.id.posterBadge)
        val progress: ProgressBar = view.findViewById(R.id.posterProgress)
        val title: TextView = view.findViewById(R.id.posterTitle)
        val meta: TextView = view.findViewById(R.id.posterMeta)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val v = LayoutInflater.from(parent.context).inflate(R.layout.item_poster, parent, false)
        v.clipToOutline = true
        if (fillWidth) {
            v.layoutParams = (v.layoutParams as ViewGroup.MarginLayoutParams).apply {
                width = ViewGroup.LayoutParams.MATCH_PARENT
                marginEnd = 10
            }
        }
        return VH(v)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val item = items[position]
        val app = KuroApp.instance
        app.imageLoader.load(item.poster, holder.image, reqWidth = 220, reqHeight = 310)
        holder.title.text = item.title
        val customMeta = metaOverrideMap[item.slug]
        holder.meta.text = customMeta ?: buildString {
            if (item.year.isNotEmpty()) append(item.year).append(" · ")
            append(item.kindLabel)
        }
        val b = item.badge
        if (!b.isNullOrEmpty()) {
            holder.badge.text = b
            holder.badge.visibility = View.VISIBLE
        } else if (item.isMovie) {
            holder.badge.text = "PELI"
            holder.badge.visibility = View.VISIBLE
        } else {
            holder.badge.visibility = View.GONE
        }
        val pct = progressMap[item.slug]
        if (pct != null && pct > 0) {
            holder.progress.progress = pct
            holder.progress.visibility = View.VISIBLE
        } else {
            holder.progress.visibility = View.GONE
        }
        holder.itemView.applyTvFocusScale(app.prefs.lowRamMode)
        holder.itemView.setOnClickListener { onClick(item) }
    }

    override fun getItemCount(): Int = items.size
}

class GenreAdapter(
    private val genres: List<GenreDef>,
    private var coverUrls: Map<String, String> = emptyMap(),
    private val onClick: (GenreDef) -> Unit
) : RecyclerView.Adapter<GenreAdapter.VH>() {

    class VH(view: View) : RecyclerView.ViewHolder(view) {
        val card: View = view.findViewById(R.id.genreCard)
        val image: ImageView = view.findViewById(R.id.genreImage)
        val overlay: View = view.findViewById(R.id.genreOverlay)
        val title: TextView = view.findViewById(R.id.genreTitle)
    }

    fun updateCovers(newCovers: Map<String, String>) {
        coverUrls = newCovers
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val v = LayoutInflater.from(parent.context).inflate(R.layout.item_genre, parent, false)
        v.clipToOutline = true
        return VH(v)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val g = genres[position]
        val app = KuroApp.instance
        val coverUrl = coverUrls[g.slug]

        // Colored mood fallback while image loads + dark bottom scrim for crisp TV legibility
        val fallbackGrad = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(g.startColor, g.endColor)
        )
        holder.image.setImageDrawable(fallbackGrad)
        if (!coverUrl.isNullOrEmpty()) {
            app.imageLoader.load(coverUrl, holder.image, reqWidth = 360, reqHeight = 200)
        }

        val tintedStart = Color.argb(96, Color.red(g.startColor), Color.green(g.startColor), Color.blue(g.startColor))
        val darkBottom = Color.argb(225, 11, 11, 18)
        holder.overlay.background = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(tintedStart, darkBottom)
        )

        holder.title.text = g.name
        holder.card.applyTvFocusScale(app.prefs.lowRamMode)
        holder.card.setOnClickListener { onClick(g) }
    }

    override fun getItemCount(): Int = genres.size
}

class EpisodeAdapter(
    private val episodes: List<EpisodeItem>,
    private val isMovie: Boolean,
    private val slug: String,
    private val onLongClick: ((EpisodeItem, Int) -> Unit)? = null,
    private val onClick: (EpisodeItem) -> Unit
) : RecyclerView.Adapter<EpisodeAdapter.VH>() {

    class VH(view: View) : RecyclerView.ViewHolder(view) {
        val still: ImageView = view.findViewById(R.id.epStill)
        val watchedOverlay: View = view.findViewById(R.id.epWatchedOverlay)
        val playIcon: TextView = view.findViewById(R.id.epPlayIcon)
        val progress: ProgressBar = view.findViewById(R.id.epProgress)
        val title: TextView = view.findViewById(R.id.epTitle)
        val status: TextView = view.findViewById(R.id.epStatus)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val v = LayoutInflater.from(parent.context).inflate(R.layout.item_episode, parent, false)
        v.clipToOutline = true
        return VH(v)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val ep = episodes[position]
        val app = KuroApp.instance
        app.imageLoader.load(ep.stillUrl, holder.still, reqWidth = 280, reqHeight = 158)
        holder.title.text = if (isMovie) "Película completa" else "Episodio ${ep.number}"

        val state = app.prefs.getEpisodeProgress(slug, ep.number)
        when {
            state != null && state.watched -> {
                holder.still.alpha = 0.45f
                holder.watchedOverlay.visibility = View.VISIBLE
                holder.playIcon.text = "✓"
                holder.playIcon.setTextColor(Color.parseColor("#9E9BB5"))
                holder.title.setTextColor(Color.parseColor("#8E8BA3"))
                holder.status.text = "Visto"
                holder.status.setTextColor(Color.parseColor("#8E8BA3"))
                holder.progress.progress = 100
                holder.progress.progressTintList = android.content.res.ColorStateList.valueOf(
                    Color.parseColor("#5C5970")
                )
                holder.progress.visibility = View.VISIBLE
            }
            state != null && state.positionMs > 5_000L -> {
                holder.still.alpha = 1f
                holder.watchedOverlay.visibility = View.GONE
                holder.playIcon.text = "▶"
                holder.playIcon.setTextColor(Color.WHITE)
                holder.title.setTextColor(Color.WHITE)
                val pct = state.percent.coerceIn(1, 99)
                holder.status.text = "$pct%"
                holder.status.setTextColor(Color.parseColor("#C9BBFF"))
                holder.progress.progress = pct
                holder.progress.progressTintList = android.content.res.ColorStateList.valueOf(
                    Color.parseColor("#8E6BFF")
                )
                holder.progress.visibility = View.VISIBLE
            }
            else -> {
                holder.still.alpha = 1f
                holder.watchedOverlay.visibility = View.GONE
                holder.playIcon.text = "▶"
                holder.playIcon.setTextColor(Color.WHITE)
                holder.title.setTextColor(Color.WHITE)
                holder.status.text = ""
                holder.progress.visibility = View.GONE
            }
        }

        holder.itemView.applyTvFocusScale(app.prefs.lowRamMode)
        holder.itemView.setOnClickListener { onClick(ep) }
        holder.itemView.setOnLongClickListener {
            val cb = onLongClick ?: return@setOnLongClickListener false
            cb(ep, holder.bindingAdapterPosition.takeIf { it != RecyclerView.NO_POSITION } ?: position)
            true
        }
    }

    override fun getItemCount(): Int = episodes.size
}

class KeyboardAdapter(
    private val keys: List<String>,
    private val onKey: (String) -> Unit
) : RecyclerView.Adapter<KeyboardAdapter.VH>() {

    class VH(val text: TextView) : RecyclerView.ViewHolder(text)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val v = LayoutInflater.from(parent.context).inflate(R.layout.item_key, parent, false) as TextView
        return VH(v)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val k = keys[position]
        holder.text.text = if (k == "ESP") "␣" else k
        holder.text.setOnClickListener { onKey(k) }
    }

    override fun getItemCount(): Int = keys.size
}
