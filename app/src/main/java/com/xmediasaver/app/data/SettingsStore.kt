package com.xmediasaver.app.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

class SettingsStore(context: Context) {

    private val prefs: SharedPreferences = createSecurePrefs(context)

    private fun createSecurePrefs(context: Context): SharedPreferences {
        return try {
            val masterKey = MasterKey.Builder(context)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            EncryptedSharedPreferences.create(
                context,
                PREFS_NAME,
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
        } catch (_: Exception) {
            // Fallback if Android Keystore is unavailable on a custom ROM/emulator
            context.getSharedPreferences(PREFS_NAME + "_plain", Context.MODE_PRIVATE)
        }
    }

    var authToken: String
        get() = prefs.getString(KEY_AUTH_TOKEN, "") ?: ""
        set(value) {
            prefs.edit().putString(KEY_AUTH_TOKEN, value.trim()).apply()
        }

    var cachedCt0: String
        get() = prefs.getString(KEY_CACHED_CT0, "") ?: ""
        set(value) {
            prefs.edit().putString(KEY_CACHED_CT0, value.trim()).apply()
        }

    var ct0Override: String
        get() = prefs.getString(KEY_CT0_OVERRIDE, "") ?: ""
        set(value) {
            prefs.edit().putString(KEY_CT0_OVERRIDE, value.trim()).apply()
        }

    var workers: Int
        get() = prefs.getInt(KEY_WORKERS, 6).coerceIn(1, 12)
        set(value) {
            prefs.edit().putInt(KEY_WORKERS, value.coerceIn(1, 12)).apply()
        }

    var ownPostsOnly: Boolean
        get() = prefs.getBoolean(KEY_OWN_POSTS_ONLY, true)
        set(value) {
            prefs.edit().putBoolean(KEY_OWN_POSTS_ONLY, value).apply()
        }

    var skipExisting: Boolean
        get() = prefs.getBoolean(KEY_SKIP_EXISTING, true)
        set(value) {
            prefs.edit().putBoolean(KEY_SKIP_EXISTING, value).apply()
        }

    var maxPages: Int
        get() = prefs.getInt(KEY_MAX_PAGES, 40).coerceIn(1, 200)
        set(value) {
            prefs.edit().putInt(KEY_MAX_PAGES, value.coerceIn(1, 200)).apply()
        }

    fun isValidAuthToken(token: String): Boolean {
        return AUTH_TOKEN_REGEX.matches(token.trim())
    }

    fun clearAuth() {
        prefs.edit()
            .remove(KEY_AUTH_TOKEN)
            .remove(KEY_CACHED_CT0)
            .remove(KEY_CT0_OVERRIDE)
            .apply()
    }

    fun snapshot(): AppSettings = AppSettings(
        hasAuthToken = authToken.isNotBlank(),
        ct0Override = ct0Override,
        workers = workers,
        ownPostsOnly = ownPostsOnly,
        skipExisting = skipExisting,
        maxPages = maxPages
    )

    companion object {
        private const val PREFS_NAME = "xmedia_secure_prefs"
        private const val KEY_AUTH_TOKEN = "auth_token"
        private const val KEY_CACHED_CT0 = "cached_ct0"
        private const val KEY_CT0_OVERRIDE = "ct0_override"
        private const val KEY_WORKERS = "workers"
        private const val KEY_OWN_POSTS_ONLY = "own_posts_only"
        private const val KEY_SKIP_EXISTING = "skip_existing"
        private const val KEY_MAX_PAGES = "max_pages"
        private val AUTH_TOKEN_REGEX = Regex("^[0-9a-fA-F]{20,100}$")
    }
}
