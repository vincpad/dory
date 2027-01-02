package io.github.vincpad.farouk.data

import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.client.request.forms.MultiPartFormDataContent
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.IOException

/** In-memory PocketBase records API for sync tests. */
class FakePocketBase {
    val records = mutableMapOf<String, MutableMap<String, JsonObject>>()
    val requests = mutableListOf<String>()
    val completions = mutableListOf<JsonObject>()
    var offline = false

    /** HTTP status forced for the next write to a record id. */
    val failNextWrite = mutableMapOf<String, Int>()
    private var clock = 0
    private var photoCount = 0

    private fun stamp() = "2026-12-19 10:00:%02d.%03dZ".format(clock / 1000, clock++ % 1000)

    fun put(
        collection: String,
        record: JsonObject,
    ): JsonObject {
        val withStamp = JsonObject(record + ("updated_at" to JsonPrimitive(stamp())))
        records.getOrPut(collection) { mutableMapOf() }[record["id"]!!.jsonPrimitive.content] = withStamp
        return withStamp
    }

    val engine =
        MockEngine { request ->
            if (offline) throw IOException("offline")
            handle(request)
        }

    private suspend fun MockRequestHandleScope.handle(request: HttpRequestData): HttpResponseData {
        val path = request.url.encodedPath
        if (request.body is MultiPartFormDataContent) {
            // Photo upload: the record gains a file name.
            requests += "${request.method.value} $path multipart"
            val id = path.trim('/').split('/')[4]
            val store = records.getOrPut("tasks") { mutableMapOf() }
            val existing =
                store[id] ?: return respond("{}", HttpStatusCode.NotFound, headersOf(HttpHeaders.ContentType, "application/json"))
            val photos = (existing["photos"] as? JsonArray).orEmpty() + JsonPrimitive("photo_${photoCount++}.jpg")
            return respond(
                put("tasks", JsonObject(existing + ("photos" to JsonArray(photos)))).toString(),
                HttpStatusCode.OK,
                headersOf(HttpHeaders.ContentType, "application/json"),
            )
        }
        val body = (request.body as? TextContent)?.text?.let { Json.parseToJsonElement(it).jsonObject }
        requests += "${request.method.value} $path ${body ?: request.url.parameters["filter"] ?: ""}"
        val parts = path.trim('/').split('/') // api, collections, {c}, records, {id}

        fun json(
            value: Any,
            status: HttpStatusCode = HttpStatusCode.OK,
        ) = respond(value.toString(), status, headersOf(HttpHeaders.ContentType, "application/json"))

        if (path.startsWith("/api/tasks/") && path.endsWith("/complete")) {
            completions += JsonObject(body!! + ("task_id" to JsonPrimitive(parts[2])))
            return json(buildJsonObject { put("advanced", true) })
        }
        val collection = parts[2]
        val store = records.getOrPut(collection) { mutableMapOf() }
        return when {
            request.method == HttpMethod.Get -> {
                val since =
                    request.url.parameters["filter"]
                        ?.substringAfter("\"")
                        ?.substringBefore("\"")
                        .orEmpty()
                val items =
                    store.values
                        .filter { (it["updated_at"]?.jsonPrimitive?.content ?: "") >= since }
                        .sortedBy { it["updated_at"]?.jsonPrimitive?.content }
                json("""{"page":1,"items":$items}""")
            }
            request.method == HttpMethod.Post -> {
                val id = body!!["id"]!!.jsonPrimitive.content
                failNextWrite.remove(id)?.let { return json("{}", HttpStatusCode.fromValue(it)) }
                if (id in store) return json("""{"message":"exists"}""", HttpStatusCode.BadRequest)
                json(put(collection, body))
            }
            request.method == HttpMethod.Patch -> {
                val id = parts[4]
                failNextWrite.remove(id)?.let { return json("{}", HttpStatusCode.fromValue(it)) }
                val existing = store[id] ?: return json("{}", HttpStatusCode.NotFound)
                json(put(collection, JsonObject(existing + body!!)))
            }
            request.method == HttpMethod.Delete -> {
                store.remove(parts[4]) ?: return json("{}", HttpStatusCode.NotFound)
                respond("", HttpStatusCode.NoContent)
            }
            else -> json("{}", HttpStatusCode.MethodNotAllowed)
        }
    }
}
