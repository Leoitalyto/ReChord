package com.music.bitchord.data.playlist

import com.music.bitchord.data.YtMusicRepository
import com.music.bitchord.data.model.Song

/** Where a locally confirmed addition belongs when reconciling against an eventually-consistent server. */
enum class PlaylistInsertPosition {
    HEAD,
    TAIL,
}

/**
 * A confirmed local playlist edit kept briefly while YouTube Music's eventually-consistent
 * browse feeds catch up. Automatically settles as soon as the server reflects the edit,
 * or expires after its TTL so external edits on other devices always remain authoritative.
 */
sealed interface PendingPlaylistMutation {
    val videoId: String
    val confirmedAtMs: Long
    val mutationKey: String

    data class Added(
        val song: Song,
        override val confirmedAtMs: Long,
        val position: PlaylistInsertPosition,
    ) : PendingPlaylistMutation {
        override val videoId: String get() = song.videoId
        override val mutationKey: String get() = playlistEntryKey(song)
    }

    data class Removed(
        override val videoId: String,
        val setVideoId: String?,
        override val confirmedAtMs: Long,
    ) : PendingPlaylistMutation {
        override val mutationKey: String
            get() = setVideoId?.takeIf(String::isNotBlank)?.let { "entry:$it" } ?: "video:$videoId"
    }
}

data class ReconciledPlaylist(
    val songs: List<Song>,
    val remainingPending: Map<String, PendingPlaylistMutation>,
)

/**
 * Whether [browseId]'s natural server/storage order lists newest additions first (index 0).
 * Liked Music (`VLLM`), offline Liked songs, and Spotify Liked Songs are newest-first;
 * standard user playlists append additions at the end (oldest-first).
 */
fun isNewestFirstPlaylist(browseId: String): Boolean =
    browseId == YtMusicRepository.LIKED_MUSIC ||
        browseId == "local:offline:liked" ||
        browseId == "spotify:playlist:liked"

/**
 * Records a confirmed local [mutation] into [current], resolving any opposite pending entry
 * for the same track/slot so rapid Like -> Unlike -> Like sequences stay coherent.
 */
fun recordPendingMutation(
    current: Map<String, PendingPlaylistMutation>,
    mutation: PendingPlaylistMutation,
): Map<String, PendingPlaylistMutation> {
    val next = LinkedHashMap(current)
    when (mutation) {
        is PendingPlaylistMutation.Added -> {
            val addSetId = mutation.song.setVideoId?.takeIf(String::isNotBlank)
            next.entries.removeIf { (_, existing) ->
                existing is PendingPlaylistMutation.Removed &&
                    existing.videoId == mutation.videoId &&
                    (existing.setVideoId.isNullOrBlank() || existing.setVideoId == addSetId)
            }
            // Replace any earlier pending add for the same videoId when adding without setVideoId
            // (e.g., VLLM like) so duplicate rows are never injected.
            if (addSetId == null) {
                next.entries.removeIf { (_, existing) ->
                    existing is PendingPlaylistMutation.Added && existing.videoId == mutation.videoId
                }
            }
            next[mutation.mutationKey] = mutation
        }
        is PendingPlaylistMutation.Removed -> {
            val removeSetId = mutation.setVideoId?.takeIf(String::isNotBlank)
            next.entries.removeIf { (_, existing) ->
                existing is PendingPlaylistMutation.Added &&
                    existing.videoId == mutation.videoId &&
                    (removeSetId == null || existing.song.setVideoId.isNullOrBlank() || existing.song.setVideoId == removeSetId)
            }
            next[mutation.mutationKey] = mutation
        }
    }
    return next
}

private fun PendingPlaylistMutation.Added.presentIn(
    videoIds: Set<String>,
    setVideoIds: Set<String>,
): Boolean {
    val targetSetId = song.setVideoId?.takeIf(String::isNotBlank)
    // HEAD additions (Liked Music VLLM) are keyed by videoId — a track liked while viewing
    // another playlist may have carried that other playlist's setVideoId.
    if (position == PlaylistInsertPosition.HEAD || targetSetId == null) {
        return song.videoId in videoIds
    }
    return targetSetId in setVideoIds
}

/**
 * Reconciles [mergedSongs] (either a complete server scan, a Page-1 head-merged snapshot,
 * or a Library preview) against confirmed local [pending] mutations.
 *
 * Settlement (deciding that YouTube Music has caught up) is checked strictly against
 * [fetchedServerSongs] — never against cached tail rows — while protection (injecting
 * missing confirmed adds and filtering stale confirmed removals) is applied to [mergedSongs].
 */
fun reconcilePlaylistWithPendingMutations(
    mergedSongs: List<Song>,
    pending: Map<String, PendingPlaylistMutation>,
    nowMs: Long,
    ttlMs: Long,
    serverIsComplete: Boolean,
    fetchedServerSongs: List<Song> = mergedSongs,
): ReconciledPlaylist {
    if (pending.isEmpty()) return ReconciledPlaylist(mergedSongs, emptyMap())

    val active = LinkedHashMap<String, PendingPlaylistMutation>(pending.size)
    for ((k, m) in pending) {
        val age = nowMs - m.confirmedAtMs
        if (age in 0L..ttlMs) {
            active[k] = m
        }
    }
    if (active.isEmpty()) return ReconciledPlaylist(mergedSongs, emptyMap())

    val fetchedVideoIds = fetchedServerSongs.mapTo(HashSet(fetchedServerSongs.size)) { it.videoId }
    val fetchedSetVideoIds = fetchedServerSongs.mapNotNullTo(HashSet()) { it.setVideoId?.takeIf(String::isNotBlank) }

    val remaining = LinkedHashMap<String, PendingPlaylistMutation>(active.size)
    val removedVideoIds = HashSet<String>()
    val removedSetVideoIds = HashSet<String>()

    for ((key, mutation) in active) {
        if (mutation is PendingPlaylistMutation.Removed) {
            val targetSetId = mutation.setVideoId?.takeIf(String::isNotBlank)
            val stillOnServer = if (targetSetId != null) {
                targetSetId in fetchedSetVideoIds
            } else {
                mutation.videoId in fetchedVideoIds
            }
            if (targetSetId != null) removedSetVideoIds.add(targetSetId) else removedVideoIds.add(mutation.videoId)
            if (stillOnServer || !serverIsComplete) {
                remaining[key] = mutation
            }
        }
    }

    val filtered = if (removedVideoIds.isEmpty() && removedSetVideoIds.isEmpty()) {
        mergedSongs
    } else {
        mergedSongs.filterNot { song ->
            song.videoId in removedVideoIds ||
                (song.setVideoId != null && song.setVideoId in removedSetVideoIds)
        }
    }

    val filteredVideoIds = filtered.mapTo(HashSet(filtered.size)) { it.videoId }
    val filteredSetVideoIds = filtered.mapNotNullTo(HashSet()) { it.setVideoId?.takeIf(String::isNotBlank) }

    val headAdds = ArrayList<PendingPlaylistMutation.Added>()
    val tailAdds = ArrayList<PendingPlaylistMutation.Added>()

    for ((key, mutation) in active) {
        if (mutation is PendingPlaylistMutation.Added) {
            val confirmedOnServer = mutation.presentIn(fetchedVideoIds, fetchedSetVideoIds)
            if (confirmedOnServer) continue
            remaining[key] = mutation
            val alreadyInMerged = mutation.presentIn(filteredVideoIds, filteredSetVideoIds)
            if (!alreadyInMerged) {
                when (mutation.position) {
                    PlaylistInsertPosition.HEAD -> headAdds.add(mutation)
                    PlaylistInsertPosition.TAIL -> tailAdds.add(mutation)
                }
            }
        }
    }

    if (headAdds.isEmpty() && tailAdds.isEmpty()) {
        return ReconciledPlaylist(filtered, remaining)
    }

    headAdds.sortByDescending { it.confirmedAtMs }
    tailAdds.sortBy { it.confirmedAtMs }

    val result = ArrayList<Song>(headAdds.size + filtered.size + tailAdds.size)
    headAdds.forEach { result.add(it.song) }
    result.addAll(filtered)
    tailAdds.forEach { result.add(it.song) }
    return ReconciledPlaylist(result, remaining)
}
