package com.kurotv.app.data

data class AnimeItem(
    val id: String,
    val slug: String,
    val title: String,
    val isMovie: Boolean,
    val poster: String,
    val backdrop: String?,
    val overview: String = "",
    val year: String = "",
    val badge: String? = null
) {
    val kindLabel: String get() = if (isMovie) "Película" else "Serie"
}

data class EpisodeItem(
    val number: Int,
    val ref: String,
    val stillUrl: String
)

data class SeriesDetail(
    val id: String,
    val slug: String,
    val title: String,
    val isMovie: Boolean,
    val poster: String,
    val backdrop: String?,
    val overview: String,
    val year: String,
    val episodes: List<EpisodeItem>
)

data class RowSection(
    val id: String,
    val title: String,
    val ref: String?,
    val items: List<AnimeItem>
)

data class GenreDef(
    val slug: String,
    val name: String,
    val startColor: Int,
    val endColor: Int
)

data class StreamSource(
    val url: String,
    val mimeType: String,
    val headers: Map<String, String>,
    val serverName: String,
    val language: String // "DUB" or "SUB"
)

data class WatchProgress(
    val id: String,
    val slug: String,
    val title: String,
    val isMovie: Boolean,
    val poster: String,
    val backdrop: String?,
    val episodeNumber: Int,
    val positionMs: Long,
    val durationMs: Long,
    val updatedAt: Long
) {
    val progressPercent: Int
        get() = if (durationMs > 0L) ((positionMs * 100L) / durationMs).toInt().coerceIn(0, 100) else 0
}
