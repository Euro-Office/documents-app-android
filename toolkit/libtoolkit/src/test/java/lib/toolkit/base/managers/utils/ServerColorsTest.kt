package lib.toolkit.base.managers.utils

import android.app.Activity
import android.app.Application
import android.content.SharedPreferences
import android.content.pm.ActivityInfo
import android.content.res.Resources
import com.google.android.material.color.DynamicColors
import com.google.android.material.color.DynamicColorsOptions
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.runs
import io.mockk.slot
import io.mockk.unmockkAll
import io.mockk.verify
import io.mockk.verifyOrder
import lib.toolkit.base.R
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ServerColorsTest {

    private val editor = mockk<SharedPreferences.Editor>(relaxed = true)
    private val preferences = mockk<SharedPreferences>(relaxed = true) { every { edit() } returns editor }
    private val application = mockk<Application>(relaxed = true) {
        every { getSharedPreferences("server_colors", any()) } returns preferences
    }

    @Before
    fun setUp() {
        mockkStatic(DynamicColors::class)
        every { DynamicColors.isDynamicColorAvailable() } returns true
        // As on Android 12: Material applies the colours, then calls back
        every { DynamicColors.applyToActivityIfAvailable(any(), any<DynamicColorsOptions>()) } answers {
            secondArg<DynamicColorsOptions>().onAppliedCallback.onApplied(firstArg())
        }
    }

    @After
    fun tearDown() = unmockkAll()

    @Test
    fun `a stored colour becomes every activity's accents, over the activity's own theme`() {
        every { preferences.getInt("color", 0) } returns 0xFF4A7A2C.toInt()
        val callbacks = slot<Application.ActivityLifecycleCallbacks>()
        every { application.registerActivityLifecycleCallbacks(capture(callbacks)) } just runs
        val theme = mockk<Resources.Theme>(relaxed = true)
        val info = mockk<ActivityInfo> { every { themeResource } returns 42 }
        val activity = mockk<Activity>(relaxed = true) {
            every { this@mockk.theme } returns theme
            every { packageManager.getActivityInfo(any(), 0) } returns info
        }

        ServerColors.install(application)
        with(callbacks.captured) {
            onActivityPreCreated(activity, null)
            // The others do nothing
            onActivityCreated(activity, null)
            onActivityStarted(activity)
            onActivityResumed(activity)
            onActivityPaused(activity)
            onActivityStopped(activity)
            onActivitySaveInstanceState(activity, mockk())
            onActivityDestroyed(activity)
        }

        verifyOrder {
            theme.applyStyle(42, true)
            theme.applyStyle(R.style.ThemeOverlay_Common_ServerColors, true)
        }
    }

    @Test
    fun `a new colour is stored, and restarts the activities only where Material applies it`() {
        assertTrue(ServerColors.update(application, "#123456"))
        verify { editor.putInt("color", 0xFF123456.toInt()) }
        assertFalse(ServerColors.update(application, "#123456"))

        every { DynamicColors.isDynamicColorAvailable() } returns false
        assertFalse(ServerColors.update(application, "#0082C9"))
        verify { editor.remove("color") }
    }

    @Test
    fun `a server's colour is read as an opaque colour`() {
        assertEquals(0xFF4A7A2C.toInt(), ServerColors.parse("#4A7A2C"))
        assertEquals(0xFF4A7A2C.toInt(), ServerColors.parse(" #4a7a2c "))
    }

    @Test
    fun `Nextcloud's default and what is not a colour change nothing`() {
        assertNull(ServerColors.parse("#0082c9"))
        assertNull(ServerColors.parse("#00679e"))
        assertNull(ServerColors.parse(null))
        assertNull(ServerColors.parse(""))
        assertNull(ServerColors.parse("#4A7A2C80"))
        assertNull(ServerColors.parse("green"))
    }
}
