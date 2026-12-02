package pc.app

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp

/**
 * 雙端視覺與動畫規範唯一常數集中處（與 Android 端 PhantomDesignTokens 同名）。
 */
object PhantomDesignTokens {
    const val CARD_CORNER_DP: Int = 16
    const val SECTION_SPACING_DP: Int = 12
    const val BUTTON_CORNER_DP: Int = 12
    const val PRESS_SCALE: Float = 0.98f
    const val SPRING_DAMPING_RATIO: Float = 0.85f

    val CardShape = RoundedCornerShape(CARD_CORNER_DP.dp)
    val ButtonShape = RoundedCornerShape(BUTTON_CORNER_DP.dp)

    fun <T> pageSpring() = spring<T>(
        dampingRatio = SPRING_DAMPING_RATIO,
        stiffness = Spring.StiffnessMediumLow,
    )
}

enum class DesktopThemeMode(val code: String) {
    DARK("dark"),
    LIGHT("light"),
    ;

    companion object {
        fun fromCode(raw: String?): DesktopThemeMode = when (raw?.trim()?.lowercase()) {
            "light" -> LIGHT
            else -> DARK
        }
    }
}

private val DesktopDarkColors = darkColorScheme(
    primary = Color(0xFF22D3EE),
    onPrimary = Color(0xFF06202A),
    secondary = Color(0xFF38BDF8),
    background = Color(0xFF0B1220),
    surface = Color(0xFF111A2C),
    surfaceVariant = Color(0xFF172338),
)

private val DesktopLightColors = lightColorScheme(
    primary = Color(0xFF0284C7),
    onPrimary = Color.White,
    secondary = Color(0xFF0891B2),
    background = Color(0xFFF6F8FC),
    surface = Color.White,
    surfaceVariant = Color(0xFFE8EEF6),
)

@Composable
fun PhantomDesktopTheme(
    themeMode: DesktopThemeMode = DesktopThemeMode.DARK,
    content: @Composable () -> Unit,
) {
    val colors = if (themeMode == DesktopThemeMode.LIGHT) DesktopLightColors else DesktopDarkColors
    val shapes = remember {
        Shapes(
            small = PhantomDesignTokens.ButtonShape,
            medium = PhantomDesignTokens.CardShape,
            large = PhantomDesignTokens.CardShape,
        )
    }
    MaterialTheme(
        colorScheme = colors,
        shapes = shapes,
        content = content,
    )
}

/**
 * 桌面端卡片點擊縮放回饋（於 graphicsLayer draw-phase 執行，不觸發每幀重組）。
 */
fun Modifier.phantomPressScale(enabled: Boolean = true): Modifier = composed {
    if (!enabled) return@composed this
    var pressed by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(
        targetValue = if (pressed) PhantomDesignTokens.PRESS_SCALE else 1f,
        animationSpec = PhantomDesignTokens.pageSpring(),
    )
    this
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
        .pointerInput(Unit) {
            awaitPointerEventScope {
                while (true) {
                    awaitFirstDown(requireUnconsumed = false)
                    pressed = true
                    waitForUpOrCancellation()
                    pressed = false
                }
            }
        }
}

/**
 * 桌面端滑鼠懸停高亮回饋。
 */
fun Modifier.phantomHoverHighlight(enabled: Boolean = true): Modifier = composed {
    if (!enabled) return@composed this
    val interactionSource = remember { MutableInteractionSource() }
    val hovered by interactionSource.collectIsHoveredAsState()
    val highlight = if (hovered) {
        MaterialTheme.colorScheme.primary.copy(alpha = 0.08f)
    } else {
        Color.Transparent
    }
    this
        .hoverable(interactionSource)
        .background(highlight, PhantomDesignTokens.CardShape)
}

/**
 * 桌面端各功能頁頂部統一說明橫條（一句直白語句說明本頁用途）。
 */
@Composable
fun PageIntroBanner(
    titleKey: String,
    subtitleKey: String,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = DesktopStrings.s(titleKey),
            style = MaterialTheme.typography.titleLarge,
        )
        Text(
            text = DesktopStrings.s(subtitleKey),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
