package app.documents.core.providers

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.os.Environment
import app.documents.core.nextcloud.LibraryTransport
import app.documents.core.nextcloud.NextcloudClientFactory
import app.documents.core.nextcloud.NextcloudPaths
import app.documents.core.nextcloud.mockAndroidStubs
import com.owncloud.android.lib.common.OwnCloudClient
import com.owncloud.android.lib.common.network.OnDatatransferProgressListener
import com.owncloud.android.lib.common.operations.RemoteOperationResult
import com.owncloud.android.lib.resources.files.ReadFileRemoteOperation
import com.owncloud.android.lib.resources.files.ReadFolderRemoteOperation
import com.owncloud.android.lib.resources.files.UploadFileRemoteOperation
import com.owncloud.android.lib.resources.files.model.RemoteFile
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.mockkStatic
import io.mockk.slot
import io.mockk.unmockkAll
import io.reactivex.android.plugins.RxAndroidPlugins
import io.reactivex.plugins.RxJavaPlugins
import io.reactivex.schedulers.Schedulers
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection

/** The provider's requests through Nextcloud's library, with its operations mocked */
class NextcloudFileProviderRemoteTest {

    companion object {
        // WebDavFileProvider's download folder, when the class is first loaded
        @BeforeClass
        @JvmStatic
        fun mockEnvironment() {
            mockkStatic(Environment::class)
            every { Environment.getExternalStorageDirectory() } returns File("/sdcard")
        }
    }

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private val contentResolver = mockk<ContentResolver>()
    private val context = mockk<Context>(relaxed = true) {
        every { contentResolver } returns this@NextcloudFileProviderRemoteTest.contentResolver
    }

    private lateinit var provider: NextcloudFileProvider

    @Before
    fun setUp() {
        mockAndroidStubs()
        mockkStatic(Uri::class)
        every { Uri.parse(any()) } returns mockk(relaxed = true)
        every { context.filesDir } returns temporaryFolder.newFolder("files")
        // The real factory and client, with the library's operations mocked: mockk can't
        // instrument the client (the library's old HttpClient), so not the factory either
        provider = NextcloudFileProvider(
            webDavService = mockk(relaxed = true),
            context = context,
            paths = NextcloudPaths("/remote.php/dav/files/jane/"),
            transport = LibraryTransport(
                NextcloudClientFactory(context, "https://cloud.example", "jane", { "app-password" }, "jane", "test")
            )
        )
        RxJavaPlugins.setIoSchedulerHandler { Schedulers.trampoline() }
        RxAndroidPlugins.setInitMainThreadSchedulerHandler { Schedulers.trampoline() }
        RxAndroidPlugins.setMainThreadSchedulerHandler { Schedulers.trampoline() }
        mockkConstructor(ReadFolderRemoteOperation::class, ReadFileRemoteOperation::class, UploadFileRemoteOperation::class)
        every { context.cacheDir } returns temporaryFolder.root
    }

    @After
    fun tearDown() {
        unmockkAll()
        RxJavaPlugins.reset()
        RxAndroidPlugins.reset()
    }

    // The listing operations' data is the files; the others' isn't read
    @Suppress("UNCHECKED_CAST")
    private fun <T> result(success: Boolean, httpCode: Int = 200, vararg files: RemoteFile) =
        mockk<RemoteOperationResult<Any>> {
            every { isSuccess } returns success
            every { this@mockk.httpCode } returns httpCode
            every { code } returns if (success) RemoteOperationResult.ResultCode.OK else RemoteOperationResult.ResultCode.UNHANDLED_HTTP_CODE
            every { exception } returns null
            every { data } returns arrayListOf<Any>(*files)
        } as RemoteOperationResult<T>

    private fun fileUri(name: String): Uri {
        val file = temporaryFolder.newFile(name).apply { writeText("edited") }
        return mockk { every { scheme } returns "file"; every { path } returns file.absolutePath }
    }

    @Test
    fun `a folder is listed through the library`() {
        every { anyConstructed<ReadFolderRemoteOperation>().execute(any<OwnCloudClient>()) } returns
            result(true, 207, RemoteFile("/Docs/").apply { mimeType = "DIR" }, RemoteFile("/Docs/a.docx"))

        val explorer = provider.getFiles("/remote.php/dav/files/jane/Docs/", null).blockingFirst()

        assertEquals("/remote.php/dav/files/jane/Docs/", explorer.current.id)
        assertEquals(listOf("a.docx"), explorer.files.map { it.title })
    }

    @Test
    fun `a failed listing is an error`() {
        every { anyConstructed<ReadFolderRemoteOperation>().execute(any<OwnCloudClient>()) } returns result(false, 500)

        provider.getFiles(null, null).test().assertError { it is IOException && "500" in it.message.orEmpty() }
    }

    @Test
    fun `a saved document reports its progress`() {
        val listener = slot<OnDatatransferProgressListener>()
        every { anyConstructed<UploadFileRemoteOperation>().addDataTransferProgressListener(capture(listener)) } answers {}
        every { anyConstructed<UploadFileRemoteOperation>().execute(any<OwnCloudClient>()) } answers {
            listener.captured.onTransferProgress(50, 50, 200, "a.docx")
            result<String>(true, 204)
        }
        every { anyConstructed<ReadFileRemoteOperation>().execute(any<OwnCloudClient>()) } returns
            result<Any?>(true, 207, RemoteFile("/a.docx").apply { etag = "e2" })

        provider.saveDocument("/remote.php/dav/files/jane/a.docx", "/remote.php/dav/files/jane/", fileUri("a.docx"))
            .test()
            .assertValues(25, 100)
            .assertComplete()
    }

    @Test
    fun `a document changed on the server is saved as a conflict copy`() {
        every { anyConstructed<UploadFileRemoteOperation>().execute(any<OwnCloudClient>()) } returnsMany
            listOf(result<String>(false, HttpURLConnection.HTTP_PRECON_FAILED), result(true, 201))

        provider.saveDocument("/remote.php/dav/files/jane/Report.docx", "/remote.php/dav/files/jane/", fileUri("a.docx"))
            .test()
            .assertError {
                it is NextcloudConflictException && it.savedAs.startsWith("Report (conflict ") && it.savedAs.endsWith(").docx")
            }
    }

    @Test
    fun `a failed save is an error`() {
        every { anyConstructed<UploadFileRemoteOperation>().execute(any<OwnCloudClient>()) } returns result(false, 507)

        provider.saveDocument("/remote.php/dav/files/jane/a.docx", "/remote.php/dav/files/jane/", fileUri("a.docx"))
            .test()
            .assertError { it is IOException && it !is NextcloudConflictException }
    }

    @Test
    fun `a new file is uploaded through the library`() {
        every { anyConstructed<UploadFileRemoteOperation>().execute(any<OwnCloudClient>()) } returns result(true, 201)

        provider.upload("/remote.php/dav/files/jane/Docs/", listOf(fileUri("new.docx")))
            .test()
            .assertValue(100)
            .assertComplete()
    }

    @Test
    fun `a document from a content URI is uploaded from a copy`() {
        val uri = mockk<Uri> { every { scheme } returns "content" }
        every { contentResolver.openInputStream(uri) } answers { "edited".byteInputStream() }
        every { anyConstructed<UploadFileRemoteOperation>().execute(any<OwnCloudClient>()) } returns result(true, 204)
        every { anyConstructed<ReadFileRemoteOperation>().execute(any<OwnCloudClient>()) } returns result<Any?>(false, 404)

        provider.saveDocument("/remote.php/dav/files/jane/a.docx", "/remote.php/dav/files/jane/", uri)
            .test()
            .assertValue(100)
            .assertComplete()

        // The copy for the library is gone afterwards
        assertTrue(temporaryFolder.root.listFiles().orEmpty().none { it.name.startsWith("nextcloud-upload") })
    }

    @Test
    fun `an unreadable content URI is an error`() {
        val uri = mockk<Uri> { every { scheme } returns "content" }
        every { contentResolver.openInputStream(uri) } returns null

        provider.saveDocument("/remote.php/dav/files/jane/a.docx", "/remote.php/dav/files/jane/", uri)
            .test()
            .assertError(IllegalArgumentException::class.java)
    }
}
