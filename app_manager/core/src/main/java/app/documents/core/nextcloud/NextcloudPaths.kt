package app.documents.core.nextcloud

import java.io.ByteArrayOutputStream
import app.documents.core.model.cloud.WebdavProvider

/**
 * The app names WebDAV items by their href (/<base>/remote.php/dav/files/<user>/<path>, encoded
 * or not), Nextcloud's library by the path in the user's files (/<path>, not encoded)
 */
class NextcloudPaths(
    /** The account's WebDAV root as stored: /<base>/remote.php/dav/files/<user>/ */
    accountPath: String
) {

    private val root: String = decode(accountPath).removeSuffix("/")

    val userId: String = root.substringAfter(WebdavProvider.DEFAULT_NEXT_CLOUD_PATH, "")

    /** The server's path below the host, e.g. /nextcloud; empty at the root */
    val basePath: String = root.substringBefore(WebdavProvider.DEFAULT_NEXT_CLOUD_PATH)

    /** /<path> in the user's files, "/" for the root; folders keep their trailing slash */
    fun remotePath(href: String): String {
        val path = decode(href)
        require(path.startsWith(root)) { "$href is not in $root" }
        return path.removePrefix(root).ifEmpty { "/" }
    }

    /** The encoded href of a path in the user's files, as the server lists it */
    fun href(remotePath: String): String {
        return (root + remotePath).split("/").joinToString("/") { encode(it) }
    }

    companion object {

        /** Edge of the previews the file list asks for, in pixels */
        const val PREVIEW_SIZE = 256
        const val AVATAR_SIZE = 128

        /** The server's preview of a file; [etag] makes a changed file a new image for caches */
        fun previewUrl(serverUrl: String, fileId: Long, etag: String): String {
            return "$serverUrl/index.php/core/preview?fileId=$fileId&x=$PREVIEW_SIZE&y=$PREVIEW_SIZE&a=1&c=${encode(etag)}"
        }

        fun avatarUrl(serverUrl: String, userId: String): String {
            return "$serverUrl/index.php/avatar/${encode(userId)}/$AVATAR_SIZE"
        }

        private const val UNRESERVED = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~"

        /** Percent-encodes a path segment like PHP's rawurlencode, as Nextcloud does */
        fun encode(segment: String): String = buildString {
            segment.toByteArray(Charsets.UTF_8).forEach { byte ->
                val char = byte.toInt().toChar()
                if (byte >= 0 && char in UNRESERVED) append(char) else append("%%%02X".format(byte.toInt() and 0xFF))
            }
        }

        /** Decodes %XX sequences (UTF-8); "+" stays, as in paths */
        fun decode(text: String): String {
            if ('%' !in text) return text
            val bytes = ByteArrayOutputStream()
            var i = 0
            while (i < text.length) {
                val char = text[i]
                val hex = if (char == '%' && i + 2 < text.length) {
                    text.substring(i + 1, i + 3).toIntOrNull(16)
                } else {
                    null
                }
                if (hex != null) {
                    bytes.write(hex)
                    i += 3
                } else {
                    bytes.write(char.toString().toByteArray(Charsets.UTF_8))
                    i++
                }
            }
            return bytes.toString(Charsets.UTF_8.name())
        }
    }
}
