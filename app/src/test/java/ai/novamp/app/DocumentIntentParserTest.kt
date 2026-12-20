package ai.novamp.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DocumentIntentParserTest {
    @Test
    fun recognisesNaturalSavePhrases() {
        listOf(
            "Please save this PDF",
            "Keep these for later",
            "Add it to my library",
            "Upload it into the phone",
            "Download it into my phone"
        ).forEach { phrase ->
            assertTrue(phrase, DocumentIntentParser.parse(phrase).shouldSave)
        }
    }

    @Test
    fun doesNotTreatAnOrdinaryAttachmentAsPermanentSave() {
        assertFalse(DocumentIntentParser.parse("Please read this PDF").shouldSave)
    }

    @Test
    fun extractsAnExplicitSimpleName() {
        assertEquals("Thermodynamics",
            DocumentIntentParser.parse("Save this and call it Thermodynamics").requestedName)
    }
}
