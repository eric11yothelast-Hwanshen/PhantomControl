package pc.agent.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import pc.agent.R

/**
 * Android 端品牌圖標資源常數與可重用標誌元件（供關於頁與設定頁對接）。
 */
object AppBranding {
    @DrawableRes
    val LAUNCHER_BACKGROUND_RES: Int = R.drawable.ic_launcher_background

    @DrawableRes
    val LAUNCHER_FOREGROUND_RES: Int = R.drawable.ic_launcher_foreground

    @DrawableRes
    val LAUNCHER_MONOCHROME_RES: Int = R.drawable.ic_launcher_monochrome
}

@Composable
fun PhantomBrandIcon(
    size: Dp = 48.dp,
    contentDescription: String? = null,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(size * 0.24f))
            .background(Color(0xFF0B1220)),
        contentAlignment = Alignment.Center,
    ) {
        Image(
            painter = painterResource(id = AppBranding.LAUNCHER_BACKGROUND_RES),
            contentDescription = null,
            modifier = Modifier.fillMaxSize(),
        )
        Image(
            painter = painterResource(id = AppBranding.LAUNCHER_FOREGROUND_RES),
            contentDescription = contentDescription,
            modifier = Modifier.fillMaxSize(),
        )
    }
}
