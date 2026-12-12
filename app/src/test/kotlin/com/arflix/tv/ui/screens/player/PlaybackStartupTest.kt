package com.arflix.tv.ui.screens.player

import org.junit.Assert.assertEquals
import org.junit.Test

class PlaybackStartupTest {
    @Test
    fun `plugin playback waits long enough for the only source to open`() {
        assertEquals(
            PLUGIN_STARTUP_GIVE_UP_MS,
            playbackStartupGiveUpMs(
                iptvVod = false,
                solePluginSource = true,
                resuming = false,
                heavy = false,
                initialTimeoutMs = 6_000L
            )
        )
    }

    @Test
    fun `resuming a plugin title waits for the file index`() {
        assertEquals(
            PLUGIN_RESUME_STARTUP_GIVE_UP_MS,
            playbackStartupGiveUpMs(
                iptvVod = false,
                solePluginSource = true,
                resuming = true,
                heavy = true,
                initialTimeoutMs = 6_000L
            )
        )
    }

    @Test
    fun `other sources keep the short startup window`() {
        assertEquals(14_000L, playbackStartupGiveUpMs(false, false, false, false, 6_000L))
        assertEquals(18_000L, playbackStartupGiveUpMs(false, false, false, true, 6_000L))
        assertEquals(IPTV_STARTUP_GIVE_UP_MS, playbackStartupGiveUpMs(true, false, true, true, 6_000L))
    }
}
