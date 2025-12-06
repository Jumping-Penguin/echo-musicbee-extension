package com.musicplayer.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.musicplayer.data.remote.SmbConfig
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

@Singleton
class SettingsRepository @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val dataStore = context.dataStore

    private val masterKey = MasterKey.Builder(context)
        .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
        .build()

    private val encryptedPrefs = EncryptedSharedPreferences.create(
        context,
        "encrypted_prefs",
        masterKey,
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
    )

    companion object {
        private val SERVER_ADDRESS = stringPreferencesKey("server_address")
        private val SHARE_NAME = stringPreferencesKey("share_name")
        private val USERNAME = stringPreferencesKey("username")
        private val DOMAIN = stringPreferencesKey("domain")
        
        // Encrypted preferences keys
        private const val PASSWORD_KEY = "password"
        private const val MAX_CACHE_SIZE_KEY = "max_cache_size"
        private const val AUTO_CACHE_KEY = "auto_cache_enabled"
        private const val GAPLESS_PLAYBACK_KEY = "gapless_playback"
        private const val LYRICS_ENABLED_KEY = "lyrics_enabled"
        private const val LYRICS_FONT_SIZE_KEY = "lyrics_font_size"
    }

    // SMB Connection Settings
    suspend fun saveSmbConfig(config: SmbConfig) {
        dataStore.edit { prefs ->
            prefs[SERVER_ADDRESS] = config.serverAddress
            prefs[SHARE_NAME] = config.shareName
            prefs[USERNAME] = config.username
            prefs[DOMAIN] = config.domain
        }
        
        // Save password encrypted
        encryptedPrefs.edit()
            .putString(PASSWORD_KEY, config.password)
            .apply()
    }

    suspend fun getSmbConfig(): SmbConfig? {
        val prefs = dataStore.data.first()
        val serverAddress = prefs[SERVER_ADDRESS] ?: return null
        val shareName = prefs[SHARE_NAME] ?: return null
        val username = prefs[USERNAME] ?: return null
        val domain = prefs[DOMAIN] ?: ""
        val password = encryptedPrefs.getString(PASSWORD_KEY, "") ?: ""

        return SmbConfig(
            serverAddress = serverAddress,
            shareName = shareName,
            username = username,
            password = password,
            domain = domain
        )
    }

    fun observeSmbConfig(): Flow<SmbConfig?> = dataStore.data.map { prefs ->
        val serverAddress = prefs[SERVER_ADDRESS] ?: return@map null
        val shareName = prefs[SHARE_NAME] ?: return@map null
        val username = prefs[USERNAME] ?: return@map null
        val domain = prefs[DOMAIN] ?: ""
        val password = encryptedPrefs.getString(PASSWORD_KEY, "") ?: ""

        SmbConfig(
            serverAddress = serverAddress,
            shareName = shareName,
            username = username,
            password = password,
            domain = domain
        )
    }

    // Cache Settings
    suspend fun setMaxCacheSize(sizeInBytes: Long) {
        encryptedPrefs.edit()
            .putLong(MAX_CACHE_SIZE_KEY, sizeInBytes)
            .apply()
    }

    fun getMaxCacheSize(): Long {
        return encryptedPrefs.getLong(MAX_CACHE_SIZE_KEY, 10L * 1024 * 1024 * 1024) // Default 10GB
    }

    suspend fun setAutoCacheEnabled(enabled: Boolean) {
        encryptedPrefs.edit()
            .putBoolean(AUTO_CACHE_KEY, enabled)
            .apply()
    }

    fun isAutoCacheEnabled(): Boolean {
        return encryptedPrefs.getBoolean(AUTO_CACHE_KEY, false)
    }

    // Playback Settings
    suspend fun setGaplessPlayback(enabled: Boolean) {
        encryptedPrefs.edit()
            .putBoolean(GAPLESS_PLAYBACK_KEY, enabled)
            .apply()
    }

    fun isGaplessPlaybackEnabled(): Boolean {
        return encryptedPrefs.getBoolean(GAPLESS_PLAYBACK_KEY, true)
    }

    // Lyrics Settings
    suspend fun setLyricsEnabled(enabled: Boolean) {
        encryptedPrefs.edit()
            .putBoolean(LYRICS_ENABLED_KEY, enabled)
            .apply()
    }

    fun isLyricsEnabled(): Boolean {
        return encryptedPrefs.getBoolean(LYRICS_ENABLED_KEY, true)
    }

    suspend fun setLyricsFontSize(size: Float) {
        encryptedPrefs.edit()
            .putFloat(LYRICS_FONT_SIZE_KEY, size)
            .apply()
    }

    fun getLyricsFontSize(): Float {
        return encryptedPrefs.getFloat(LYRICS_FONT_SIZE_KEY, 16f)
    }
}

