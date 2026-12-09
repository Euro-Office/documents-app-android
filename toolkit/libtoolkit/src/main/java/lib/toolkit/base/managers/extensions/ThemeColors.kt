package lib.toolkit.base.managers.extensions

import android.content.Context
import androidx.annotation.ColorInt
import com.google.android.material.color.MaterialColors
import lib.toolkit.base.R

/** The theme's accent, which a server's colour replaces: use it instead of R.color.colorPrimary. */
@get:ColorInt
val Context.themeColorPrimary: Int
    get() = MaterialColors.getColor(this, androidx.appcompat.R.attr.colorPrimary, getColor(R.color.colorPrimary))

/** The theme's second accent, which a server's colour replaces: use it instead of R.color.colorSecondary. */
@get:ColorInt
val Context.themeColorSecondary: Int
    get() = MaterialColors.getColor(
        this,
        com.google.android.material.R.attr.colorSecondary,
        getColor(R.color.colorSecondary)
    )
