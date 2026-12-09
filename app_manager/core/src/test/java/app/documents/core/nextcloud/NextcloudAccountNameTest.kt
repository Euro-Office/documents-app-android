package app.documents.core.nextcloud

import app.documents.core.model.cloud.CloudAccount
import app.documents.core.model.cloud.CloudPortal
import app.documents.core.model.cloud.PortalProvider
import app.documents.core.model.cloud.WebdavProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NextcloudAccountNameTest {

    private fun account(login: String, url: String, userId: String = login, provider: WebdavProvider = WebdavProvider.NextCloud) =
        CloudAccount(
            id = "$login@$url",
            login = login,
            portal = CloudPortal(
                url = url,
                provider = PortalProvider.Webdav(provider, "/nc" + WebdavProvider.DEFAULT_NEXT_CLOUD_PATH + "$userId/")
            )
        )

    private val alice = account("alice@example.org", "cloud.example.org/nc", userId = "alice")
    private val bob = account("bob", "192.168.1.5:8090")
    private val webdavBob = account("bob", "dav.example.org", provider = WebdavProvider.WebDav)

    @Test
    fun `finds the account by login name and server`() {
        assertEquals(bob, NextcloudAccountName.find("bob@192.168.1.5:8090", listOf(alice, bob)))
        assertEquals(alice, NextcloudAccountName.find("alice@example.org@Cloud.Example.org/nc/", listOf(alice, bob)))
    }

    @Test
    fun `finds the account by user id`() {
        assertEquals(alice, NextcloudAccountName.find("alice@cloud.example.org/nc/index.php", listOf(bob, alice)))
    }

    @Test
    fun `other servers, ports and providers do not match`() {
        assertNull(NextcloudAccountName.find("bob@192.168.1.5", listOf(bob)))
        assertNull(NextcloudAccountName.find("alice@cloud.example.org", listOf(alice)))
        assertNull(NextcloudAccountName.find("bob@dav.example.org", listOf(webdavBob)))
        assertNull(NextcloudAccountName.find("bob", listOf(bob)))
        assertNull(NextcloudAccountName.find("@192.168.1.5:8090", listOf(bob)))
    }

    @Test
    fun `comparable server drops scheme, slash and index php`() {
        assertEquals("cloud.example.org:8443/nc", NextcloudAccountName.comparableServer("https://Cloud.Example.org:8443/nc/index.php/"))
    }
}
