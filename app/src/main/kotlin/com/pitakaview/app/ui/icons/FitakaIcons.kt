package com.pitakaview.app.ui.icons

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * The app's icons (24×24), all built in code, so the app needs no icon library. Black is recoloured by
 * Icon's tint.
 *
 * Most are hand-drawn ([HandDrawn], from Streamline Freehand). The small arrows and the tick stay plain
 * round strokes: they are controls, and read best as simple lines.
 */
object FitakaIcons {
    val Home: ImageVector get() = HandDrawn.Home

    /** Kita: a bag of money. */
    val Kita: ImageVector get() = HandDrawn.MoneyBag

    /** Baon: a coin purse. */
    val Baon: ImageVector get() = HandDrawn.CoinPurse

    /** Ipon: an alkansya. */
    val Ipon: ImageVector get() = HandDrawn.PiggyBank

    /** Gastos: a receipt. */
    val Gastos: ImageVector get() = HandDrawn.Receipt

    /** Utang: money changing hands. */
    val Utang: ImageVector get() = HandDrawn.Exchange

    val Wallet: ImageVector get() = HandDrawn.Wallet
    val Settings: ImageVector get() = HandDrawn.Cog
    val Add: ImageVector get() = HandDrawn.Plus
    val Search: ImageVector get() = HandDrawn.Magnifier

    /**
     * The Calendar tab: a page of days hung on two rings, with a few days marked. The hand-drawn set has no
     * calendar, so it is drawn here in the lighter, slightly uneven line of the icons that sit beside that set.
     */
    val Calendar by lazy {
        strokeIcon(
            "Calendar",
            "M5.6 5.4 C9.8 5.2 14.2 5.6 18.4 5.3 C19.6 5.3 20.3 6 20.3 7.2 C20.4 11 20.1 14.8 20.4 18.6 " +
                "C20.4 19.8 19.7 20.5 18.5 20.5 C14.3 20.7 9.8 20.3 5.6 20.6 C4.4 20.6 3.7 19.9 3.7 18.7 " +
                "C3.6 14.9 3.9 11.1 3.6 7.3 C3.6 6.1 4.4 5.4 5.6 5.4 Z",
            "M3.8 10.1 C9.3 9.8 14.7 10.3 20.2 9.9",
            "M8.2 3.3 L8 7.4",
            "M15.9 3.4 L16.1 7.3",
            "M7.7 13.7 L8.3 13.6", "M11.7 13.6 L12.3 13.7", "M15.7 13.7 L16.3 13.6",
            "M7.7 17 L8.3 17.1", "M11.7 17.1 L12.3 17",
            width = STROKE_BESIDE_HAND_DRAWN,
        )
    }

    val Back by lazy { strokeIcon("Back", "M19 12 H5", "M11 6 L5 12 L11 18") }
    val Check by lazy { strokeIcon("Check", "M5 12.5 L10 17.5 L19 7") }
    val ChevronRight by lazy { strokeIcon("ChevronRight", "M9 6 L15 12 L9 18") }
    val ChevronLeft by lazy { strokeIcon("ChevronLeft", "M15 6 L9 12 L15 18") }

    /** A picture: a frame with a hill and the sun. */
    val Picture by lazy {
        strokeIcon("Picture", "M4 5.5 H20 V18.5 H4 Z", "M4 16 L9 11 L13 15 L15.5 12.5 L20 17", "M14 8.5 a1.6 1.6 0 1 0 3.2 0 a1.6 1.6 0 1 0 -3.2 0")
    }

    /** Past chats: a clock with an arrow going back round it. */
    val History by lazy { strokeIcon("History", "M4.5 12 a7.5 7.5 0 1 0 2.2 -5.3", "M4 4.5 V8 H7.5", "M12 8 V12 L15 14") }

    /** Attach: a paperclip. */
    val Attach by lazy { strokeIcon("Attach", "M15.5 7 L8.6 13.9 a2 2 0 0 0 2.8 2.8 L18.2 9.9 a4 4 0 0 0 -5.7 -5.7 L5.6 11.1 a6 6 0 0 0 8.5 8.5 L19 14.7") }

    /** Delete: a bin. */
    val Trash by lazy { strokeIcon("Trash", "M4.5 7 H19.5", "M9.5 7 V4.5 H14.5 V7", "M6.5 7 L7.5 19.5 H16.5 L17.5 7", "M10.5 10.5 V16", "M13.5 10.5 V16") }

    /** A new chat: a pen over a page. */
    val NewChat by lazy { strokeIcon("NewChat", "M12 4.5 H6 a1.5 1.5 0 0 0 -1.5 1.5 V18 a1.5 1.5 0 0 0 1.5 1.5 H18 a1.5 1.5 0 0 0 1.5 -1.5 V12", "M17.5 3.5 L20.5 6.5 L12.5 14.5 L9 15 L9.5 11.5 Z") }
}

/** The icon that stands for each section. */
val com.pitakaview.app.ui.theme.Section.icon: ImageVector
    get() = when (this) {
        com.pitakaview.app.ui.theme.Section.KITA -> FitakaIcons.Kita
        com.pitakaview.app.ui.theme.Section.BAON -> FitakaIcons.Baon
        com.pitakaview.app.ui.theme.Section.IPON -> FitakaIcons.Ipon
        com.pitakaview.app.ui.theme.Section.GASTOS -> FitakaIcons.Gastos
        com.pitakaview.app.ui.theme.Section.UTANG -> FitakaIcons.Utang
    }

/** The line of the app's own stroke icons. */
internal const val STROKE = 2.2f

/**
 * The line of the eight category icons the hand-drawn set has no match for (food, bus, health, family,
 * gift, coffee, heart, shirt): lighter, so they sit beside the hand-drawn ones.
 */
internal const val STROKE_BESIDE_HAND_DRAWN = 1.7f

internal fun strokeIcon(name: String, vararg paths: String, width: Float = STROKE): ImageVector =
    ImageVector.Builder(name = name, defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
        .apply {
            paths.forEach {
                addPath(
                    pathData = addPathNodes(it),
                    stroke = SolidColor(Color.Black),
                    strokeLineWidth = width,
                    strokeLineCap = StrokeCap.Round,
                    strokeLineJoin = StrokeJoin.Round,
                )
            }
        }
        .build()

/** One piece of a hand-drawn icon: a filled outline ([Shape]), or a line drawn with a round pen ([PenLine]). */
internal sealed interface Piece

internal class Shape(val path: String, val evenOdd: Boolean = false) : Piece

internal class PenLine(val path: String, val width: Float) : Piece

private const val HAND_DRAWN = "HandDrawn-"

/** Builds a hand-drawn icon from its pieces, in the order given. */
internal fun drawnIcon(name: String, vararg pieces: Piece): ImageVector =
    ImageVector.Builder(name = HAND_DRAWN + name, defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
        .apply {
            pieces.forEach { piece ->
                when (piece) {
                    is Shape -> addPath(
                        pathData = addPathNodes(piece.path),
                        fill = SolidColor(Color.Black),
                        pathFillType = if (piece.evenOdd) PathFillType.EvenOdd else PathFillType.NonZero,
                    )
                    is PenLine -> addPath(
                        pathData = addPathNodes(piece.path),
                        stroke = SolidColor(Color.Black),
                        strokeLineWidth = piece.width,
                        strokeLineCap = StrokeCap.Round,
                        strokeLineJoin = StrokeJoin.Round,
                    )
                }
            }
        }
        .build()

/** True for the hand-drawn icons, whose lines are thinner than the app's own strokes. */
val ImageVector.isHandDrawn: Boolean get() = name.startsWith(HAND_DRAWN)

/**
 * The size to draw this icon at where a stroke icon would be [base]: hand-drawn icons are shown a little
 * larger ([more]) because their lines are thinner (26 in a 40 badge where a stroke icon is 22).
 */
fun ImageVector.sizeFor(base: Dp, more: Dp = 4.dp): Dp = if (isHandDrawn) base + more else base
