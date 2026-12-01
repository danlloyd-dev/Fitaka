package com.pitakaview.app.domain

/**
 * The colours a group of loans can wear on Utang (owner, 2026-12-01: "add color selection on the group card to
 * distinguish easily which utang is that"). Stored by name in `loan_groups.color`. The same in every theme; the
 * card mixes it into its own colour, so it reads in light and dark alike.
 */
enum class GroupColor(val label: String, val argb: Long) {
    RED("Red", 0xFFE5534B),
    ORANGE("Orange", 0xFFF08A24),
    YELLOW("Yellow", 0xFFE8B923),
    GREEN("Green", 0xFF3FA45B),
    TEAL("Teal", 0xFF1FA5A0),
    BLUE("Blue", 0xFF3D7DD8),
    PURPLE("Purple", 0xFF8B5CD6),
    PINK("Pink", 0xFFE0609E),
    ;

    companion object {
        /** The colour stored under [name]; a name this version does not know reads as blue. */
        fun of(name: String?): GroupColor = entries.firstOrNull { it.name == name } ?: BLUE

        /** A new group's colour: the first no group wears yet, so groups start out apart; after all eight, round again. */
        fun next(inUse: Collection<String>): GroupColor = entries.firstOrNull { it.name !in inUse } ?: entries[inUse.size % entries.size]
    }
}
