package com.pitakaview.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.background
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import com.pitakaview.app.domain.DarkModePref
import com.pitakaview.app.domain.ThemeId
import com.pitakaview.app.domain.WalletShortException
import com.pitakaview.app.domain.WalletShortText
import com.pitakaview.app.ui.components.InfoCard
import com.pitakaview.app.ui.theme.FitakaTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The pop-up for a wallet that does not hold enough (made-up amounts), as its card: the entry that needs more than
 * the wallet has, and money in that cannot be taken away because it was used.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w390dp-h520dp-hdpi")
class WalletShortScreenshotTest {
    @get:Rule
    val rule = createComposeRule()

    private fun shot(name: String, theme: ThemeId, mode: DarkModePref) {
        val cards = listOf(
            WalletShortException("Cash", hasCentavos = 50_000, needsCentavos = 62_000, shortCentavos = 12_000),
            WalletShortException("GCash", hasCentavos = -180_000, needsCentavos = 0, shortCentavos = 180_000),
        )
        rule.mainClock.autoAdvance = false
        rule.setContent {
            FitakaTheme(theme, mode) {
                Column(
                    Modifier.fillMaxSize().background(FitakaTheme.colors.background).padding(24.dp),
                    verticalArrangement = Arrangement.spacedBy(24.dp),
                ) {
                    for (short in cards) InfoCard(WalletShortText.title(short), WalletShortText.lines(short), WalletShortText.OK, onDismiss = {})
                }
            }
        }
        rule.mainClock.advanceTimeBy(1_000)
        rule.onRoot().captureRoboImage("build/outputs/roborazzi/screen_wallet_short_$name.png")
    }

    @Test fun mangoLight() = shot("mango_light", ThemeId.MANGO, DarkModePref.LIGHT)

    @Test fun ubeDark() = shot("ube_dark", ThemeId.UBE, DarkModePref.DARK)
}
