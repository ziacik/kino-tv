package sk.ziacik.androidstreamplayer.search

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.supervisorScope

internal class CompositeTorrentSearchProvider(
	private val providers: List<TorrentSearchProvider>,
) : TorrentSearchProvider {
	override suspend fun search(movie: MovieTorrentSearchRequest): List<TorrentSearchResult> =
		supervisorScope {
			val outcomes = providers
				.map { provider ->
					async {
						try {
							Result.success(provider.search(movie))
						} catch (error: CancellationException) {
							throw error
						} catch (error: Exception) {
							val message = if (error is SearchProviderException) {
								error.message ?: "Source search failed."
							} else {
								"${provider.javaClass.simpleName.ifBlank { "Source" }}: search failed (${error.javaClass.simpleName})."
							}
							Result.failure(SearchProviderException(message))
						}
					}
				}
				.awaitAll()
			val results = outcomes.flatMap { it.getOrDefault(emptyList()) }
			val failures = outcomes.mapNotNull { it.exceptionOrNull()?.message }
			if (results.isEmpty() && failures.isNotEmpty()) {
				throw SearchProviderException(failures.joinToString("\n"))
			}

			val merged = linkedMapOf<String, TorrentSearchResult>()
			results.forEach { result ->
				val key = result.deduplicationKey()
				val existing = merged[key]
				if (existing == null) {
					merged[key] = result
				} else {
					val preferred = if (result.seederCount() > existing.seederCount()) result else existing
					val authenticatedTorrentUrl = result.torrentFileUrl ?: existing.torrentFileUrl
					merged[key] = preferred.copy(
						torrentFileUrl = authenticatedTorrentUrl,
					)
				}
			}

			merged.values.sortedWith(
				compareByDescending<TorrentSearchResult> { it.seederCount() }
					.thenBy { it.title.lowercase() },
			)
		}

	private fun TorrentSearchResult.deduplicationKey(): String {
		val infoHash = INFO_HASH_REGEX.find(magnetUri)
			?.groupValues
			?.getOrNull(1)
			?.lowercase()
		return infoHash?.let { "hash:$it" } ?: "id:${id.lowercase()}"
	}

	private fun TorrentSearchResult.seederCount(): Int = seeders ?: -1

	private companion object {
		val INFO_HASH_REGEX = Regex("""(?i)[?&]xt=urn:btih:([A-Za-z0-9]+)""")
	}
}
