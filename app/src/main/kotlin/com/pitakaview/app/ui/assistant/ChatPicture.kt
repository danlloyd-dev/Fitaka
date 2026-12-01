package com.pitakaview.app.ui.assistant

import android.graphics.BitmapFactory
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.pitakaview.app.assistant.AssistantText
import com.pitakaview.app.receipts.Pictures
import com.pitakaview.app.ui.components.FitakaButton
import com.pitakaview.app.ui.components.FitakaButtonStyle
import com.pitakaview.app.ui.components.FitakaCard
import com.pitakaview.app.ui.icons.FitakaIcons
import com.pitakaview.app.ui.theme.FitakaDimens
import com.pitakaview.app.ui.theme.FitakaTheme
import com.pitakaview.app.ui.components.sketchBox
import java.io.File
import kotlinx.coroutines.withContext

const val CHAT_PICTURE_TAG = "chat-picture"

/** The picture's width and height, read from its header only (no pixels), so its space is kept before it is drawn. */
private fun sizeOf(file: File): Pair<Int, Int>? {
    if (!file.exists()) return null
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, bounds)
    return if (bounds.outWidth > 0 && bounds.outHeight > 0) bounds.outWidth to bounds.outHeight else null
}

/**
 * A screenshot the owner sent, in the chat: a framed picture in its own shape, kept that shape while it loads (a
 * soft card with a picture sign that breathes, so nothing jumps when the picture arrives, which then fades in),
 * a note when it is no longer on the phone, and the whole picture on a tap.
 */
@Composable
fun ChatPicture(path: String, modifier: Modifier = Modifier) {
    val c = FitakaTheme.colors
    val type = MaterialTheme.typography
    val file = remember(path) { File(path) }
    var open by remember { mutableStateOf(false) }
    // Null while being read; a missing picture comes back as Missing.
    val size by produceState<Any?>(null, file) { value = withContext(Pictures.decoding) { sizeOf(file) ?: Missing } }
    val small by produceState<ImageBitmap?>(null, file) { value = withContext(Pictures.decoding) { Pictures.preview(file, 480)?.asImageBitmap() } }
    val missing = size == Missing
    // Its own shape, between a wide receipt and a tall loan schedule.
    val ratio = (size as? Pair<*, *>)?.let { (w, h) -> (w as Int).toFloat() / (h as Int) }?.coerceIn(0.38f, 1.6f) ?: 0.62f
    val width = 188.dp
    val height = (width / ratio).coerceIn(120.dp, 320.dp)
    val shape = RoundedCornerShape(FitakaDimens.corner)

    Column(modifier, horizontalAlignment = Alignment.End) {
        Box(
            Modifier
                .testTag(CHAT_PICTURE_TAG)
                .width(width)
                .height(if (missing) 96.dp else height)
                .sketchBox(shape, c.card, c.ink, borderWidth = FitakaDimens.borderThin)
                .clip(shape)
                .then(
                    if (missing) Modifier.semantics { contentDescription = AssistantText.SCREENSHOT + ": " + AssistantText.PICTURE_GONE }
                    else Modifier
                        .clickable { open = true }
                        .semantics {
                            role = Role.Image
                            contentDescription = AssistantText.SCREENSHOT
                            onClick(AssistantText.OPEN_PICTURE) { open = true; true }
                        },
                ),
            contentAlignment = Alignment.Center,
        ) {
            Crossfade(targetState = small, animationSpec = tween(260), label = "picture") { bitmap ->
                when {
                    bitmap != null -> Image(bitmap, contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alignment = Alignment.TopCenter)
                    missing -> Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center, modifier = Modifier.fillMaxSize().padding(8.dp)) {
                        Icon(FitakaIcons.Picture, contentDescription = null, tint = c.inkMuted, modifier = Modifier.size(28.dp))
                        Text(AssistantText.PICTURE_GONE, style = type.labelMedium, color = c.inkMuted, textAlign = TextAlign.Center)
                    }
                    else -> Loading()
                }
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(AssistantText.SCREENSHOT, style = type.labelSmall, color = c.inkMuted, modifier = Modifier.padding(end = 4.dp))
    }

    if (open) {
        Dialog(onDismissRequest = { open = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            FitakaCard(Modifier.padding(16.dp).fillMaxWidth()) {
                val big by produceState<ImageBitmap?>(null, file) { value = withContext(Pictures.decoding) { Pictures.preview(file, 1600)?.asImageBitmap() } }
                Box(Modifier.fillMaxWidth().heightIn(min = 160.dp, max = 560.dp), contentAlignment = Alignment.Center) {
                    big?.let { Image(it, contentDescription = AssistantText.SCREENSHOT, modifier = Modifier.fillMaxWidth(), contentScale = ContentScale.Fit) } ?: Loading()
                }
                Spacer(Modifier.height(12.dp))
                FitakaButton(AssistantText.CLOSE, { open = false }, Modifier.fillMaxWidth(), style = FitakaButtonStyle.Primary)
            }
        }
    }
}

private object Missing

/** Waiting for the picture: its sign, gently breathing (still when animations are off). */
@Composable
private fun Loading() {
    val c = FitakaTheme.colors
    val still = rememberReduceMotion()
    val breath = rememberInfiniteTransition(label = "loading")
    val a by breath.animateFloat(0.35f, 0.8f, infiniteRepeatable(tween(700, easing = LinearEasing), RepeatMode.Reverse), label = "a")
    Icon(FitakaIcons.Picture, contentDescription = null, tint = c.inkMuted, modifier = Modifier.size(32.dp).alpha(if (still) 0.6f else a))
}
