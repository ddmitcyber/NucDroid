package com.nucdroid.app.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject

private val Context.templateCacheDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "nucdroid_template_cache"
)

/**
 * Cache daftar jumlah file template per subfolder. Disimpan di DataStore
 * agar tidak perlu melakukan walk rekursif ke 14.955 file setiap scan dimulai.
 */
data class TemplateCache(
    val totalCount: Int = 0,
    val folderCounts: Map<String, Int> = emptyMap(),
    val techDetectPath: String? = null,
    val updatedAt: Long = 0L
)

class TemplateCacheStore(context: Context) {

    private val dataStore = context.applicationContext.templateCacheDataStore
    private val mutex = Mutex()

    @Volatile
    private var snapshot: TemplateCache? = null

    suspend fun load(): TemplateCache = mutex.withLock {
        val prefs = dataStore.data.first()
        val cache = TemplateCache(
            totalCount = prefs[KEY_TOTAL_COUNT] ?: 0,
            folderCounts = parseFolderCounts(prefs[KEY_FOLDER_COUNTS]),
            techDetectPath = prefs[KEY_TECH_DETECT_PATH],
            updatedAt = prefs[KEY_UPDATED_AT] ?: 0L
        )
        snapshot = cache
        cache
    }

    /** Snapshot in-memory; membaca DataStore sekali bila belum pernah dimuat. */
    fun cachedOrLoad(): TemplateCache {
        snapshot?.let { return it }
        return runBlocking(Dispatchers.IO) { load() }
    }

    fun cachedOrNull(): TemplateCache? = snapshot

    suspend fun save(cache: TemplateCache) {
        mutex.withLock {
            dataStore.edit { prefs ->
                prefs[KEY_TOTAL_COUNT] = cache.totalCount
                prefs[KEY_FOLDER_COUNTS] = encodeFolderCounts(cache.folderCounts)
                if (cache.techDetectPath.isNullOrBlank()) {
                    prefs.remove(KEY_TECH_DETECT_PATH)
                } else {
                    prefs[KEY_TECH_DETECT_PATH] = cache.techDetectPath
                }
                prefs[KEY_UPDATED_AT] = cache.updatedAt
            }
            snapshot = cache
        }
    }

    suspend fun updateTechDetectPath(path: String?) {
        val current = snapshot ?: load()
        save(current.copy(techDetectPath = path, updatedAt = System.currentTimeMillis()))
    }

    private fun parseFolderCounts(raw: String?): Map<String, Int> {
        if (raw.isNullOrBlank()) return emptyMap()
        return runCatching {
            val json = JSONObject(raw)
            buildMap {
                val keys = json.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    put(key, json.optInt(key, 0))
                }
            }
        }.getOrDefault(emptyMap())
    }

    private fun encodeFolderCounts(counts: Map<String, Int>): String {
        val json = JSONObject()
        counts.forEach { (key, value) -> json.put(key, value) }
        return json.toString()
    }

    private companion object {
        val KEY_TOTAL_COUNT = intPreferencesKey("total_count")
        val KEY_FOLDER_COUNTS = stringPreferencesKey("folder_counts")
        val KEY_TECH_DETECT_PATH = stringPreferencesKey("tech_detect_path")
        val KEY_UPDATED_AT = longPreferencesKey("updated_at")
    }
}
