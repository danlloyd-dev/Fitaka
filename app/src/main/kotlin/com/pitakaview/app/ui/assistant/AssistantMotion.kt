package com.pitakaview.app.ui.assistant

import android.provider.Settings
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.pitakaview.app.assistant.AssistantText
import com.pitakaview.app.ui.components.FitakaChip
import com.pitakaview.app.ui.mascot.Alkansya
import com.pitakaview.app.ui.mascot.AlkansyaMood
import com.pitakaview.app.ui.motion.FitakaSpring
import com.pitakaview.app.ui.theme.FitakaTheme
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale
import kotlin.math.PI
import kotlin.math.sin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * True when the owner turned animations off in Android's settings ("Remove animations"): then nothing here moves
 * by itself (no bobbing, no falling coins, no counting), and things simply appear.
 */
@Composable
fun rememberReduceMotion(): Boolean {
    val context = LocalContext.current
    return remember(context) {
        runCatching { Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }.getOrDefault(false)
    }
}

const val PIGGY_TAG = "assistant-piggy"

/** Grid heights for the coin (see Alkansya's coinAt): above the slot, and gone into the body. */
private const val COIN_ABOVE = 4f
private const val COIN_IN = 80f

/** One frame of the piggy at work: how far through its bob, where the coin is, its squash, and the clink's rise. */
private class Work(val bob: Float, val coin: Float, val squash: Float, val clinkRise: Float)

/**
 * The piggy at work, a coin every 1.1 s: a slow bob, the coin falling into the slot, a small squash as it goes in,
 * and a "clink!" rising. Composed only while at work, so a piggy at rest draws nothing frame after frame.
 */
@Composable
private fun work(): Work {
    val loop = rememberInfiniteTransition(label = "piggy")
    val bob by loop.animateFloat(0f, 1f, infiniteRepeatable(tween(1600, easing = LinearEasing)), label = "bob")
    val coin by loop.animateFloat(
        COIN_ABOVE, COIN_IN,
        infiniteRepeatable(keyframes { durationMillis = 1100; COIN_ABOVE at 0; COIN_ABOVE at 250; COIN_IN at 850 using FastOutLinearInEasing; COIN_IN at 1100 }),
        label = "coin",
    )
    val squash by loop.animateFloat(
        1f, 1f,
        infiniteRepeatable(keyframes { durationMillis = 1100; 1f at 0; 1f at 700; 0.93f at 780; 1.03f at 900; 1f at 1000 }),
        label = "squash",
    )
    // Hidden (1) until the coin is in, then rising from 0 to 1 and fading.
    val clink by loop.animateFloat(
        1f, 1f,
        infiniteRepeatable(keyframes { durationMillis = 1100; 1f at 0; 1f at 779; 0f at 780; 1f at 1100 }),
        label = "clink",
    )
    return Work(bob, coin, squash, clink)
}

/**
 * The alkansya, tappable for fun: a tap makes it wiggle and drop a coin in, with a "clink!" and a light buzz. It is
 * decoration (screen readers skip it; the words beside it carry the meaning). While [busy] it also bobs and keeps
 * dropping coins on its own, which is how the chat shows the assistant at work.
 */
@Composable
fun AnimatedAlkansya(
    modifier: Modifier = Modifier,
    width: Dp = 64.dp,
    busy: Boolean = false,
    mood: AlkansyaMood = AlkansyaMood.HELLO,
    /** Plays a happy hop once when this becomes true (an answer has just come). */
    hop: Boolean = false,
) {
    val still = rememberReduceMotion()
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val wiggle = remember { Animatable(0f) }
    val tapCoin = remember { Animatable(COIN_IN) }
    val tapClink = remember { Animatable(1f) }
    val lift = remember { Animatable(0f) }
    var happy by remember { mutableStateOf(false) }
    val work = if (busy && !still) work() else null

    LaunchedEffect(hop) {
        if (hop && !still) {
            happy = true
            lift.snapTo(0f)
            lift.animateTo(-14f, tween(160))
            lift.animateTo(0f, FitakaSpring.bouncy())
            delay(500)
            happy = false
        }
    }

    Box(
        modifier
            .testTag(PIGGY_TAG)
            .clearAndSetSemantics { }
            .clickable(remember { MutableInteractionSource() }, indication = null) {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                if (!still) {
                    scope.launch {
                        wiggle.snapTo(0f)
                        wiggle.animateTo(0f, keyframes { durationMillis = 480; -12f at 60; 10f at 160; -6f at 260; 3f at 360; 0f at 480 })
                    }
                    scope.launch {
                        tapCoin.snapTo(COIN_ABOVE)
                        tapCoin.animateTo(COIN_IN, tween(520, easing = FastOutLinearInEasing))
                        tapClink.snapTo(0f)
                        tapClink.animateTo(1f, tween(650))
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Alkansya(
            mood = if (happy) AlkansyaMood.HAPPY else mood,
            width = width,
            coinAt = if (tapCoin.isRunning) tapCoin.value else work?.coin,
            modifier = Modifier.graphicsLayer {
                val bobDp = if (work != null) 3f * sin(work.bob * 2f * PI.toFloat()) else 0f
                translationY = (bobDp + lift.value) * density
                rotationZ = wiggle.value
                if (work != null) scaleY = work.squash
                transformOrigin = TransformOrigin(0.5f, 1f)
            },
        )
        Clink(minOf(tapClink.value, work?.clinkRise ?: 1f))
    }
}

/** "clink!" above the piggy, rising and fading as [rise] goes from 0 to 1; hidden at 1. */
@Composable
private fun Clink(rise: Float) {
    if (rise >= 1f) return
    Text(
        AssistantText.CLINK,
        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
        color = FitakaTheme.colors.ink,
        modifier = Modifier
            .graphicsLayer {
                translationY = -(18f + 22f * rise) * density
                translationX = 22f * density
                alpha = 1f - rise
            }
            .clearAndSetSemantics { },
    )
}

/**
 * The assistant at work: the piggy dropping coins, and beside it what it is really doing now ([step], from the
 * agent: thinking, adding up the Gastos, writing the answer), sliding in as it changes. Screen readers hear each step.
 */
@Composable
fun ThinkingRow(step: String?, firstAnswer: Boolean, modifier: Modifier = Modifier) {
    val c = FitakaTheme.colors
    val type = MaterialTheme.typography
    val still = rememberReduceMotion()
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        AnimatedAlkansya(width = 56.dp, busy = true)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            AnimatedContent(
                targetState = step ?: AssistantText.THINKING,
                transitionSpec = {
                    if (still) fadeIn(tween(0)) togetherWith fadeOut(tween(0))
                    else (slideInVertically { it / 2 } + fadeIn(tween(220))) togetherWith (slideOutVertically { -it / 2 } + fadeOut(tween(160)))
                },
                label = "step",
            ) { words ->
                Text(words, style = type.bodyLarge, color = c.ink, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            }
            if (firstAnswer) Text(AssistantText.FIRST_ANSWER, style = type.bodySmall, color = c.inkMuted)
        }
    }
}

/** Fades in, slides up and settles with a small bounce, once, when [play]; otherwise just there. */
@Composable
fun PopIn(play: Boolean, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val still = rememberReduceMotion()
    val shown = remember { Animatable(if (play && !still) 0f else 1f) }
    LaunchedEffect(Unit) { if (shown.value < 1f) shown.animateTo(1f, FitakaSpring.bouncy()) }
    Box(
        modifier.graphicsLayer {
            alpha = shown.value.coerceIn(0f, 1f)
            translationY = (1f - shown.value) * 18f * density
            val s = 0.96f + 0.04f * shown.value
            scaleX = s
            scaleY = s
        },
    ) { content() }
}

/**
 * [text] with its peso amounts counting up from ₱0 to their value when [play] (an answer that has just come); the
 * words around them do not move. Screen readers get the whole sentence with the real amounts from the start.
 */
@Composable
fun CountUpText(text: String, play: Boolean, style: TextStyle, color: Color, modifier: Modifier = Modifier) {
    val still = rememberReduceMotion()
    val counting = play && !still && PESO.containsMatchIn(text)
    val progress = remember(text) { Animatable(if (counting) 0f else 1f) }
    LaunchedEffect(text) { if (progress.value < 1f) progress.animateTo(1f, tween(750, easing = LinearOutSlowInEasing)) }
    Text(
        if (progress.value >= 1f) text else countUp(text, progress.value),
        style = style, color = color,
        modifier = modifier.semantics { contentDescription = text },
    )
}

/** Peso amounts as Fitaka writes them: ₱1,250.50, ₱300, ₱ 45. */
private val PESO = Regex("""₱(\s?)(\d{1,3}(?:,\d{3})+|\d+)(\.\d{1,2})?""")

private val SYMBOLS = DecimalFormatSymbols(Locale.US)

/**
 * [text] with each peso amount at [progress] (0 to 1) of its value, written the way it was (commas, and centavos
 * only when the amount had them). At 1 it is [text] unchanged.
 */
fun countUp(text: String, progress: Float): String {
    if (progress >= 1f) return text
    val p = progress.coerceIn(0f, 1f)
    return PESO.replace(text) { m ->
        val space = m.groupValues[1]
        val whole = m.groupValues[2]
        val cents = m.groupValues[3]
        val value = BigDecimal(whole.replace(",", "") + cents.ifEmpty { "" })
        val now = value.multiply(BigDecimal(p.toDouble())).setScale(if (cents.isEmpty()) 0 else 2, RoundingMode.HALF_UP)
        val pattern = (if (whole.contains(',') || now >= BigDecimal(1000)) "#,##0" else "0") + if (cents.isEmpty()) "" else ".00"
        "₱" + space + DecimalFormat(pattern, SYMBOLS).format(now)
    }
}

/**
 * A suggested question that floats gently (each a little out of step with the others) and gives a small bounce
 * when tapped, then asks it.
 */
@Composable
fun FloatingSuggestion(text: String, index: Int, onAsk: (String) -> Unit) {
    val still = rememberReduceMotion()
    val scope = rememberCoroutineScope()
    val drift = rememberInfiniteTransition(label = "drift")
    val t by drift.animateFloat(0f, 1f, infiniteRepeatable(tween(2800, easing = LinearEasing), RepeatMode.Restart), label = "t")
    val bounce = remember { Animatable(1f) }
    FitakaChip(
        text, selected = false,
        onClick = {
            if (still) {
                onAsk(text)
            } else {
                scope.launch {
                    bounce.animateTo(0.9f, tween(70))
                    bounce.animateTo(1.06f, tween(90))
                    bounce.animateTo(1f, tween(60))
                    onAsk(text)
                }
            }
        },
        modifier = Modifier.graphicsLayer {
            if (!still) translationY = 2.5f * density * sin((t + index * 0.27f) * 2f * PI.toFloat())
            scaleX = bounce.value
            scaleY = bounce.value
        },
    )
}

/** The empty chat's greeting: a tappable piggy and the suggested questions, floating. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Greeting(suggestions: List<String>, onAsk: (String) -> Unit, words: String = AssistantText.GREETING) {
    val c = FitakaTheme.colors
    val type = MaterialTheme.typography
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        AnimatedAlkansya(width = 96.dp)
        Text(words, style = type.titleMedium, color = c.ink, modifier = Modifier.padding(top = 8.dp, bottom = 12.dp))
        androidx.compose.foundation.layout.FlowRow(
            horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(10.dp),
        ) {
            suggestions.forEachIndexed { i, s -> FloatingSuggestion(s, i, onAsk) }
        }
    }
}
