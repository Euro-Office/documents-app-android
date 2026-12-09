package app.documents.core.nextcloud.sso

import app.documents.core.nextcloud.LockResult
import app.documents.core.nextcloud.NextcloudPaths
import app.documents.core.nextcloud.NextcloudTransport
import com.owncloud.android.lib.common.network.WebdavEntry
import com.owncloud.android.lib.common.network.WebdavUtils
import com.owncloud.android.lib.resources.files.model.RemoteFile
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.apache.jackrabbit.webdav.DavConstants
import org.apache.jackrabbit.webdav.MultiStatus
import org.apache.jackrabbit.webdav.client.methods.PropFindMethod
import org.apache.jackrabbit.webdav.xml.DomUtil

/**
 * Through the Files app ([SsoInterceptor] on [client]), for accounts signed in through it. It
 * lists with the library's PROPFIND and parser, so files look the same as with [app.documents.core.nextcloud.LibraryTransport],
 * and checks the ETag on upload. It cannot lock files, upload in chunks or load previews: the
 * Files app does not pass on LOCK, chunked uploads need MOVE with headers it drops, and Glide
 * cannot go through it.
 */
class SsoTransport(
    private val client: OkHttpClient,
    /** The server with scheme and base path */
    private val serverUrl: String,
    userId: String
) : NextcloudTransport {

    companion object {
        private const val TOTAL_PROGRESS = 100
        private const val MILLIS_PER_SECOND = 1000

        /** The library's PROPFIND body: the same properties as its ReadFolderRemoteOperation asks for */
        internal val propfindBody: String by lazy {
            val method = PropFindMethod("http://localhost/", WebdavUtils.getAllPropSet(), DavConstants.DEPTH_1)
            ByteArrayOutputStream().also { method.requestEntity.writeRequest(it) }.toString(Charsets.UTF_8.name())
        }

        /** The theming colour in the server's capabilities (OCS JSON) */
        internal fun themeColor(capabilities: String): String? {
            return Json.parseToJsonElement(capabilities).jsonObject["ocs"]?.jsonObject
                ?.get("data")?.jsonObject
                ?.get("capabilities")?.jsonObject
                ?.get("theming")?.jsonObject
                ?.get("color")?.jsonPrimitive?.contentOrNull
                ?.takeIf { it.isNotEmpty() }
        }

        /** The listing's entries, as the library makes them; [davPath] is the user's encoded files path */
        internal fun remoteFiles(xml: InputStream, davPath: String): List<RemoteFile> {
            val multiStatus = MultiStatus.createFromXml(DomUtil.parseDocument(xml).documentElement)
            return multiStatus.responses.map { RemoteFile(WebdavEntry(it, davPath)) }
        }
    }

    private val davUrl = serverUrl.trimEnd('/') + "/remote.php/dav/files/" + NextcloudPaths.encode(userId)
    private val davPath = davUrl.substringAfter("://").substringAfter('/').let { "/$it" }

    override val previewServerUrl: String? = null

    override val canLock: Boolean = false

    override fun readFolder(remotePath: String): List<RemoteFile> {
        val request = Request.Builder()
            .url(url(remotePath))
            .method("PROPFIND", propfindBody.toRequestBody("text/xml; charset=utf-8".toMediaType()))
            .header("Depth", "1")
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("Nextcloud: HTTP ${response.code} for $remotePath")
            return remoteFiles(response.body.byteStream(), davPath)
        }
    }

    // Depth 1 on a file lists just the file
    override fun readFile(remotePath: String): RemoteFile? = runCatching { readFolder(remotePath).firstOrNull() }.getOrNull()

    override fun upload(local: File, remotePath: String, etag: String?, progress: (Int) -> Unit): Boolean {
        val request = Request.Builder()
            .url(url(remotePath))
            .put(local.asRequestBody("application/octet-stream".toMediaType()))
            .header("X-OC-Mtime", (local.lastModified() / MILLIS_PER_SECOND).toString())
            .apply { if (etag != null) header("If-Match", "\"$etag\"") }
            .build()
        client.newCall(request).execute().use { response ->
            if (response.code == HttpURLConnection.HTTP_PRECON_FAILED) return false
            if (!response.isSuccessful) throw IOException("Nextcloud: HTTP ${response.code} for $remotePath")
        }
        progress(TOTAL_PROGRESS)
        return true
    }

    override fun lock(remotePath: String): LockResult = LockResult.FAILED

    override fun unlock(remotePath: String): Boolean = false

    override fun themeColor(): String? = runCatching {
        val request = Request.Builder()
            .url(serverUrl.trimEnd('/') + "/ocs/v2.php/cloud/capabilities?format=json")
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return null
            themeColor(response.body.string())
        }
    }.getOrNull()

    private fun url(remotePath: String): String {
        return davUrl + remotePath.split('/').joinToString("/") { NextcloudPaths.encode(it) }
    }
}
