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
import app.documents.core.nextcloud.LockResult
import app.documents.core.nextcloud.NextcloudPaths
import app.documents.core.nextcloud.NextcloudTransport
import com.owncloud.android.lib.resources.files.model.RemoteFile
import io.reactivex.Completable
import io.reactivex.Observable
import io.reactivex.ObservableEmitter
import io.reactivex.ObservableSource
import io.reactivex.android.schedulers.AndroidSchedulers
import io.reactivex.schedulers.Schedulers
import java.io.File
import java.io.IOException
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
 * WebDAV on a Nextcloud, with what plain WebDAV lacks through [transport] (Nextcloud's Android
 * library, or the Files app): the listing has the file IDs, permissions and favourites; a saved
 * document replaces the server's file only if it is still the version that was opened (ETag);
 * documents are locked while they are edited.
 */
class NextcloudFileProvider(
    webDavService: WebDavService,
    context: Context,
    private val paths: NextcloudPaths,
    private val transport: NextcloudTransport
) : WebDavFileProvider(webDavService, context) {

    companion object {
        private const val TOTAL_PROGRESS = 100
        private const val TAG = "NextcloudFileProvider"
    }

    /** The server's colour (its theming), or null if it has none or cannot be read; blocks */
    fun themeColor(): String? = transport.themeColor()

    // Files this app locked for editing (by href), to unlock when the editor closes them
    private val locked = ConcurrentHashMap.newKeySet<String>()

    // By href: the Nextcloud file ID (for the editor configuration) and the ETag the file had when listed
    private val fileIds = ConcurrentHashMap<String, String>()
    private val etags = ConcurrentHashMap<String, String>()

    override fun getFiles(id: String?, filter: Map<String, String>?): Observable<Explorer> {
        return Observable.fromCallable {
            val remotePath = paths.remotePath(id ?: paths.href("/"))
            explorer(transport.readFolder(remotePath), filter)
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
            val serverUrl = transport.previewServerUrl
            if (remote.isHasPreview && serverUrl != null) {
                thumbnailStatus = ApiContract.ThumbnailStatus.CREATED
                thumbnailUrl = NextcloudPaths.previewUrl(serverUrl, fileId, etag)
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
            if (!transport.canLock) return@withContext editType
            when (transport.lock(paths.remotePath(cloudFile.id))) {
                LockResult.LOCKED_BY_OTHER -> {
                    Log.i(TAG, "${cloudFile.title} is locked by someone else: opening it read-only")
                    EditType.View()
                }
                LockResult.LOCKED -> {
                    locked += cloudFile.id
                    // Locking gives the file a new ETag; the copy to edit is downloaded after it.
                    // Without it the save would only end up as a conflict copy: still open the file
                    runCatching { refreshEtag(cloudFile.id) }
                    editType
                }
                // Locking is a courtesy to others: without it the ETag check still keeps their changes
                LockResult.FAILED -> editType
            }
        }
    }

    override fun release(id: String): Completable {
        if (id !in locked) return Completable.complete()
        return Completable.fromAction {
            if (transport.unlock(paths.remotePath(id))) locked -= id
        }
            .onErrorComplete()
            .subscribeOn(Schedulers.io())
    }

    override fun saveDocument(id: String, folderId: String, uri: Uri): Observable<Int> {
        return Observable.create { emitter: ObservableEmitter<Int> ->
            val remotePath = paths.remotePath(id)
            withLocalFile(uri) { local ->
                if (!transport.upload(local, remotePath, etags[id], emitter::onNext)) {
                    val conflictPath = conflictPath(remotePath, Date())
                    transport.upload(local, conflictPath, null) {}
                    throw NextcloudConflictException(conflictPath.substringAfterLast('/'))
                }
            }
            // The new version is the one the next save must replace
            refreshEtag(id)
            emitter.onNext(TOTAL_PROGRESS)
            emitter.onComplete()
        }
            .subscribeOn(Schedulers.io())
            .observeOn(AndroidSchedulers.mainThread())
    }

    /** A new file from the device: through the transport too, so large ones go up in chunks */
    override fun startUpload(id: String, uri: Uri): ObservableSource<Int> {
        return Observable.create { emitter: ObservableEmitter<Int> ->
            val remotePath = paths.remotePath(id) + getName(context, uri)
            withLocalFile(uri) { local ->
                transport.upload(local, remotePath, null, emitter::onNext)
            }
            emitter.onNext(TOTAL_PROGRESS)
            emitter.onComplete()
        }
    }

    private fun refreshEtag(id: String) {
        transport.readFile(paths.remotePath(id))?.etag?.let { etags[id] = it }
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

    /** Uploads go from a file: content URIs are copied to the cache first */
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
}
