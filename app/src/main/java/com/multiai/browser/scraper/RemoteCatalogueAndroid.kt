package com.multiai.browser.scraper

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * r352: where the accepted remote catalogue is kept - the document, its version, the address it came from and
 * when. SharedPreferences like the rest of this app's small stores; the document is text, not a secret.
 */
class RemoteCataloguePrefsCache(context: Context) : RemoteCatalogueCache {

    private val prefs = context.applicationContext
        .getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)

    override fun load(): CachedRemoteCatalogue? {
        val text = prefs.getString(KEY_TEXT, null) ?: return null
        if (text.isBlank()) return null
        return CachedRemoteCatalogue(
            text = text,
            version = prefs.getInt(KEY_VERSION, 0),
            sourceUrl = prefs.getString(KEY_SOURCE, "").orEmpty(),
            fetchedAtMs = prefs.getLong(KEY_FETCHED_AT, 0L)
        )
    }

    override fun save(cached: CachedRemoteCatalogue) {
        prefs.edit()
            .putString(KEY_TEXT, cached.text)
            .putInt(KEY_VERSION, cached.version)
            .putString(KEY_SOURCE, cached.sourceUrl)
            .putLong(KEY_FETCHED_AT, cached.fetchedAtMs)
            .apply()
    }

    override fun clear() {
        prefs.edit().remove(KEY_TEXT).remove(KEY_VERSION).remove(KEY_SOURCE).remove(KEY_FETCHED_AT).apply()
    }

    companion object {
        const val FILE_NAME = "remote_catalogue"
        const val KEY_TEXT = "text"
        const val KEY_VERSION = "version"
        const val KEY_SOURCE = "source"
        const val KEY_FETCHED_AT = "fetchedAt"
    }
}

/**
 * r352: the fetch itself.
 *
 * HTTPS only, a connect and a read timeout, and a hard byte cap so a wrong address cannot fill the disk - the
 * same three limits ophel puts on its registry fetch (`fetchBytes`, `remote-config-manager.ts:127`, and
 * `normalizeRemoteConfigSourceUrl` refusing anything but HTTPS, `remote-config-source.ts:1-18`). Every failure
 * comes back as `Result.failure` with a sentence, never as an exception escaping into the caller.
 */
class HttpRemoteCatalogueSource : RemoteCatalogueSource {

    override suspend fun fetch(url: String): Result<String> = withContext(Dispatchers.IO) {
        var connection: HttpURLConnection? = null
        try {
            val parsed = URL(url)
            if (parsed.protocol != "https") {
                return@withContext Result.failure(IllegalArgumentException("only https is fetched"))
            }
            connection = (parsed.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                instanceFollowRedirects = true
                setRequestProperty("Accept", "application/json")
            }
            val status = connection.responseCode
            if (status != HttpURLConnection.HTTP_OK) {
                return@withContext Result.failure(IOException("the server answered HTTP " + status))
            }
            val body = connection.inputStream.use { stream ->
                val buffer = ByteArray(16 * 1024)
                val out = java.io.ByteArrayOutputStream()
                while (true) {
                    val read = stream.read(buffer)
                    if (read <= 0) break
                    out.write(buffer, 0, read)
                    if (out.size() > RemoteCatalogue.MAX_BYTES) {
                        return@use null
                    }
                }
                out.toByteArray().toString(Charsets.UTF_8)
            }
            if (body == null) {
                return@withContext Result.failure(
                    IOException("the file is larger than the " + RemoteCatalogue.MAX_BYTES + "-byte limit")
                )
            }
            Result.success(body)
        } catch (error: Exception) {
            Result.failure(IOException(error.localizedMessage ?: "the fetch failed", error))
        } finally {
            connection?.disconnect()
        }
    }

    companion object {
        const val CONNECT_TIMEOUT_MS = 8_000
        const val READ_TIMEOUT_MS = 12_000
    }
}
