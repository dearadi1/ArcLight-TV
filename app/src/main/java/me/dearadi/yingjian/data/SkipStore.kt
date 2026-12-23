package me.dearadi.yingjian.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import java.io.IOException

private val Context.skipPreferences by preferencesDataStore("playback_skips")
private val automatic = booleanPreferencesKey("automatic")
private const val MAX_MARKS = 500

internal class SkipStore(context: Context) {
    private val store = context.skipPreferences

    fun observe(key: String) = store.data.catch { error ->
        if (error is IOException) emit(emptyPreferences()) else throw error
    }.map { prefs ->
        val times = prefs[stringPreferencesKey("show-$key")].orEmpty().split(',')
        SkipOptions(prefs[automatic] ?: false,
            ManualMarks(times.getOrNull(1)?.toLongOrNull() ?: 0, times.getOrNull(2)?.toLongOrNull() ?: 0))
    }.distinctUntilChanged()

    suspend fun setAuto(enabled: Boolean) {
        store.edit { it[automatic] = enabled }
    }

    suspend fun mark(key: String, part: SkipPart, millis: Long) {
        require(millis >= 0)
        store.edit { prefs ->
            val entry = stringPreferencesKey("show-$key")
            val before = prefs[entry].orEmpty().split(',')
            val intro = if (part == SkipPart.INTRO) millis else before.getOrNull(1)?.toLongOrNull() ?: 0
            val credits = if (part == SkipPart.CREDITS) millis else before.getOrNull(2)?.toLongOrNull() ?: 0
            if (intro == 0L && credits == 0L) prefs.remove(entry)
            else {
                prefs[entry] = "${System.currentTimeMillis()},$intro,$credits"
                val records = prefs.asMap().filterKeys { it.name.startsWith("show-") }
                if (records.size > MAX_MARKS) {
                    records.filterKeys { it != entry }.minByOrNull {
                        it.value.toString().substringBefore(',').toLongOrNull() ?: 0L
                    }?.let { prefs.remove(stringPreferencesKey(it.key.name)) }
                }
            }
        }
    }
}
