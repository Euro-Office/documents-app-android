package lib.compose.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material.MaterialTheme
import androidx.compose.material.darkColors
import androidx.compose.material.lightColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import lib.toolkit.base.managers.extensions.themeColorPrimary
import lib.toolkit.base.managers.extensions.themeColorSecondary

val ManagerNightColors by lazy {
    darkColors(
        primary = NightColorPrimary,
        secondary = NightColorSecondary,
        onSecondary = NightColorOnSecondary,
        onPrimary = NightColorOnPrimary,
        background = NightColorBackground,
        onBackground = NightColorOnBackground,
        surface = NightColorSurface,
        onSurface = NightColorOnSurface,
        error = NightColorError,
        onError = NightColorOnError
    )
}

val ManagerLightColors by lazy {
    lightColors(
        primary = ColorPrimary,
        secondary = ColorSecondary,
        onSecondary = ColorOnSecondary,
        onPrimary = ColorOnPrimary,
        background = ColorBackground,
        onBackground = ColorOnBackground,
        surface = ColorSurface,
        onSurface = ColorOnSurface,
        error = ColorError,
        onError = ColorOnError
    )
}

@Composable
fun BaseAppTheme(
    primaryColor: Color? = null,
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val isThemeDark = isSystemInDarkTheme()
    val colors = remember(context, darkTheme, isThemeDark) {
        val colors = if (!darkTheme) ManagerLightColors else ManagerNightColors
        // The accents the views around have (a server's colour), when this is in their light or dark
        if (darkTheme == isThemeDark) {
            colors.copy(primary = Color(context.themeColorPrimary), secondary = Color(context.themeColorSecondary))
        } else {
            colors
        }
    }

    MaterialTheme(
        colors = primaryColor?.let { colors.copy(primary = it) } ?: colors,
        typography = with(Typography) {
            copy(
                caption = caption.copy(color = MaterialTheme.colors.colorTextSecondary)
            )
        },
        shapes = Shapes,
        content = content
    )
}

@Composable
fun ManagerTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    CompositionLocalProvider(LocalUseTabletPadding provides true) {
        BaseAppTheme(
            darkTheme = darkTheme,
            content = content
        )
    }
}