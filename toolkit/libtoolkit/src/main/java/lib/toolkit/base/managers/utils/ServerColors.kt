package lib.toolkit.base.managers.utils

import android.app.Activity
import android.app.Application
import android.content.Context
import android.os.Bundle
import androidx.annotation.ColorInt
import androidx.core.content.edit
import com.google.android.material.color.DynamicColors
import com.google.android.material.color.DynamicColorsOptions
import lib.toolkit.base.R

/**
 * The colour of the current account's server (Nextcloud's theming) as the app's accents, in every activity
 * (the editors' too). Material derives the accents' light and dark tones from it, on Android 12 and later.
 */
object ServerColors {

    private const val PREFERENCES = "server_colors"
    private const val KEY_COLOR = "color"

    // Nextcloud's defaults (before 28 and since): a server nobody themed, which keeps the app's own colours
    private val DEFAULT_COLORS = setOf("#0082C9", "#00679E")
    private const val OPAQUE = 0xFF000000.toInt()
    private const val HEX = 16

    @Volatile
    private var color: Int? = null

    fun install(application: Application) {
        color = application.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
            .getInt(KEY_COLOR, 0).takeIf { it != 0 }
        application.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityPreCreated(activity: Activity, savedInstanceState: Bundle?) {
                color?.let { apply(activity, it) }
            }

            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
            override fun onActivityStarted(activity: Activity) = Unit
            override fun onActivityResumed(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivityStopped(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
    }

    /**
     * Sets the current server's colour, as `#RRGGBB` (`null` for none). Returns whether it changed, and so
     * whether the open activities should be recreated.
     */
    fun update(context: Context, serverColor: String?): Boolean {
        val newColor = parse(serverColor)
        if (newColor == color) return false
        color = newColor
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).edit {
            if (newColor == null) remove(KEY_COLOR) else putInt(KEY_COLOR, newColor)
        }
        return DynamicColors.isDynamicColorAvailable()
    }

    @ColorInt
    internal fun parse(serverColor: String?): Int? {
        val value = serverColor?.trim()?.takeIf { it.matches(Regex("#[0-9a-fA-F]{6}")) } ?: return null
        if (value.uppercase() in DEFAULT_COLORS) return null
        return OPAQUE or value.substring(1).toInt(HEX)
    }

    private fun apply(activity: Activity, @ColorInt color: Int) {
        val options = DynamicColorsOptions.Builder()
            .setContentBasedSource(color)
            .setOnAppliedCallback(::applyAccents)
            .build()
        DynamicColors.applyToActivityIfAvailable(activity, options)
    }

    // Material sets all its colours from the server's: the activity's own theme again, then only the accents
    private fun applyAccents(activity: Activity) {
        val theme = runCatching {
            activity.packageManager.getActivityInfo(activity.componentName, 0).themeResource
        }.getOrDefault(0).takeIf { it != 0 } ?: activity.applicationInfo.theme
        if (theme != 0) activity.theme.applyStyle(theme, true)
        activity.theme.applyStyle(R.style.ThemeOverlay_Common_ServerColors, true)
    }
}
