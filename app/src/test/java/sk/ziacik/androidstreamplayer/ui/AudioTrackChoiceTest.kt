package sk.ziacik.androidstreamplayer.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AudioTrackChoiceTest {
    @Test
    fun languageNamesHandleCommonTorrentLanguageCodes() {
        listOf("sk", "slk", "slo").forEach { assertEquals("Slovak", audioLanguageName(it)) }
        listOf("cs", "ces", "cze").forEach { assertEquals("Czech", audioLanguageName(it)) }
        assertEquals("English", audioLanguageName("en"))
        assertNull(audioLanguageName("und"))
        assertNull(audioLanguageName(null))
    }

    @Test
    fun metadataLabelsDoNotInventMissingChannelCounts() {
        assertEquals("AC3", audioCodecName("audio/ac3"))
        assertEquals("AAC", audioCodecName("audio/mp4a-latm"))
        assertEquals("Stereo", audioChannelName(2))
        assertEquals("5.1", audioChannelName(6))
        assertEquals("7.1", audioChannelName(8))
        assertNull(audioChannelName(-1))
        assertNull(audioCodecName(null))
    }

    @Test
    fun preferenceSeparatesSourcesAndEpisodeFiles() {
        val key = audioPreferenceKey("torrent", "S01E01", "Title")
        assertEquals(key, audioPreferenceKey("torrent", "S01E01", "Title"))
        assertNotEquals(key, audioPreferenceKey("torrent", "S01E02", "Title"))
        assertNotEquals(key, audioPreferenceKey("other", "S01E01", "Title"))
    }
}
