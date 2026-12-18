package com.music.bitchord.data.settings

/**
 * Stream bitrate ceiling on the YouTube fallback path — MEDIUM, HIGH and
 * LOSSLESS all mean "whatever the best available Opus format is" there; what
 * actually tells them apart is which other sources are allowed to answer
 * *before* YouTube gets asked. That part is [permits], and the rungs read:
 *
 * - [LOSSLESS] — the user's own addons and JioSaavn both asked.
 * - [HIGH] — the addons skipped, JioSaavn asked.
 * - [MEDIUM] and [LOW] — both skipped; YouTube's own Opus ladder is all there
 *   is, capped at [maxKbps].
 *
 * [hourly] is what the ceiling costs in data over an hour of listening, which
 * is the only part of this a user actually cares about on a metered plan.
 */
enum class AudioQuality(
    val maxKbps: Int,
    val label: String,
    val detail: String,
    val hourly: String,
) {
    LOW(64, "Low", "~64 kbps · smallest download", "29 MB/hr"),
    MEDIUM(Int.MAX_VALUE, "Medium", "Best available · ~171 kbps Opus", "77 MB/hr"),
    HIGH(Int.MAX_VALUE, "High", "JioSaavn up to 320kbps, YouTube fallback", "144 MB/hr"),
    LOSSLESS(Int.MAX_VALUE, "Lossless", "Your addons + JioSaavn, bit-exact where available", "300+ MB/hr"),
    ;
}

/** Saved by name; new layouts go at the end, and an unknown saved name falls back to DEFAULT. */
enum class NowPlayingLayout { DEFAULT, VINYL, POSTER, TAPE_DECK, GIRADISCHI, AURALIS, TELEVISORE }

/** Choices for the tube-amplifier (Auralis) player skin. */
data class AuralisPrefs(
    /** Meters, tubes and reels move gently instead of following every beat. */
    val calm: Boolean = false,
    val hideVolume: Boolean = false,
)

/** Choices for the vintage TV (Televisore) player skin. */
data class TelevisorePrefs(
    /** No flicker, no switch-on glow, the speaker grille stays still. */
    val calm: Boolean = false,
    /** Thin cathode-ray lines over the picture. */
    val scanlines: Boolean = true,
    /** The picture in black and white, as on the first sets. */
    val blackWhite: Boolean = false,
    val hideVolume: Boolean = false,
    /** At the end of a song with the listener's own video, save that video with the song. */
    val autoExport: Boolean = false,
)

/**
 * The listener's own videos shown on the Televisore's screen, muted, while the
 * music plays: one per song ([bySong], keyed by the song's id) and one for every
 * song ([allSongs]). Content URIs on this phone, so never part of a backup.
 */
data class TelevisoreVideos(
    val allSongs: String? = null,
    val bySong: Map<String, String> = emptyMap(),
) {
    /** The video for [songId]: its own first, then the one for every song. */
    fun forSong(songId: String): String? = bySong[songId] ?: allSongs

    fun withSong(songId: String, uri: String?): TelevisoreVideos =
        copy(bySong = if (uri == null) bySong - songId else bySong + (songId to uri))

    /** Drops [uri] wherever it is used: the file is gone or no longer readable. */
    fun without(uri: String): TelevisoreVideos =
        TelevisoreVideos(allSongs.takeIf { it != uri }, bySong.filterValues { it != uri })

    /** Every video in use, once each. */
    fun uris(): Set<String> = bySong.values.toSet() + listOfNotNull(allSongs)
}

/** Choices for the turntable (Giradischi) player skin. */
data class GiradischiPrefs(
    /** 0 = cover art, 1 = colour taken from the cover, 2 = classic label. */
    val label: Int = 0,
    /** 33, 45 or 78 rpm. */
    val rpm: Int = 33,
    val showArm: Boolean = true,
    /** Disc stays still and the arm moves at once. */
    val calm: Boolean = false,
    val hideVolume: Boolean = false,
    /** Cover art spreads over the whole disc, see-through outside the label. */
    val fullCover: Boolean = false,
)

enum class VinylColorMode { BLACK, ALBUM, CUSTOM }

enum class VinylFinish {
    PLAIN, TRANSLUCENT, SMOKED, MARBLED, SWIRL, GALAXY, SPLATTER, SPLIT, COLOR_IN_COLOR,
    SHIMMER, METALLIC, GLITTER, PICTURE_DISC, PINWHEEL, TRI_COLOR, GOLD_RECORD,
}

data class VinylAppearance(
    val colorMode: VinylColorMode = VinylColorMode.BLACK,
    val finish: VinylFinish = VinylFinish.PLAIN,
    val customColor: Int = 0xFF275C79.toInt(),
    val secondaryColor: Int? = null,
)

/** The metal (or plastic) the Tape Deck layout's tape reels are made of. */
enum class ReelFinish { ALUMINUM, BLACK, GOLD, CHROME, SMOKED }

/** What colours the Tape Deck layout's reels: their own finish, the album art, or a picked colour. */
enum class ReelColorMode { NATURAL, ALBUM, CUSTOM }

/** The colour of the tape wound on the Tape Deck layout's reels. */
enum class TapeColor { BROWN, BLACK }

/**
 * How much of the Tape Deck layout's reels the album cover fills: the supply reel's centre, the whole face
 * of both reels with their windows left open to the tape, or both reels as solid cover discs.
 */
enum class ReelCover { CENTER, WHOLE_REEL, FULL }

data class TapeDeckAppearance(
    val finish: ReelFinish = ReelFinish.ALUMINUM,
    val colorMode: ReelColorMode = ReelColorMode.NATURAL,
    val customColor: Int = 0xFF33668D.toInt(),
    val tape: TapeColor = TapeColor.BROWN,
    val cover: ReelCover = ReelCover.CENTER,
)

enum class LyricsStyle(val rises: Boolean, val blooms: Boolean, val shimmers: Boolean) {
    DEFAULT(rises = true, blooms = true, shimmers = false),
    MOTION(rises = true, blooms = true, shimmers = false),
    WAVE(rises = false, blooms = true, shimmers = true),
    LIFT(rises = true, blooms = false, shimmers = false),
    PLAIN(rises = false, blooms = false, shimmers = false),
}

/** What the phone's main player stands on, below the artwork. */
enum class PlayerTheme {
    /** The artwork's own colours hung off its bottom edge, as a mesh. */
    DEFAULT,

    /** v1.5's four quantised blobs, drifting behind the whole screen. */
    LEGACY,

    /** The cover blurred across the whole screen, as the lyrics and queue are. */
    SIMPLE,
}

/** The surface that was last open inside the expanded player. */
enum class LastPlayerScreen {
    MAIN,
    LYRICS,
    QUEUE,
}
