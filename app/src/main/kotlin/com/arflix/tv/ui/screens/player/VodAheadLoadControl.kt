@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.arflix.tv.ui.screens.player

import androidx.media3.common.Timeline
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.analytics.PlayerId
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.TrackGroupArray
import androidx.media3.exoplayer.trackselection.ExoTrackSelection
import androidx.media3.exoplayer.upstream.Allocator

/**
 * Keeps a movie or episode downloading ahead after play starts.
 *
 * [DefaultLoadControl][androidx.media3.exoplayer.DefaultLoadControl] stops as soon as the
 * byte target is reached, even when only a few seconds are buffered. Playback then catches
 * that short stretch and freezes. This control keeps loading until [aheadBufferUs] is filled,
 * and still stops at [hardBufferBytes] so a high-bitrate file cannot exhaust the heap.
 */
internal class VodAheadLoadControl(
    private val delegate: LoadControl,
    private val aheadBufferUs: Long,
    private val hardBufferBytes: Int,
) : LoadControl {
    override fun onPrepared(playerId: PlayerId) = delegate.onPrepared(playerId)

    override fun onTracksSelected(
        parameters: LoadControl.Parameters,
        trackGroups: TrackGroupArray,
        trackSelections: Array<out ExoTrackSelection?>,
    ) = delegate.onTracksSelected(parameters, trackGroups, trackSelections)

    override fun onStopped(playerId: PlayerId) = delegate.onStopped(playerId)

    override fun onReleased(playerId: PlayerId) = delegate.onReleased(playerId)

    override fun getAllocator(playerId: PlayerId): Allocator = delegate.getAllocator(playerId)

    override fun getBackBufferDurationUs(playerId: PlayerId): Long =
        delegate.getBackBufferDurationUs(playerId)

    override fun retainBackBufferFromKeyframe(playerId: PlayerId): Boolean =
        delegate.retainBackBufferFromKeyframe(playerId)

    override fun shouldContinueLoading(parameters: LoadControl.Parameters): Boolean {
        val delegateWantsLoad = delegate.shouldContinueLoading(parameters)
        val allocatedBytes = delegate.getAllocator(parameters.playerId).totalBytesAllocated
        return shouldKeepLoadingAhead(
            bufferedDurationUs = parameters.bufferedDurationUs,
            aheadBufferUs = aheadBufferUs,
            allocatedBytes = allocatedBytes,
            hardBufferBytes = hardBufferBytes,
            delegateWantsLoad = delegateWantsLoad,
        )
    }

    override fun shouldContinuePreloading(
        playerId: PlayerId,
        timeline: Timeline,
        mediaPeriodId: MediaSource.MediaPeriodId,
        bufferedDurationUs: Long,
    ): Boolean = delegate.shouldContinuePreloading(playerId, timeline, mediaPeriodId, bufferedDurationUs)

    override fun shouldStartPlayback(parameters: LoadControl.Parameters): Boolean =
        delegate.shouldStartPlayback(parameters)
}

/**
 * After play, keep the download going while the picture has less than [aheadBufferUs]
 * ahead of it. The heap ceiling still wins, so loading cannot grow without bound.
 */
internal fun shouldKeepLoadingAhead(
    bufferedDurationUs: Long,
    aheadBufferUs: Long,
    allocatedBytes: Int,
    hardBufferBytes: Int,
    delegateWantsLoad: Boolean,
): Boolean {
    if (hardBufferBytes > 0 && allocatedBytes >= hardBufferBytes) return delegateWantsLoad
    if (aheadBufferUs > 0L && bufferedDurationUs < aheadBufferUs) return true
    return delegateWantsLoad
}
