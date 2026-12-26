package app.hushai.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class NovampHostUrlTest {

    private fun assertRejected(raw: String) {
        try {
            NovampHostUrl.normalize(raw)
            fail("expected rejection for: $raw")
        } catch (error: IllegalArgumentException) {
            assertTrue(error.message!!.isNotBlank())
        }
    }

    @Test
    fun bareIpAndPortGainsHttpScheme() {
        assertEquals("http://192.168.1.10:8765", NovampHostUrl.normalize("192.168.1.10:8765"))
    }

    @Test
    fun surroundingWhitespaceAndTrailingSlashAreTrimmed() {
        assertEquals("http://192.168.1.10:8765", NovampHostUrl.normalize("  192.168.1.10:8765/  "))
        assertEquals("http://192.168.1.10:8765", NovampHostUrl.normalize("http://192.168.1.10:8765///"))
    }

    @Test
    fun missingPortDefaultsToNovampPort() {
        assertEquals("http://192.168.1.10:8765", NovampHostUrl.normalize("192.168.1.10"))
        assertEquals("http://192.168.1.10:8765", NovampHostUrl.normalize("http://192.168.1.10"))
    }

    @Test
    fun protocolRelativeAndHostnameInputsWork() {
        assertEquals("http://192.168.1.10:8765", NovampHostUrl.normalize("//192.168.1.10:8765"))
        assertEquals("http://redmi.local:8765", NovampHostUrl.normalize("redmi.local:8765"))
    }

    @Test
    fun pastedEndpointPathsAreReducedToTheBase() {
        assertEquals("http://192.168.1.10:8765", NovampHostUrl.normalize("http://192.168.1.10:8765/health"))
        assertEquals("http://192.168.1.10:8765", NovampHostUrl.normalize("192.168.1.10:8765/v1/chat/completions"))
        assertEquals("http://192.168.1.10:8765/health", NovampHostUrl.endpoint("192.168.1.10:8765", "/health"))
    }

    @Test
    fun displayAddressAlwaysShowsTheFullAddress() {
        assertEquals("http://192.168.1.10:8765", NovampHostUrl.displayAddress("192.168.1.10"))
    }

    @Test
    fun wrongSchemePortAndShapesAreRejectedWithAMessage() {
        assertRejected("https://192.168.1.10:8765")
        assertRejected("192.168.1.10:9999")
        assertRejected("http://192.168.1.10:8765/some/path")
        assertRejected("http://192.168.1.10:8765?token=abc")
        assertRejected("192.168.1.10: 8765")
        assertRejected("")
        assertRejected("   ")
    }
}
