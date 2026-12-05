package com.example.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.domain.model.ResolutionTier
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.json.JSONArray

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(
    name = "kurowall_settings",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
)

data class UserSettings(
    val preferredResolution: ResolutionTier = ResolutionTier.ALL,
    val muteLiveWallpaper: Boolean = true,
    val activeLiveWallpaperPath: String? = null,
    val activeLiveWallpaperTitle: String? = null,
    val activeLiveUpdatedAt: Long = 0L,
    val wifiOnlyDownloads: Boolean = false,
    val useKuroDirectInstaller: Boolean = true,
    val pushNotificationsEnabled: Boolean = true,
    val unlockedDoubleIds: Set<String> = emptySet(),
    val recentSearches: List<String> = emptyList(),
)

class SettingsDataStore(private val context: Context) {

    private object Keys {
        val PREFERRED_RESOLUTION = stringPreferencesKey("preferred_resolution")
        val MUTE_LIVE_WALLPAPER = booleanPreferencesKey("mute_live_wallpaper")
        val ACTIVE_LIVE_PATH = stringPreferencesKey("active_live_path")
        val ACTIVE_LIVE_TITLE = stringPreferencesKey("active_live_title")
        val ACTIVE_LIVE_UPDATED_AT = longPreferencesKey("active_live_updated_at")
        val WIFI_ONLY_DOWNLOADS = booleanPreferencesKey("wifi_only_downloads")
        val USE_KURO_DIRECT_INSTALLER = booleanPreferencesKey("use_kuro_direct_installer")
        val PUSH_NOTIFICATIONS_ENABLED = booleanPreferencesKey("push_notifications_enabled")
        val UNLOCKED_DOUBLE_IDS = stringSetPreferencesKey("unlocked_double_ids")
        val RECENT_SEARCHES = stringPreferencesKey("recent_searches")
    }

    val settingsFlow: Flow<UserSettings> = context.dataStore.data.map { prefs ->
        val resName = prefs[Keys.PREFERRED_RESOLUTION]
        val resolution = ResolutionTier.entries.firstOrNull { it.name == resName }
            ?: ResolutionTier.ALL
        UserSettings(
            preferredResolution = resolution,
            muteLiveWallpaper = prefs[Keys.MUTE_LIVE_WALLPAPER] ?: true,
            activeLiveWallpaperPath = prefs[Keys.ACTIVE_LIVE_PATH],
            activeLiveWallpaperTitle = prefs[Keys.ACTIVE_LIVE_TITLE],
            activeLiveUpdatedAt = prefs[Keys.ACTIVE_LIVE_UPDATED_AT] ?: 0L,
            wifiOnlyDownloads = prefs[Keys.WIFI_ONLY_DOWNLOADS] ?: false,
            useKuroDirectInstaller = prefs[Keys.USE_KURO_DIRECT_INSTALLER] ?: true,
            pushNotificationsEnabled = prefs[Keys.PUSH_NOTIFICATIONS_ENABLED] ?: true,
            unlockedDoubleIds = prefs[Keys.UNLOCKED_DOUBLE_IDS] ?: emptySet(),
            recentSearches = decodeRecentSearches(prefs[Keys.RECENT_SEARCHES]),
        )
    }

    suspend fun setPreferredResolution(tier: ResolutionTier) {
        context.dataStore.edit { it[Keys.PREFERRED_RESOLUTION] = tier.name }
    }

    suspend fun setMuteLiveWallpaper(muted: Boolean) {
        context.dataStore.edit { it[Keys.MUTE_LIVE_WALLPAPER] = muted }
    }

    suspend fun setWifiOnlyDownloads(enabled: Boolean) {
        context.dataStore.edit { it[Keys.WIFI_ONLY_DOWNLOADS] = enabled }
    }

    suspend fun setUseKuroDirectInstaller(enabled: Boolean) {
        context.dataStore.edit { it[Keys.USE_KURO_DIRECT_INSTALLER] = enabled }
    }

    suspend fun setPushNotificationsEnabled(enabled: Boolean) {
        context.dataStore.edit { it[Keys.PUSH_NOTIFICATIONS_ENABLED] = enabled }
    }

    suspend fun markDoubleWallpaperUnlocked(id: String) {
        val cleanId = id.trim()
        if (cleanId.isEmpty()) return
        context.dataStore.edit { prefs ->
            val current = prefs[Keys.UNLOCKED_DOUBLE_IDS] ?: emptySet()
            if (cleanId !in current) {
                prefs[Keys.UNLOCKED_DOUBLE_IDS] = current + cleanId
            }
        }
    }

    suspend fun setActiveLiveWallpaper(localPath: String, title: String) {
        context.dataStore.edit {
            it[Keys.ACTIVE_LIVE_PATH] = localPath
            it[Keys.ACTIVE_LIVE_TITLE] = title
            it[Keys.ACTIVE_LIVE_UPDATED_AT] = System.currentTimeMillis()
        }
    }

    suspend fun addRecentSearch(query: String) {
        val clean = query.trim().removePrefix("#").trim()
        if (clean.isEmpty()) return
        context.dataStore.edit { prefs ->
            val existing = decodeRecentSearches(prefs[Keys.RECENT_SEARCHES])
            val updated = buildList {
                add(clean)
                existing.forEach { item ->
                    if (!item.equals(clean, ignoreCase = true) && size < MAX_RECENT_SEARCHES) {
                        add(item)
                    }
                }
            }
            prefs[Keys.RECENT_SEARCHES] = encodeRecentSearches(updated)
        }
    }

    suspend fun removeRecentSearch(query: String) {
        val target = query.trim()
        if (target.isEmpty()) return
        context.dataStore.edit { prefs ->
            val existing = decodeRecentSearches(prefs[Keys.RECENT_SEARCHES])
            val updated = existing.filterNot { it.equals(target, ignoreCase = true) }
            if (updated.isEmpty()) {
                prefs.remove(Keys.RECENT_SEARCHES)
            } else {
                prefs[Keys.RECENT_SEARCHES] = encodeRecentSearches(updated)
            }
        }
    }

    suspend fun clearRecentSearches() {
        context.dataStore.edit { prefs ->
            prefs.remove(Keys.RECENT_SEARCHES)
        }
    }

    suspend fun restoreRecentSearches(list: List<String>) {
        val sanitized = sanitizeRecentList(list)
        context.dataStore.edit { prefs ->
            if (sanitized.isEmpty()) {
                prefs.remove(Keys.RECENT_SEARCHES)
            } else {
                prefs[Keys.RECENT_SEARCHES] = encodeRecentSearches(sanitized)
            }
        }
    }

    companion object {
        const val MAX_RECENT_SEARCHES = 6

        internal fun sanitizeRecentList(raw: List<String>): List<String> {
            val seen = HashSet<String>()
            val out = ArrayList<String>(MAX_RECENT_SEARCHES)
            for (item in raw) {
                val clean = item.trim().removePrefix("#").trim()
                val key = clean.lowercase()
                if (clean.isNotEmpty() && seen.add(key)) {
                    out.add(clean)
                    if (out.size >= MAX_RECENT_SEARCHES) break
                }
            }
            return out
        }

        internal fun encodeRecentSearches(list: List<String>): String {
            val array = JSONArray()
            sanitizeRecentList(list).forEach { array.put(it) }
            return array.toString()
        }

        internal fun decodeRecentSearches(raw: String?): List<String> {
            if (raw.isNullOrBlank()) return emptyList()
            return runCatching {
                val array = JSONArray(raw)
                val items = ArrayList<String>(minOf(array.length(), MAX_RECENT_SEARCHES))
                for (i in 0 until array.length()) {
                    val value = array.optString(i, "").trim()
                    if (value.isNotEmpty()) items.add(value)
                }
                sanitizeRecentList(items)
            }.getOrElse { emptyList() }
        }
    }
}
