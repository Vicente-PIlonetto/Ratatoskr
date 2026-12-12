package app.ratatoskr.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import app.ratatoskr.resources.Res
import app.ratatoskr.resources.inter_medium
import app.ratatoskr.resources.inter_regular
import app.ratatoskr.resources.inter_semibold
import org.jetbrains.compose.resources.Font

object Palette {
    val Pad = Color(0xFF121212)
    val Surface = Color(0xFF1C1C1C)
    val SurfacePressed = Color(0xFF151515)
    val Line = Color(0xFF2A2A2A)
    val Outline = Color(0xFF1F1F1F)
    val Text = Color(0xFFD6D6D2)
    val TextDim = Color(0xFF8A8A86)
    val TextFaint = Color(0xFF5E5E5B)
    val Olive = Color(0xFF8FA36B)
}

class TypeStyles(inter: FontFamily) {
    val title = TextStyle(fontFamily = inter, fontWeight = FontWeight.SemiBold, fontSize = 20.sp, color = Palette.Text)
    val section = TextStyle(fontFamily = inter, fontWeight = FontWeight.Medium, fontSize = 13.sp, color = Palette.TextDim, letterSpacing = 0.3.sp)
    val body = TextStyle(fontFamily = inter, fontWeight = FontWeight.Normal, fontSize = 15.sp, color = Palette.Text)
    val label = TextStyle(fontFamily = inter, fontWeight = FontWeight.Medium, fontSize = 14.sp, color = Palette.Text)
    val small = TextStyle(fontFamily = inter, fontWeight = FontWeight.Normal, fontSize = 13.sp, color = Palette.TextDim)
    val tiny = TextStyle(fontFamily = inter, fontWeight = FontWeight.Medium, fontSize = 12.sp, color = Palette.TextDim)
}

private val LocalType = staticCompositionLocalOf<TypeStyles> { error("TrackpadTheme ausente") }

/** Estilos de texto com a Inter (carregada pelo tema, igual no Android e no iPad). */
object Type {
    val title: TextStyle @Composable get() = LocalType.current.title
    val section: TextStyle @Composable get() = LocalType.current.section
    val body: TextStyle @Composable get() = LocalType.current.body
    val label: TextStyle @Composable get() = LocalType.current.label
    val small: TextStyle @Composable get() = LocalType.current.small
    val tiny: TextStyle @Composable get() = LocalType.current.tiny
}

@Composable
fun TrackpadTheme(content: @Composable () -> Unit) {
    val inter = FontFamily(
        Font(Res.font.inter_regular, FontWeight.Normal),
        Font(Res.font.inter_medium, FontWeight.Medium),
        Font(Res.font.inter_semibold, FontWeight.SemiBold),
    )
    val styles = remember(inter) { TypeStyles(inter) }
    val base = Typography()
    fun TextStyle.inter() = copy(fontFamily = inter)
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Palette.Olive,
            onPrimary = Palette.Pad,
            secondary = Palette.Olive,
            background = Palette.Pad,
            onBackground = Palette.Text,
            surface = Palette.Surface,
            onSurface = Palette.Text,
            surfaceVariant = Palette.Surface,
            onSurfaceVariant = Palette.TextDim,
            surfaceContainer = Palette.Surface,
            outline = Palette.Line,
            outlineVariant = Palette.Line,
        ),
        typography = Typography(
            bodyLarge = base.bodyLarge.inter(),
            bodyMedium = base.bodyMedium.inter(),
            bodySmall = base.bodySmall.inter(),
            labelLarge = base.labelLarge.inter(),
            labelMedium = base.labelMedium.inter(),
            labelSmall = base.labelSmall.inter(),
            titleMedium = base.titleMedium.inter(),
            titleSmall = base.titleSmall.inter(),
        ),
    ) {
        CompositionLocalProvider(LocalType provides styles, content = content)
    }
}
