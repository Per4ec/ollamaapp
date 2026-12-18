package io.zephyr.local.engine

import io.zephyr.local.data.AppLog
import io.zephyr.local.data.ModelSpec
import io.zephyr.local.data.formatGigabytes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/**
 * Real Hugging Face API check used by the first-run model search.
 *
 * Nothing here invents a model: each catalogue entry is verified against
 * `https://huggingface.co/api/models/<repo>?blobs=true`. If a repository or the
 * expected GGUF file is missing the entry is reported as unavailable and the
 * verified local catalogue is used instead.
 */
class HuggingFaceSearch {

    data class Hit(
        val repo: String,
        val downloads: Long,
        val fileFound: Boolean
    )

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private val client = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(18, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    /** Verifies up to [limit] candidates; every result is also reported as a feed line. */
    suspend fun verify(
        specs: List<ModelSpec>,
        limit: Int = 6,
        onLine: (String) -> Unit
    ): Map<String, Hit> = withContext(Dispatchers.IO) {
        val out = LinkedHashMap<String, Hit>()
        specs.take(limit).forEach { spec ->
            val hit = runCatching { query(spec) }.getOrNull()
            if (hit == null) {
                onLine("huggingface.co недоступен для ${spec.name} — беру проверенный каталог")
            } else {
                out[spec.id] = hit
                val dl = when {
                    hit.downloads >= 1_000_000 -> "${hit.downloads / 1_000_000} млн загрузок"
                    hit.downloads >= 1_000 -> "${hit.downloads / 1_000} тыс. загрузок"
                    hit.downloads > 0 -> "${hit.downloads} загрузок"
                    else -> "новый репозиторий"
                }
                onLine(
                    if (hit.fileFound) {
                        "${spec.repo} · ${spec.file} найден · $dl · " +
                            "${formatGigabytes(spec.sizeBytes)} ГБ · ${spec.quant}"
                    } else {
                        "${spec.repo} · файла ${spec.file} нет — пропускаю"
                    }
                )
            }
        }
        out
    }

    private fun query(spec: ModelSpec): Hit? {
        val req = Request.Builder()
            .url("https://huggingface.co/api/models/${spec.repo}?blobs=true")
            .header("User-Agent", UA)
            .header("Accept", "application/json")
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                AppLog.log("[HF] ${spec.repo}: HTTP ${resp.code}")
                return null
            }
            val body = resp.body?.string().orEmpty()
            val root = runCatching { json.parseToJsonElement(body) as? JsonObject }.getOrNull()
                ?: return null
            val downloads = (root["downloads"] as? JsonPrimitive)?.longOrNull ?: 0L
            val siblings = root["siblings"] as? JsonArray
            val wanted = spec.file
            val found = siblings?.any { element ->
                val name = (element as? JsonObject)?.get("rfilename")
                    ?.jsonPrimitive?.contentOrNull
                name != null && (name.equals(wanted, ignoreCase = true) ||
                    name.substringAfterLast('/').equals(wanted, ignoreCase = true))
            } ?: false
            return Hit(spec.repo, downloads, found)
        }
    }

    private companion object {
        const val UA = "Lumen/1.5 (Android; local model picker)"
    }
}
