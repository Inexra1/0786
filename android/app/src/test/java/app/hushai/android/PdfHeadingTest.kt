package app.hushai.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PdfHeadingTest {

    @Test
    fun picksFirstHeadingAfterPageNumber() {
        val text = "12\nThe History of the Example\n\nThis opening paragraph explains things in some detail for the reader."
        assertEquals("The History of the Example", PdfHeading.firstHeading(text))
    }

    @Test
    fun skipsBoilerplateAndPageOfLines() {
        val text = "Page 1 of 4\n© 2024 Example University Press. All rights reserved.\nwww.example-press.co.uk\nPhotosynthesis Basics for Beginners\nSome body text here."
        assertEquals("Photosynthesis Basics for Beginners", PdfHeading.firstHeading(text))
    }

    @Test
    fun skipsBodySentencesInFavorOfShortHeadingLines() {
        val text = "This is a very long opening sentence that explains the whole document in considerable detail and keeps going on.\nShort Real Heading\nMore text follows here."
        assertEquals("Short Real Heading", PdfHeading.firstHeading(text))
    }

    @Test
    fun blankOrAllBoilerplateTextHasNoHeading() {
        assertNull(PdfHeading.firstHeading(null))
        assertNull(PdfHeading.firstHeading("   \n\n  "))
        assertNull(PdfHeading.firstHeading("1\n2\n© All rights reserved"))
    }

    @Test
    fun trailingColonIsTrimmedFromHeading() {
        assertEquals("Chapter One", PdfHeading.firstHeading("Chapter One:\nOnce upon a time there was a document."))
    }

    @Test
    fun sanitizeProducesSafePdfName() {
        val name = PdfHeading.sanitizeFileName("A/B: Test? (2024)", "fallback.pdf", "pdf")
        assertTrue(name.endsWith(".pdf"))
        assertFalse(name.contains("/"))
        assertFalse(name.contains(":"))
        assertFalse(name.contains("?"))
        assertFalse(name.contains(" "))
        assertEquals("A_B_Test_2024.pdf", name)
    }

    @Test
    fun sanitizeFallsBackAndAvoidsDoubleExtension() {
        assertEquals("my-book.pdf", PdfHeading.sanitizeFileName(null, "my-book.pdf", ".pdf"))
        assertEquals("document.pdf", PdfHeading.sanitizeFileName("   ", "", "pdf"))
        assertEquals("My_Report.pdf", PdfHeading.sanitizeFileName("My Report.pdf", "x.pdf", "pdf"))
    }

    @Test
    fun displayTitleUsesHeadingOrFallback() {
        assertEquals("Real Heading", PdfHeading.displayTitle("Real Heading\nBody.", "scan001.pdf"))
        assertEquals("scan001", PdfHeading.displayTitle("", "scan001.pdf"))
    }
}
