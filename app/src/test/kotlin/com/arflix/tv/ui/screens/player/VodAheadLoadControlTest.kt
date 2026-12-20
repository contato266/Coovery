package com.arflix.tv.ui.screens.player

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VodAheadLoadControlTest {
    @Test
    fun `keeps loading after play while the ahead window is still short`() {
        assertTrue(
            shouldKeepLoadingAhead(
                bufferedDurationUs = 8_000_000L,
                aheadBufferUs = 45_000_000L,
                allocatedBytes = 180 * 1024 * 1024,
                hardBufferBytes = 256 * 1024 * 1024,
                delegateWantsLoad = false,
            )
        )
    }

    @Test
    fun `stops at the heap ceiling even if the ahead window is short`() {
        assertFalse(
            shouldKeepLoadingAhead(
                bufferedDurationUs = 8_000_000L,
                aheadBufferUs = 45_000_000L,
                allocatedBytes = 256 * 1024 * 1024,
                hardBufferBytes = 256 * 1024 * 1024,
                delegateWantsLoad = false,
            )
        )
    }

    @Test
    fun `after the ahead window is filled the normal load control decides`() {
        assertFalse(
            shouldKeepLoadingAhead(
                bufferedDurationUs = 50_000_000L,
                aheadBufferUs = 45_000_000L,
                allocatedBytes = 120 * 1024 * 1024,
                hardBufferBytes = 256 * 1024 * 1024,
                delegateWantsLoad = false,
            )
        )
        assertTrue(
            shouldKeepLoadingAhead(
                bufferedDurationUs = 50_000_000L,
                aheadBufferUs = 45_000_000L,
                allocatedBytes = 120 * 1024 * 1024,
                hardBufferBytes = 256 * 1024 * 1024,
                delegateWantsLoad = true,
            )
        )
    }
}
