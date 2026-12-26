package app.hushai.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.security.SecureRandom

class HostPinTest {

    /** Deterministic SecureRandom stand-in: nextInt(bound) always returns [value]. */
    private class FixedRandom(private val value: Int) : SecureRandom() {
        override fun nextInt(bound: Int): Int {
            require(value in 0 until bound)
            return value
        }
    }

    private fun assertRejected(raw: String) {
        try {
            NovampHostPin.requireValidPin(raw)
            fail("expected rejection for: $raw")
        } catch (error: IllegalArgumentException) {
            assertTrue(error.message!!.isNotBlank())
        }
    }

    @Test
    fun formatPinZeroPadsToFourAsciiDigits() {
        assertEquals("0000", NovampHostPin.formatPin(0))
        assertEquals("0042", NovampHostPin.formatPin(42))
        assertEquals("0123", NovampHostPin.formatPin(123))
        assertEquals("9999", NovampHostPin.formatPin(9999))
    }

    @Test
    fun generatePinUsesSecureRandomAndKeepsLeadingZeros() {
        assertEquals("0007", NovampHostPin.generatePin(FixedRandom(7)))
        // The real generator always produces a valid, zero-padded 4-digit PIN.
        repeat(200) {
            val pin = NovampHostPin.generatePin()
            assertTrue("generated PIN must be valid: $pin", NovampHostPin.isValidPin(pin))
        }
    }

    @Test
    fun validityRequiresExactlyFourDigits() {
        assertTrue(NovampHostPin.isValidPin("0042"))
        assertFalse(NovampHostPin.isValidPin("042"))      // too short
        assertFalse(NovampHostPin.isValidPin("00042"))    // too long (e.g. an old token)
        assertFalse(NovampHostPin.isValidPin("04a2"))     // letters
        assertFalse(NovampHostPin.isValidPin(" 0042"))    // untrimmed
        assertFalse(NovampHostPin.isValidPin(""))
        assertFalse(NovampHostPin.isValidPin("0123456789abcdef0123456789abcdef0123456789abcdef"))
    }

    @Test
    fun requireValidPinTrimsButPreservesLeadingZeros() {
        assertEquals("0042", NovampHostPin.requireValidPin("  0042  "))
        assertEquals("0000", NovampHostPin.requireValidPin("0000"))
    }

    @Test
    fun requireValidPinRejectsNonPinsWithAMessage() {
        assertRejected("")
        assertRejected("   ")
        assertRejected("123")
        assertRejected("12345")
        assertRejected("12a4")
        assertRejected("abcd1234abcd1234") // old 48-char token shape
    }

    @Test
    fun sanitizePinInputKeepsDigitsOnlyAndCapsAtFour() {
        assertEquals("1234", NovampHostPin.sanitizePinInput("  1234  "))
        assertEquals("1234", NovampHostPin.sanitizePinInput("1a2b3c4d5e"))
        assertEquals("0042", NovampHostPin.sanitizePinInput("0042"))
        assertEquals("", NovampHostPin.sanitizePinInput("no digits"))
        assertEquals("12", NovampHostPin.sanitizePinInput("12"))
    }
}
