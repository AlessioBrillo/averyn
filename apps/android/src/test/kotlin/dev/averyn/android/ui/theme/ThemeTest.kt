package dev.averyn.android.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import kotlin.test.Test
import kotlin.test.assertTrue

class ThemeTest {
    private fun contrast(
        a: Color,
        b: Color,
    ): Float {
        val (low, high) = listOf(a.luminance(), b.luminance()).sorted()
        return (high + 0.05f) / (low + 0.05f)
    }

    @Test
    fun everyPairKeepsItsContrastInLightAndDark() {
        for ((name, t) in mapOf("light" to LightTokens, "dark" to DarkTokens)) {
            val text =
                listOf(t.ink, t.secondary, t.accent, t.heart).flatMap { listOf(it to t.ground, it to t.surface) } +
                    listOf(t.onAccent to t.accent, t.onAccent to t.heart, t.ink to t.selected)
            for ((front, back) in text) {
                assertTrue(contrast(front, back) >= 4.5f, "$name text $front on $back: ${contrast(front, back)}")
            }
            for (back in listOf(t.ground, t.surface)) {
                assertTrue(contrast(t.series, back) >= 3f, "$name series on $back: ${contrast(t.series, back)}")
            }
        }
    }
}
