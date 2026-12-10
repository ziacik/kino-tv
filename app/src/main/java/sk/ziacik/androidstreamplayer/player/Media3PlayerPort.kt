package sk.ziacik.androidstreamplayer.player

import android.content.Context
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import java.io.File
import sk.ziacik.androidstreamplayer.subtitle.SubtitleTrack
import sk.ziacik.androidstreamplayer.torrent.TorrentSource

@UnstableApi
class Media3PlayerPort(context: Context) : PlayerPort {
	override val player: ExoPlayer = ExoPlayer.Builder(context).build()

	private var currentSource: TorrentSource? = null
	private var currentSubtitle: SubtitleTrack? = null

	override fun prepare(source: TorrentSource) {
		currentSource = source
		currentSubtitle = null
		// Reset the previous source's override; only an explicit saved choice can override this default.
		val playbackPlayer: Player = player
		playbackPlayer.trackSelectionParameters = playbackPlayer.trackSelectionParameters
			.buildUpon()
			.clearOverridesOfType(C.TRACK_TYPE_AUDIO)
			.setPreferredAudioLanguages("sk", "cs")
			.build()
		player.setMediaItem(mediaItem(source, null))
		player.prepare()
	}

	fun selectSubtitle(subtitle: SubtitleTrack?) {
		val source = currentSource ?: return
		val positionMs = player.currentPosition.coerceAtLeast(0L)
		currentSubtitle = subtitle
		player.setMediaItem(mediaItem(source, subtitle), positionMs)
		player.prepare()
	}

	private fun mediaItem(source: TorrentSource, subtitle: SubtitleTrack?): MediaItem =
		MediaItem.Builder()
			.setUri(source.uri)
			.apply {
				subtitle?.let { track ->
					setSubtitleConfigurations(
						listOf(
							MediaItem.SubtitleConfiguration.Builder(
								Uri.fromFile(File(track.path)),
							)
								.setMimeType(track.mimeType)
								.setLanguage(track.language)
								.setLabel(track.label)
								.setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
								.build(),
						),
					)
				}
			}
			.build()

	override fun play() {
		player.play()
	}

	override fun pause() {
		player.pause()
	}

	override fun release() {
		player.release()
	}
}
