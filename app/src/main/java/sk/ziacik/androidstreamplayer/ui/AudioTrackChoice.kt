package sk.ziacik.androidstreamplayer.ui

import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import java.util.Locale

@UnstableApi
internal data class AudioTrackChoice(
    val id: String,
    val title: String,
    val detail: String,
    val supported: Boolean,
    val selected: Boolean,
    val override: TrackSelectionOverride,
)

internal fun audioPreferenceKey(resultId: String, filePattern: String?, title: String): String =
    listOf(resultId, filePattern.orEmpty(), title).joinToString("|") { "${it.length}:$it" }

internal fun audioLanguageName(language: String?): String? {
    val tag = language?.takeIf { it.isNotBlank() && it != "und" } ?: return null
    return when (tag.lowercase(Locale.ROOT)) {
        "sk", "slk", "slo" -> "Slovak"
        "cs", "ces", "cze" -> "Czech"
        else -> Locale.forLanguageTag(tag).getDisplayLanguage(Locale.ENGLISH).ifBlank { tag }
    }
}

internal fun audioCodecName(mimeType: String?): String? = when (mimeType) {
    null -> null
    "audio/mp4a-latm" -> "AAC"
    "audio/ac3" -> "AC3"
    "audio/eac3" -> "E-AC3"
    "audio/eac3-joc" -> "E-AC3 Atmos"
    "audio/true-hd" -> "TrueHD"
    "audio/vnd.dts" -> "DTS"
    "audio/vnd.dts.hd" -> "DTS-HD"
    "audio/mpeg" -> "MP3"
    "audio/raw" -> "PCM"
    else -> mimeType.substringAfter('/').uppercase(Locale.ROOT)
}

internal fun audioChannelName(channelCount: Int): String? = when (channelCount) {
    1 -> "Mono"
    2 -> "Stereo"
    6 -> "5.1"
    8 -> "7.1"
    in 3..Int.MAX_VALUE -> "$channelCount channels"
    else -> null
}

@UnstableApi
internal fun Tracks.audioChoices(): List<AudioTrackChoice> = buildList {
    for (group in groups) {
        if (group.type != C.TRACK_TYPE_AUDIO) continue
        for (index in 0 until group.length) {
            val format = group.getTrackFormat(index)
            val supported = group.isTrackSupported(index)
            val number = size + 1
            val language = audioLanguageName(format.language)
            val label = format.label?.takeIf { it.isNotBlank() }
            val title = listOfNotNull(language, label?.takeUnless { it.equals(language, ignoreCase = true) })
                .joinToString(" · ").ifBlank { "Track $number" }
            val detail = listOfNotNull(
                "Track $number",
                audioCodecName(format.sampleMimeType),
                audioChannelName(format.channelCount),
                if (!supported) "Unsupported" else null,
            ).joinToString(" · ")
            val id = listOf(
                number.toString(), format.id.orEmpty(), format.language.orEmpty(),
                label.orEmpty(), format.sampleMimeType.orEmpty(), format.channelCount.toString(),
            ).joinToString("|") { "${it.length}:$it" }
            add(AudioTrackChoice(
                id = id,
                title = title,
                detail = detail,
                supported = supported,
                selected = group.isTrackSelected(index),
                override = TrackSelectionOverride(group.mediaTrackGroup, index),
            ))
        }
    }
}

@UnstableApi
internal fun Player.selectAudioChoice(choice: AudioTrackChoice) {
    if (!choice.supported || !isCommandAvailable(Player.COMMAND_SET_TRACK_SELECTION_PARAMETERS)) return
    trackSelectionParameters = trackSelectionParameters.buildUpon()
        .setOverrideForType(choice.override)
        .build()
}
