package sk.ziacik.androidstreamplayer.desktop

import java.io.File
import java.net.ServerSocket
import java.nio.file.Files
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.StandardCopyOption
import java.util.Properties
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONArray
import org.json.JSONObject
import sk.ziacik.androidstreamplayer.catalog.MediaType
import sk.ziacik.androidstreamplayer.catalog.Movie
import sk.ziacik.androidstreamplayer.catalog.MovieBrowseController
import sk.ziacik.androidstreamplayer.catalog.MovieSearchController
import sk.ziacik.androidstreamplayer.catalog.SeriesController
import sk.ziacik.androidstreamplayer.catalog.TmdbMovieCatalog
import sk.ziacik.androidstreamplayer.search.BundledSkTorrentCredentialsStore
import sk.ziacik.androidstreamplayer.search.CompositeTorrentSearchProvider
import sk.ziacik.androidstreamplayer.search.KnabenTorrentSearchProvider
import sk.ziacik.androidstreamplayer.search.OkHttpSkTorrentSession
import sk.ziacik.androidstreamplayer.search.SkTorrentCredentials
import sk.ziacik.androidstreamplayer.search.SkTorrentSearchProvider
import sk.ziacik.androidstreamplayer.search.SkTorrentTorrentFileFetcher
import sk.ziacik.androidstreamplayer.search.TorrentSearchController
import sk.ziacik.androidstreamplayer.search.TorrentSearchResult
import sk.ziacik.androidstreamplayer.playback.PlaybackController
import sk.ziacik.androidstreamplayer.subtitle.OpenSubtitlesSubtitleProvider
import sk.ziacik.androidstreamplayer.torrent.TorrServerClient
import sk.ziacik.androidstreamplayer.torrent.TorrServerRuntime
import sk.ziacik.androidstreamplayer.torrent.TorrServerTorrentStreamer
import sk.ziacik.androidstreamplayer.torrent.TorrentStartupStats
import sk.ziacik.androidstreamplayer.watch.WatchProgressEntry
import sk.ziacik.androidstreamplayer.watch.WatchProgressJson
import sk.ziacik.androidstreamplayer.watch.WatchProgressRepository
import sk.ziacik.androidstreamplayer.watch.WatchProgressStorage

private fun config(): Properties = Properties().apply {
    val home = System.getProperty("user.home")
    val gradleHome = System.getenv("GRADLE_USER_HOME") ?: "$home/.gradle"
    val xdg = System.getenv("XDG_CONFIG_HOME") ?: "$home/.config"
    listOf(File(gradleHome, "gradle.properties"), File(xdg, "kino-gnome/config.properties"))
        .filter { it.isFile }
        .forEach { file -> file.inputStream().use { load(it) } }
}

private fun Properties.setting(env: String, key: String): String =
    System.getenv(env)?.takeIf { it.isNotBlank() } ?: getProperty(key, "")

private fun action(command: String, key: String = ""): JSONObject =
    JSONObject().put("command", command).put("key", key)

private fun row(title: String, description: String, action: JSONObject): JSONObject =
    JSONObject().put("title", title).put("description", description).put("action", action)

private fun page(title: String, rows: List<JSONObject>): JSONObject =
    JSONObject().put("title", title).put("rows", JSONArray(rows))

private class DesktopServer : AutoCloseable, TorrServerRuntime {
    private var child: Process? = null
    private var directory: File? = null
    private var client: TorrServerClient? = null

    private suspend fun ready(): TorrServerClient {
        if (child?.isAlive == true) {
            client?.let { return it }
        }
        close()
        val port = ServerSocket(0).use { it.localPort }
        val dir = Files.createTempDirectory("kino-torrserver-").toFile()
        directory = dir
        val binary = System.getenv("KINO_TORRSERVER") ?: "TorrServer"
        try {
            child = ProcessBuilder(binary, "--ip", "127.0.0.1", "--port", "$port", "--path", dir.absolutePath)
                .redirectErrorStream(true)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .apply { environment()["GODEBUG"] = "madvdontneed=1" }
                .start()
            val connection = TorrServerClient(baseUrl = "http://127.0.0.1:$port".toHttpUrl())
            connection.awaitReady()
            check(child?.isAlive == true) { "TorrServer exited during startup" }
            connection.configureStreamingSettings()
            connection.assertRamCache()
            client = connection
            return connection
        } catch (error: Exception) {
            close()
            throw error
        }
    }

    override suspend fun ensureReady() {
        ready()
    }

    override suspend fun prepareStreamUrl(magnet: String): String =
        ready().prepareStreamUrl(magnet)

    override suspend fun prepareStreamUrl(
        magnet: String,
        preferredFilePattern: String?,
        onStartupStats: (TorrentStartupStats) -> Unit,
    ): String = ready().prepareStreamUrl(
        magnet = magnet,
        preferredFilePattern = preferredFilePattern,
        onStartupStats = onStartupStats,
    )

    override suspend fun prepareStreamUrl(
        torrentFile: ByteArray,
        torrentFileName: String,
        preferredFilePattern: String?,
        onStartupStats: (TorrentStartupStats) -> Unit,
    ): String = ready().prepareStreamUrl(
        torrentFile = torrentFile,
        torrentFileName = torrentFileName,
        preferredFilePattern = preferredFilePattern,
        onStartupStats = onStartupStats,
    )

    override suspend fun stop() = withContext(Dispatchers.IO) { close() }

    @Synchronized
    override fun close() {
        child?.let { process ->
            process.destroy()
            if (!process.waitFor(2, TimeUnit.SECONDS)) {
                process.destroyForcibly()
                process.waitFor(2, TimeUnit.SECONDS)
            }
        }
        child = null
        client = null
        directory?.deleteRecursively()
        directory = null
    }
}

private class DesktopWatchStorage : WatchProgressStorage {
    private val file = File(
        System.getenv("XDG_DATA_HOME") ?: "${System.getProperty("user.home")}/.local/share",
        "kino-gnome/watch-progress.json",
    )

    override fun load(): List<WatchProgressEntry> =
        if (file.isFile) WatchProgressJson.decode(file.readText()) else emptyList()

    override fun save(entries: List<WatchProgressEntry>) {
        file.parentFile.mkdirs()
        val tmp = Files.createTempFile(file.parentFile.toPath(), ".watch-", ".tmp")
        try {
            Files.writeString(tmp, WatchProgressJson.encode(entries))
            try {
                Files.move(tmp, file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(tmp, file.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            Files.deleteIfExists(tmp)
        }
    }
}

private class Session(private val scope: CoroutineScope, settings: Properties, private val server: DesktopServer) {
    private val apiKey = settings.setting("TMDB_API_KEY", "tmdbApiKey")
    private val catalog = TmdbMovieCatalog(apiKey)
    private var browse: MovieBrowseController? = null
    private val search = MovieSearchController(scope, catalog)
    private val series = SeriesController(scope, catalog)
    private val watch = WatchProgressRepository(DesktopWatchStorage())
    private var active: Pair<Movie, TorrentSearchResult>? = null
    private var playbackId = 0L
    private var resumeMs = 0L
    private var lastRecordedAt = 0L
    private val credentials = BundledSkTorrentCredentialsStore(
        SkTorrentCredentials(
            settings.setting("SKTORRENT_USERNAME", "skTorrentUsername"),
            settings.setting("SKTORRENT_PASSWORD", "skTorrentPassword"),
        ),
    )
    private val http = OkHttpSkTorrentSession()
    private val provider = CompositeTorrentSearchProvider(
        listOf(KnabenTorrentSearchProvider(), SkTorrentSearchProvider(credentials, http)),
    )
    private val fetcher = SkTorrentTorrentFileFetcher(credentials, http)
    private val movies = mutableMapOf<String, Movie>()
    private val torrents = mutableMapOf<String, Pair<Movie, TorrentSearchResult>>()
    private var nextTorrent = 0L
    private val playerEvents = mutableListOf<JSONObject>()
    private val subtitles = OpenSubtitlesSubtitleProvider(
        apiKey = settings.setting("OPENSUBTITLES_API_KEY", "opensubtitlesApiKey"),
        cacheDir = File(
            System.getenv("XDG_CACHE_HOME") ?: "${System.getProperty("user.home")}/.cache",
            "kino-gnome/subtitles",
        ),
    )
    private val playback = PlaybackController(
        scope = scope,
        streamer = TorrServerTorrentStreamer(server, fetcher::fetch),
        subtitleSearch = subtitles::search,
        subtitleDownload = subtitles::download,
        onStreamReady = { source ->
            playerEvents.add(JSONObject().put("stream", source.uri).put("resumeMs", resumeMs))
        },
        onSubtitleSelected = { track ->
            playerEvents.add(JSONObject().put("subtitle", track?.path ?: JSONObject.NULL))
        },
    )

    private fun playbackReply(poll: Boolean = false): JSONObject {
        val state = playback.state.value
        val subtitleState = state.subtitles
        val reply = JSONObject()
            .put("playback", true)
            .put("playbackId", playbackId)
            .put("poll", poll)
            .put("status", state.status ?: JSONObject.NULL)
            .put("events", JSONArray(playerEvents.toList()))
            .put("subtitles", JSONObject()
                .put("searching", subtitleState.isSearching)
                .put("selected", subtitleState.selectedId ?: JSONObject.NULL)
                .put("loading", subtitleState.loadingId ?: JSONObject.NULL)
                .put("message", subtitleState.message ?: JSONObject.NULL)
                .put("options", JSONArray(subtitleState.options.map { option ->
                    JSONObject().put("id", option.id)
                        .put("label", option.label + " · " + option.release)
                })),
            )
        state.startupStats?.let { stats ->
            reply.put("stats", JSONObject()
                .put("seeders", stats.connectedSeeders)
                .put("peers", stats.activePeers)
                .put("speed", stats.downloadSpeedBytesPerSecond)
                .put("preloaded", stats.preloadedBytes)
                .put("target", stats.preloadSizeBytes))
        }
        playerEvents.clear()
        return reply
    }

    private fun recordProgress(request: JSONObject) {
        val progress = request.optJSONObject("progress") ?: return
        val (movie, result) = active ?: return
        if (progress.optLong("id", -1L) != playbackId) return
        val duration = progress.optLong("durationMs", 0L)
        val position = progress.optLong("positionMs", -1L)
        if (duration <= 0L || position < 0L) return
        val now = System.currentTimeMillis()
        if (request.optString("command") == "playback_state" && now - lastRecordedAt < 5_000L) return
        watch.record(movie, result, position, duration)
        lastRecordedAt = now
    }

    fun close() {
        playback.exit()
        series.clear()
    }

    private fun movieRow(movie: Movie): JSONObject {
        movies[movie.contentKey] = movie
        val info = listOfNotNull(
            movie.releaseYear?.toString(),
            movie.voteAverage?.let { "%.1f/10".format(it) },
            movie.overview,
        ).joinToString(" · ")
        return row(movie.displayTitle, info, action(
            if (movie.mediaType == MediaType.SERIES) "seasons" else "sources",
            movie.contentKey,
        ))
    }

    suspend fun execute(request: JSONObject): JSONObject {
        recordProgress(request)
        val key = request.optString("key")
        return when (request.getString("command")) {
            "trending", "search" -> {
                check(apiKey.isNotBlank()) { "Set TMDB_API_KEY or tmdbApiKey in your local configuration." }
                val trending = request.getString("command") == "trending"
                val found = if (trending) {
                    val controller = browse?.also { it.retry() }
                        ?: MovieBrowseController(scope, catalog::trending).also { browse = it }
                    val state = controller.state.first { !it.isLoading }
                    check(state.errorMessage == null) { state.errorMessage.orEmpty() }
                    state.trending
                } else {
                    val query = request.getString("query")
                    search.setQuery(query)
                    search.searchNow()
                    // Run the queued search coroutine before observing its terminal state.
                    yield()
                    val state = search.state.first { !it.isSearching }
                    check(state.errorMessage == null) { state.errorMessage.orEmpty() }
                    state.results
                }
                page(if (trending) "Trending" else "Search results", found.map(::movieRow))
            }
            "seasons" -> {
                val show = movies.getValue(key)
                series.open(show)
                val state = series.state.first { !it.isLoading }
                check(state.errorMessage == null) { state.errorMessage.orEmpty() }
                page(show.title, state.seasons.map { season ->
                    row(season.name, "${season.episodeCount} episodes",
                        action("episodes", key).put("season", season.number))
                })
            }
            "episodes" -> {
                val show = movies.getValue(key)
                val season = request.getInt("season")
                if (series.state.value.show?.contentKey != show.contentKey) {
                    series.open(show)
                    series.state.first { !it.isLoading }
                }
                series.selectSeason(season)
                val state = series.state.first { !it.isLoading }
                check(state.errorMessage == null) { state.errorMessage.orEmpty() }
                page("${show.title} · Season $season", state.episodes.map { episode ->
                    movieRow(series.episodeMovie(episode))
                })
            }
            "resume" -> page("Resume", watch.entries.value.map { entry ->
                val id = (++nextTorrent).toString()
                torrents[id] = entry.movie to entry.result
                row(entry.movie.displayTitle,
                    "${entry.positionMs / 60000} / ${entry.durationMs / 60000} min",
                    action("play", id).put("resumeMs", entry.positionMs))
            })
            "sources" -> {
                val movie = movies.getValue(key)
                val controller = TorrentSearchController(scope, catalog, provider)
                try {
                    controller.open(movie)
                    val state = controller.state.first { !it.isSearching }
                    check(state.errorMessage == null) { state.errorMessage.orEmpty() }
                    page(movie.displayTitle, state.results.map { result ->
                        val id = (++nextTorrent).toString()
                        torrents[id] = movie to result
                        val info = listOfNotNull(
                            result.source,
                            result.seeders?.let { "$it seeds" },
                            result.quality,
                            result.releaseInfo.videoCodec?.label,
                            result.releaseInfo.audioCodec?.label,
                            result.releaseInfo.languages.takeIf { it.isNotEmpty() }?.joinToString(", "),
                            result.sizeBytes?.let { "%.2f GiB".format(it / 1073741824.0) },
                        ).joinToString(" · ")
                        row(result.title, info, action("play", id))
                    })
                } finally {
                    controller.clear()
                }
            }
            "play" -> {
                val (movie, result) = torrents.getValue(key)
                playerEvents.clear()
                active = movie to result
                playbackId += 1
                resumeMs = request.optLong("resumeMs", 0L)
                lastRecordedAt = 0L
                playback.play(movie, result)
                playbackReply()
            }
            "playback_state" -> playbackReply(poll = true)
            "subtitle" -> {
                val option = if (key == "off") null else
                    playback.state.value.subtitles.options.firstOrNull { it.id == key }
                        ?: error("Unknown subtitle option")
                playback.selectSubtitle(option)
                playbackReply()
            }
            "stop" -> {
                playback.exit()
                active = null
                playerEvents.clear()
                playbackReply()
            }
            else -> error("Unknown desktop command")
        }
    }
}

fun main() = runBlocking {
    val server = DesktopServer()
    val hook = Thread { server.close() }
    Runtime.getRuntime().addShutdownHook(hook)
    try {
        val session = Session(this, config(), server)
        val input = System.`in`.bufferedReader()
        while (true) {
            val line = withContext(Dispatchers.IO) { input.readLine() } ?: break
            val response = try {
                session.execute(JSONObject(line))
            } catch (error: Exception) {
                JSONObject().put("error", error.message ?: "Request failed")
            }
            println(response.toString())
        }
        session.close()
    } finally {
        server.close()
        Runtime.getRuntime().removeShutdownHook(hook)
    }
}
