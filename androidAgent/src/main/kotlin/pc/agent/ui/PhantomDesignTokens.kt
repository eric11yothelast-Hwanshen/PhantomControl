package pc.agent.ui

import android.content.Context
import android.os.Build
import android.provider.Settings
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

/**
 * 雙端視覺與動畫規範唯一常數集中處（與桌面端 PhantomDesignTokens 同名）。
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

    fun isSystemReduceMotion(context: Context): Boolean {
        val scale = runCatching {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f,
            )
        }.getOrDefault(1f)
        return scale == 0f
    }
}

enum class AgentThemeMode(val code: String) {
    DARK("dark"),
    LIGHT("light"),
    SYSTEM("system"),
    ;

    companion object {
        fun fromCode(raw: String?): AgentThemeMode = when (raw?.trim()?.lowercase()) {
            "light" -> LIGHT
            "system" -> SYSTEM
            else -> DARK
        }
    }
}

private val PhantomDarkColors = darkColorScheme(
    primary = Color(0xFF22D3EE),
    onPrimary = Color(0xFF06202A),
    secondary = Color(0xFF38BDF8),
    background = Color(0xFF0B1220),
    surface = Color(0xFF111A2C),
    surfaceVariant = Color(0xFF172338),
)

private val PhantomLightColors = lightColorScheme(
    primary = Color(0xFF0284C7),
    onPrimary = Color.White,
    secondary = Color(0xFF0891B2),
    background = Color(0xFFF6F8FC),
    surface = Color.White,
    surfaceVariant = Color(0xFFE8EEF6),
)

@Composable
fun PhantomAgentTheme(
    themeMode: AgentThemeMode = AgentThemeMode.DARK,
    dynamicColor: Boolean = true,
    cardCornerDp: Int = PhantomDesignTokens.CARD_CORNER_DP,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val darkTheme = when (themeMode) {
        AgentThemeMode.DARK -> true
        AgentThemeMode.LIGHT -> false
        AgentThemeMode.SYSTEM -> isSystemInDarkTheme()
    }
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }

        darkTheme -> PhantomDarkColors
        else -> PhantomLightColors
    }
    val shapes = remember(cardCornerDp) {
        Shapes(
            small = RoundedCornerShape(PhantomDesignTokens.BUTTON_CORNER_DP.dp),
            medium = RoundedCornerShape(cardCornerDp.dp),
            large = RoundedCornerShape(cardCornerDp.dp),
        )
    }
    MaterialTheme(
        colorScheme = colorScheme,
        shapes = shapes,
        content = content,
    )
}

/**
 * 卡片按壓縮放回饋（於 graphicsLayer draw-phase 套用縮放，避免每幀重組）。
 */
fun Modifier.phantomPressScale(enabled: Boolean = true): Modifier = composed {
    if (!enabled) return@composed this
    var pressed by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(
        targetValue = if (pressed) PhantomDesignTokens.PRESS_SCALE else 1f,
        animationSpec = PhantomDesignTokens.pageSpring(),
        label = "card_press_scale",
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
