package app.documents.core.nextcloud

import android.content.Context
import android.net.Uri
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import okhttp3.Credentials
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class NextcloudClientFactoryTest {

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Before
    fun setUp() {
        mockAndroidStubs()
        mockkStatic(Uri::class)
        every { Uri.parse(any()) } returns mockk(relaxed = true)
    }

    @After
    fun tearDown() = unmockkAll()

    @Test
    fun `the clients sign in with the login name and app password, as the user ID`() {
        val context = mockk<Context>(relaxed = true) { every { filesDir } returns temporaryFolder.root }
        val factory = NextcloudClientFactory(context, "https://cloud.example", "jane@example.org", { "app-password" }, "jane", "test")

        val client = factory.nextcloudClient()

        assertEquals("jane", client.userId)
        assertEquals(Credentials.basic("jane@example.org", "app-password"), client.credentials)
    }
}
