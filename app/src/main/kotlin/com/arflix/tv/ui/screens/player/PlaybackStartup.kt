package com.arflix.tv.ui.screens.player

/**
 * How long the player waits for the first frame before it shows
 * "the source did not start in time".
 *
 * A movie or episode from the Coovery plugin is the only source, so giving up
 * early cannot switch to anything else. Resuming also has to read the file
 * index before the first picture, which takes longer than starting at 00:00.
 */
internal fun playbackStartupGiveUpMs(
    iptvVod: Boolean,
    solePluginSource: Boolean,
    resuming: Boolean,
    heavy: Boolean,
    initialTimeoutMs: Long
): Long {
    if (iptvVod) return IPTV_STARTUP_GIVE_UP_MS
    if (solePluginSource) {
        return if (resuming) PLUGIN_RESUME_STARTUP_GIVE_UP_MS else PLUGIN_STARTUP_GIVE_UP_MS
    }
    return (initialTimeoutMs + if (heavy) 12_000L else 8_000L).coerceAtMost(IPTV_STARTUP_GIVE_UP_MS)
}

internal const val IPTV_STARTUP_GIVE_UP_MS = 45_000L
internal const val PLUGIN_STARTUP_GIVE_UP_MS = 45_000L
internal const val PLUGIN_RESUME_STARTUP_GIVE_UP_MS = 60_000L
