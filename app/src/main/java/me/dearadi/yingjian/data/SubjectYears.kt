package me.dearadi.yingjian.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/** Share one public metadata request between the focused film and its neighbours.
 * Keep the year and cast fingerprints for checking theatrical re-releases. */
internal class SubjectYears(
    private val dir: File, private val fetch: suspend (HttpUrl) -> String,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private data class Result(val year: String, val cast: Set<String>, val until: Long)
    private val cached = ConcurrentHashMap<String, Result>()
    private val pending = KeyedLock<String>()
    private val ttl = TimeUnit.DAYS.toMillis(30)
    private fun key(subject: Subject) = if (subject.series) "tv-${subject.id}" else "film-${subject.id}"
    fun known(subject: Subject): Subject? = cached[key(subject)]?.takeIf { it.until > now() }
        ?.let { subject.copy(year = it.year, castIds = it.cast) }

    suspend fun resolve(subject: Subject, online: Boolean = true): Subject = withContext(Dispatchers.IO) {
        if (subject.year.isNotBlank() || !validSubjectId(subject.id)) return@withContext subject
        val id = key(subject)
        pending.run(id) {
            known(subject)?.let { return@run it }
            val file = File(dir, "$id.year")
            val saved = optional {
                if (!file.isFile || now() - file.lastModified() !in 0..ttl) return@optional null
                val items = file.inputStream().use { it.readBounded(1024) }.split('\n')
                val year = items.first().takeIf { it.length == 4 && it.all(Char::isDigit) } ?: return@optional null
                val ids = items.drop(1).take(10).filter { it.length == 32 }.toSet()
                subject.copy(year = year, castIds = ids)
            }
            // Four-byte entries from older builds are still usable without networking.
            if (saved == null && !online) return@run subject
            val value = saved ?: optional { subject.withYear(fetch(subject.yearUrl)) } ?: subject
            if (saved == null && value.year.isNotEmpty()) optional {
                file.replaceAtomically((listOf(value.year) + value.castIds).joinToString("\n"))
            }
            if (cached.size >= 144) cached.keys.firstOrNull()?.let { cached.remove(it) }
            cached[id] = Result(value.year, value.castIds, now() + if (value.year.isEmpty()) 60_000 else ttl)
            value
        }
    }

    suspend fun clean() = withContext(Dispatchers.IO) {
        cached.entries.removeIf { it.value.until <= now() }
        dir.listFiles().orEmpty().filter { it.extension == "year" }.sortedByDescending { it.lastModified() }
            .forEachIndexed { i, file ->
                if (i >= 144 || now() - file.lastModified() > ttl) optional { file.delete() }
            }
    }
}
