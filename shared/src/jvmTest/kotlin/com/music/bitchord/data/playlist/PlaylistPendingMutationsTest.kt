package com.music.bitchord.data.playlist

import com.music.bitchord.data.YtMusicRepository
import com.music.bitchord.data.model.Song
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PlaylistPendingMutationsTest {
    private fun song(id: String, setId: String? = null) =
        Song(videoId = id, title = "Title $id", artist = "Artist", thumbnailUrl = null, setVideoId = setId)

    @Test
    fun `stale Page 1 omitting recently liked track keeps it at head until server catches up`() {
        val liked = song("new-like")
        val pending = recordPendingMutation(
            emptyMap(),
            PendingPlaylistMutation.Added(liked, confirmedAtMs = 1_000L, position = PlaylistInsertPosition.HEAD),
        )
        val staleServer = listOf(song("old-1", "s1"), song("old-2", "s2"))

        val first = reconcilePlaylistWithPendingMutations(
            mergedSongs = staleServer,
            pending = pending,
            nowMs = 5_000L,
            ttlMs = 90_000L,
            serverIsComplete = false,
            fetchedServerSongs = staleServer,
        )
        assertEquals(listOf("new-like", "old-1", "old-2"), first.songs.map { it.videoId })
        assertTrue(first.remainingPending.isNotEmpty())

        // Once YouTube catches up with a setVideoId row, the pending add settles and adopts the server row.
        val caughtUpServer = listOf(song("new-like", "s-new"), song("old-1", "s1"), song("old-2", "s2"))
        val settled = reconcilePlaylistWithPendingMutations(
            mergedSongs = caughtUpServer,
            pending = first.remainingPending,
            nowMs = 12_000L,
            ttlMs = 90_000L,
            serverIsComplete = false,
            fetchedServerSongs = caughtUpServer,
        )
        assertEquals(listOf("new-like", "old-1", "old-2"), settled.songs.map { it.videoId })
        assertEquals("s-new", settled.songs.first().setVideoId)
        assertTrue(settled.remainingPending.isEmpty())
    }

    @Test
    fun `stale Page 1 still containing unliked track filters it out and settles on complete scan`() {
        val pending = recordPendingMutation(
            emptyMap(),
            PendingPlaylistMutation.Removed(videoId = "old-1", setVideoId = null, confirmedAtMs = 1_000L),
        )
        val staleServer = listOf(song("old-1", "s1"), song("old-2", "s2"))
        val reconciled = reconcilePlaylistWithPendingMutations(
            mergedSongs = staleServer,
            pending = pending,
            nowMs = 5_000L,
            ttlMs = 90_000L,
            serverIsComplete = false,
            fetchedServerSongs = staleServer,
        )
        assertEquals(listOf("old-2"), reconciled.songs.map { it.videoId })
        assertTrue(reconciled.remainingPending.isNotEmpty())

        val caughtUpComplete = listOf(song("old-2", "s2"))
        val settled = reconcilePlaylistWithPendingMutations(
            mergedSongs = caughtUpComplete,
            pending = reconciled.remainingPending,
            nowMs = 15_000L,
            ttlMs = 90_000L,
            serverIsComplete = true,
            fetchedServerSongs = caughtUpComplete,
        )
        assertEquals(listOf("old-2"), settled.songs.map { it.videoId })
        assertTrue(settled.remainingPending.isEmpty())
    }

    @Test
    fun `rapid like then unlike then re-like resolves opposite pending mutations cleanly`() {
        var pending = recordPendingMutation(
            emptyMap(),
            PendingPlaylistMutation.Added(song("x"), confirmedAtMs = 1_000L, position = PlaylistInsertPosition.HEAD),
        )
        pending = recordPendingMutation(
            pending,
            PendingPlaylistMutation.Removed(videoId = "x", setVideoId = null, confirmedAtMs = 2_000L),
        )
        assertEquals(1, pending.size)
        assertTrue(pending.values.single() is PendingPlaylistMutation.Removed)

        pending = recordPendingMutation(
            pending,
            PendingPlaylistMutation.Added(song("x"), confirmedAtMs = 3_000L, position = PlaylistInsertPosition.HEAD),
        )
        assertEquals(1, pending.size)
        assertTrue(pending.values.single() is PendingPlaylistMutation.Added)
    }

    @Test
    fun `expired pending mutation yields to authoritative server state`() {
        val pending = recordPendingMutation(
            emptyMap(),
            PendingPlaylistMutation.Added(song("expired"), confirmedAtMs = 1_000L, position = PlaylistInsertPosition.HEAD),
        )
        val server = listOf(song("a"))
        val reconciled = reconcilePlaylistWithPendingMutations(
            mergedSongs = server,
            pending = pending,
            nowMs = 100_000L,
            ttlMs = 90_000L,
            serverIsComplete = true,
            fetchedServerSongs = server,
        )
        assertEquals(listOf("a"), reconciled.songs.map { it.videoId })
        assertTrue(reconciled.remainingPending.isEmpty())
    }

    @Test
    fun `multi-page tail add does not settle from cached tail and is not duplicated`() {
        val tailSong = song("tail-new", "s-tail")
        val pending = recordPendingMutation(
            emptyMap(),
            PendingPlaylistMutation.Added(tailSong, confirmedAtMs = 1_000L, position = PlaylistInsertPosition.TAIL),
        )
        val page1FromServer = listOf(song("p1-a", "s1"), song("p1-b", "s2"))
        val headMergedWithCachedTail = page1FromServer + tailSong

        val reconciled = reconcilePlaylistWithPendingMutations(
            mergedSongs = headMergedWithCachedTail,
            pending = pending,
            nowMs = 5_000L,
            ttlMs = 90_000L,
            serverIsComplete = false,
            fetchedServerSongs = page1FromServer,
        )
        assertEquals(listOf("p1-a", "p1-b", "tail-new"), reconciled.songs.map { it.videoId })
        // Still pending because page1FromServer did not contain tailSong (only cached tail did).
        assertTrue(reconciled.remainingPending.isNotEmpty())
    }

    @Test
    fun `head like carrying another playlist setVideoId settles without duplicating VLLM row`() {
        val fromOtherPlaylist = song("liked-from-pl", setId = "other-playlist-set-id")
        val pending = recordPendingMutation(
            emptyMap(),
            PendingPlaylistMutation.Added(fromOtherPlaylist, confirmedAtMs = 1_000L, position = PlaylistInsertPosition.HEAD),
        )
        val vllmServer = listOf(song("liked-from-pl", setId = "vllm-own-set-id"), song("older", setId = "vllm-2"))
        val reconciled = reconcilePlaylistWithPendingMutations(
            mergedSongs = vllmServer,
            pending = pending,
            nowMs = 8_000L,
            ttlMs = 90_000L,
            serverIsComplete = false,
            fetchedServerSongs = vllmServer,
        )
        assertEquals(listOf("liked-from-pl", "older"), reconciled.songs.map { it.videoId })
        assertEquals("vllm-own-set-id", reconciled.songs.first().setVideoId)
        assertTrue(reconciled.remainingPending.isEmpty())
    }

    @Test
    fun `isNewestFirstPlaylist distinguishes liked playlists from user playlists`() {
        assertTrue(isNewestFirstPlaylist(YtMusicRepository.LIKED_MUSIC))
        assertTrue(isNewestFirstPlaylist("local:offline:liked"))
        assertTrue(isNewestFirstPlaylist("spotify:playlist:liked"))
        assertFalse(isNewestFirstPlaylist("VLPLuserPlaylist123"))
        assertFalse(isNewestFirstPlaylist("spotify:playlist:37i9dQZF1DXcBWIGoYBM5M"))
        assertFalse(isNewestFirstPlaylist("local:offline:p123"))
    }
}
