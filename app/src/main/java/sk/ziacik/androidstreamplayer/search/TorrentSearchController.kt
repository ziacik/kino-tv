package sk.ziacik.androidstreamplayer.search

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import sk.ziacik.androidstreamplayer.catalog.Movie
import sk.ziacik.androidstreamplayer.catalog.MovieCatalog

class TorrentSearchController(
	private val scope: CoroutineScope,
	private val catalog: MovieCatalog,
	private val provider: TorrentSearchProvider,
	private val releaseParser: TorrentReleaseParser = DefaultTorrentReleaseParser,
) {
	private val mutableState = MutableStateFlow(TorrentSearchUiState())
	val state: StateFlow<TorrentSearchUiState> = mutableState.asStateFlow()

	private var searchJob: Job? = null
	private var generation = 0L

	/** Re-entering the same detail must not restart a completed or active search. */
	fun ensureOpen(movie: Movie) {
		if (state.value.movie?.contentKey != movie.contentKey) open(movie)
	}

	fun open(movie: Movie) {
		searchJob?.cancel()
		generation += 1
		val currentGeneration = generation

		mutableState.value = TorrentSearchUiState(
			movie = movie,
			isSearching = true,
		)

		searchJob = scope.launch {
			val imdbId = if (movie.isDirectSearch) null else try {
				catalog.externalIds(movie).imdbId ?: movie.imdbId
			} catch (error: CancellationException) {
				throw error
			} catch (_: Throwable) {
				movie.imdbId
			}
 
			val localizedTitles = if (movie.isDirectSearch) emptyList() else try {
				catalog.localizedTitles(movie)
			} catch (error: CancellationException) {
				throw error
			} catch (_: Exception) {
				emptyList()
			}

			val request = MovieTorrentSearchRequest(
				tmdbId = movie.tmdbId,
				imdbId = imdbId,
				title = movie.title,
				originalTitle = movie.originalTitle,
				year = movie.releaseYear,
				mediaType = movie.mediaType,
				seriesTitle = movie.seriesTitle,
				originalSeriesTitle = movie.originalSeriesTitle,
				seasonNumber = movie.seasonNumber,
				episodeNumber = movie.episodeNumber,
				localizedTitles = localizedTitles,
			)

			try {
				val results = provider.search(request)
					.map { result ->
						result.copy(preferredFilePattern = request.episodeCode)
					}
					.map(::enrichReleaseInfo)
				if (generation != currentGeneration) return@launch

				mutableState.value = TorrentSearchUiState(
					movie = movie,
					results = results,
				)
			} catch (error: CancellationException) {
				throw error
			} catch (error: Throwable) {
				if (generation != currentGeneration) return@launch

				mutableState.value = TorrentSearchUiState(
					movie = movie,
					errorMessage = (error as? SearchProviderException)?.message ?: "Search failed",
				)
			}
		}
	}

	fun retry() {
		state.value.movie?.let(::open)
	}

	fun clear() {
		searchJob?.cancel()
		searchJob = null
		generation += 1
		mutableState.value = TorrentSearchUiState()
	}

	private fun enrichReleaseInfo(result: TorrentSearchResult): TorrentSearchResult {
		val info = runCatching { releaseParser.parse(result.title) }
			.getOrElse { return result }
		return result.copy(
			quality = info.resolution?.releaseLabel ?: result.quality,
			releaseInfo = info,
		)
	}
}
