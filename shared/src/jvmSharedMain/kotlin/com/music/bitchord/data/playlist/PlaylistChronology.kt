package com.music.bitchord.data.playlist

import com.music.bitchord.data.model.Song

/**
 * Stable, cache-local insertion order, not an invented date. Playlist browse
 * rows do not contain an added-at timestamp. Existing entries retain their
 * sequence even if YouTube changes its custom row order. Unseen entries
 * receive newer sequence numbers, preserving their relative server order.
 *
 * First snapshots use their received order as a best-effort baseline:
 * - [newestFirst] = `true` (Liked Music `VLLM`): first row newest, last oldest.
 * - [newestFirst] = `false` (user playlists): first row oldest, last newest.
 */
fun preservePlaylistAddedOrder(
    previous: List<Song>?,
    incoming: List<Song>,
    newestFirst: Boolean = true,
): List<Song> {
    if (previous.isNullOrEmpty()) {
        return incoming.mapIndexed { index, song ->
            val fallback = if (newestFirst) (incoming.size - index).toLong() else (index + 1).toLong()
            song.copy(playlistAddedOrdinal = song.playlistAddedOrdinal ?: fallback)
        }
    }
    val baseline = previous.mapIndexed { index, song ->
        val fallback = if (newestFirst) (previous.size - index).toLong() else (index + 1).toLong()
        song.copy(playlistAddedOrdinal = song.playlistAddedOrdinal ?: fallback)
    }
    val known = baseline.associateBy(::playlistEntryKey)
    val knownWithoutSetId = baseline
        .filter { it.setVideoId.isNullOrBlank() }
        .associateBy { it.videoId }
    fun existingOrdinal(song: Song): Long? =
        known[playlistEntryKey(song)]?.playlistAddedOrdinal
            ?: knownWithoutSetId[song.videoId]?.playlistAddedOrdinal

    var highest = baseline.maxOfOrNull { it.playlistAddedOrdinal ?: 0L } ?: 0L
    val assigned = HashMap<String, Long>()
    if (newestFirst) {
        val unseen = incoming.filter { existingOrdinal(it) == null }
        // Liked Music lists recent additions before older entries.
        unseen.asReversed().forEach { assigned[playlistEntryKey(it)] = ++highest }
    } else {
        val firstKnownIndex = incoming.indexOfFirst { existingOrdinal(it) != null }
        if (firstKnownIndex < 0) {
            incoming.forEach { assigned[playlistEntryKey(it)] = ++highest }
        } else {
            // Tail-appended tracks (standard YouTube Music playlist order): forward order, last = newest.
            for (i in (firstKnownIndex + 1) until incoming.size) {
                val song = incoming[i]
                if (existingOrdinal(song) == null) {
                    assigned[playlistEntryKey(song)] = ++highest
                }
            }
            // Head-prepended tracks (if user configured YouTube playlist as "Newest first"): reverse order, index 0 = newest.
            for (i in (firstKnownIndex - 1) downTo 0) {
                val song = incoming[i]
                if (existingOrdinal(song) == null) {
                    assigned[playlistEntryKey(song)] = ++highest
                }
            }
        }
    }
    return incoming.map { song ->
        val key = playlistEntryKey(song)
        song.copy(playlistAddedOrdinal = existingOrdinal(song) ?: assigned[key])
    }
}
