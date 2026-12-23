package dev.repos.client

import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.json.JSONArray
import org.json.JSONObject
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList

const val TOKEN = "ghp_abcdefghijklmnopqrstuvwxyz0123456789"

/** An in-memory GitHub, so that tests can delete and publish repos without touching real ones. */
class FakeGitHub : Dispatcher() {
    val repos = LinkedHashMap<String, JSONObject>()
    val files = LinkedHashMap<String, ByteArray>()
    val calls = CopyOnWriteArrayList<String>()
    var scopes = AppState.SCOPES.replace(",", ", ")
    var valid = true
    var staleList = false
    private var ids = 1L
    val server = MockWebServer().also { it.dispatcher = this; it.start() }
    val url get() = server.url("/").toString().trimEnd('/')

    fun add(name: String, private: Boolean = false, about: String? = null, language: String = "Kotlin", admin: Boolean = true): JSONObject = json(
        "id" to ids++, "name" to name, "full_name" to "me/$name", "owner" to json("login" to "me"), "private" to private,
        "description" to about, "language" to language, "default_branch" to "main", "pushed_at" to "2026-12-2${ids % 3}T08:00:00Z",
        "permissions" to json("admin" to admin, "push" to admin), "topics" to JSONArray(), "has_issues" to true, "has_wiki" to true,
        "has_projects" to false, "has_discussions" to true, "archived" to false, "homepage" to null, "open_issues_count" to 2, "stargazers_count" to 4,
    ).also { repos["me/$name"] = it }

    override fun dispatch(request: RecordedRequest): MockResponse {
        val path = request.url.encodedPath
        val body = request.body?.utf8().orEmpty()
        calls += "${request.method} $path $body".trim()
        if (!valid || request.headers["Authorization"] != "Bearer $TOKEN") return answer(401, json("message" to "Bad credentials"))
        return runCatching { route(request, request.method, path, if (body.startsWith("{")) JSONObject(body) else JSONObject()) }
            .getOrElse { answer(500, json("message" to "$it")) }
    }

    private fun answer(code: Int, body: Any?) = MockResponse.Builder().code(code).addHeader("X-OAuth-Scopes", scopes)
        .apply { if (body != null) body(body.toString()) }.build()

    private val gone = ArrayList<JSONObject>()

    fun route(r: RecordedRequest, method: String, path: String, body: JSONObject): MockResponse {
        if (path == "/user") return answer(200, json("login" to "me", "name" to "Me"))
        if (path == "/user/repos" && method == "GET") return answer(200, JSONArray(repos.values + if (staleList) gone else emptyList()))
        if (path == "/user/repos") {
            if ("me/" + body.getString("name") in repos) return answer(422, json("message" to "Repository creation failed.", "errors" to JSONArray(listOf(json("message" to "name already exists on this account")))))
            return answer(201, add(body.getString("name"), body.getBoolean("private"), body.str("description")))
        }
        extra(r, method, path, body)?.let { return it }
        val parts = r.url.pathSegments
        val full = parts[1] + "/" + parts[2]
        val repo = repos[full] ?: return answer(404, json("message" to "Not Found"))
        val rest = parts.drop(3)
        return when {
            rest.isEmpty() && method == "GET" -> answer(200, repo)
            rest.isEmpty() && method == "DELETE" -> { gone += repos.remove(full)!!; answer(204, null) }
            rest.isEmpty() -> {
                body.keys().forEach { repo.put(it, body.get(it)) }
                body.str("name")?.let { repo.put("full_name", "me/$it"); repos.remove(full); repos["me/$it"] = repo }
                answer(200, repo)
            }
            rest[0] == "topics" -> { repo.put("topics", body.getJSONArray("names")); answer(200, body) }
            rest[0] == "branches" -> answer(200, JSONArray(listOf("main", "feature/one").map { json("name" to it, "protected" to false, "commit" to json("sha" to "abc")) }))
            rest[0] == "git" -> answer(if (method == "DELETE") 204 else 201, if (method == "DELETE") null else JSONObject())
            rest[0] == "commits" && rest.size == 1 -> answer(200, JSONArray((1..3).map { commit(it) }))
            rest[0] == "commits" -> answer(200, commit(1).put("files", JSONArray(listOf(json("filename" to "src/Main.kt", "status" to "modified", "additions" to 2, "deletions" to 1, "patch" to "@@ -1,3 +1,4 @@\n fun main() {\n-    println(\"hi\")\n+    val name = \"world\"\n+    println(\"hi \$name\")\n }")))))
            rest[0] == "contents" -> contents(r, method, rest.drop(1).joinToString("/"), body)
            else -> answer(404, json("message" to "Not Found"))
        }
    }

    var extra: (RecordedRequest, String, String, JSONObject) -> MockResponse? = { _, _, _, _ -> null }
    fun ok(body: Any?, code: Int = 200) = answer(code, body)

    private fun commit(i: Int) = json(
        "sha" to "abcdef$i", "author" to json("login" to "me"),
        "commit" to json("message" to "Change number $i\n\nLonger text", "author" to json("name" to "Me", "date" to "2026-12-20T08:00:00Z"), "committer" to json("date" to "2026-12-20T08:00:00Z")),
    )

    private fun contents(r: RecordedRequest, method: String, file: String, body: JSONObject): MockResponse {
        if (method == "PUT") {
            if (file in files && body.str("sha") != "sha-$file") return answer(409, json("message" to "$file does not match"))
            files[file] = Base64.getDecoder().decode(body.getString("content"))
            return answer(200, JSONObject())
        }
        if (method == "DELETE") { files.remove(file); return answer(200, JSONObject()) }
        files[file]?.let {
            if ("html" in r.headers["Accept"].orEmpty()) return MockResponse.Builder().body("<h1>Readme</h1><p>Hello</p>").build()
            return answer(200, json("type" to "file", "sha" to "sha-$file", "size" to it.size, "encoding" to "base64", "content" to Base64.getMimeEncoder().encodeToString(it)))
        }
        val prefix = if (file.isEmpty()) "" else "$file/"
        val inside = files.keys.filter { it.startsWith(prefix) }.map { it.removePrefix(prefix) }
        if (inside.isEmpty()) return answer(404, json("message" to "This repository is empty."))
        return answer(200, JSONArray(inside.map { it.substringBefore('/') }.distinct().map { name ->
            val dir = prefix + name !in files
            json("name" to name, "path" to prefix + name, "type" to if (dir) "dir" else "file", "size" to (files[prefix + name]?.size ?: 0), "sha" to "sha-$prefix$name")
        }))
    }
}

class MemoryStore(var token: String? = null) : TokenStore {
    override fun load() = token
    override fun save(token: String) { this.token = token }
    override fun clear() { token = null }
}
