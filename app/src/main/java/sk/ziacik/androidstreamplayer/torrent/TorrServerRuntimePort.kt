package sk.ziacik.androidstreamplayer.torrent

internal interface TorrServerRuntime {
    suspend fun ensureReady()
    suspend fun prepareStreamUrl(magnet: String): String
    suspend fun prepareStreamUrl(
        magnet: String,
        onStartupStats: (TorrentStartupStats) -> Unit,
    ): String = prepareStreamUrl(magnet)
    suspend fun prepareStreamUrl(
        magnet: String,
        preferredFilePattern: String?,
        onStartupStats: (TorrentStartupStats) -> Unit,
    ): String = prepareStreamUrl(magnet, onStartupStats)
    suspend fun prepareStreamUrl(
        torrentFile: ByteArray,
        torrentFileName: String,
        preferredFilePattern: String?,
        onStartupStats: (TorrentStartupStats) -> Unit,
    ): String = throw UnsupportedOperationException("Torrent file upload is not supported")
    suspend fun stop()
}
