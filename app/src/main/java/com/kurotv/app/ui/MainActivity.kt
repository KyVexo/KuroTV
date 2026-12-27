package com.kurotv.app.ui

import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.widget.NestedScrollView
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.kurotv.app.KuroApp
import com.kurotv.app.R
import com.kurotv.app.data.AnimeAv1Api
import com.kurotv.app.data.AnimeItem
import com.kurotv.app.data.RowSection
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private sealed class Screen {
        data object Home : Screen()
        data object Search : Screen()
        data object Movies : Screen()
        data object Series : Screen()
        data object Genres : Screen()
        data class GenreBrowse(val slug: String, val name: String) : Screen()
        data class Detail(val item: AnimeItem) : Screen()
        data object Settings : Screen()
    }

    private data class NavEntry(val id: String, val label: String, val iconRes: Int, val screen: Screen)

    private val navEntries = listOf(
        NavEntry("home", "Inicio", R.drawable.ic_home, Screen.Home),
        NavEntry("search", "Buscar", R.drawable.ic_search, Screen.Search),
        NavEntry("movies", "Películas", R.drawable.ic_movies, Screen.Movies),
        NavEntry("series", "Series", R.drawable.ic_series, Screen.Series),
        NavEntry("genres", "Géneros", R.drawable.ic_genres, Screen.Genres),
        NavEntry("settings", "Ajustes", R.drawable.ic_settings, Screen.Settings)
    )

    private lateinit var app: KuroApp
    private lateinit var navContainer: LinearLayout
    private lateinit var stageContainer: FrameLayout
    private lateinit var tvLangBadge: TextView
    private lateinit var tvServerBadge: TextView
    private lateinit var tvClock: TextView
    private lateinit var tvToast: TextView

    private val navViews = LinkedHashMap<String, View>()
    private val backStack = ArrayDeque<Screen>()
    private var currentScreen: Screen = Screen.Home
    private var cachedHomeRows: List<RowSection>? = null
    private val gridCache = HashMap<String, List<AnimeItem>>()
    private var currentEpisodesAdapter: EpisodeAdapter? = null
    private var activeLoadJob: Job? = null

    private val uiHandler = Handler(Looper.getMainLooper())
    private val clockFormat = SimpleDateFormat("HH:mm", Locale.getDefault())
    private val clockRunnable = object : Runnable {
        override fun run() {
            tvClock.text = clockFormat.format(Date())
            uiHandler.postDelayed(this, 30_000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        app = KuroApp.instance

        navContainer = findViewById(R.id.navContainer)
        stageContainer = findViewById(R.id.stageContainer)
        tvLangBadge = findViewById(R.id.tvLangBadge)
        tvServerBadge = findViewById(R.id.tvServerBadge)
        tvClock = findViewById(R.id.tvClock)
        tvToast = findViewById(R.id.tvToast)

        buildNavRail()
        updateBadges()
        uiHandler.post(clockRunnable)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (backStack.isNotEmpty()) {
                    val prev = backStack.removeLast()
                    showScreen(prev, pushBackStack = false)
                } else if (currentScreen !is Screen.Home) {
                    showScreen(Screen.Home, pushBackStack = false)
                } else {
                    finish()
                }
            }
        })

        showScreen(Screen.Home, pushBackStack = false)
    }

    override fun onResume() {
        super.onResume()
        updateBadges()
        // Refresh "Continuar viendo" or episode progress/watched states when returning from PlayerActivity
        if (currentScreen is Screen.Home && cachedHomeRows != null) {
            showHome(forceRefresh = false)
        } else if (currentScreen is Screen.Detail) {
            currentEpisodesAdapter?.notifyDataSetChanged()
        }
    }

    override fun onDestroy() {
        uiHandler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    private fun buildNavRail() {
        navContainer.removeAllViews()
        navViews.clear()
        val inflater = LayoutInflater.from(this)
        for (entry in navEntries) {
            val view = inflater.inflate(R.layout.item_nav, navContainer, false)
            view.findViewById<ImageView>(R.id.navIcon).setImageResource(entry.iconRes)
            view.findViewById<TextView>(R.id.navLabel).text = entry.label
            view.setOnClickListener {
                backStack.clear()
                showScreen(entry.screen, pushBackStack = false)
            }
            navContainer.addView(view)
            navViews[entry.id] = view
        }
    }

    private fun highlightNav(screen: Screen) {
        val activeId = when (screen) {
            is Screen.Home, is Screen.Detail -> "home"
            is Screen.Search -> "search"
            is Screen.Movies -> "movies"
            is Screen.Series -> "series"
            is Screen.Genres, is Screen.GenreBrowse -> "genres"
            is Screen.Settings -> "settings"
        }
        navViews.forEach { (id, v) ->
            val selected = id == activeId
            v.isSelected = selected
            val label = v.findViewById<TextView>(R.id.navLabel)
            val icon = v.findViewById<ImageView>(R.id.navIcon)
            val color = ContextCompat.getColor(
                this,
                if (selected) R.color.tv_highlight else R.color.tv_muted
            )
            label.setTextColor(color)
            icon.setColorFilter(color)
        }
    }

    private fun updateBadges() {
        tvLangBadge.text = app.prefs.idiomaShort()
        tvServerBadge.text = app.prefs.serverShortName()
    }

    private fun showToast(msg: String) {
        tvToast.text = msg
        tvToast.visibility = View.VISIBLE
        uiHandler.removeCallbacks(hideToastRunnable)
        uiHandler.postDelayed(hideToastRunnable, 2_000L)
    }

    private val hideToastRunnable = Runnable { tvToast.visibility = View.GONE }

    private fun showScreen(screen: Screen, pushBackStack: Boolean = true) {
        activeLoadJob?.cancel()
        if (pushBackStack && currentScreen != screen) {
            backStack.addLast(currentScreen)
        }
        currentScreen = screen
        highlightNav(screen)

        when (screen) {
            is Screen.Home -> showHome(forceRefresh = false)
            is Screen.Search -> showSearch()
            is Screen.Movies -> showGrid("Películas", cacheKey = "movies", loadBlock = { app.api.loadMovies(1) })
            is Screen.Series -> showGrid("Series", cacheKey = "series", loadBlock = { app.api.loadSeries(1) })
            is Screen.Genres -> showGenres()
            is Screen.GenreBrowse -> showGrid(screen.name, cacheKey = "genre:${screen.slug}", loadBlock = { app.api.loadGenre(screen.slug, 1) })
            is Screen.Detail -> showDetail(screen.item)
            is Screen.Settings -> showSettings()
        }
    }

    // ------------------------------------------------------------------
    // Home (full-reveal hero banner + Continuar viendo + AnimeAV1 rows)
    // ------------------------------------------------------------------
    private fun showHome(forceRefresh: Boolean) {
        val root = LayoutInflater.from(this).inflate(R.layout.view_home, stageContainer, false)
        stageContainer.removeAllViews()
        stageContainer.addView(root)

        val scroll = root.findViewById<NestedScrollView>(R.id.homeScroll)
        val heroBackdrop = root.findViewById<ImageView>(R.id.heroBackdrop)
        val heroBadge = root.findViewById<TextView>(R.id.heroBadge)
        val heroMeta = root.findViewById<TextView>(R.id.heroMeta)
        val heroTitle = root.findViewById<TextView>(R.id.heroTitle)
        val heroOverview = root.findViewById<TextView>(R.id.heroOverview)
        val btnHeroPlay = root.findViewById<TextView>(R.id.btnHeroPlay)
        val btnHeroEpisodes = root.findViewById<TextView>(R.id.btnHeroEpisodes)
        val statusBox = root.findViewById<LinearLayout>(R.id.homeStatus)
        val statusText = root.findViewById<TextView>(R.id.homeStatusText)
        val btnRetry = root.findViewById<TextView>(R.id.btnHomeRetry)
        val rowsContainer = root.findViewById<LinearLayout>(R.id.homeRowsContainer)

        // Exact UX fix requested by user: focusing hero buttons ALWAYS scrolls full hero into view
        val revealHero = View.OnFocusChangeListener { v, hasFocus ->
            if (hasFocus) {
                if (app.prefs.lowRamMode) scroll.scrollTo(0, 0)
                else scroll.smoothScrollTo(0, 0)
            }
            if (!app.prefs.lowRamMode) {
                v.animate().scaleX(if (hasFocus) 1.045f else 1f)
                    .scaleY(if (hasFocus) 1.045f else 1f)
                    .setDuration(110L).start()
            }
        }
        btnHeroPlay.onFocusChangeListener = revealHero
        btnHeroEpisodes.onFocusChangeListener = revealHero

        fun bindRows(rows: List<RowSection>) {
            statusBox.visibility = View.GONE
            rowsContainer.removeAllViews()

            val star = rows.firstOrNull()?.items?.firstOrNull()
            if (star != null) {
                app.imageLoader.load(star.backdrop ?: star.poster, heroBackdrop, reqWidth = 720, reqHeight = 320)
                heroBadge.text = star.badge ?: "En emisión"
                heroMeta.text = buildString {
                    if (star.year.isNotEmpty()) append(star.year).append(" · ")
                    append(star.kindLabel)
                    append(" · ")
                    append(app.prefs.idiomaShort())
                }
                heroTitle.text = star.title
                heroOverview.text = star.overview.ifEmpty { "Disponible desde AnimeAV1" }
                btnHeroPlay.setOnClickListener {
                    openPlayer(star.slug, star.title, 1, star.isMovie, star.id, star.poster, star.backdrop, emptyList())
                }
                btnHeroEpisodes.setOnClickListener {
                    showScreen(Screen.Detail(star))
                }
                btnHeroPlay.requestFocus()
            }

            // Local "Continuar viendo" row if present
            val continueList = app.prefs.getContinueWatching()
            if (continueList.isNotEmpty()) {
                val cwItems = continueList.map {
                    AnimeItem(
                        id = it.id,
                        slug = it.slug,
                        title = it.title,
                        isMovie = it.isMovie,
                        poster = it.poster,
                        backdrop = it.backdrop,
                        badge = if (it.isMovie) "PELI" else "EP ${it.episodeNumber}"
                    )
                }
                val progressMap = continueList.associate { it.slug to it.progressPercent }
                val metaMap = continueList.associate {
                    val mins = (it.positionMs / 60_000L).toInt()
                    it.slug to (if (it.isMovie) "Película · ${mins}m" else "Ep. ${it.episodeNumber} · ${mins}m")
                }
                addHorizontalRow(rowsContainer, "Continuar viendo", "Guardado local", cwItems, progressMap, metaMap)
            }

            for (row in rows) {
                addHorizontalRow(rowsContainer, row.title, "AnimeAV1", row.items)
            }
        }

        val cached = cachedHomeRows
        if (!forceRefresh && cached != null) {
            bindRows(cached)
            return
        }

        statusBox.visibility = View.VISIBLE
        statusText.text = "Cargando catálogo de AnimeAV1…"
        btnRetry.visibility = View.GONE
        btnRetry.setOnClickListener { showHome(forceRefresh = true) }

        activeLoadJob = lifecycleScope.launch {
            try {
                val rows = app.api.loadHome(forceRefresh)
                cachedHomeRows = rows
                bindRows(rows)
            } catch (e: Exception) {
                statusText.text = "No se pudo conectar con AnimeAV1: ${e.message ?: "error"}"
                btnRetry.visibility = View.VISIBLE
                btnRetry.requestFocus()
            }
        }
    }

    private fun addHorizontalRow(
        container: LinearLayout,
        title: String,
        subtitle: String,
        items: List<AnimeItem>,
        progressMap: Map<String, Int> = emptyMap(),
        metaMap: Map<String, String> = emptyMap()
    ) {
        val rowView = LayoutInflater.from(this).inflate(R.layout.item_row, container, false)
        rowView.findViewById<TextView>(R.id.rowTitle).text = title
        rowView.findViewById<TextView>(R.id.rowSubtitle).text = subtitle
        val rv = rowView.findViewById<RecyclerView>(R.id.rowRecycler)
        rv.layoutManager = LinearLayoutManager(this, RecyclerView.HORIZONTAL, false)
        rv.setHasFixedSize(false)
        rv.adapter = PosterAdapter(items, progressMap, metaMap) { clicked ->
            showScreen(Screen.Detail(clicked))
        }
        container.addView(rowView)
    }

    // ------------------------------------------------------------------
    // Movies / Series / Genre Grid
    // ------------------------------------------------------------------
    private fun showGrid(title: String, cacheKey: String, loadBlock: suspend () -> List<AnimeItem>) {
        val root = LayoutInflater.from(this).inflate(R.layout.view_grid, stageContainer, false)
        stageContainer.removeAllViews()
        stageContainer.addView(root)

        root.findViewById<TextView>(R.id.gridTitle).text = title
        val countText = root.findViewById<TextView>(R.id.gridCount)
        val statusText = root.findViewById<TextView>(R.id.gridStatus)
        val recycler = root.findViewById<RecyclerView>(R.id.gridRecycler)
        recycler.layoutManager = GridLayoutManager(this, 5)
        recycler.setHasFixedSize(false)

        fun bindGrid(items: List<AnimeItem>) {
            if (items.isEmpty()) {
                statusText.visibility = View.VISIBLE
                statusText.text = getString(R.string.no_results)
                countText.text = "0 títulos"
            } else {
                statusText.visibility = View.GONE
                countText.text = "${items.size} títulos"
                recycler.adapter = PosterAdapter(items, fillWidth = true) { clicked ->
                    showScreen(Screen.Detail(clicked))
                }
                recycler.post { recycler.getChildAt(0)?.requestFocus() }
            }
        }

        val cached = gridCache[cacheKey]
        if (cached != null) {
            bindGrid(cached)
            return
        }

        statusText.visibility = View.VISIBLE
        statusText.text = getString(R.string.loading)

        activeLoadJob = lifecycleScope.launch {
            try {
                val items = loadBlock()
                if (items.isNotEmpty()) gridCache[cacheKey] = items
                bindGrid(items)
            } catch (e: Exception) {
                statusText.text = "Error: ${e.message ?: "no disponible"}"
            }
        }
    }

    // ------------------------------------------------------------------
    // Genres (exact 12 from plugin.js with real cached anime covers)
    // ------------------------------------------------------------------
    private fun showGenres() {
        val root = LayoutInflater.from(this).inflate(R.layout.view_genres, stageContainer, false)
        stageContainer.removeAllViews()
        stageContainer.addView(root)

        val recycler = root.findViewById<RecyclerView>(R.id.genresRecycler)
        recycler.layoutManager = GridLayoutManager(this, 4)
        recycler.setHasFixedSize(false)

        val savedCovers = app.prefs.getGenreCovers()
        val adapter = GenreAdapter(AnimeAv1Api.GENEROS, savedCovers) { genre ->
            showScreen(Screen.GenreBrowse(genre.slug, genre.name))
        }
        recycler.adapter = adapter
        recycler.post { recycler.getChildAt(0)?.requestFocus() }

        if (savedCovers.size < AnimeAv1Api.GENEROS.size) {
            activeLoadJob = lifecycleScope.launch {
                try {
                    val fresh = app.api.loadGenreCovers()
                    if (fresh.isNotEmpty()) {
                        val merged = LinkedHashMap(savedCovers)
                        merged.putAll(fresh)
                        app.prefs.saveGenreCovers(merged)
                        adapter.updateCovers(merged)
                    }
                } catch (_: Exception) {
                    // Keep mood-color fallback silently if network fails
                }
            }
        }
    }

    // ------------------------------------------------------------------
    // D-pad Search
    // ------------------------------------------------------------------
    private fun showSearch() {
        val root = LayoutInflater.from(this).inflate(R.layout.view_search, stageContainer, false)
        stageContainer.removeAllViews()
        stageContainer.addView(root)

        val queryView = root.findViewById<TextView>(R.id.searchQueryText)
        val btnGo = root.findViewById<TextView>(R.id.btnSearchGo)
        val btnClear = root.findViewById<TextView>(R.id.btnSearchClear)
        val kbRecycler = root.findViewById<RecyclerView>(R.id.keyboardRecycler)
        val resultsRecycler = root.findViewById<RecyclerView>(R.id.searchResultsRecycler)
        val statusText = root.findViewById<TextView>(R.id.searchStatus)

        val queryBuilder = StringBuilder()
        resultsRecycler.layoutManager = GridLayoutManager(this, 3)

        fun executeSearch() {
            val q = queryBuilder.toString().trim()
            if (q.length < 2) {
                statusText.text = "Escribe al menos 2 letras"
                statusText.visibility = View.VISIBLE
                return
            }
            activeLoadJob?.cancel()
            statusText.visibility = View.VISIBLE
            statusText.text = "Buscando «$q»…"
            activeLoadJob = lifecycleScope.launch {
                try {
                    val items = app.api.search(q)
                    if (items.isEmpty()) {
                        statusText.text = "Sin resultados para «$q»"
                        resultsRecycler.adapter = PosterAdapter(emptyList()) {}
                    } else {
                        statusText.visibility = View.GONE
                        resultsRecycler.adapter = PosterAdapter(items, fillWidth = true) { clicked ->
                            showScreen(Screen.Detail(clicked))
                        }
                    }
                } catch (e: Exception) {
                    statusText.text = "Error: ${e.message ?: "no disponible"}"
                }
            }
        }

        val keys = listOf(
            "A", "B", "C", "D", "E", "F", "G",
            "H", "I", "J", "K", "L", "M", "N",
            "O", "P", "Q", "R", "S", "T", "U",
            "V", "W", "X", "Y", "Z", "⌫", "ESP",
            "0", "1", "2", "3", "4", "5", "OK"
        )
        kbRecycler.layoutManager = GridLayoutManager(this, 7)
        kbRecycler.adapter = KeyboardAdapter(keys) { key ->
            when (key) {
                "⌫" -> if (queryBuilder.isNotEmpty()) queryBuilder.deleteCharAt(queryBuilder.length - 1)
                "ESP" -> queryBuilder.append(' ')
                "OK" -> {
                    executeSearch()
                    return@KeyboardAdapter
                }
                else -> queryBuilder.append(key.lowercase(Locale.ROOT))
            }
            queryView.text = queryBuilder.toString()
        }

        btnGo.setOnClickListener { executeSearch() }
        btnClear.setOnClickListener {
            queryBuilder.clear()
            queryView.text = ""
            statusText.text = ""
            resultsRecycler.adapter = PosterAdapter(emptyList()) {}
        }
        statusText.text = "Usa el teclado en pantalla para buscar anime"
        kbRecycler.post { kbRecycler.getChildAt(0)?.requestFocus() }
    }

    // ------------------------------------------------------------------
    // Detail + Episodes (with full-reveal header scroll!)
    // ------------------------------------------------------------------
    private fun showDetail(item: AnimeItem) {
        val root = LayoutInflater.from(this).inflate(R.layout.view_detail, stageContainer, false)
        stageContainer.removeAllViews()
        stageContainer.addView(root)

        val scroll = root.findViewById<NestedScrollView>(R.id.detailScroll)
        val backdrop = root.findViewById<ImageView>(R.id.detailBackdrop)
        val poster = root.findViewById<ImageView>(R.id.detailPoster)
        val kindBadge = root.findViewById<TextView>(R.id.detailKindBadge)
        val yearView = root.findViewById<TextView>(R.id.detailYear)
        val titleView = root.findViewById<TextView>(R.id.detailTitle)
        val overviewView = root.findViewById<TextView>(R.id.detailOverview)
        val btnPlay = root.findViewById<TextView>(R.id.btnDetailPlay)
        val btnLang = root.findViewById<TextView>(R.id.btnDetailLang)
        val btnBack = root.findViewById<TextView>(R.id.btnDetailBack)
        val epHeader = root.findViewById<TextView>(R.id.detailEpisodesHeader)
        val statusText = root.findViewById<TextView>(R.id.detailStatus)
        val epRecycler = root.findViewById<RecyclerView>(R.id.detailEpisodesRecycler)

        epRecycler.layoutManager = GridLayoutManager(this, 4)

        val revealHeader = View.OnFocusChangeListener { v, hasFocus ->
            if (hasFocus) {
                if (app.prefs.lowRamMode) scroll.scrollTo(0, 0)
                else scroll.smoothScrollTo(0, 0)
            }
            if (!app.prefs.lowRamMode) {
                v.animate().scaleX(if (hasFocus) 1.045f else 1f)
                    .scaleY(if (hasFocus) 1.045f else 1f)
                    .setDuration(110L).start()
            }
        }
        btnPlay.onFocusChangeListener = revealHeader
        btnLang.onFocusChangeListener = revealHeader
        btnBack.onFocusChangeListener = revealHeader

        app.imageLoader.load(item.backdrop ?: item.poster, backdrop, reqWidth = 720, reqHeight = 320)
        app.imageLoader.load(item.poster, poster, reqWidth = 240, reqHeight = 360)
        kindBadge.text = item.kindLabel
        yearView.text = item.year.ifEmpty { "Anime" }
        titleView.text = item.title
        overviewView.text = item.overview.ifEmpty { "Cargando detalles…" }
        btnPlay.text = if (item.isMovie) "▶  Ver película" else "▶  Ver Episodio 1"
        btnLang.text = "Audio: ${app.prefs.idiomaShort()}"

        btnLang.setOnClickListener {
            app.prefs.cycleIdioma()
            btnLang.text = "Audio: ${app.prefs.idiomaShort()}"
            updateBadges()
            showToast("Idioma: ${app.prefs.idiomaLabel()}")
        }
        btnBack.setOnClickListener { onBackPressedDispatcher.onBackPressed() }
        btnPlay.setOnClickListener {
            openPlayer(item.slug, item.title, 1, item.isMovie, item.id, item.poster, item.backdrop, emptyList())
        }

        statusText.visibility = View.VISIBLE
        statusText.text = "Cargando episodios…"
        btnPlay.requestFocus()

        activeLoadJob = lifecycleScope.launch {
            try {
                val detail = app.api.loadEpisodes(item.slug)
                titleView.text = detail.title
                if (detail.overview.isNotEmpty()) overviewView.text = detail.overview
                if (detail.year.isNotEmpty()) yearView.text = detail.year
                if (detail.backdrop != item.backdrop) {
                    app.imageLoader.load(detail.backdrop, backdrop, reqWidth = 720, reqHeight = 320)
                }
                val epNumbers = detail.episodes.map { it.number }

                btnPlay.setOnClickListener {
                    val firstEp = epNumbers.firstOrNull() ?: 1
                    openPlayer(detail.slug, detail.title, firstEp, detail.isMovie, detail.id, detail.poster, detail.backdrop, epNumbers)
                }

                epHeader.text = if (detail.isMovie) "Película" else "Episodios (${detail.episodes.size})"
                statusText.visibility = View.GONE
                val adapter = EpisodeAdapter(detail.episodes, detail.isMovie, detail.slug) { ep ->
                    openPlayer(detail.slug, detail.title, ep.number, detail.isMovie, detail.id, detail.poster, detail.backdrop, epNumbers)
                }
                currentEpisodesAdapter = adapter
                epRecycler.adapter = adapter
            } catch (e: Exception) {
                statusText.text = "No se pudieron cargar los episodios: ${e.message ?: "error"}"
            }
        }
    }

    // ------------------------------------------------------------------
    // Settings (exact plugin settings + low-RAM mode + cache limit)
    // ------------------------------------------------------------------
    private fun showSettings() {
        val root = LayoutInflater.from(this).inflate(R.layout.view_settings, stageContainer, false)
        stageContainer.removeAllViews()
        stageContainer.addView(root)

        val rowIdioma = root.findViewById<View>(R.id.rowIdioma)
        val valIdioma = root.findViewById<TextView>(R.id.valIdioma)
        val rowServidor = root.findViewById<View>(R.id.rowServidor)
        val valServidor = root.findViewById<TextView>(R.id.valServidor)
        val rowLowRam = root.findViewById<View>(R.id.rowLowRam)
        val valLowRam = root.findViewById<TextView>(R.id.valLowRam)
        val rowCache = root.findViewById<View>(R.id.rowCache)
        val valCache = root.findViewById<TextView>(R.id.valCache)

        fun refresh() {
            valIdioma.text = "${app.prefs.idiomaLabel()} ▸"
            valServidor.text = "${app.prefs.serverDisplayName()} ▸"
            valLowRam.text = if (app.prefs.lowRamMode) "Activado" else "Desactivado"
            valLowRam.setTextColor(
                ContextCompat.getColor(this, if (app.prefs.lowRamMode) R.color.tv_ok else R.color.tv_muted)
            )
            valCache.text = "${app.prefs.cacheMb} MB ▸"
            updateBadges()
        }
        refresh()

        rowIdioma.setOnClickListener {
            app.prefs.cycleIdioma()
            refresh()
            showToast("Idioma: ${app.prefs.idiomaLabel()}")
        }
        rowServidor.setOnClickListener {
            app.prefs.cycleServidor()
            refresh()
            showToast("Servidor: ${app.prefs.serverShortName()}")
        }
        rowLowRam.setOnClickListener {
            app.prefs.lowRamMode = !app.prefs.lowRamMode
            if (app.prefs.lowRamMode) app.imageLoader.clearMemory()
            refresh()
            showToast(if (app.prefs.lowRamMode) "Modo ultra ligero activado" else "Modo estándar activado")
        }
        rowCache.setOnClickListener {
            val mb = app.prefs.cycleCacheMb()
            app.imageLoader.trimDiskCacheIfNeeded()
            refresh()
            showToast("Caché máxima: $mb MB")
        }
        rowIdioma.requestFocus()
    }

    private fun openPlayer(
        slug: String,
        title: String,
        episodeNumber: Int,
        isMovie: Boolean,
        id: String,
        poster: String,
        backdrop: String?,
        episodeList: List<Int>
    ) {
        val intent = Intent(this, PlayerActivity::class.java).apply {
            putExtra(PlayerActivity.EXTRA_ID, id)
            putExtra(PlayerActivity.EXTRA_SLUG, slug)
            putExtra(PlayerActivity.EXTRA_TITLE, title)
            putExtra(PlayerActivity.EXTRA_EPISODE, episodeNumber)
            putExtra(PlayerActivity.EXTRA_IS_MOVIE, isMovie)
            putExtra(PlayerActivity.EXTRA_POSTER, poster)
            putExtra(PlayerActivity.EXTRA_BACKDROP, backdrop ?: "")
            putExtra(PlayerActivity.EXTRA_EPISODES, episodeList.toIntArray())
        }
        startActivity(intent)
    }
}
