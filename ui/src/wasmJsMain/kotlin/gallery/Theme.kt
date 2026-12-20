package gallery

import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import top.yukonga.miuix.kmp.theme.darkColorScheme
import top.yukonga.miuix.kmp.theme.lightColorScheme

data class Palette(
    val bg: Color,
    val glass: Color,
    val fg: Color,
    val fg2: Color,
    val muted: Color,
    val faint: Color,
    val field: Color,
    val accent: Color,
    val accentInk: Color,
    val ok: Color,
    val warn: Color,
    val error: Color,
    val info: Color,
    val dark: Boolean,
) {
    val edge
        get() = fg.copy(alpha = .08f)

    val divider
        get() = fg.copy(alpha = .09f)

    val tint
        get() = fg.copy(alpha = if (dark) .07f else .05f)

    val pressed
        get() = fg.copy(alpha = if (dark) .12f else .09f)

    val selected
        get() = info.copy(alpha = if (dark) .17f else .095f)

    val tag
        get() = fg.copy(alpha = if (dark) .1f else .065f)
}

// Keep content on a quiet surface and apply the same action colors to the
// web gallery and the manager. Dark photos need a darker surround than forms.
internal val NightScheme = darkColorScheme(primary = Color(0xff3278ee))
internal val DayScheme = lightColorScheme(primary = Color(0xff2167df))
val Dark =
    Palette(
        Color(0xff111215),
        Color(0xff1c1d21),
        NightScheme.onSurface,
        Color(0xffd7dae1),
        Color(0xffb1b7c1),
        Color(0xff989eab),
        Color(0xff25272c),
        NightScheme.primary,
        NightScheme.onPrimary,
        Color(0xff50d397),
        Color(0xffffbf61),
        Color(0xffff8585),
        Color(0xff80b2ff),
        true,
    )
val Light =
    Palette(
        DayScheme.background,
        Color(0xfff6f7fa),
        Color(0xff171a22),
        Color(0xff363d4b),
        Color(0xff535d70),
        Color(0xff667084),
        Color(0xfff1f3f6),
        DayScheme.primary,
        DayScheme.onPrimary,
        Color(0xff137752),
        Color(0xff8f6200),
        Color(0xffc4362c),
        DayScheme.primary,
        false,
    )
val LocalPalette = staticCompositionLocalOf { Dark }
val LocalGalleryFont = staticCompositionLocalOf<FontFamily> { FontFamily.Default }
val LocalKeyboard = staticCompositionLocalOf { false }
val LocalReducedMotion = staticCompositionLocalOf { false }

object Metrics {
    const val sidebar = 212
    const val collapsed = 64
    const val header = 64
    const val toolbar = 44
    const val control = 34
    const val radius = 11
    const val cardRadius = 12
    const val panelRadius = 16
    const val gap = 8
    const val padding = 16
    const val blur = 24
    const val panelGlassOpacity = .96f
    const val pageBandMax = 310f
    const val pageGap = 3f
    const val pageHeight = 34
    const val pageJumpSize = 28
    const val pageFade = 28
    const val pageInset = 8
    const val pageBottom = 16
    const val pageArrival = 24
    const val pageStaggerMs = 12
    const val pageStaggerMaxMs = 200
    val cardWidths = listOf(0, 140, 180, 210, 280, 360)
    val touchWidths = listOf(0, 110, 145, 180, 250, 360)
    val sizes = listOf("列表", "小", "较小", "中", "大", "特大")
    val ratios =
        linkedMapOf(
            "1:1" to 1f,
            "4:3" to 4f / 3,
            "3:4" to 3f / 4,
            "16:9" to 16f / 9,
            "9:16" to 9f / 16,
        )
}
