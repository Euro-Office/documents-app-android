package app.documents.core.nextcloud

import org.junit.Assert.assertEquals
import org.junit.Test

class NextcloudPathsTest {

    private val paths = NextcloudPaths("/nc/remote.php/dav/files/jane@example.org/")

    @Test
    fun `user ID and base path come from the account's WebDAV root`() {
        assertEquals("jane@example.org", paths.userId)
        assertEquals("/nc", paths.basePath)
        assertEquals("", NextcloudPaths("/remote.php/dav/files/jane/").basePath)
    }

    @Test
    fun `hrefs map to paths in the user's files, encoded or not`() {
        assertEquals("/", paths.remotePath("/nc/remote.php/dav/files/jane@example.org/"))
        assertEquals("/My Docs/", paths.remotePath("/nc/remote.php/dav/files/jane%40example.org/My%20Docs/"))
        assertEquals("/My Docs/Bericht ü.docx", paths.remotePath("/nc/remote.php/dav/files/jane@example.org/My Docs/Bericht ü.docx"))
    }

    @Test
    fun `paths map to hrefs encoded like Nextcloud`() {
        assertEquals(
            "/nc/remote.php/dav/files/jane%40example.org/My%20Docs/Bericht%20%C3%BC%2B1.docx",
            paths.href("/My Docs/Bericht ü+1.docx")
        )
        assertEquals("/My Docs/Bericht ü+1.docx", paths.remotePath(paths.href("/My Docs/Bericht ü+1.docx")))
        assertEquals("/nc/remote.php/dav/files/jane%40example.org/", paths.href("/"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun `an href of another user is refused`() {
        paths.remotePath("/nc/remote.php/dav/files/bob/x.docx")
    }

    @Test
    fun `decode leaves plus signs and broken escapes alone`() {
        assertEquals("a+b%zz%", NextcloudPaths.decode("a+b%zz%"))
    }

    @Test
    fun `avatar URLs encode the user ID`() {
        assertEquals(
            "https://cloud.example/index.php/avatar/jane%40example.org/128",
            NextcloudPaths.avatarUrl("https://cloud.example", "jane@example.org")
        )
    }
}
