package com.kurotv.app.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

class Prefs(context: Context) {

    private val sp = context.getSharedPreferences("kurotv_prefs", Context.MODE_PRIVATE)

    var idioma: String
        get() = sp.getString(KEY_IDIOMA, "dub-sub") ?: "dub-sub"
        set(value) = sp.edit().putString(KEY_IDIOMA, value).apply()

    var servidor: String
        get() = sp.getString(KEY_SERVIDOR, "voe") ?: "voe"
        set(value) = sp.edit().putString(KEY_SERVIDOR, value).apply()

    var lowRamMode: Boolean
        get() = sp.getBoolean(KEY_LOW_RAM, false)
        set(value) = sp.edit().putBoolean(KEY_LOW_RAM, value).apply()

    var cacheMb: Int
        get() = sp.getInt(KEY_CACHE_MB, 25)
        set(value) = sp.edit().putInt(KEY_CACHE_MB, value).apply()

    fun idiomaLabel(): String = when (idioma) {
        "dub" -> "Solo latino"
        "sub" -> "Solo subtitulado"
        else -> "Latino, o subtitulado si no hay"
    }

    fun idiomaShort(): String = when (idioma) {
        "dub" -> "LAT"
        "sub" -> "SUB"
        else -> "LAT/SUB"
    }

    fun serverDisplayName(): String = when (servidor) {
        "yourupload" -> "YourUpload (MP4 · H.264 TV)"
        "upnshare" -> "UPNShare (1080p · TV)"
        "mp4upload" -> "MP4Upload (AV1 · TVs nuevas)"
        "streamtape" -> "StreamTape (MP4)"
        else -> "Voe (720p · H.264 TV)"
    }

    fun serverShortName(): String = when (servidor) {
        "upnshare" -> "UPNShare"
        "mp4upload" -> "MP4Upload"
        "yourupload" -> "YourUpload"
        "streamtape" -> "StreamTape"
        else -> "Voe"
    }

    fun cycleIdioma(): String {
        val order = listOf("dub-sub", "dub", "sub")
        val next = order[(order.indexOf(idioma) + 1) % order.size]
        idioma = next
        return next
    }

    fun cycleServidor(): String {
        val order = listOf("voe", "yourupload", "upnshare", "streamtape", "mp4upload")
        val next = order[(order.indexOf(servidor) + 1) % order.size]
        servidor = next
        return next
    }

    fun cycleCacheMb(): Int {
        val opts = listOf(15, 25, 50)
        val next = opts[(opts.indexOf(cacheMb) + 1) % opts.size]
        cacheMb = next
        return next
    }

    fun getContinueWatching(): List<WatchProgress> {
        val raw = sp.getString(KEY_CONTINUE, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            val list = ArrayList<WatchProgress>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                list.add(
                    WatchProgress(
                        id = o.getString("id"),
                        slug = o.getString("slug"),
                        title = o.getString("title"),
                        isMovie = o.optBoolean("isMovie", false),
                        poster = o.optString("poster", ""),
                        backdrop = o.optString("backdrop").takeIf { it.isNotEmpty() },
                        episodeNumber = o.optInt("episodeNumber", 1),
                        positionMs = o.optLong("positionMs", 0L),
                        durationMs = o.optLong("durationMs", 0L),
                        updatedAt = o.optLong("updatedAt", 0L)
                    )
                )
            }
            list.sortedByDescending { it.updatedAt }.take(15)
        } catch (_: Exception) {
            emptyList()
        }
    }

    data class EpisodeWatchState(
        val positionMs: Long,
        val durationMs: Long,
        val watched: Boolean
    ) {
        val percent: Int
            get() = when {
                watched -> 100
                durationMs > 0L -> ((positionMs * 100L) / durationMs).toInt().coerceIn(0, 100)
                else -> 0
            }
    }

    fun saveWatchProgress(entry: WatchProgress) {
        val current = getContinueWatching().filterNot { it.slug == entry.slug }.toMutableList()
        current.add(0, entry)
        val arr = JSONArray()
        current.take(15).forEach { p ->
            arr.put(
                JSONObject().apply {
                    put("id", p.id)
                    put("slug", p.slug)
                    put("title", p.title)
                    put("isMovie", p.isMovie)
                    put("poster", p.poster)
                    put("backdrop", p.backdrop ?: "")
                    put("episodeNumber", p.episodeNumber)
                    put("positionMs", p.positionMs)
                    put("durationMs", p.durationMs)
                    put("updatedAt", p.updatedAt)
                }
            )
        }
        sp.edit().putString(KEY_CONTINUE, arr.toString()).apply()
        saveEpisodeProgress(entry.slug, entry.episodeNumber, entry.positionMs, entry.durationMs)
    }

    fun saveEpisodeProgress(slug: String, episodeNumber: Int, positionMs: Long, durationMs: Long) {
        if (positionMs <= 5_000L && durationMs <= 0L) return
        val pct = if (durationMs > 0L) ((positionMs * 100L) / durationMs).toInt() else 0
        val alreadyWatched = getEpisodeProgress(slug, episodeNumber)?.watched == true
        val watched = alreadyWatched || pct >= WATCHED_THRESHOLD_PCT
        val map = loadEpisodesJson()
        val obj = JSONObject().apply {
            put("pos", positionMs)
            put("dur", durationMs)
            put("w", watched)
            put("t", System.currentTimeMillis())
        }
        map.put(episodeKey(slug, episodeNumber), obj)
        trimEpisodesJson(map)
        sp.edit().putString(KEY_EPISODES, map.toString()).apply()
    }

    fun markEpisodeWatched(slug: String, episodeNumber: Int) {
        val map = loadEpisodesJson()
        val prev = map.optJSONObject(episodeKey(slug, episodeNumber))
        val dur = prev?.optLong("dur", 0L) ?: 0L
        val obj = JSONObject().apply {
            put("pos", dur)
            put("dur", dur)
            put("w", true)
            put("t", System.currentTimeMillis())
        }
        map.put(episodeKey(slug, episodeNumber), obj)
        trimEpisodesJson(map)
        sp.edit().putString(KEY_EPISODES, map.toString()).apply()
    }

    fun toggleEpisodeWatched(slug: String, episodeNumber: Int): Boolean {
        val current = getEpisodeProgress(slug, episodeNumber)?.watched == true
        val map = loadEpisodesJson()
        val key = episodeKey(slug, episodeNumber)
        return if (current) {
            map.remove(key)
            sp.edit().putString(KEY_EPISODES, map.toString()).apply()
            false
        } else {
            val prev = map.optJSONObject(key)
            val dur = prev?.optLong("dur", 0L) ?: 0L
            val obj = JSONObject().apply {
                put("pos", dur)
                put("dur", dur)
                put("w", true)
                put("t", System.currentTimeMillis())
            }
            map.put(key, obj)
            trimEpisodesJson(map)
            sp.edit().putString(KEY_EPISODES, map.toString()).apply()
            true
        }
    }

    /**
     * Picks the best episode to launch from the Detail header button:
     * 1) Most recent in-progress episode (> 5s and not watched)
     * 2) Next unwatched episode after the highest watched episode
     * 3) First available episode
     * Returns Pair(episodeNumber, isInProgress).
     */
    fun getResumeEpisode(slug: String, availableEpisodes: List<Int>): Pair<Int, Boolean> {
        if (availableEpisodes.isEmpty()) return 1 to false
        val map = loadEpisodesJson()
        var bestInProgressEp: Int? = null
        var bestInProgressTime = -1L
        var maxWatchedEp = -1

        for (ep in availableEpisodes) {
            val obj = map.optJSONObject(episodeKey(slug, ep)) ?: continue
            val watched = obj.optBoolean("w", false)
            val pos = obj.optLong("pos", 0L)
            val ts = obj.optLong("t", 0L)
            if (watched) {
                if (ep > maxWatchedEp) maxWatchedEp = ep
            } else if (pos > 5_000L && ts > bestInProgressTime) {
                bestInProgressTime = ts
                bestInProgressEp = ep
            }
        }

        if (bestInProgressEp != null) return bestInProgressEp to true
        if (maxWatchedEp >= 0) {
            val next = availableEpisodes.firstOrNull { it > maxWatchedEp }
            if (next != null) return next to false
        }
        return availableEpisodes.first() to false
    }

    fun getEpisodeProgress(slug: String, episodeNumber: Int): EpisodeWatchState? {
        val obj = loadEpisodesJson().optJSONObject(episodeKey(slug, episodeNumber)) ?: return null
        return EpisodeWatchState(
            positionMs = obj.optLong("pos", 0L),
            durationMs = obj.optLong("dur", 0L),
            watched = obj.optBoolean("w", false)
        )
    }

    fun getProgressFor(slug: String, episodeNumber: Int): Long {
        val state = getEpisodeProgress(slug, episodeNumber)
        if (state != null) {
            return if (state.watched) 0L else state.positionMs
        }
        return getContinueWatching()
            .firstOrNull { it.slug == slug && it.episodeNumber == episodeNumber }
            ?.positionMs ?: 0L
    }

    private fun episodeKey(slug: String, ep: Int): String = "$slug#$ep"

    private fun loadEpisodesJson(): JSONObject {
        val raw = sp.getString(KEY_EPISODES, null) ?: return JSONObject()
        return try {
            JSONObject(raw)
        } catch (_: Exception) {
            JSONObject()
        }
    }

    private fun trimEpisodesJson(map: JSONObject) {
        if (map.length() <= MAX_EPISODE_ENTRIES) return
        val keys = ArrayList<Pair<String, Long>>(map.length())
        val it = map.keys()
        while (it.hasNext()) {
            val k = it.next()
            keys.add(k to (map.optJSONObject(k)?.optLong("t", 0L) ?: 0L))
        }
        keys.sortBy { it.second }
        val toDrop = keys.size - MAX_EPISODE_ENTRIES
        for (i in 0 until toDrop) map.remove(keys[i].first)
    }

    fun getFavorites(): List<AnimeItem> {
        val raw = sp.getString(KEY_FAVORITES, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            val list = ArrayList<AnimeItem>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                list.add(
                    AnimeItem(
                        id = o.optString("id"),
                        slug = o.optString("slug"),
                        title = o.optString("title"),
                        isMovie = o.optBoolean("isMovie", false),
                        poster = o.optString("poster"),
                        backdrop = o.optString("backdrop").takeIf { it.isNotEmpty() },
                        overview = o.optString("overview", ""),
                        year = o.optString("year", "")
                    )
                )
            }
            list
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun isFavorite(slug: String): Boolean = getFavorites().any { it.slug == slug }

    fun toggleFavorite(item: AnimeItem): Boolean {
        val current = getFavorites().toMutableList()
        val exists = current.any { it.slug == item.slug }
        val added = if (exists) {
            current.removeAll { it.slug == item.slug }
            false
        } else {
            current.add(0, item)
            true
        }
        val arr = JSONArray()
        current.take(MAX_FAVORITES).forEach { it ->
            arr.put(
                JSONObject().apply {
                    put("id", it.id)
                    put("slug", it.slug)
                    put("title", it.title)
                    put("isMovie", it.isMovie)
                    put("poster", it.poster)
                    put("backdrop", it.backdrop ?: "")
                    put("overview", it.overview)
                    put("year", it.year)
                }
            )
        }
        sp.edit().putString(KEY_FAVORITES, arr.toString()).apply()
        return added
    }

    fun getGenreCovers(): Map<String, String> {
        val raw = sp.getString(KEY_GENRE_COVERS, null) ?: return emptyMap()
        return try {
            val obj = JSONObject(raw)
            val out = LinkedHashMap<String, String>()
            val it = obj.keys()
            while (it.hasNext()) {
                val k = it.next()
                val v = obj.optString(k, "")
                if (v.isNotEmpty()) out[k] = v
            }
            out
        } catch (_: Exception) {
            emptyMap()
        }
    }

    fun saveGenreCovers(covers: Map<String, String>) {
        val obj = JSONObject()
        covers.forEach { (k, v) -> obj.put(k, v) }
        sp.edit().putString(KEY_GENRE_COVERS, obj.toString()).apply()
    }

    fun clearGenreCovers() {
        sp.edit().remove(KEY_GENRE_COVERS).apply()
    }

    var lastWorkingServer: String?
        get() = sp.getString(KEY_LAST_SERVER, null)?.takeIf { it.isNotEmpty() }
        set(value) = sp.edit().putString(KEY_LAST_SERVER, value ?: "").apply()

    fun removeContinueWatching(slug: String) {
        val current = getContinueWatching().filterNot { it.slug == slug }
        val arr = JSONArray()
        current.forEach { p ->
            arr.put(
                JSONObject().apply {
                    put("id", p.id)
                    put("slug", p.slug)
                    put("title", p.title)
                    put("isMovie", p.isMovie)
                    put("poster", p.poster)
                    put("backdrop", p.backdrop ?: "")
                    put("episodeNumber", p.episodeNumber)
                    put("positionMs", p.positionMs)
                    put("durationMs", p.durationMs)
                    put("updatedAt", p.updatedAt)
                }
            )
        }
        sp.edit().putString(KEY_CONTINUE, arr.toString()).apply()
    }

    fun getSearchHistory(): List<String> {
        val raw = sp.getString(KEY_SEARCH_HISTORY, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotBlank() } }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun addSearchHistory(query: String) {
        val clean = query.trim()
        if (clean.length < 2) return
        val list = getSearchHistory().filterNot { it.equals(clean, ignoreCase = true) }.toMutableList()
        list.add(0, clean)
        val arr = JSONArray()
        list.take(5).forEach { arr.put(it) }
        sp.edit().putString(KEY_SEARCH_HISTORY, arr.toString()).apply()
    }

    companion object {
        private const val KEY_IDIOMA = "idioma"
        private const val KEY_SERVIDOR = "servidor"
        private const val KEY_LOW_RAM = "low_ram"
        private const val KEY_CACHE_MB = "cache_mb"
        private const val KEY_CONTINUE = "continue_watching"
        private const val KEY_EPISODES = "episode_progress"
        private const val KEY_FAVORITES = "favorites"
        private const val KEY_GENRE_COVERS = "genre_covers"
        private const val KEY_LAST_SERVER = "last_working_server"
        private const val KEY_SEARCH_HISTORY = "search_history"
        private const val WATCHED_THRESHOLD_PCT = 90
        private const val MAX_EPISODE_ENTRIES = 400
        private const val MAX_FAVORITES = 100
    }
}
