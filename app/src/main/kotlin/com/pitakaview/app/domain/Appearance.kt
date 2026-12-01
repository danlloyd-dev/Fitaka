package com.pitakaview.app.domain

/** The six colour themes. Stored by name in DataStore. */
enum class ThemeId(val label: String) {
    MANGO("Mango"),
    UBE("Ube"),
    CALAMANSI("Calamansi"),
    DAGAT("Dagat"),
    KAPE("Kape"),

    /** Pink ("rosas" is the word for both the rose and its colour). */
    ROSAS("Rosas"),
}

enum class DarkModePref { SYSTEM, LIGHT, DARK }

/**
 * How large everything but the bottom bar is drawn: text, icons, buttons and the room between them all
 * shrink together by [scale]. Large is the size the app always had, and stays the default.
 */
enum class UiSize(val label: String, val scale: Float) {
    SMALL("Small", 0.85f),
    MEDIUM("Medium", 0.925f),
    LARGE("Large", 1f),
}

/**
 * The font the app is set in: the phone's own, or one of five handwritten ones. Each handwritten one draws
 * the peso sign and ñ itself (of 39 handwritten fonts checked, only seven do); the phone's own font draws
 * whatever it lacks from the phone's other fonts. The phone's own font is the default (owner, 2026-12-01;
 * Shantell Sans was until then).
 */
enum class FontChoice(val label: String) {
    /** The phone's own font (Roboto on most phones, the maker's on others): no font file of the app's. */
    SYSTEM("System font"),
    SHANTELL("Shantell Sans"),
    MALI("Mali"),
    PANGOLIN("Pangolin"),
    FUZZY_BUBBLES("Fuzzy Bubbles"),
    ITIM("Itim"),
}

/** How the parts are finished. Glossy is the default. */
enum class UiStyle(val label: String) {
    /** Flat colour inside the outlines. */
    PLAIN("Plain"),

    /** A paler band and a white glint on every solid-coloured part, like a jelly sweet, with outlines drawn by hand. */
    GLOSSY("Glossy"),

    /** Cards and buttons you can see through, over soft colour on the page. */
    GLASSY("Glassy"),

    /** Outlines drawn by an unsteady hand, twice over, like a pencil sketch. */
    SKETCH("Sketch"),
}

data class AppearanceSettings(
    val theme: ThemeId = ThemeId.MANGO,
    val darkMode: DarkModePref = DarkModePref.SYSTEM,
    val size: UiSize = UiSize.LARGE,
    val font: FontChoice = FontChoice.SYSTEM,
    val style: UiStyle = UiStyle.GLOSSY,
)
