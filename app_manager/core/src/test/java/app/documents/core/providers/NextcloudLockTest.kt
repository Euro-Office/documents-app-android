package app.documents.core.providers

import android.content.Context
import android.os.Environment
import android.util.Log
import app.documents.core.network.manager.models.explorer.CloudFile
import app.documents.core.nextcloud.LibraryTransport
import app.documents.core.nextcloud.NextcloudClientFactory
import app.documents.core.nextcloud.NextcloudPaths
import com.nextcloud.android.lib.resources.files.ToggleFileLockRemoteOperation
import com.nextcloud.common.NextcloudClient
import com.owncloud.android.lib.common.operations.RemoteOperationResult
import com.owncloud.android.lib.resources.status.GetCapabilitiesRemoteOperation
import com.owncloud.android.lib.resources.status.OCCapability
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.mockkStatic
import io.mockk.unmockkConstructor
import io.mockk.verify
import java.io.File
import kotlinx.coroutines.test.runTest
import lib.toolkit.base.managers.utils.EditType
import org.junit.After
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Test

class NextcloudLockTest {

    companion object {
        // WebDavFileProvider reads the storage directory when its class loads
        @JvmStatic
        @BeforeClass
        fun mockStorage() {
            mockkStatic(Environment::class)
            every { Environment.getExternalStorageDirectory() } returns File("/")
            mockkStatic(Log::class)
            every { Log.i(any(), any()) } returns 0
            every { Log.w(any<String>(), any<String>()) } returns 0
        }
    }

    private val client = mockk<NextcloudClient>()
    // Not ownCloudClient(): mockk cannot create the library's older client. Unstubbed, it throws,
    // as a failed ETag read after locking would, which must not stop the file from opening
    private val clients = mockk<NextcloudClientFactory> { every { nextcloudClient() } returns client }
    private val provider = NextcloudFileProvider(
        webDavService = mockk(relaxed = true),
        context = mockk<Context>(relaxed = true),
        paths = NextcloudPaths("/remote.php/dav/files/jane/"),
        transport = LibraryTransport(clients)
    )

    private val file = CloudFile().apply {
        id = "/remote.php/dav/files/jane/report.docx"
        isCanEdit = true
    }

    @Before
    fun setUp() {
        mockkConstructor(GetCapabilitiesRemoteOperation::class, ToggleFileLockRemoteOperation::class)
        serverLocks(version = "1.0")
    }

    @After
    fun tearDown() = unmockkConstructor(GetCapabilitiesRemoteOperation::class, ToggleFileLockRemoteOperation::class)

    private fun serverLocks(version: String?) {
        val capability = OCCapability().apply { filesLockingVersion = version }
        every { anyConstructed<GetCapabilitiesRemoteOperation>().execute(client) } returns
            mockk<RemoteOperationResult<OCCapability>> {
                every { isSuccess } returns true
                every { resultData } returns capability
            }
    }

    private fun lockAnswers(success: Boolean, code: Int = 200) {
        every { anyConstructed<ToggleFileLockRemoteOperation>().execute(client) } returns
            mockk<RemoteOperationResult<Void>> {
                every { isSuccess } returns success
                every { httpCode } returns code
            }
    }

    @Test
    fun `editing locks the file, closing it unlocks it`() = runTest {
        lockAnswers(success = true)
        val edit = EditType.Edit()

        assertSame(edit, provider.reserveForEditing(file, edit))
        provider.release(file.id).blockingAwait()

        verify(exactly = 2) { anyConstructed<ToggleFileLockRemoteOperation>().execute(client) }
    }

    @Test
    fun `a file someone else locked opens read-only`() = runTest {
        // As the library reports it: a lock the server refused as success
        lockAnswers(success = true, code = 423)

        assertTrue(provider.reserveForEditing(file, EditType.Edit()) is EditType.View)
        provider.release(file.id).blockingAwait()

        // Nothing of ours to unlock
        verify(exactly = 1) { anyConstructed<ToggleFileLockRemoteOperation>().execute(client) }
    }

    @Test
    fun `other lock failures still open for editing`() = runTest {
        lockAnswers(success = false, code = 500)
        val edit = EditType.Edit()

        assertSame(edit, provider.reserveForEditing(file, edit))
    }

    @Test
    fun `no lock without the server's files_lock, for viewing or without write permission`() = runTest {
        lockAnswers(success = true)
        val view = EditType.View()
        assertSame(view, provider.reserveForEditing(file, view))
        val readOnly = CloudFile().apply { id = file.id; isCanEdit = false }
        provider.reserveForEditing(readOnly, EditType.Edit())

        serverLocks(version = null)
        val noLocks = NextcloudFileProvider(
            webDavService = mockk(relaxed = true),
            context = mockk<Context>(relaxed = true),
            paths = NextcloudPaths("/remote.php/dav/files/jane/"),
            transport = LibraryTransport(mockk<NextcloudClientFactory> { every { nextcloudClient() } returns client })
        )
        noLocks.reserveForEditing(file, EditType.Edit())

        verify(exactly = 0) { anyConstructed<ToggleFileLockRemoteOperation>().execute(client) }
    }
}
