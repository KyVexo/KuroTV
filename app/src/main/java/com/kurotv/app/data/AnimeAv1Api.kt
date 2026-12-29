package com.kurotv.app.data

import android.graphics.Color
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.net.URLEncoder

/**
 * Dedicated Kotlin port of cuentademo051092/kino-plugin-animeav1 (v1.8.5).
 * Reads SvelteKit __data.json endpoints directly with zero JS engine overhead.
 */
class AnimeAv1Api(private val prefs: Prefs) {

    @Volatile
    private var baselineIds: String? = null

    @Volatile
    private var homeCache: Map<String, Any?>? = null
    private val backdropOkCache = HashMap<String, Boolean>()

    private fun loadData(path: String, what: String): Map<String, Any?> {
        val url = "$BASE$path/__data.json"
        val res = HttpClient.get(url, headers = mapOf("Accept" to "application/json"))
        if (res.status == 404) throw AnimeAv1Exception("not_found", "$what: $path")
        if (res.status == 429) throw AnimeAv1Exception("rate_limited", "$what: HTTP 429")
        if (!res.isOk) throw AnimeAv1Exception("unavailable", "$what: HTTP ${res.status}")
        return DevalueParser.parseLastDataNode(res.body)
    }

    @Suppress("UNCHECKED_CAST")
    private fun isMovie(media: Map<String, Any?>): Boolean {
        val cat = media["category"] as? Map<String, Any?> ?: return false
        return cat["slug"] == "pelicula" || cat["malId"] == "Movie"
    }

    private fun toItem(media: Map<String, Any?>): AnimeItem? {
        val id = media["id"]?.toString()?.substringBefore('.') ?: return null
        val slug = media["slug"]?.toString()?.takeIf { it.isNotEmpty() } ?: return null
        val title = media["title"]?.toString()?.takeIf { it.isNotEmpty() } ?: return null
        val movie = isMovie(media)
        val synopsis = media["synopsis"]?.toString()?.trim().orEmpty()
        val rawYear = media["startDate"]?.toString()?.take(4).orEmpty()
        val year = if (Regex("^\\d{4}$").matches(rawYear)) rawYear else ""
        return AnimeItem(
            id = id,
            slug = slug,
            title = title,
            isMovie = movie,
            poster = "$CDN/covers/$id.jpg",
            backdrop = "$CDN/backdrops/$id.jpg",
            overview = synopsis,
            year = year
        )
    }

    @Suppress("UNCHECKED_CAST")
    private fun mediaFromEpisode(e: Map<String, Any?>): AnimeItem? {
        val m = e["media"] as? Map<String, Any?> ?: return null
        val base = toItem(m) ?: return null
        val epNum = e["number"]?.toString()?.substringBefore('.')?.toIntOrNull()
        return if (epNum != null) {
            base.copy(
                badge = "EP $epNum",
                backdrop = "$CDN/screenshots/${base.id}/$epNum.jpg"
            )
        } else base
    }

    private data class CatalogResult(
        val raw: List<Map<String, Any?>>,
        val items: List<AnimeItem>,
        val totalPages: Int,
        val orderKey: String?
    )

    @Suppress("UNCHECKED_CAST")
    private fun loadCatalog(params: Map<String, String>, page: Int = 1): CatalogResult {
        val parts = params.entries.map { (k, v) ->
            "$k=${URLEncoder.encode(v, "UTF-8")}"
        }.toMutableList()
        if (page > 1) parts.add("page=$page")
        val qs = if (parts.isEmpty()) "" else "?" + parts.joinToString("&")
        val res = HttpClient.get(
            "$BASE/catalogo/__data.json$qs",
            headers = mapOf("Accept" to "application/json")
        )
        if (res.status == 429) throw AnimeAv1Exception("rate_limited", "catalog: HTTP 429")
        if (!res.isOk) throw AnimeAv1Exception("unavailable", "catalog: HTTP ${res.status}")
        val data = DevalueParser.parseLastDataNode(res.body)
        val rawList = (data["results"] as? List<Any?>).orEmpty()
            .mapNotNull { it as? Map<String, Any?> }
            .filter { it["id"] != null && it["slug"] != null && it["title"] != null }
        val pagination = data["pagination"] as? Map<String, Any?>
        val totalPages = (pagination?.get("totalPages") as? Number)?.toInt() ?: 1
        return CatalogResult(
            raw = rawList,
            items = rawList.mapNotNull(::toItem),
            totalPages = totalPages,
            orderKey = data["orderKey"]?.toString()
        )
    }

    private fun getBaselineIds(): String {
        baselineIds?.let { return it }
        val b = loadCatalog(emptyMap(), 1)
        val ids = b.raw.take(10).joinToString(",") { it["id"].toString() }
        baselineIds = ids
        return ids
    }

    private fun pickParams(candidates: List<Map<String, String>>): Map<String, String>? {
        val base = getBaselineIds()
        for (c in candidates) {
            try {
                val res = loadCatalog(c, 1)
                val ids = res.raw.take(10).joinToString(",") { it["id"].toString() }
                if (res.raw.isNotEmpty() && (ids != base || (res.orderKey != null && res.orderKey != "default"))) {
                    return c
                }
            } catch (_: Exception) {
                // try next candidate
            }
        }
        return null
    }

    private fun paramsFor(ref: String): Map<String, String>? = when {
        ref == "ord" -> pickParams(ORDER_CANDIDATES.map { mapOf("order" to it) })
        ref == "emi" -> pickParams(STATUS_CANDIDATES.map { mapOf("status" to it) })
        ref == "peli" -> pickParams(MOVIE_CANDIDATES.map { mapOf("category" to it) })
        ref.startsWith("gen:") -> mapOf("genre" to ref.removePrefix("gen:"))
        else -> null
    }

    private fun loadHomeRaw(forceRefresh: Boolean = false): Map<String, Any?> {
        if (!forceRefresh) homeCache?.let { return it }
        val loaded = loadData("", "home")
        homeCache = loaded
        return loaded
    }

    private fun dedupe(items: List<AnimeItem>): List<AnimeItem> {
        val seen = HashSet<String>(items.size)
        return items.filter { seen.add(it.id) }
    }

    private fun verifyBackdrop(item: AnimeItem): Boolean {
        val url = item.backdrop ?: return false
        synchronized(backdropOkCache) {
            backdropOkCache[url]?.let { return it }
        }
        val ok = HttpClient.headOk(url)
        synchronized(backdropOkCache) {
            backdropOkCache[url] = ok
        }
        return ok
    }

    private fun withVerifiedBackdrops(items: List<AnimeItem>, checkCount: Int): List<AnimeItem> {
        val head = items.take(checkCount)
        val good = ArrayList<AnimeItem>()
        val rest = ArrayList<AnimeItem>()
        for (it in head) {
            if (verifyBackdrop(it)) good.add(it)
            else rest.add(it.copy(backdrop = null))
        }
        val out = (good + rest + items.drop(checkCount)).toMutableList()
        if (good.isEmpty() && out.isNotEmpty()) {
            out[0] = out[0].copy(backdrop = out[0].poster)
        }
        return out
    }

    @Suppress("UNCHECKED_CAST")
    suspend fun loadHome(forceRefresh: Boolean = false): List<RowSection> = withContext(Dispatchers.IO) {
        coroutineScope {
            val emiDef = async {
                try {
                    val p = paramsFor("emi")
                    val items = if (p != null) {
                        dedupe(loadCatalog(p, 1).items)
                    } else {
                        val d = loadHomeRaw(forceRefresh)
                        dedupe(
                            ((d["latestEpisodes"] as? List<Any?>).orEmpty())
                                .mapNotNull { (it as? Map<String, Any?>)?.let(::mediaFromEpisode) }
                        )
                    }
                    if (items.isNotEmpty()) RowSection("emi", "En emisión", "emi", withVerifiedBackdrops(items.take(30), 6))
                    else null
                } catch (_: Exception) {
                    null
                }
            }
            val epsDef = async {
                try {
                    val d = loadHomeRaw(forceRefresh)
                    val items = dedupe(
                        ((d["latestEpisodes"] as? List<Any?>).orEmpty())
                            .mapNotNull { (it as? Map<String, Any?>)?.let(::mediaFromEpisode) }
                    )
                    if (items.isNotEmpty()) RowSection("eps", "Últimos episodios", null, items.take(30))
                    else null
                } catch (_: Exception) {
                    null
                }
            }
            val ordDef = async {
                try {
                    val p = paramsFor("ord") ?: emptyMap()
                    val items = dedupe(loadCatalog(p, 1).items)
                    if (items.isNotEmpty()) RowSection("ord", "Populares", "ord", items.take(30))
                    else null
                } catch (_: Exception) {
                    null
                }
            }
            val rows = listOf(emiDef, epsDef, ordDef).awaitAll().filterNotNull()
            if (rows.isEmpty()) throw AnimeAv1Exception("unavailable", "No se pudo cargar el inicio de AnimeAV1")
            rows
        }
    }

    data class PagedCatalog(
        val items: List<AnimeItem>,
        val hasMore: Boolean,
        val totalPages: Int
    )

    suspend fun loadMoviesPaged(page: Int = 1, sort: String = "recent"): PagedCatalog = withContext(Dispatchers.IO) {
        val base = (paramsFor("peli") ?: throw AnimeAv1Exception("unavailable", "Filtro de películas no disponible")).toMutableMap()
        applySortParam(base, sort)
        val res = loadCatalog(base, page)
        PagedCatalog(dedupe(res.items), page < res.totalPages, res.totalPages)
    }

    suspend fun loadSeriesPaged(page: Int = 1, sort: String = "recent"): PagedCatalog = withContext(Dispatchers.IO) {
        val params = LinkedHashMap<String, String>()
        applySortParam(params, sort)
        val res = loadCatalog(params, page)
        val items = dedupe(res.raw.filter { !isMovie(it) }.mapNotNull(::toItem))
        PagedCatalog(items, page < res.totalPages, res.totalPages)
    }

    suspend fun loadGenrePaged(slug: String, page: Int = 1, sort: String = "recent"): PagedCatalog = withContext(Dispatchers.IO) {
        val params = linkedMapOf("genre" to slug)
        applySortParam(params, sort)
        val res = loadCatalog(params, page)
        PagedCatalog(dedupe(res.items), page < res.totalPages, res.totalPages)
    }

    private fun applySortParam(params: MutableMap<String, String>, sort: String) {
        when (sort) {
            "popular" -> params["order"] = "popular"
            "score" -> params["order"] = "score"
            "emision" -> params["status"] = "emision"
        }
    }

    suspend fun loadMovies(page: Int = 1): List<AnimeItem> = loadMoviesPaged(page).items

    suspend fun loadSeries(page: Int = 1): List<AnimeItem> = loadSeriesPaged(page).items

    suspend fun loadGenre(slug: String, page: Int = 1): List<AnimeItem> = loadGenrePaged(slug, page).items

    suspend fun loadGenreCovers(): Map<String, String> = withContext(Dispatchers.IO) {
        coroutineScope {
            val results = GENEROS.map { g ->
                async {
                    try {
                        val items = loadCatalog(mapOf("genre" to g.slug, "order" to "popular"), 1).items
                            .ifEmpty { loadCatalog(mapOf("genre" to g.slug), 1).items }
                        g.slug to items
                    } catch (_: Exception) {
                        g.slug to emptyList()
                    }
                }
            }.awaitAll()

            val usedIds = HashSet<String>()
            val chosen = LinkedHashMap<String, String>()
            for ((slug, items) in results) {
                val pick = items.firstOrNull { it.id !in usedIds } ?: items.firstOrNull()
                if (pick != null) {
                    usedIds.add(pick.id)
                    chosen[slug] = pick.poster
                }
            }
            chosen
        }
    }

    suspend fun search(query: String): List<AnimeItem> = withContext(Dispatchers.IO) {
        val q = query.trim()
        if (q.isEmpty()) return@withContext emptyList()
        val first = loadCatalog(mapOf("search" to q), 1)
        val all = ArrayList<AnimeItem>(first.items)
        val pages = minOf(first.totalPages, SEARCH_PAGES)
        for (p in 2..pages) {
            try {
                all.addAll(loadCatalog(mapOf("search" to q), p).items)
            } catch (_: Exception) {
                break
            }
        }
        dedupe(all).take(60)
    }

    @Suppress("UNCHECKED_CAST")
    suspend fun loadEpisodes(slug: String): SeriesDetail = withContext(Dispatchers.IO) {
        val cleanSlug = slug.substringBefore("/")
        val data = loadData("/media/$cleanSlug", "episodes")
        val media = data["media"] as? Map<String, Any?>
            ?: throw AnimeAv1Exception("not_found", "No se encontró el anime")
        val id = media["id"]?.toString()?.substringBefore('.')
            ?: throw AnimeAv1Exception("not_found", "ID inválido")
        val title = media["title"]?.toString().orEmpty()
        val movie = isMovie(media)
        val overview = media["synopsis"]?.toString()?.trim().orEmpty()
        val rawYear = media["startDate"]?.toString()?.take(4).orEmpty()
        val year = if (Regex("^\\d{4}$").matches(rawYear)) rawYear else ""

        val epNumbers = ((media["episodes"] as? List<Any?>).orEmpty())
            .mapNotNull { (it as? Map<String, Any?>)?.get("number")?.toString()?.substringBefore('.')?.toIntOrNull() }
            .filter { it >= 1 }
            .distinct()
            .sorted()

        val episodes = if (epNumbers.isNotEmpty()) {
            epNumbers.map { n ->
                EpisodeItem(
                    number = n,
                    ref = "$cleanSlug/$n",
                    stillUrl = "$CDN/screenshots/$id/$n.jpg"
                )
            }
        } else if (movie) {
            listOf(EpisodeItem(number = 1, ref = cleanSlug, stillUrl = "$CDN/covers/$id.jpg"))
        } else {
            emptyList()
        }

        val rawBackdrop = "$CDN/backdrops/$id.jpg"
        val resolvedBackdrop = when {
            verifyBackdrop(AnimeItem(id, cleanSlug, title, movie, "$CDN/covers/$id.jpg", rawBackdrop)) -> rawBackdrop
            episodes.isNotEmpty() -> episodes.last().stillUrl
            else -> "$CDN/covers/$id.jpg"
        }

        SeriesDetail(
            id = id,
            slug = cleanSlug,
            title = title,
            isMovie = movie,
            poster = "$CDN/covers/$id.jpg",
            backdrop = resolvedBackdrop,
            overview = overview,
            year = year,
            episodes = episodes
        )
    }

    private fun languagesToTry(overrideLang: String? = null): List<String> = when (overrideLang ?: prefs.idioma) {
        "sub" -> listOf("SUB")
        "dub-sub" -> listOf("DUB", "SUB")
        else -> listOf("DUB")
    }

    private fun serverOrder(overrideServer: String? = null): List<String> {
        val pickedKey = overrideServer ?: prefs.servidor
        val first = SERVER_KEYS[pickedKey]
        val last = prefs.lastWorkingServer
        val base = if (first != null) listOf(first) + DEFAULT_ORDER.filter { it != first } else DEFAULT_ORDER
        return if (overrideServer == null && last != null && last in base && last != base.firstOrNull()) {
            listOf(last) + base.filter { it != last }
        } else {
            base
        }
    }

    @Suppress("UNCHECKED_CAST")
    suspend fun resolveStream(
        slug: String,
        episodeNumber: Int,
        overrideLang: String? = null,
        overrideServer: String? = null,
        excludeServers: Set<String> = emptySet()
    ): StreamSource = withContext(Dispatchers.IO) {
        val cleanSlug = slug.substringBefore("/")
        var data: Map<String, Any?>
        try {
            data = loadData("/media/$cleanSlug/$episodeNumber", "resolve")
        } catch (e: Exception) {
            // Bare movie slug fallback: use smallest episode number available
            val media = loadData("/media/$cleanSlug", "resolve")["media"] as? Map<String, Any?>
                ?: throw e
            val nums = ((media["episodes"] as? List<Any?>).orEmpty())
                .mapNotNull { (it as? Map<String, Any?>)?.get("number")?.toString()?.substringBefore('.')?.toIntOrNull() }
                .filter { it >= 0 }
            val firstNum = nums.minOrNull() ?: throw e
            data = loadData("/media/$cleanSlug/$firstNum", "resolve")
        }

        val embeds = data["embeds"] as? Map<String, Any?> ?: emptyMap()
        val langs = languagesToTry(overrideLang)
        val order = serverOrder(overrideServer)
        val failures = ArrayList<String>()
        val started = System.currentTimeMillis()

        for (lang in langs) {
            val list = ((embeds[lang] as? List<Any?>).orEmpty())
                .mapNotNull { it as? Map<String, Any?> }
                .filter {
                    val srv = it["server"]?.toString()
                    val url = it["url"]?.toString()
                    !srv.isNullOrEmpty() && !url.isNullOrEmpty() && srv in DEFAULT_ORDER && srv !in excludeServers
                }
                .sortedBy { order.indexOf(it["server"]?.toString()) }

            for (entry in list) {
                val srv = entry["server"].toString()
                val url = entry["url"].toString()
                if (System.currentTimeMillis() - started > RESOLVE_BUDGET_MS) {
                    failures.add("$lang/$srv: tiempo agotado")
                    continue
                }
                try {
                    return@withContext VideoResolvers.resolveServer(srv, url, lang)
                } catch (err: Exception) {
                    failures.add("$lang/$srv: ${err.message ?: "error"}")
                }
            }
        }

        val offered = embeds.keys.filter { k -> ((embeds[k] as? List<*>)?.isNotEmpty() == true) }.joinToString(", ")
        if (failures.isEmpty()) {
            throw AnimeAv1Exception(
                "not_found",
                "Sin fuente ${langs.joinToString("/")} (disponible: ${offered.ifEmpty { "ninguna" }})"
            )
        }
        throw AnimeAv1Exception("unavailable", failures.joinToString(" · "))
    }

    companion object {
        const val BASE = "https://animeav1.com"
        const val CDN = "https://cdn.animeav1.com"
        private const val SEARCH_PAGES = 3
        private const val RESOLVE_BUDGET_MS = 15_000L

        private val ORDER_CANDIDATES = listOf("popular", "popularity", "views", "score", "rating")
        private val STATUS_CANDIDATES = listOf("emision", "en-emision", "airing", "1")
        private val MOVIE_CANDIDATES = listOf("pelicula", "peliculas", "movie")

        private val SERVER_KEYS = mapOf(
            "voe" to "Voe",
            "upnshare" to "UPNShare",
            "mp4upload" to "MP4Upload",
            "yourupload" to "YourUpload",
            "streamtape" to "StreamTape"
        )
        // H.264 servers first to avoid audio-only/black-screen AV1 issues on older Android TVs.
        private val DEFAULT_ORDER = listOf("Voe", "YourUpload", "UPNShare", "StreamTape", "MP4Upload")

        // Exact 12 genres from plugin.js GENEROS
        val GENEROS = listOf(
            GenreDef("accion", "Acción", Color.parseColor("#5B1E31"), Color.parseColor("#1F0D18")),
            GenreDef("aventura", "Aventura", Color.parseColor("#1D4449"), Color.parseColor("#0B1B20")),
            GenreDef("comedia", "Comedia", Color.parseColor("#5A4214"), Color.parseColor("#1F160A")),
            GenreDef("drama", "Drama", Color.parseColor("#302657"), Color.parseColor("#120F24")),
            GenreDef("fantasia", "Fantasía", Color.parseColor("#432366"), Color.parseColor("#180D29")),
            GenreDef("ciencia-ficcion", "Ciencia ficción", Color.parseColor("#16355B"), Color.parseColor("#0A1426")),
            GenreDef("romance", "Romance", Color.parseColor("#592248"), Color.parseColor("#1E0D1B")),
            GenreDef("shounen", "Shounen", Color.parseColor("#572A19"), Color.parseColor("#21100B")),
            GenreDef("misterio", "Misterio", Color.parseColor("#2A2B4B"), Color.parseColor("#111221")),
            GenreDef("terror", "Terror", Color.parseColor("#351A1E"), Color.parseColor("#11090B")),
            GenreDef("deportes", "Deportes", Color.parseColor("#164234"), Color.parseColor("#0A1B16")),
            GenreDef("slice-of-life", "Slice of life", Color.parseColor("#2B3D52"), Color.parseColor("#111824"))
        )
    }
}
