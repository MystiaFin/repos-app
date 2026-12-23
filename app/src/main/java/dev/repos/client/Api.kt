package dev.repos.client

import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.io.OutputStream
import java.util.concurrent.TimeUnit

class ApiError(val code: Int, message: String) : Exception(message)

class Response(val code: Int, val bytes: ByteArray, val scopes: String?) {
    val text get() = bytes.decodeToString()
    val obj get() = JSONObject(text)
    val arr get() = JSONArray(text)
}

/** Percent-encodes every segment, so names with spaces, '#' or '?' reach the right address. */
fun path(vararg parts: String) = parts.joinToString("") { part ->
    part.split("/").joinToString("/") { Uri.encode(it) }
}

fun q(value: String): String = Uri.encode(value)

class Api(private val token: String, private val base: String = PUBLIC) {

    private val reads = OkHttpClient.Builder().readTimeout(30, TimeUnit.SECONDS).build()

    // A renamed repo answers with a redirect. Following it on a write could change or delete another repo.
    private val writes = reads.newBuilder().followRedirects(false).retryOnConnectionFailure(false).build()

    suspend fun send(method: String, path: String, body: Any? = null, accept: String = JSON): Response =
        runInterruptible(Dispatchers.IO) {
            val payload = body?.toString()?.toRequestBody("application/json".toMediaType())
                ?: if (method == "GET" || method == "DELETE") null else ByteArray(0).toRequestBody()
            val request = Request.Builder()
                .url(base + path)
                .header("Authorization", "Bearer $token")
                .header("Accept", accept)
                .header("X-GitHub-Api-Version", "2022-11-28")
                .method(method, payload)
                .build()
            (if (method == "GET") reads else writes).newCall(request).execute().use {
                val response = Response(it.code, it.body.bytes(), it.header("X-OAuth-Scopes"))
                if (it.code !in 200..299) throw ApiError(it.code, describe(response))
                response
            }
        }

    suspend fun get(path: String, accept: String = JSON) = send("GET", path, accept = accept)
    suspend fun post(path: String, body: Any? = null) = send("POST", path, body)
    suspend fun patch(path: String, body: Any) = send("PATCH", path, body)
    suspend fun put(path: String, body: Any? = null) = send("PUT", path, body)
    suspend fun delete(path: String, body: Any? = null) = send("DELETE", path, body)

    /** Writes a large answer, such as a zip, straight to [out] without holding it in memory. */
    suspend fun download(path: String, out: OutputStream, accept: String = JSON) = runInterruptible(Dispatchers.IO) {
        val request = Request.Builder().url(base + path).header("Authorization", "Bearer $token").header("Accept", accept).build()
        reads.newCall(request).execute().use {
            if (!it.isSuccessful) throw ApiError(it.code, describe(Response(it.code, it.body.bytes(), null)))
            out.use { target -> it.body.byteStream().copyTo(target) }
        }
    }

    /** Release files go to GitHub's separate upload address. */
    suspend fun upload(address: String, content: RequestBody) = runInterruptible(Dispatchers.IO) {
        val url = address.toHttpUrl()
        require(url.host == "uploads.github.com" || base != PUBLIC) { "Unexpected upload address" }
        val request = Request.Builder().url(url).header("Authorization", "Bearer $token").header("Accept", JSON).post(content).build()
        writes.newBuilder().writeTimeout(5, TimeUnit.MINUTES).readTimeout(5, TimeUnit.MINUTES).build().newCall(request).execute().use {
            if (!it.isSuccessful) throw ApiError(it.code, describe(Response(it.code, it.body.bytes(), null)))
        }
    }

    /** True when the address answers with success, false when GitHub says there is no such thing. */
    suspend fun exists(path: String): Boolean = try { get(path); true } catch (e: ApiError) { if (e.code == 404) false else throw e }

    suspend fun graph(query: String, vararg variables: Pair<String, Any?>): JSONObject {
        val answer = post("/graphql", json("query" to query, "variables" to json(*variables))).obj
        answer.optJSONArray("errors")?.objects()?.firstOrNull()?.let { throw ApiError(422, it.str("message") ?: "GitHub refused this.") }
        return answer.getJSONObject("data")
    }

    /** Reads every page of a list. */
    suspend fun all(path: String): List<JSONObject> {
        val out = mutableListOf<JSONObject>()
        var page = 1
        while (true) {
            val part = get("$path${if ('?' in path) '&' else '?'}per_page=100&page=$page").arr.objects()
            out += part
            if (part.size < 100) return out
            page++
        }
    }

    private fun describe(r: Response): String {
        if (r.code in 300..399) return "This repo was renamed or moved. Refresh the list and try again."
        val json = runCatching { r.obj }.getOrNull() ?: return "GitHub answered with error ${r.code}."
        val details = json.optJSONArray("errors")?.let { errors ->
            (0 until errors.length()).mapNotNull { i ->
                when (val e = errors.get(i)) {
                    is JSONObject -> e.str("message") ?: e.str("field")?.let { "$it: ${e.str("code")}" }
                    else -> e.toString()
                }
            }
        }.orEmpty()
        return (listOfNotNull(json.str("message")) + details).joinToString("\n").ifBlank { "Error ${r.code}" }
    }

    companion object {
        const val PUBLIC = "https://api.github.com"
        const val JSON = "application/vnd.github+json"
        const val HTML = "application/vnd.github.html+json"
        const val FULL = "application/vnd.github.full+json"
        const val RAW = "application/vnd.github.raw+json"
    }
}

fun explain(e: Throwable): String = when (e) {
    is ApiError -> e.message!!
    is JSONException -> "GitHub sent an answer this app does not understand."
    is IOException -> "No connection to GitHub. Check your internet and try again."
    else -> e.message ?: e.javaClass.simpleName
}

fun JSONArray.objects(): List<JSONObject> = (0 until length()).map { getJSONObject(it) }
fun JSONArray.strings(): List<String> = (0 until length()).map { getString(it) }
fun JSONObject.str(key: String): String? = if (isNull(key)) null else optString(key).takeIf { it.isNotEmpty() }

// Screens read answers through these. A field that is missing or null then shows as empty instead of closing the app.
fun JSONObject.text(key: String): String = str(key).orEmpty()
fun JSONObject.need(key: String): JSONObject = optJSONObject(key) ?: JSONObject()
fun JSONObject.list(key: String): List<JSONObject> = optJSONArray(key)?.let { all -> (0 until all.length()).mapNotNull { all.optJSONObject(it) } }.orEmpty()
fun JSONObject.at(key: String): JSONObject? = optJSONObject(key)
fun json(vararg pairs: Pair<String, Any?>) = JSONObject().apply { pairs.forEach { (k, v) -> put(k, v ?: JSONObject.NULL) } }
