package sk.ziacik.androidstreamplayer.torrent

internal class LocalTorrServerRuntime(
    private val process: TorrServerProcess,
    private val client: TorrServerClient,
) : TorrServerRuntime {
    override suspend fun ensureReady() {
        process.ensureStarted()
    }

    override suspend fun prepareStreamUrl(magnet: String): String =
        client.prepareStreamUrl(magnet)

    override suspend fun prepareStreamUrl(
        magnet: String,
        onStartupStats: (TorrentStartupStats) -> Unit,
    ): String = client.prepareStreamUrl(
        magnet = magnet,
        onStartupStats = onStartupStats,
    )

    override suspend fun prepareStreamUrl(
        magnet: String,
        preferredFilePattern: String?,
        onStartupStats: (TorrentStartupStats) -> Unit,
    ): String = client.prepareStreamUrl(
        magnet = magnet,
        preferredFilePattern = preferredFilePattern,
        onStartupStats = onStartupStats,
    )

    override suspend fun prepareStreamUrl(
        torrentFile: ByteArray,
        torrentFileName: String,
        preferredFilePattern: String?,
        onStartupStats: (TorrentStartupStats) -> Unit,
    ): String = client.prepareStreamUrl(
        torrentFile = torrentFile,
        torrentFileName = torrentFileName,
        preferredFilePattern = preferredFilePattern,
        onStartupStats = onStartupStats,
    )

    override suspend fun stop() {
        process.stop()
    }
}
