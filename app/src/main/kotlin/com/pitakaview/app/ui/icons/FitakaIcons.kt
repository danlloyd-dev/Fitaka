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
