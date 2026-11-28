package dev.mu300.companion.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class Credentials(
    val host: String,
    val https: Boolean,
    val username: String,
    val password: String,
    val pin: String?,
)

enum class ThemeMode { SYSTEM, LIGHT, DARK }

/**
 * App settings. The password is kept encrypted with an AES key that lives in the Android Keystore and never leaves
 * it; the widget needs the password at rest to log in on its own.
 */
class AppPrefs(context: Context) {
    private val sp = context.applicationContext.getSharedPreferences("mu300", Context.MODE_PRIVATE)

    var host: String
        get() = sp.getString("host", "") ?: ""
        set(v) = sp.edit().putString("host", v).apply()

    var https: Boolean
        get() = sp.getBoolean("https", false)
        set(v) = sp.edit().putBoolean("https", v).apply()

    var username: String
        get() = sp.getString("user", "root") ?: "root"
        set(v) = sp.edit().putString("user", v).apply()

    /** SHA-256 of the gateway's certificate, kept at the first HTTPS login (per host). */
    fun pin(host: String): String? = sp.getString("pin:$host", null)
    fun setPin(host: String, pin: String?) = sp.edit().apply {
        if (pin == null) remove("pin:$host") else putString("pin:$host", pin)
    }.apply()

    var password: String?
        get() = sp.getString("pw", null)?.let { SecretBox.decrypt(it) }
        set(v) = sp.edit().apply {
            if (v == null) remove("pw") else putString("pw", SecretBox.encrypt(v))
        }.apply()

    var themeMode: ThemeMode
        get() = runCatching { ThemeMode.valueOf(sp.getString("theme", "SYSTEM")!!) }.getOrDefault(ThemeMode.SYSTEM)
        set(v) = sp.edit().putString("theme", v.name).apply()

    var dynamicColor: Boolean
        get() = sp.getBoolean("dyn", true)
        set(v) = sp.edit().putBoolean("dyn", v).apply()

    /** Seconds between full status reads in the app (the live rates run every second regardless). */
    var refreshSec: Int
        get() = sp.getInt("refresh", 3)
        set(v) = sp.edit().putInt("refresh", v.coerceIn(2, 30)).apply()

    /** Minutes between widget refreshes in the background (WorkManager: 15 at least). */
    var widgetMinutes: Int
        get() = sp.getInt("widget_min", 15)
        set(v) = sp.edit().putInt("widget_min", v.coerceIn(15, 180)).apply()

    fun credentials(): Credentials? {
        val h = host.takeIf { it.isNotBlank() } ?: return null
        val pw = password ?: return null
        return Credentials(h, https, username, pw, pin(h))
    }

    fun forget() {
        sp.edit().remove("pw").apply()
    }
}

object SecretBox {
    private const val ALIAS = "mu300_credentials"
    private const val STORE = "AndroidKeyStore"

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance(STORE).apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, STORE)
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return gen.generateKey()
    }

    fun encrypt(plain: String): String {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key())
        val iv = c.iv
        val ct = c.doFinal(plain.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(iv + ct, Base64.NO_WRAP)
    }

    fun decrypt(enc: String): String? = try {
        val all = Base64.decode(enc, Base64.NO_WRAP)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, all, 0, 12))
        String(c.doFinal(all, 12, all.size - 12), Charsets.UTF_8)
    } catch (e: Exception) {
        null
    }
}
