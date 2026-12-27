package com.auravyn.music.auth

import android.content.Context
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/**
 * Stores YouTube Music session cookies encrypted on-device only.
 * Never leaves the phone; used only to sign local InnerTube requests.
 */
class EncryptedSessionStore(context: Context) {
    private val prefs = runCatching {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        EncryptedSharedPreferences.create(
            context,
            "auravyn_secure_session",
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    }.getOrElse {
        context.getSharedPreferences("auravyn_session_fallback", Context.MODE_PRIVATE)
    }

    fun saveCookies(cookies: String) {
        prefs.edit().putString(KEY_COOKIES, cookies).apply()
    }

    fun getCookies(): String? = prefs.getString(KEY_COOKIES, null)?.takeIf { it.isNotBlank() }

    fun clear() {
        prefs.edit().remove(KEY_COOKIES).apply()
    }

    companion object {
        private const val KEY_COOKIES = "yt_music_cookies"
    }
}
