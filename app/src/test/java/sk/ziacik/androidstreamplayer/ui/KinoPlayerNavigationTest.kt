package sk.ziacik.androidstreamplayer.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class KinoPlayerNavigationTest {
    @Test
    fun hiddenOverlayHorizontalKeySeeksWithoutOpeningOverlay() {
        val action = kinoHorizontalAction(
            overlayVisible = false,
            focus = KinoPlayerFocus.PLAY_PAUSE,
            direction = -1,
            repeatCount = 0,
        )

        assertEquals(KinoPlayerAction.SeekBy(-10_000L, showOverlay = false), action)
    }

    @Test
    fun holdingHorizontalKeyWithHiddenOverlayStartsProgressScrub() {
        val action = kinoHorizontalAction(
            overlayVisible = false,
            focus = KinoPlayerFocus.PLAY_PAUSE,
            direction = 1,
            repeatCount = 1,
        )

        assertEquals(KinoPlayerAction.StartScrub(10_000L), action)
    }

    @Test
    fun centerKeyRevealsHiddenOverlayWithoutActivatingPlaybackControl() {
        assertEquals(KinoPlayerCenterAction.SHOW_OVERLAY, kinoCenterAction(false))
        assertEquals(KinoPlayerCenterAction.ACTIVATE_FOCUSED_CONTROL, kinoCenterAction(true))
    }

    @Test
    fun visibleOverlayHorizontalKeyMovesDirectlyBetweenSubtitlesAndPlayback() {
        assertEquals(
            KinoPlayerAction.MoveFocus(KinoPlayerFocus.SUBTITLES),
            kinoHorizontalAction(true, KinoPlayerFocus.PLAY_PAUSE, -1, 0),
        )
        assertEquals(
            KinoPlayerAction.MoveFocus(KinoPlayerFocus.PLAY_PAUSE),
            kinoHorizontalAction(true, KinoPlayerFocus.SUBTITLES, 1, 0),
        )
        assertEquals(
            KinoPlayerAction.MoveFocus(KinoPlayerFocus.PLAY_PAUSE),
            kinoHorizontalAction(true, KinoPlayerFocus.PLAY_PAUSE, 1, 0),
        )
    }

    @Test
    fun audioAndSubtitleControlsAreAdjacentAndLeftEdgeDoesNotWrap() {
        assertEquals(
            KinoPlayerAction.MoveFocus(KinoPlayerFocus.AUDIO),
            kinoHorizontalAction(true, KinoPlayerFocus.SUBTITLES, -1, 0),
        )
        assertEquals(
            KinoPlayerAction.MoveFocus(KinoPlayerFocus.SUBTITLES),
            kinoHorizontalAction(true, KinoPlayerFocus.AUDIO, 1, 0),
        )
        assertEquals(
            KinoPlayerAction.MoveFocus(KinoPlayerFocus.AUDIO),
            kinoHorizontalAction(true, KinoPlayerFocus.AUDIO, -1, 0),
        )
        assertEquals(KinoPlayerFocus.PROGRESS, kinoVerticalFocus(KinoPlayerFocus.AUDIO, -1))
    }

    @Test
    fun progressFocusUsesAcceleratingScrubInsteadOfButtonNavigation() {
        assertEquals(
            KinoPlayerAction.ScrubBy(10_000L),
            kinoHorizontalAction(
                overlayVisible = true,
                focus = KinoPlayerFocus.PROGRESS,
                direction = 1,
                repeatCount = 0,
            ),
        )
        assertEquals(
            KinoPlayerAction.ScrubBy(30_000L),
            kinoHorizontalAction(
                overlayVisible = true,
                focus = KinoPlayerFocus.PROGRESS,
                direction = 1,
                repeatCount = 10,
            ),
        )
        assertEquals(
            KinoPlayerAction.ScrubBy(60_000L),
            kinoHorizontalAction(
                overlayVisible = true,
                focus = KinoPlayerFocus.PROGRESS,
                direction = 1,
                repeatCount = 30,
            ),
        )
        assertEquals(
            KinoPlayerAction.ScrubBy(300_000L),
            kinoHorizontalAction(
                overlayVisible = true,
                focus = KinoPlayerFocus.PROGRESS,
                direction = 1,
                repeatCount = 60,
            ),
        )
    }

    @Test
    fun upAndDownMoveBetweenControlsAndProgress() {
        assertEquals(
            KinoPlayerFocus.PROGRESS,
            kinoVerticalFocus(KinoPlayerFocus.PLAY_PAUSE, direction = -1),
        )
        assertEquals(
            KinoPlayerFocus.PLAY_PAUSE,
            kinoVerticalFocus(KinoPlayerFocus.PROGRESS, direction = 1),
        )
    }
}
