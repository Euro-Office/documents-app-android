package app.editors.manager.managers.utils

import android.content.Context
import android.graphics.drawable.Drawable
import android.text.TextUtils
import android.widget.ImageView
import app.documents.core.model.cloud.CloudAccount
import app.documents.core.model.cloud.CloudPortal
import app.documents.core.model.cloud.PortalProvider
import app.documents.core.model.cloud.WebdavProvider
import com.bumptech.glide.Glide
import com.bumptech.glide.RequestBuilder
import com.bumptech.glide.RequestManager
import com.bumptech.glide.load.model.GlideUrl
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import io.mockk.verify
import lib.toolkit.base.managers.utils.AccountUtils
import okhttp3.Credentials
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

class GlideUtilsTest {

    private val context = mockk<Context>()
    private val provider = PortalProvider.Webdav(WebdavProvider.NextCloud, "/nc/remote.php/dav/files/jane doe/")
    private val nextcloud = CloudAccount(
        id = "1",
        login = "jane",
        portal = CloudPortal(url = "cloud.example/nc", provider = provider)
    )

    @Before
    fun setUp() {
        // GlideUrl checks its URL with TextUtils, which JVM tests only have as a stub
        mockkStatic(TextUtils::class)
        every { TextUtils.isEmpty(any()) } answers { firstArg<CharSequence?>().isNullOrEmpty() }
        mockkStatic(AccountUtils::class)
    }

    @After
    fun tearDown() = unmockkAll()

    @Test
    fun `a WebDAV server's images are loaded with the account's password`() {
        every { AccountUtils.getPassword(context, nextcloud.accountName) } returns "app-password"

        val load = GlideUtils.authorizedLoad(context, nextcloud, "https://cloud.example/nc/index.php/core/preview?fileId=1")

        assertEquals(Credentials.basic("jane", "app-password"), load?.headers?.get("Authorization"))
    }

    @Test
    fun `without a password there is nothing to load`() {
        every { AccountUtils.getPassword(context, nextcloud.accountName) } returns null

        assertNull(GlideUtils.authorizedLoad(context, nextcloud, "https://cloud.example/nc/a.png"))
    }

    @Test
    fun `other servers' images are loaded with the account's token`() {
        val portal = CloudAccount(id = "2", login = "joe", portal = CloudPortal(url = "portal.example"))
        every { AccountUtils.getToken(context, portal.accountName) } returns "token"

        val load = GlideUtils.authorizedLoad(context, portal, "https://portal.example/a.png")

        assertEquals("token", load?.headers?.get("Authorization"))
        every { AccountUtils.getToken(context, portal.accountName) } returns null
        assertNull(GlideUtils.authorizedLoad(context, portal, "https://portal.example/a.png"))
    }

    @Test
    fun `the avatar is the Nextcloud user's, below the server's path`() {
        every { AccountUtils.getPassword(context, nextcloud.accountName) } returns "app-password"

        val load = GlideUtils.nextcloudAvatar(context, nextcloud, provider)

        assertEquals("https://cloud.example/nc/index.php/avatar/jane%20doe/128", load?.cacheKey)
    }

    @Test
    fun `the avatar view loads the Nextcloud user's avatar`() {
        every { AccountUtils.getPassword(any(), nextcloud.accountName) } returns "app-password"
        val view = mockk<ImageView>(relaxed = true) { every { this@mockk.context } returns this@GlideUtilsTest.context }
        val builder = mockk<RequestBuilder<Drawable>>(relaxed = true)
        every { builder.apply(any()) } returns builder
        every { builder.placeholder(any<Int>()) } returns builder
        every { builder.error(any<Int>()) } returns builder
        val requests = mockk<RequestManager> { every { load(any<Any>()) } returns builder }
        mockkStatic(Glide::class)
        every { Glide.with(view) } returns requests

        with(GlideUtils) { view.setNextcloudAvatar(nextcloud) }

        verify { requests.load(match<Any> { (it as GlideUrl).cacheKey.endsWith("/avatar/jane%20doe/128") }) }
        verify { builder.into(view) }
    }

    @Test
    fun `other accounts have no avatar from a Nextcloud`() {
        val view = mockk<ImageView>(relaxed = true)
        mockkStatic(Glide::class)

        with(GlideUtils) { view.setNextcloudAvatar(CloudAccount(id = "2", portal = CloudPortal(url = "portal.example"))) }

        verify(exactly = 0) { Glide.with(any<ImageView>()) }
    }
}
