package com.jbuilds.unzipx.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import com.jbuilds.unzipx.viewmodel.ArchiveModel

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun UnzipTheme(model: ArchiveModel, content: @Composable () -> Unit) {
    val dark =
        when (model.theme) {
            "Dark" -> true
            "Light" -> false
            else -> isSystemInDarkTheme()
        }
    val context = LocalContext.current
    val scheme =
        when {
            model.dynamic && Build.VERSION.SDK_INT >= 31 ->
                if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
            dark -> darkColorScheme(primary = Color(0xFF9DE4C9), onPrimary = Color(0xFF00382A))
            else -> lightColorScheme(primary = Color(0xFF176B54), onPrimary = Color.White)
        }
    val colors =
        if (dark && model.amoled)
            scheme.copy(
                background = Color.Black,
                surface = Color.Black,
                surfaceDim = Color.Black,
                surfaceContainerLowest = Color.Black,
                surfaceContainerLow = Color(0xFF080808),
                surfaceContainer = Color(0xFF101010),
                surfaceContainerHigh = Color(0xFF161616),
                surfaceContainerHighest = Color(0xFF1E1E1E),
                surfaceBright = Color(0xFF252525),
            )
        else scheme
    MaterialExpressiveTheme(
        colorScheme = colors,
        motionScheme = MotionScheme.expressive(),
        content = content,
    )
}
