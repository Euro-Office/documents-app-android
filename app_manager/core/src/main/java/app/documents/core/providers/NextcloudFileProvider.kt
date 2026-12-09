package app.documents.core.providers

import android.content.Context
import android.net.Uri
import android.util.Log
import app.documents.core.network.common.contracts.ApiContract
import app.documents.core.network.manager.models.explorer.CloudFile
import app.documents.core.network.manager.models.explorer.CloudFolder
import app.documents.core.network.manager.models.explorer.Current
import app.documents.core.network.manager.models.explorer.Explorer
import app.documents.core.network.webdav.WebDavService
import app.documents.core.nextcloud.NextcloudClientFactory
import app.documents.core.nextcloud.NextcloudPaths
import com.nextcloud.android.lib.resources.files.ToggleFileLockRemoteOperation
import com.owncloud.android.lib.common.operations.RemoteOperationResult
import com.owncloud.android.lib.resources.files.ChunkedFileUploadRemoteOperation
import com.owncloud.android.lib.resources.files.ReadFileRemoteOperation
import com.owncloud.android.lib.resources.files.ReadFolderRemoteOperation
import com.owncloud.android.lib.resources.files.UploadFileRemoteOperation
import com.owncloud.android.lib.resources.files.model.RemoteFile
import com.owncloud.android.lib.resources.status.GetCapabilitiesRemoteOperation
import io.reactivex.Completable
import io.reactivex.Observable
import io.reactivex.ObservableEmitter
import io.reactivex.ObservableSource
import io.reactivex.android.schedulers.AndroidSchedulers
import io.reactivex.schedulers.Schedulers
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import lib.toolkit.base.managers.utils.ContentResolverUtils.getName
import lib.toolkit.base.managers.utils.EditType
import lib.toolkit.base.managers.utils.StringUtils.getExtensionFromPath

/**
 * The file changed on the server since it was opened: instead of overwriting someone's changes,
 * the edited version was saved next to it as [savedAs]
 */
class NextcloudConflictException(val savedAs: String) : IOException("Saved as $savedAs: the file changed on the server")

/**
 * WebDAV on a Nextcloud through Nextcloud's Android library: the listing has the file IDs,
 * permissions and favourites; a saved document replaces the server's file only if it is still
 * the version that was opened (ETag), and large ones go up in chunks.
 */
class NextcloudFileProvider(
    webDavService: WebDavService,
    context: Context,
    private val paths: NextcloudPaths,
    private val clients: NextcloudClientFactory
) : WebDavFileProvider(webDavService, context) {

    companion object {
        /** Above this size documents are uploaded in chunks */
        const val CHUNKED_UPLOAD_THRESHOLD = 10L * 1024 * 1024

        private const val TOTAL_PROGRESS = 100
        private const val HTTP_LOCKED = 423
        private const val TAG = "NextcloudFileProvider"
        private const val MILLIS_PER_SECOND = 1000
    }

    // Files this app locked for editing (by href), to unlock when the editor closes them
    private val locked = ConcurrentHashMap.newKeySet<String>()

    // The server's capabilities, read once: whether it can lock files (files_lock app)
    private val canLock: Boolean by lazy {
        val result = GetCapabilitiesRemoteOperation().execute(clients.nextcloudClient())
        result.isSuccess && !result.resultData?.filesLockingVersion.isNullOrEmpty()
    }

    // By href: the Nextcloud file ID (for the editor configuration) and the ETag the file had when listed
    private val fileIds = ConcurrentHashMap<String, String>()
    private val etags = ConcurrentHashMap<String, String>()

    override fun getFiles(id: String?, filter: Map<String, String>?): Observable<Explorer> {
        return Observable.fromCallable {
            val remotePath = paths.remotePath(id ?: paths.href("/"))
            val result = ReadFolderRemoteOperation(remotePath).execute(clients.ownCloudClient())
            result.throwIfFailed()
            explorer(result.data.filterIsInstance<RemoteFile>(), filter)
        }
            .subscribeOn(Schedulers.io())
            .observeOn(AndroidSchedulers.mainThread())
    }

    internal fun explorer(remoteFiles: List<RemoteFile>, filter: Map<String, String>?): Explorer {
        val parent = remoteFiles.first()
        val parentHref = paths.href(parent.remotePath.orEmpty())
        val query = filter?.get(ApiContract.Parameters.ARG_FILTER_VALUE)
        val items = remoteFiles.drop(1).filter { query == null || title(it).contains(query, ignoreCase = true) }
        val explorer = Explorer().apply {
            folders = items.filter { it.isFolder }.map { folder(it, parentHref) }.toMutableList()
            files = items.filterNot { it.isFolder }.map { file(it, parentHref) }.toMutableList()
            current = Current().apply {
                this.id = parentHref
                title = title(parent)
                filesCount = files.size.toString()
                foldersCount = folders.size.toString()
            }
        }
        return sortExplorer(explorer, filter)
    }

    private fun folder(remote: RemoteFile, parentHref: String) = CloudFolder().apply {
        id = paths.href(remote.remotePath.orEmpty())
        title = title(remote)
        parentId = parentHref
        updated = Date(remote.modifiedTimestamp)
        etag = remote.etag.orEmpty()
        isFavorite = remote.isFavorite
        isCanEdit = remote.permissions.orEmpty().contains('C')
    }

    private fun file(remote: RemoteFile, parentHref: String) = CloudFile().apply {
        id = paths.href(remote.remotePath.orEmpty())
        title = title(remote)
        folderId = parentHref
        pureContentLength = remote.length
        fileExst = getExtensionFromPath(title.lowercase())
        created = Date(remote.creationTimestamp.takeIf { it > 0 } ?: remote.modifiedTimestamp)
        updated = Date(remote.modifiedTimestamp)
        etag = remote.etag.orEmpty()
        isFavorite = remote.isFavorite
        isLocked = remote.isLocked
        isCanEdit = remote.permissions.orEmpty().contains('W')
        remote.localId.takeIf { it > 0 }?.let { fileId ->
            fileIds[id] = fileId.toString()
            if (remote.isHasPreview) {
                thumbnailStatus = ApiContract.ThumbnailStatus.CREATED
                thumbnailUrl = NextcloudPaths.previewUrl(clients.serverUrl, fileId, etag)
            }
        }
        etags[id] = etag
    }

    private val RemoteFile.isFolder: Boolean
        get() = mimeType == "DIR" || remotePath.orEmpty().endsWith("/")

    private fun title(remote: RemoteFile): String {
        return remote.remotePath.orEmpty().removeSuffix("/").substringAfterLast('/')
    }

    // The listing gave the ID: no extra PROPFIND
    override suspend fun fileId(href: String): String? = fileIds[href] ?: super.fileId(href)

    public override suspend fun reserveForEditing(cloudFile: CloudFile, editType: EditType): EditType {
        if (editType is EditType.View || !cloudFile.isCanEdit) return editType
        return withContext(Dispatchers.IO) {
            if (!canLock) return@withContext editType
            val result = ToggleFileLockRemoteOperation(true, paths.remotePath(cloudFile.id))
                .execute(clients.nextcloudClient())
            when {
                // Someone else is editing it (the user's own lock gets 200). Checked first: the
                // library counts 423 as success
                result.httpCode == HTTP_LOCKED -> {
                    Log.i(TAG, "${cloudFile.title} is locked by someone else: opening it read-only")
                    EditType.View()
                }
                result.isSuccess -> {
                    locked += cloudFile.id
                    // Locking gives the file a new ETag; the copy to edit is downloaded after it.
                    // Without it the save would only end up as a conflict copy: still open the file
                    runCatching { refreshEtag(cloudFile.id) }
                    editType
                }
                // Locking is a courtesy to others: without it the ETag check still keeps their changes
                else -> editType
            }
        }
    }

    override fun release(id: String): Completable {
        if (id !in locked) return Completable.complete()
        return Completable.fromAction {
            val result = ToggleFileLockRemoteOperation(false, paths.remotePath(id)).execute(clients.nextcloudClient())
            if (result.isSuccess) locked -= id
        }
            .onErrorComplete()
            .subscribeOn(Schedulers.io())
    }

    override fun saveDocument(id: String, folderId: String, uri: Uri): Observable<Int> {
        return Observable.create { emitter: ObservableEmitter<Int> ->
            val remotePath = paths.remotePath(id)
            withLocalFile(uri) { local ->
                val result = uploadOperation(local, remotePath, etags[id]).withProgress(emitter)
                    .execute(clients.ownCloudClient())
                if (result.httpCode == HttpURLConnection.HTTP_PRECON_FAILED) {
                    val conflictPath = conflictPath(remotePath, Date())
                    uploadOperation(local, conflictPath, null).execute(clients.ownCloudClient()).throwIfFailed()
                    throw NextcloudConflictException(conflictPath.substringAfterLast('/'))
                }
                result.throwIfFailed()
            }
            // The new version is the one the next save must replace
            refreshEtag(id)
            emitter.onNext(TOTAL_PROGRESS)
            emitter.onComplete()
        }
            .subscribeOn(Schedulers.io())
            .observeOn(AndroidSchedulers.mainThread())
    }

    /** A new file from the device: through the library too, so large ones go up in chunks */
    override fun startUpload(id: String, uri: Uri): ObservableSource<Int> {
        return Observable.create { emitter: ObservableEmitter<Int> ->
            val remotePath = paths.remotePath(id) + getName(context, uri)
            withLocalFile(uri) { local ->
                uploadOperation(local, remotePath, null).withProgress(emitter)
                    .execute(clients.ownCloudClient())
                    .throwIfFailed()
            }
            emitter.onNext(TOTAL_PROGRESS)
            emitter.onComplete()
        }
    }

    private fun UploadFileRemoteOperation.withProgress(emitter: ObservableEmitter<Int>) = apply {
        addDataTransferProgressListener { _, sent, total, _ ->
            if (total > 0) emitter.onNext((sent * TOTAL_PROGRESS / total).toInt())
        }
    }

    private fun refreshEtag(id: String) {
        ReadFileRemoteOperation(paths.remotePath(id)).execute(clients.ownCloudClient())
            .takeIf { it.isSuccess }
            ?.data?.filterIsInstance<RemoteFile>()?.firstOrNull()?.etag
            ?.let { etags[id] = it }
    }

    /** "report (conflict 2026-12-08 141503).docx" next to "report.docx", like Nextcloud's clients */
    internal fun conflictPath(remotePath: String, date: Date): String {
        val folder = remotePath.substringBeforeLast('/') + "/"
        val name = remotePath.substringAfterLast('/')
        val stamp = SimpleDateFormat("yyyy-MM-dd HHmmss", Locale.ROOT).format(date)
        val extension = name.substringAfterLast('.', "").takeIf { it.isNotEmpty() && '.' in name }
        val base = if (extension != null) name.substringBeforeLast('.') else name
        return folder + "$base (conflict $stamp)" + (extension?.let { ".$it" }.orEmpty())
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

    /** The library uploads from a file path: content URIs are copied to the cache first */
    private fun <T> withLocalFile(uri: Uri, block: (File) -> T): T {
        if (uri.scheme == "file") return block(File(requireNotNull(uri.path)))
        val copy = File.createTempFile("nextcloud-upload", null, context.cacheDir)
        try {
            context.contentResolver.openInputStream(uri).use { input ->
                requireNotNull(input) { "Cannot read $uri" }
                copy.outputStream().use { input.copyTo(it) }
            }
            return block(copy)
        } finally {
            copy.delete()
        }
    }

    private fun RemoteOperationResult<*>.throwIfFailed() {
        if (!isSuccess) throw exception ?: IOException("Nextcloud: $code (HTTP $httpCode)")
    }
}
