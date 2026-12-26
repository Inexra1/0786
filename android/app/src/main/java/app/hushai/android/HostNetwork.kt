package app.hushai.android

import android.content.Context
import android.net.wifi.WifiManager
import java.net.InetAddress
import java.net.NetworkInterface

/**
 * This install's 4-digit host PIN, generated once with [SecureRandom] and kept in
 * private preferences, so every host start shows the same pairing code until the
 * app data is cleared. Installs that still hold the old 48-character token under
 * "host_access_token" are migrated: it is discarded and replaced with a PIN.
 */
fun getOrCreateHostPin(context: Context): String {
    val prefs = context.getSharedPreferences("offlineai", Context.MODE_PRIVATE)
    val existing = prefs.getString("host_access_pin", null)
    if (existing != null && NovampHostPin.isValidPin(existing)) return existing
    val pin = NovampHostPin.generatePin()
    prefs.edit()
        .putString("host_access_pin", pin)
        .remove("host_access_token")
        .apply()
    return pin
}

@Suppress("DEPRECATION")
fun getLocalWifiIpv4(context: Context): String {
    return try {
        val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        val address = wifi.connectionInfo.ipAddress
        if (address == 0) "Connect to Wi-Fi" else
            listOf(address and 0xff, address shr 8 and 0xff, address shr 16 and 0xff, address shr 24 and 0xff).joinToString(".")
    } catch (_: Exception) {
        "Connect to Wi-Fi"
    }
}
