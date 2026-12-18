package com.music.bitchord.premium

import com.music.bitchord.data.settings.NowPlayingLayout

/**
 * Every paid layout, each unlocked by its own 5 € payment. [id] is the name
 * the server uses (firebase/functions/src/rules.ts `PRODUCTS`).
 */
enum class PremiumProduct(val id: String, val title: String) {
    GIRADISCHI("giradischi", "Giradischi"),
    AURALIS("auralis", "Auralis"),
    TELEVISORE("televisore", "Televisore"),
    ;

    companion object {
        fun fromId(id: String?): PremiumProduct? = entries.firstOrNull { it.id == id }

        /** The product that unlocks [layout], or null for a free layout. */
        fun forLayout(layout: NowPlayingLayout): PremiumProduct? = when (layout) {
            NowPlayingLayout.GIRADISCHI -> GIRADISCHI
            NowPlayingLayout.AURALIS -> AURALIS
            NowPlayingLayout.TELEVISORE -> TELEVISORE
            else -> null
        }
    }
}
