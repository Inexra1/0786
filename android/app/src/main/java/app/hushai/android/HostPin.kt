package app.hushai.android

import java.security.SecureRandom
import java.util.Locale

/**
 * The 4-digit pairing PIN (0000–9999) for the local Wi-Fi host. It replaces the
 * previous 48-hex-character access token so the code shown on the host phone can be
 * read aloud and typed into the Connect screen of the second phone.
 *
 * A PIN is a *string of digits*, never a number: leading zeros are significant
 * ("0042" is not "42"), so it is formatted, stored, compared, and transmitted
 * zero-padded everywhere. Only 10,000 values exist, so this is a trusted-LAN
 * pairing convenience, not a strong secret — see docs/WIFI-HOST-CLIENT.md.
 *
 * Pure logic (plus SecureRandom) so it is unit-testable on the JVM.
 */
object NovampHostPin {

    const val PIN_LENGTH = 4
    const val PIN_SPACE = 10_000

    /** Zero-padded ASCII form; locale-pinned so digits never localize. */
    fun formatPin(value: Int): String {
        require(value in 0 until PIN_SPACE) { "PIN value out of range: $value" }
        return String.format(Locale.US, "%04d", value)
    }

    /** Cryptographically secure PIN in 0000–9999. */
    fun generatePin(random: SecureRandom = SecureRandom()): String =
        formatPin(random.nextInt(PIN_SPACE))

    /** True only for exactly four ASCII digits (no trimming). */
    fun isValidPin(pin: String): Boolean =
        pin.length == PIN_LENGTH && pin.all { it in '0'..'9' }

    /**
     * For the Connect input field: keeps digits only and caps at [PIN_LENGTH], so
     * pasting " 1234 " or typing letters can never put a non-digit into the field.
     */
    fun sanitizePinInput(raw: String): String =
        raw.filter { it in '0'..'9' }.take(PIN_LENGTH)

    /**
     * For actually connecting: trims surrounding whitespace and requires exactly
     * four digits, returning the PIN unchanged (leading zeros preserved).
     * @throws IllegalArgumentException with a user-facing message otherwise.
     */
    fun requireValidPin(raw: String): String {
        val trimmed = raw.trim()
        require(isValidPin(trimmed)) {
            "Enter the 4-digit PIN shown on the Redmi host (0000-9999)."
        }
        return trimmed
    }
}
