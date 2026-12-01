package com.pitakaview.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import com.pitakaview.app.assistant.AssistantText
import com.pitakaview.app.domain.DarkModePref
import com.pitakaview.app.domain.ThemeId
import com.pitakaview.app.ui.assistant.CountUpText
import com.pitakaview.app.ui.assistant.Greeting
import com.pitakaview.app.ui.assistant.PopIn
import com.pitakaview.app.ui.assistant.ThinkingRow
import com.pitakaview.app.ui.theme.FitakaTheme
import androidx.compose.material3.MaterialTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The assistant's movement, frame by frame on a stopped clock, to be looked at: the piggy at work (coin above,
 * falling, in with its clink), the greeting, and an answer arriving with its amount counting up.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w390dp-h300dp-xhdpi")
class AssistantMotionFramesTest {
    @get:Rule
    val rule = createComposeRule()

    private fun frames(name: String, times: List<Long>, content: @Composable () -> Unit) {
        rule.mainClock.autoAdvance = false
        rule.setContent {
            FitakaTheme(ThemeId.MANGO, DarkModePref.LIGHT) {
                Column(Modifier.fillMaxWidth().background(FitakaTheme.colors.background).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) { content() }
            }
        }
        var at = 0L
        for (t in times) {
            rule.mainClock.advanceTimeBy(t - at)
            at = t
            rule.onRoot().captureRoboImage("build/outputs/roborazzi/motion_${name}_${t}ms.png")
        }
    }

    @Test
    fun thePiggyAtWork() = frames("thinking", listOf(100, 500, 760, 800, 950)) {
        ThinkingRow(step = "Adding up your Gastos…", firstAnswer = false)
    }

    @Test
    @Config(qualifiers = "w390dp-h420dp-xhdpi")
    fun theGreeting() = frames("greeting", listOf(0, 700, 1400)) {
        Greeting(AssistantText.SUGGESTIONS, onAsk = {}, words = AssistantText.greeting("Bossing"))
    }

    @Test
    @Config(qualifiers = "w390dp-h620dp-xhdpi")
    fun screenshotsInTheChat() {
        // A tall made-up "loan schedule" picture, and one whose file is gone.
        val tall = java.io.File.createTempFile("tall", ".jpg")
        val bitmap = android.graphics.Bitmap.createBitmap(500, 1100, android.graphics.Bitmap.Config.ARGB_8888)
        android.graphics.Canvas(bitmap).apply {
            drawColor(android.graphics.Color.WHITE)
            val paint = android.graphics.Paint().apply { color = android.graphics.Color.rgb(40, 120, 200) }
            drawRect(0f, 0f, 500f, 160f, paint)
            paint.color = android.graphics.Color.LTGRAY
            for (row in 0 until 9) drawRect(30f, 220f + row * 95f, 470f, 280f + row * 95f, paint)
        }
        tall.outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, it) }
        rule.setContent {
            FitakaTheme(ThemeId.MANGO, DarkModePref.LIGHT) {
                androidx.compose.foundation.layout.Row(
                    Modifier.fillMaxWidth().background(FitakaTheme.colors.background).padding(16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    com.pitakaview.app.ui.assistant.ChatPicture(tall.path)
                    com.pitakaview.app.ui.assistant.ChatPicture(java.io.File(tall.parentFile, "gone.jpg").path)
                }
            }
        }
        repeat(30) {
            Thread.sleep(40)
            rule.waitForIdle()
        }
        rule.onRoot().captureRoboImage("build/outputs/roborazzi/motion_chat_pictures.png")
    }

    @Test
    fun anAnswerArriving() = frames("answer", listOf(16, 120, 400, 900)) {
        PopIn(play = true) {
            CountUpText("You spent ₱1,400.50 this month.", play = true, style = MaterialTheme.typography.bodyLarge, color = FitakaTheme.colors.ink)
        }
    }
}
