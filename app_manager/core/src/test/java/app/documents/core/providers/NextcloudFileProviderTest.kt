package app.documents.core.providers

import android.content.Context
import android.os.Environment
import app.documents.core.network.common.contracts.ApiContract
import app.documents.core.nextcloud.LibraryTransport
import app.documents.core.nextcloud.NextcloudClientFactory
import app.documents.core.nextcloud.NextcloudPaths
import com.owncloud.android.lib.resources.files.ChunkedFileUploadRemoteOperation
import com.owncloud.android.lib.resources.files.model.RemoteFile
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import java.io.File
import java.io.RandomAccessFile
import java.util.Calendar
import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class NextcloudFileProviderTest {

    companion object {
        // WebDavFileProvider reads the storage directory when its class loads
        @JvmStatic
        @BeforeClass
        fun mockStorage() {
            mockkStatic(Environment::class)
            every { Environment.getExternalStorageDirectory() } returns File("/")
        }
    }

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private val provider = NextcloudFileProvider(
        webDavService = mockk(relaxed = true),
        context = mockk<Context>(relaxed = true),
        paths = NextcloudPaths("/remote.php/dav/files/jane/"),
        transport = LibraryTransport(mockk<NextcloudClientFactory> { every { serverUrl } returns "https://cloud.example/nc" })
    )

    private fun remote(path: String, block: RemoteFile.() -> Unit = {}) = RemoteFile(path).apply(block)

    @Test
    fun `the listing maps files and folders with ID, ETag, permissions and favourites`() {
        val explorer = provider.explorer(
            listOf(
                remote("/Docs/") { mimeType = "DIR" },
                remote("/Docs/Old/") { mimeType = "DIR"; permissions = "RGDNVCK"; etag = "f1" },
                remote("/Docs/Report 1.docx") {
                    mimeType = "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
                    length = 42
                    etag = "e1"
                    localId = 123
                    permissions = "RGDNVW"
                    isFavorite = true
                    modifiedTimestamp = 1_000_000
                },
                remote("/Docs/read-only.xlsx") { mimeType = "application/xlsx"; permissions = "RG" }
            ),
            filter = null
        )

        assertEquals("/remote.php/dav/files/jane/Docs/", explorer.current.id)
        assertEquals("Docs", explorer.current.title)
        val folder = explorer.folders.single()
        assertEquals("/remote.php/dav/files/jane/Docs/Old/", folder.id)
        assertEquals("Old", folder.title)
        assertTrue(folder.isCanEdit)
        val report = explorer.files.first { it.title == "Report 1.docx" }
        assertEquals("/remote.php/dav/files/jane/Docs/Report%201.docx", report.id)
        assertEquals("/remote.php/dav/files/jane/Docs/", report.folderId)
        assertEquals(42L, report.pureContentLength)
        assertEquals(".docx", report.fileExst)
        assertEquals("e1", report.etag)
        assertEquals(1_000_000L, report.updated.time)
        assertTrue(report.isFavorite)
        assertTrue(report.isCanEdit)
        assertFalse(explorer.files.first { it.title == "read-only.xlsx" }.isCanEdit)
    }

    @Test
    fun `files with a server preview get its URL, the others keep their icon`() {
        val explorer = provider.explorer(
            listOf(
                remote("/") { mimeType = "DIR" },
                remote("/photo.png") { localId = 7; etag = "abc"; isHasPreview = true },
                remote("/notes.txt") { localId = 8; etag = "def" }
            ),
            filter = null
        )

        val photo = explorer.files.first { it.title == "photo.png" }
        assertEquals(ApiContract.ThumbnailStatus.CREATED, photo.thumbnailStatus)
        assertEquals(
            "https://cloud.example/nc/index.php/core/preview?fileId=7&x=256&y=256&a=1&c=abc",
            photo.thumbnailUrl
        )
        val notes = explorer.files.first { it.title == "notes.txt" }
        assertEquals(ApiContract.ThumbnailStatus.NOT_REQUIRED, notes.thumbnailStatus)
        assertEquals("", notes.thumbnailUrl)
    }

    @Test
    fun `the search filter keeps matching items`() {
        val explorer = provider.explorer(
            listOf(remote("/") { mimeType = "DIR" }, remote("/a.docx"), remote("/b.docx")),
            filter = mapOf("filterValue" to "A.")
        )

        assertEquals(listOf("a.docx"), explorer.files.map { it.title })
    }

    @Test
    fun `a conflicting version is saved with the time in its name`() {
        val date = Calendar.getInstance(TimeZone.getDefault()).apply { set(2026, Calendar.DECEMBER, 8, 14, 15, 3) }.time

        assertEquals("/Docs/Report (conflict 2026-12-08 141503).docx", provider.conflictPath("/Docs/Report.docx", date))
        assertEquals("/README (conflict 2026-12-08 141503)", provider.conflictPath("/README", date))
    }

    @Test
    fun `large documents are uploaded in chunks`() {
        val small = temporaryFolder.newFile("small.docx").apply { writeText("x") }
        val large = temporaryFolder.newFile("large.pptx")
        RandomAccessFile(large, "rw").use { it.setLength(LibraryTransport.CHUNKED_UPLOAD_THRESHOLD + 1) }

        val transport = LibraryTransport(mockk())
        assertFalse(transport.uploadOperation(small, "/small.docx", "e1") is ChunkedFileUploadRemoteOperation)
        assertTrue(transport.uploadOperation(large, "/large.pptx", "e1") is ChunkedFileUploadRemoteOperation)
    }
}
