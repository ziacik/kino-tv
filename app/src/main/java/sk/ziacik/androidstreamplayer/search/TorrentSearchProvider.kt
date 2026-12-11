package sk.ziacik.androidstreamplayer.search

fun interface TorrentSearchProvider {
	suspend fun search(movie: MovieTorrentSearchRequest): List<TorrentSearchResult>
}

internal class SearchProviderException(message: String) : java.io.IOException(message)
