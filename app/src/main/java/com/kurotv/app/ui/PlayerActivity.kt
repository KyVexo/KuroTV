package com.kurotv.app.ui

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.annotation.OptIn
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.ui.PlayerView
import com.kurotv.app.KuroApp
import com.kurotv.app.R
import com.kurotv.app.data.WatchProgress
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

@OptIn(UnstableApi::class)
class PlayerActivity : AppCompatActivity() {

    private data class ServerOption(val key: String, val name: String, val tag: String)

    private val serverOptions = listOf(
        ServerOption("voe", "Voe", "720p · H.264"),
        ServerOption("yourupload", "YourUpload", "MP4 · H.264"),
        ServerOption("upnshare", "UPNShare", "1080p · HLS"),
        ServerOption("streamtape", "StreamTape", "MP4"),
        ServerOption("mp4upload", "MP4Upload", "AV1 · MP4")
    )

    private lateinit var app: KuroApp
    private lateinit var playerView: PlayerView
    private lateinit var loadingBox: LinearLayout
    private lateinit var loadingText: TextView
    private lateinit var osd: FrameLayout
    private lateinit var titleView: TextView
    private lateinit var subtitleView: TextView
    private lateinit var codecBadge: TextView
    private lateinit var posView: TextView
    private lateinit var durView: TextView
    private lateinit var seekBar: SeekBar
    private lateinit var btnBack: TextView
    private lateinit var btnPlayPause: TextView
    private lateinit var btnSeekBack: TextView
    private lateinit var btnSeekFwd: TextView
    private lateinit var btnNext: TextView
    private lateinit var btnSpeed: TextView
    private lateinit var btnLang: TextView
    private lateinit var btnServer: TextView
    private lateinit var serverPickerPanel: LinearLayout
    private lateinit var serverPickerList: LinearLayout
    private lateinit var nextCountdownPanel: LinearLayout
    private lateinit var nextCountdownText: TextView
    private lateinit var btnCountdownCancel: TextView
    private lateinit var btnCountdownNow: TextView

    private var player: ExoPlayer? = null
    private var resolveJob: Job? = null

    private var animeId: String = ""
    private var slug: String = ""
    private var title: String = ""
    private var episodeNumber: Int = 1
    private var isMovie: Boolean = false
    private var poster: String = ""
    private var backdrop: String? = null
    private var episodeNumbers: IntArray = IntArray(0)

    private var currentLangOverride: String? = null
    private var currentServerOverride: String? = null
    private var currentServerName: String = ""
    private var currentResolvedLang: String = ""
    private val failedServers = LinkedHashSet<String>()
    private var fallbackInProgress: Boolean = false
    private var serverPickerVisible: Boolean = false
    private var countdownVisible: Boolean = false
    private var countdownSeconds: Int = 0
    private var playbackSpeed: Float = 1.0f
    private var osdVisible: Boolean = true
    private var userSeeking: Boolean = false

    private val handler = Handler(Looper.getMainLooper())
    private val hideOsdRunnable = Runnable { setOsdVisible(false) }
    private val progressTicker = object : Runnable {
        override fun run() {
            updateProgressUi()
            saveProgressSnapshot()
            handler.postDelayed(this, 1_000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_player)
        app = KuroApp.instance

        animeId = intent.getStringExtra(EXTRA_ID).orEmpty()
        slug = intent.getStringExtra(EXTRA_SLUG).orEmpty()
        title = intent.getStringExtra(EXTRA_TITLE).orEmpty()
        episodeNumber = intent.getIntExtra(EXTRA_EPISODE, 1)
        isMovie = intent.getBooleanExtra(EXTRA_IS_MOVIE, false)
        poster = intent.getStringExtra(EXTRA_POSTER).orEmpty()
        backdrop = intent.getStringExtra(EXTRA_BACKDROP)?.takeIf { it.isNotEmpty() }
        episodeNumbers = intent.getIntArrayExtra(EXTRA_EPISODES) ?: IntArray(0)

        currentLangOverride = app.prefs.idioma
        currentServerOverride = app.prefs.servidor

        bindViews()
        setupControls()
        resolveAndPlay()
    }

    private fun bindViews() {
        playerView = findViewById(R.id.playerView)
        loadingBox = findViewById(R.id.playerLoading)
        loadingText = findViewById(R.id.playerLoadingText)
        osd = findViewById(R.id.playerOsd)
        titleView = findViewById(R.id.playerTitle)
        subtitleView = findViewById(R.id.playerSubtitle)
        codecBadge = findViewById(R.id.playerCodecBadge)
        posView = findViewById(R.id.playerPos)
        durView = findViewById(R.id.playerDur)
        seekBar = findViewById(R.id.playerSeekBar)
        btnBack = findViewById(R.id.btnPlayerBack)
        btnPlayPause = findViewById(R.id.btnPlayerPlayPause)
        btnSeekBack = findViewById(R.id.btnPlayerSeekBack)
        btnSeekFwd = findViewById(R.id.btnPlayerSeekFwd)
        val btnSkipIntro = findViewById<TextView>(R.id.btnPlayerSkipIntro)
        btnNext = findViewById(R.id.btnPlayerNext)
        btnSpeed = findViewById(R.id.btnPlayerSpeed)
        btnLang = findViewById(R.id.btnPlayerLang)
        btnServer = findViewById(R.id.btnPlayerServer)
        serverPickerPanel = findViewById(R.id.serverPickerPanel)
        serverPickerList = findViewById(R.id.serverPickerList)
        nextCountdownPanel = findViewById(R.id.nextCountdownPanel)
        nextCountdownText = findViewById(R.id.nextCountdownText)
        btnCountdownCancel = findViewById(R.id.btnCountdownCancel)
        btnCountdownNow = findViewById(R.id.btnCountdownNow)
        btnSkipIntro.setOnClickListener { seekBy(85_000L); scheduleOsdHide() }
    }

    private fun setupControls() {
        updateHeaderText()
        btnBack.setOnClickListener { finish() }
        btnPlayPause.setOnClickListener { togglePlayPause(); scheduleOsdHide() }
        btnSeekBack.setOnClickListener { seekBy(-10_000L); scheduleOsdHide() }
        btnSeekFwd.setOnClickListener { seekBy(10_000L); scheduleOsdHide() }
        btnNext.visibility = if (isMovie) View.GONE else View.VISIBLE
        btnNext.setOnClickListener { playNextEpisode() }

        btnSpeed.setOnClickListener {
            playbackSpeed = when (playbackSpeed) {
                1.0f -> 1.25f
                1.25f -> 1.5f
                else -> 1.0f
            }
            player?.setPlaybackSpeed(playbackSpeed)
            btnSpeed.text = "${playbackSpeed}×"
            scheduleOsdHide()
        }

        btnCountdownCancel.setOnClickListener {
            cancelCountdown()
        }
        btnCountdownNow.setOnClickListener {
            cancelCountdown()
            playNextEpisode()
        }

        btnLang.setOnClickListener {
            setServerPickerVisible(false)
            failedServers.clear()
            currentLangOverride = app.prefs.cycleIdioma()
            updateHeaderText()
            resolveAndPlay(keepPosition = true)
        }
        btnServer.setOnClickListener {
            setServerPickerVisible(!serverPickerVisible)
        }

        seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onStartTrackingTouch(sb: SeekBar?) {
                userSeeking = true
                handler.removeCallbacks(hideOsdRunnable)
            }

            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    val dur = player?.duration?.takeIf { it > 0L } ?: 0L
                    posView.text = formatTime((dur * progress) / 1000L)
                }
            }

            override fun onStopTrackingTouch(sb: SeekBar?) {
                val p = player
                val dur = p?.duration?.takeIf { it > 0L } ?: 0L
                if (p != null && dur > 0L && sb != null) {
                    p.seekTo((dur * sb.progress) / 1000L)
                }
                userSeeking = false
                scheduleOsdHide()
            }
        })

        playerView.setOnClickListener {
            if (serverPickerVisible) {
                setServerPickerVisible(false)
            } else {
                setOsdVisible(!osdVisible)
            }
        }
    }

    private fun renderServerPicker() {
        serverPickerList.removeAllViews()
        val inflater = LayoutInflater.from(this)
        val activeKey = currentServerOverride ?: app.prefs.servidor
        var viewToFocus: View? = null

        for (opt in serverOptions) {
            val row = inflater.inflate(R.layout.item_server_option, serverPickerList, false)
            val nameView = row.findViewById<TextView>(R.id.srvName)
            val tagView = row.findViewById<TextView>(R.id.srvTag)
            val checkView = row.findViewById<TextView>(R.id.srvCheck)

            val isActivePlaying = currentServerName.equals(opt.name, ignoreCase = true)
            val isSelectedPref = activeKey == opt.key
            val hasFailed = failedServers.contains(opt.name)

            nameView.text = opt.name
            nameView.setTextColor(
                ContextCompat.getColor(
                    this,
                    when {
                        isActivePlaying -> R.color.tv_ok
                        hasFailed -> R.color.tv_muted
                        else -> R.color.white
                    }
                )
            )
            tagView.text = if (hasFailed) "falló" else opt.tag
            tagView.setTextColor(
                ContextCompat.getColor(this, if (hasFailed) R.color.tv_error else R.color.tv_muted)
            )
            checkView.visibility = if (isActivePlaying || (currentServerName.isEmpty() && isSelectedPref)) {
                View.VISIBLE
            } else {
                View.INVISIBLE
            }

            row.setOnClickListener {
                app.prefs.servidor = opt.key
                currentServerOverride = opt.key
                failedServers.clear()
                setServerPickerVisible(false)
                updateHeaderText()
                resolveAndPlay(keepPosition = true)
            }

            if (isActivePlaying || (viewToFocus == null && isSelectedPref)) {
                viewToFocus = row
            }
            serverPickerList.addView(row)
        }

        (viewToFocus ?: serverPickerList.getChildAt(0))?.requestFocus()
    }

    private fun setServerPickerVisible(visible: Boolean) {
        serverPickerVisible = visible
        serverPickerPanel.visibility = if (visible) View.VISIBLE else View.GONE
        if (visible) {
            handler.removeCallbacks(hideOsdRunnable)
            renderServerPicker()
        } else {
            btnServer.requestFocus()
            scheduleOsdHide()
        }
    }

    private fun updateHeaderText() {
        titleView.text = title
        val epLabel = if (isMovie) "Película" else "Episodio $episodeNumber"
        val langShort = currentResolvedLang.ifEmpty { app.prefs.idiomaShort() }
        val srvLabel = currentServerName.ifEmpty { app.prefs.serverShortName() }
        subtitleView.text = "$epLabel · $langShort · $srvLabel"
        btnLang.text = "Idioma: ${app.prefs.idiomaShort()}"
        btnServer.text = "Srv: $srvLabel ▾"
        codecBadge.text = if (srvLabel == "MP4Upload") "AV1/MP4" else "H.264 · HW"
    }

    private fun resolveAndPlay(keepPosition: Boolean = false, statusOverride: String? = null) {
        val resumePos = if (keepPosition) {
            player?.currentPosition ?: 0L
        } else {
            app.prefs.getProgressFor(slug, episodeNumber)
        }

        resolveJob?.cancel()
        fallbackInProgress = false
        loadingBox.visibility = View.VISIBLE
        loadingText.text = statusOverride ?: getString(R.string.resolving_video)
        setOsdVisible(true)

        resolveJob = lifecycleScope.launch {
            try {
                val source = app.api.resolveStream(
                    slug = slug,
                    episodeNumber = episodeNumber,
                    overrideLang = currentLangOverride,
                    overrideServer = currentServerOverride,
                    excludeServers = failedServers
                )
                currentServerName = source.serverName
                currentResolvedLang = if (source.language == "DUB") "LAT" else "SUB"
                updateHeaderText()
                startPlayback(source.url, source.mimeType, source.headers, resumePos)
            } catch (e: Exception) {
                loadingBox.visibility = View.VISIBLE
                loadingText.text = "No se pudo reproducir:\n${e.message ?: "sin servidores compatibles"}"
                btnServer.requestFocus()
            }
        }
    }

    private fun tryFallbackServer(reason: String, keepPosition: Boolean = true) {
        if (fallbackInProgress) return
        fallbackInProgress = true
        if (currentServerName.isNotEmpty()) {
            failedServers.add(currentServerName)
        }
        val savedPos = player?.currentPosition ?: 0L
        releasePlayer()
        loadingBox.visibility = View.VISIBLE
        loadingText.text = "$reason\nProbando otro servidor compatible…"
        resolveJob?.cancel()
        resolveJob = lifecycleScope.launch {
            try {
                val source = app.api.resolveStream(
                    slug = slug,
                    episodeNumber = episodeNumber,
                    overrideLang = currentLangOverride,
                    overrideServer = null,
                    excludeServers = failedServers
                )
                currentServerName = source.serverName
                currentResolvedLang = if (source.language == "DUB") "LAT" else "SUB"
                fallbackInProgress = false
                updateHeaderText()
                startPlayback(source.url, source.mimeType, source.headers, if (keepPosition) savedPos else 0L)
            } catch (e: Exception) {
                fallbackInProgress = false
                loadingBox.visibility = View.VISIBLE
                loadingText.text = "$reason\nSin otro servidor compatible (${e.message ?: "error"})."
                setOsdVisible(true)
                btnServer.requestFocus()
            }
        }
    }

    private fun friendlyCodecName(mime: String?): String = when (mime) {
        MimeTypes.VIDEO_H264 -> "H.264"
        MimeTypes.VIDEO_H265 -> "HEVC"
        MimeTypes.VIDEO_AV1 -> "AV1"
        MimeTypes.VIDEO_VP9 -> "VP9"
        MimeTypes.VIDEO_VP8 -> "VP8"
        null -> "VIDEO"
        else -> mime.substringAfter('/').uppercase()
    }

    private fun startPlayback(
        url: String,
        mimeType: String,
        headers: Map<String, String>,
        startPositionMs: Long
    ) {
        releasePlayer()

        // Smaller buffer caps for low-RAM Android TV boxes (1–2 GB RAM)
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                /* minBufferMs = */ if (app.prefs.lowRamMode) 10_000 else 15_000,
                /* maxBufferMs = */ if (app.prefs.lowRamMode) 25_000 else 45_000,
                /* bufferForPlaybackMs = */ 1_500,
                /* bufferForPlaybackAfterRebufferMs = */ 3_000
            )
            .setPrioritizeTimeOverSizeThresholds(true)
            .build()

        // Enable platform decoder fallback to reduce black-screen / init failures on TV SoCs
        val renderersFactory = DefaultRenderersFactory(this)
            .setEnableDecoderFallback(true)

        val exo = ExoPlayer.Builder(this, renderersFactory)
            .setLoadControl(loadControl)
            .build()

        val dataSourceFactory = DefaultHttpDataSource.Factory()
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(12_000)
            .setReadTimeoutMs(15_000)
            .setDefaultRequestProperties(headers)

        val isHls = mimeType.contains("mpegurl", ignoreCase = true) || url.contains(".m3u8", ignoreCase = true)
        val mediaItem = MediaItem.Builder()
            .setUri(url)
            .setMimeType(if (isHls) MimeTypes.APPLICATION_M3U8 else MimeTypes.VIDEO_MP4)
            .build()

        val mediaSource = if (isHls) {
            HlsMediaSource.Factory(dataSourceFactory).createMediaSource(mediaItem)
        } else {
            ProgressiveMediaSource.Factory(dataSourceFactory).createMediaSource(mediaItem)
        }

        exo.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                when (playbackState) {
                    Player.STATE_BUFFERING -> {
                        loadingBox.visibility = View.VISIBLE
                        loadingText.text = "Cargando video…"
                    }
                    Player.STATE_READY -> {
                        loadingBox.visibility = View.GONE
                        if (currentServerName.isNotEmpty()) {
                            app.prefs.lastWorkingServer = currentServerName
                        }
                        scheduleOsdHide()
                    }
                    Player.STATE_ENDED -> {
                        app.prefs.markEpisodeWatched(slug, episodeNumber)
                        val nextEp = findNextEpisodeNumber()
                        if (isMovie || nextEp == null) {
                            app.prefs.removeContinueWatching(slug)
                            finish()
                        } else {
                            startNextCountdown(nextEp)
                        }
                    }
                    else -> Unit
                }
            }

            override fun onTracksChanged(tracks: Tracks) {
                var hasVideoTrack = false
                var hasSelectedVideo = false
                var detectedMime: String? = null
                var detectedHeight = 0

                for (group in tracks.groups) {
                    if (group.type == C.TRACK_TYPE_VIDEO && group.length > 0) {
                        hasVideoTrack = true
                        for (i in 0 until group.length) {
                            val fmt = group.getTrackFormat(i)
                            if (detectedMime == null) detectedMime = fmt.sampleMimeType
                            if (group.isTrackSelected(i)) {
                                hasSelectedVideo = true
                                detectedMime = fmt.sampleMimeType
                                detectedHeight = fmt.height
                            }
                        }
                    }
                }

                if (hasVideoTrack && !hasSelectedVideo) {
                    val label = friendlyCodecName(detectedMime)
                    codecBadge.text = "$label · NO SOPORTADO"
                    tryFallbackServer("Tu TV no soporta el códec $label de $currentServerName.")
                } else if (hasSelectedVideo) {
                    val label = friendlyCodecName(detectedMime)
                    codecBadge.text = if (detectedHeight > 0) "$label · ${detectedHeight}p" else label
                }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                btnPlayPause.text = if (isPlaying) "⏸  Pausa" else "▶  Reanudar"
            }

            override fun onPlayerError(error: PlaybackException) {
                val isCodecError = error.errorCode == PlaybackException.ERROR_CODE_DECODER_INIT_FAILED ||
                    error.errorCode == PlaybackException.ERROR_CODE_DECODING_FAILED ||
                    error.errorCode == PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED ||
                    error.errorCode == PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES
                if (isCodecError) {
                    tryFallbackServer("Códec no soportado en $currentServerName.")
                } else {
                    loadingBox.visibility = View.VISIBLE
                    loadingText.text = "Error de reproducción (${error.errorCodeName}).\nPrueba cambiar de servidor."
                    setOsdVisible(true)
                    btnServer.requestFocus()
                }
            }
        })

        player = exo
        playerView.player = exo
        exo.setMediaSource(mediaSource)
        exo.setPlaybackSpeed(playbackSpeed)
        if (startPositionMs > 10_000L) exo.seekTo(startPositionMs)
        exo.playWhenReady = true
        exo.prepare()
        btnPlayPause.requestFocus()

        handler.removeCallbacks(progressTicker)
        handler.post(progressTicker)
    }

    private fun togglePlayPause() {
        val p = player ?: return
        if (p.isPlaying) p.pause() else p.play()
    }

    private fun seekBy(deltaMs: Long) {
        val p = player ?: return
        val target = (p.currentPosition + deltaMs).coerceIn(0L, p.duration.coerceAtLeast(0L))
        p.seekTo(target)
        updateProgressUi()
    }

    private fun findNextEpisodeNumber(): Int? {
        if (isMovie) return null
        return if (episodeNumbers.isNotEmpty()) {
            val idx = episodeNumbers.indexOf(episodeNumber)
            if (idx >= 0 && idx + 1 < episodeNumbers.size) episodeNumbers[idx + 1] else null
        } else {
            episodeNumber + 1
        }
    }

    private val countdownTicker = object : Runnable {
        override fun run() {
            if (!countdownVisible) return
            if (countdownSeconds <= 0) {
                cancelCountdown()
                playNextEpisode()
            } else {
                val nextEp = findNextEpisodeNumber() ?: (episodeNumber + 1)
                nextCountdownText.text = "Siguiente Ep. $nextEp en ${countdownSeconds} s…"
                countdownSeconds--
                handler.postDelayed(this, 1_000L)
            }
        }
    }

    private fun startNextCountdown(nextEp: Int) {
        countdownVisible = true
        countdownSeconds = 5
        setServerPickerVisible(false)
        setOsdVisible(true)
        nextCountdownPanel.visibility = View.VISIBLE
        nextCountdownText.text = "Siguiente Ep. $nextEp en 5 s…"
        btnCountdownNow.requestFocus()
        handler.removeCallbacks(countdownTicker)
        handler.postDelayed(countdownTicker, 1_000L)
    }

    private fun cancelCountdown() {
        countdownVisible = false
        handler.removeCallbacks(countdownTicker)
        nextCountdownPanel.visibility = View.GONE
        scheduleOsdHide()
    }

    private fun playNextEpisode() {
        cancelCountdown()
        val next = findNextEpisodeNumber() ?: (episodeNumber + 1)
        saveProgressSnapshot()
        failedServers.clear()
        episodeNumber = next
        updateHeaderText()
        resolveAndPlay(keepPosition = false)
    }

    private fun setOsdVisible(visible: Boolean) {
        osdVisible = visible
        osd.visibility = if (visible) View.VISIBLE else View.GONE
        if (visible) {
            if (!serverPickerVisible && !countdownVisible) {
                btnPlayPause.requestFocus()
            }
            scheduleOsdHide()
        } else {
            if (serverPickerVisible) {
                serverPickerVisible = false
                serverPickerPanel.visibility = View.GONE
            }
            handler.removeCallbacks(hideOsdRunnable)
        }
    }

    private fun scheduleOsdHide() {
        handler.removeCallbacks(hideOsdRunnable)
        if (player?.isPlaying == true && !serverPickerVisible && !countdownVisible) {
            handler.postDelayed(hideOsdRunnable, 4_500L)
        }
    }

    private fun updateProgressUi() {
        val p = player ?: return
        val pos = p.currentPosition.coerceAtLeast(0L)
        val dur = p.duration.takeIf { it > 0L } ?: 0L
        if (!userSeeking) {
            posView.text = formatTime(pos)
            durView.text = formatTime(dur)
            seekBar.progress = if (dur > 0L) ((pos * 1000L) / dur).toInt().coerceIn(0, 1000) else 0
        }
    }

    private fun saveProgressSnapshot() {
        val p = player ?: return
        val pos = p.currentPosition
        val dur = p.duration
        if (pos > 5_000L && dur > 0L) {
            app.prefs.saveWatchProgress(
                WatchProgress(
                    id = animeId,
                    slug = slug,
                    title = title,
                    isMovie = isMovie,
                    poster = poster,
                    backdrop = backdrop,
                    episodeNumber = episodeNumber,
                    positionMs = pos,
                    durationMs = dur,
                    updatedAt = System.currentTimeMillis()
                )
            )
        }
    }

    private fun formatTime(ms: Long): String {
        val totalSec = (ms / 1000L).coerceAtLeast(0L)
        val h = totalSec / 3600L
        val m = (totalSec % 3600L) / 60L
        val s = totalSec % 60L
        return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) {
            if (serverPickerVisible && event.keyCode == KeyEvent.KEYCODE_BACK) {
                setServerPickerVisible(false)
                return true
            }
            if (!osdVisible) {
                when (event.keyCode) {
                    KeyEvent.KEYCODE_DPAD_CENTER,
                    KeyEvent.KEYCODE_ENTER,
                    KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                        togglePlayPause()
                        setOsdVisible(true)
                        return true
                    }
                    KeyEvent.KEYCODE_DPAD_LEFT,
                    KeyEvent.KEYCODE_MEDIA_REWIND -> {
                        seekBy(-10_000L)
                        setOsdVisible(true)
                        return true
                    }
                    KeyEvent.KEYCODE_DPAD_RIGHT,
                    KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
                        seekBy(10_000L)
                        setOsdVisible(true)
                        return true
                    }
                    KeyEvent.KEYCODE_DPAD_UP,
                    KeyEvent.KEYCODE_DPAD_DOWN -> {
                        setOsdVisible(true)
                        return true
                    }
                }
            } else {
                scheduleOsdHide()
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private fun releasePlayer() {
        handler.removeCallbacks(progressTicker)
        handler.removeCallbacks(hideOsdRunnable)
        player?.release()
        player = null
    }

    override fun onPause() {
        super.onPause()
        saveProgressSnapshot()
        player?.pause()
    }

    override fun onDestroy() {
        resolveJob?.cancel()
        saveProgressSnapshot()
        releasePlayer()
        super.onDestroy()
    }

    companion object {
        const val EXTRA_ID = "id"
        const val EXTRA_SLUG = "slug"
        const val EXTRA_TITLE = "title"
        const val EXTRA_EPISODE = "episode"
        const val EXTRA_IS_MOVIE = "is_movie"
        const val EXTRA_POSTER = "poster"
        const val EXTRA_BACKDROP = "backdrop"
        const val EXTRA_EPISODES = "episodes"
    }
}
