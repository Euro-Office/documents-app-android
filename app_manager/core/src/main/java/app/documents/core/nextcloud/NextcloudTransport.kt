package app.documents.core.nextcloud

import android.util.Log
import com.nextcloud.android.lib.resources.files.ToggleFileLockRemoteOperation
import com.owncloud.android.lib.common.operations.RemoteOperationResult
import com.owncloud.android.lib.resources.files.ChunkedFileUploadRemoteOperation
import com.owncloud.android.lib.resources.files.ReadFileRemoteOperation
import com.owncloud.android.lib.resources.files.ReadFolderRemoteOperation
import com.owncloud.android.lib.resources.files.UploadFileRemoteOperation
import com.owncloud.android.lib.resources.files.model.RemoteFile
import com.owncloud.android.lib.resources.status.GetCapabilitiesRemoteOperation
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection

/** What locking a file for editing gave */
enum class LockResult { LOCKED, LOCKED_BY_OTHER, FAILED }

/**
 * How the Nextcloud provider reaches the server for what plain WebDAV lacks: Nextcloud's library
 * with the app password ([LibraryTransport]), or the Files app for accounts signed in through it
 * ([app.documents.core.nextcloud.sso.SsoTransport]). Paths are relative to the user's files.
 */
interface NextcloudTransport {

    /** The server for previews, or null where they cannot be loaded */
    val previewServerUrl: String?

    /** Whether files can be locked for editing (the server's files_lock app, and a transport that can ask it) */
    val canLock: Boolean

    /** The folder, then its content: IDs, permissions, ETags */
    fun readFolder(remotePath: String): List<RemoteFile>

    fun readFile(remotePath: String): RemoteFile?

    /**
     * Uploads [local] to [remotePath], replacing the file only while it still has [etag] (if given).
     * False if it no longer has it: the file changed on the server.
     */
    fun upload(local: File, remotePath: String, etag: String?, progress: (Int) -> Unit): Boolean

    fun lock(remotePath: String): LockResult

    fun unlock(remotePath: String): Boolean

    /** The server's colour (its theming) as `#RRGGBB`, or null if it has none or cannot be read */
    fun themeColor(): String?
}

/** The library's operations, signed in with the account's app password; large uploads go up in chunks */
class LibraryTransport(private val clients: NextcloudClientFactory) : NextcloudTransport {

    companion object {
        /** Above this size documents are uploaded in chunks */
        const val CHUNKED_UPLOAD_THRESHOLD = 10L * 1024 * 1024

        private const val TOTAL_PROGRESS = 100
        private const val HTTP_LOCKED = 423
        private const val MILLIS_PER_SECOND = 1000
        private const val TAG = "NextcloudTransport"
    }

    override val previewServerUrl: String
        get() = clients.serverUrl

    // The server's capabilities, read once
    private val capabilities by lazy {
        GetCapabilitiesRemoteOperation().execute(clients.nextcloudClient()).takeIf { it.isSuccess }?.resultData
    }

    override val canLock: Boolean
        get() = !capabilities?.filesLockingVersion.isNullOrEmpty()

    override fun themeColor(): String? = capabilities?.serverColor?.takeIf { it.isNotEmpty() }

    override fun readFolder(remotePath: String): List<RemoteFile> {
        val result = ReadFolderRemoteOperation(remotePath).execute(clients.ownCloudClient())
        result.throwIfFailed()
        return result.data.filterIsInstance<RemoteFile>()
    }

    override fun readFile(remotePath: String): RemoteFile? {
        return ReadFileRemoteOperation(remotePath).execute(clients.ownCloudClient())
            .takeIf { it.isSuccess }
            ?.data?.filterIsInstance<RemoteFile>()?.firstOrNull()
    }

    override fun upload(local: File, remotePath: String, etag: String?, progress: (Int) -> Unit): Boolean {
        val operation = uploadOperation(local, remotePath, etag)
        operation.addDataTransferProgressListener { _, sent, total, _ ->
            if (total > 0) progress((sent * TOTAL_PROGRESS / total).toInt())
        }
        val result = operation.execute(clients.ownCloudClient())
        if (result.httpCode == HttpURLConnection.HTTP_PRECON_FAILED) return false
        result.throwIfFailed()
        return true
    }

    override fun lock(remotePath: String): LockResult {
        val result = ToggleFileLockRemoteOperation(true, remotePath).execute(clients.nextcloudClient())
        return when {
            // Someone else holds it (the user's own lock gets 200). Checked first: the library
            // counts 423 as success
            result.httpCode == HTTP_LOCKED -> LockResult.LOCKED_BY_OTHER
            result.isSuccess -> LockResult.LOCKED
            else -> {
                Log.w(TAG, "Locking $remotePath failed: HTTP ${result.httpCode}")
                LockResult.FAILED
            }
        }
    }

    override fun unlock(remotePath: String): Boolean {
        return ToggleFileLockRemoteOperation(false, remotePath).execute(clients.nextcloudClient()).isSuccess
    }

    internal fun uploadOperation(local: File, remotePath: String, etag: String?): UploadFileRemoteOperation {
        val mimeType = "application/octet-stream"
        val modified = local.lastModified() / MILLIS_PER_SECOND
        return if (local.length() > CHUNKED_UPLOAD_THRESHOLD) {
            ChunkedFileUploadRemoteOperation(local.absolutePath, remotePath, mimeType, etag, modified, false)
        } else {
            UploadFileRemoteOperation(local.absolutePath, remotePath, mimeType, etag, modified)
        }
    }

    private fun RemoteOperationResult<*>.throwIfFailed() {
        if (!isSuccess) throw exception ?: IOException("Nextcloud: $code (HTTP $httpCode)")
    }
}
