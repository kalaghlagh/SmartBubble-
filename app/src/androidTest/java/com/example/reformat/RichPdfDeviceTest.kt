package com.example.reformat

import com.example.template.domain.TemplateProfile
import com.example.template.pdf.PdfDocumentReader
import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

class RichPdfDeviceTest {
    @Test
    fun pdfSpacing_increasesWrappedParagraphPageCount() {
        val text = "Rapport annuel طلب REF 2026 ".repeat(500)
        val doc = RichDoc(listOf(DocItem.Text(listOf(RichText.para(text)))))
        fun pages(value: Float): Int {
            val out = File(androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "spacing-$value.pdf")
            RichPdf(TemplateProfile.defaultProfile(), decorate = false).render(RichEditing.lineSpacing(doc, value), out)
            return PdfDocumentReader.open(out).pages().size
        }
        val single = pages(1f)
        assertTrue(single > 0)
        assertTrue(pages(3f) > single)
    }
}
