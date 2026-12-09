package app.editors.manager.ui.activities.main

import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.Process
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import app.documents.core.model.cloud.Access
import app.editors.manager.R
import app.editors.manager.managers.utils.EditorsUtils
import lib.toolkit.base.managers.tools.FileExtensions
import lib.toolkit.base.managers.tools.FileGroup
import lib.toolkit.base.managers.utils.ContentResolverUtils
import lib.toolkit.base.managers.utils.EditType

/**
 * Opens a document another app hands over ("Open with", e.g. Nextcloud Files) in the editor. The
 * editor saves through the same URI, so the other app keeps the document and syncs it. Without
 * write access it opens read-only.
 *
 * Stays (invisible) until the editor closes: the access the other app granted lasts as long.
 */
class OpenDocumentActivity : ComponentActivity() {

    companion object {

        /**
         * The MIME types the manifest registers, for documents whose name has no extension. Extensions,
         * not [FileExtensions] objects: touching one before [FileExtensions]' companion leaves a null in its list.
         */
        private val MIME_TYPES = mapOf(
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document" to "docx",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" to "xlsx",
            "application/vnd.openxmlformats-officedocument.presentationml.presentation" to "pptx",
            "application/vnd.oasis.opendocument.text" to "odt",
            "application/vnd.oasis.opendocument.spreadsheet" to "ods",
            "application/vnd.oasis.opendocument.presentation" to "odp",
            "application/msword" to "doc",
            "application/vnd.ms-excel" to "xls",
            "application/vnd.ms-powerpoint" to "ppt",
            "application/rtf" to "rtf",
            "text/rtf" to "rtf",
            "text/csv" to "csv",
            "application/pdf" to "pdf"
        )

        /** The document's type: by its name's extension, else by the MIME type the other app gave */
        internal fun documentType(name: String, mimeType: String?): FileExtensions? {
            val byName = FileExtensions.fromPath(name)
            if (byName.group != FileGroup.UNKNOWN) return byName
            return mimeType?.lowercase()?.substringBefore(';')?.trim()?.let(MIME_TYPES::get)
                ?.let(FileExtensions::fromExtension)
        }
    }

    private val editor = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { finish() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Recreated while the editor is open: it reports back here
        if (savedInstanceState != null) return
        val uri = intent.data
        val type = uri?.let { documentType(ContentResolverUtils.getName(this, it), intent.type ?: contentResolver.getType(it)) }
        val writable = uri != null && canWrite(uri)
        val editorIntent = type?.let {
            EditorsUtils.getLocalEditorIntent(
                context = this,
                uri = uri,
                extension = it.extension,
                editType = if (writable) EditType.Edit() else EditType.View(),
                access = if (writable) Access.ReadWrite else Access.Read
            )
        }
        if (editorIntent == null) {
            Toast.makeText(this, R.string.errors_open_document, Toast.LENGTH_LONG).show()
            finish()
            return
        }
        // Passed on to the editor, as the other app granted them to this app
        editorIntent.addFlags(
            Intent.FLAG_GRANT_READ_URI_PERMISSION or (if (writable) Intent.FLAG_GRANT_WRITE_URI_PERMISSION else 0)
        )
        editor.launch(editorIntent)
    }

    private fun canWrite(uri: Uri): Boolean {
        return checkUriPermission(uri, Process.myPid(), Process.myUid(), Intent.FLAG_GRANT_WRITE_URI_PERMISSION) ==
            PackageManager.PERMISSION_GRANTED
    }
}
