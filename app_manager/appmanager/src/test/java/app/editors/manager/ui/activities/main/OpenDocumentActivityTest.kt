package app.editors.manager.ui.activities.main

import lib.toolkit.base.managers.tools.FileExtensions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.BeforeClass
import org.junit.Test

class OpenDocumentActivityTest {

    companion object {
        /** Initializes FileExtensions' companion before its objects, as the app does */
        @BeforeClass
        @JvmStatic
        fun initFileExtensions() {
            FileExtensions.fromExtension("docx")
        }
    }

    @Test
    fun `extension of the name wins`() {
        assertEquals(FileExtensions.DOCX, OpenDocumentActivity.documentType("Report.DOCX", "application/octet-stream"))
    }

    @Test
    fun `mime type is used when the name has no extension`() {
        assertEquals(
            FileExtensions.XLSX,
            OpenDocumentActivity.documentType(
                "budget",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
            )
        )
        assertEquals(FileExtensions.RTF, OpenDocumentActivity.documentType("notes", "text/rtf"))
    }

    @Test
    fun `unknown documents are rejected`() {
        assertNull(OpenDocumentActivity.documentType("photo", "image/png"))
        assertNull(OpenDocumentActivity.documentType("photo", null))
    }
}
