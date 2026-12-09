package app.documents.core.nextcloud

import android.text.TextUtils
import android.util.Log
import io.mockk.every
import io.mockk.mockkStatic

/** Nextcloud's library logs and checks strings through Android's classes, which JVM tests only have as stubs */
fun mockAndroidStubs() {
    mockkStatic(TextUtils::class)
    every { TextUtils.isEmpty(any()) } answers { firstArg<CharSequence?>().isNullOrEmpty() }
    mockkStatic(Log::class)
    every { Log.v(any(), any()) } returns 0
    every { Log.d(any(), any()) } returns 0
    every { Log.i(any(), any()) } returns 0
    every { Log.w(any(), any<String>()) } returns 0
    every { Log.w(any(), any<String>(), any()) } returns 0
    every { Log.e(any(), any()) } returns 0
    every { Log.e(any(), any(), any()) } returns 0
}
