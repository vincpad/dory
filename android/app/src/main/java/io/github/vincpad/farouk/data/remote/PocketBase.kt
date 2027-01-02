package io.github.vincpad.farouk.data.remote

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.delete
import io.ktor.client.request.forms.formData
import io.ktor.client.request.forms.submitFormWithBinaryData
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** HTTP error from PocketBase; [status] 0 means the server was unreachable. */
class ApiException(
    val status: Int,
    message: String,
) : Exception(message) {
    val unreachable get() = status == 0
    val unauthorized get() = status == 401
    val notFound get() = status == 404

    /** The request itself is wrong (validation, rule): retrying will not help. */
    val rejected get() = status in 400..499 && status != 401 && status != 408 && status != 429
}

@Serializable
data class AuthResponse(
    val token: String,
    val record: AuthRecord,
)

@Serializable
data class AuthRecord(
    val id: String,
    val name: String = "",
    val email: String = "",
)

@Serializable
data class ListPage(
    val page: Int,
    val totalPages: Int = -1,
    val items: List<JsonObject>,
)

/** Minimal PocketBase REST client (records API plus the app routes). */
class PocketBase(
    private val http: HttpClient,
    private val baseUrl: () -> String,
    private val token: () -> String,
) {
    val json = Json { ignoreUnknownKeys = true }

    private fun url(path: String) = baseUrl().trimEnd('/') + path

    private fun HttpRequestBuilder.auth() {
        val t = token()
        if (t.isNotEmpty()) header("Authorization", t)
    }

    private suspend fun <T> call(
        block: suspend () -> HttpResponse,
        read: suspend (HttpResponse) -> T,
    ): T {
        val response =
            try {
                block()
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                android.util.Log.w("Farouk", "request failed: ${e.javaClass.simpleName}: ${e.message}")
                throw ApiException(0, e.message ?: "unreachable")
            }
        if (!response.status.isSuccess()) throw ApiException(response.status.value, response.bodyAsText().take(300))
        return read(response)
    }

    suspend fun login(
        server: String,
        email: String,
        password: String,
    ): AuthResponse =
        call({
            http.post(server.trimEnd('/') + "/api/collections/users/auth-with-password") {
                contentType(ContentType.Application.Json)
                setBody(
                    buildJsonObject {
                        put("identity", email)
                        put("password", password)
                    }.toString(),
                )
            }
        }) { json.decodeFromString<AuthResponse>(it.bodyAsText()) }

    suspend fun refresh(): AuthResponse =
        call({ http.post(url("/api/collections/users/auth-refresh")) { auth() } }) {
            json.decodeFromString<AuthResponse>(it.bodyAsText())
        }

    /** One page of records updated since [since] (inclusive), oldest first. */
    suspend fun changedSince(
        collection: String,
        since: String,
        page: Int,
        perPage: Int = 200,
    ): ListPage =
        call({
            http.get(url("/api/collections/$collection/records")) {
                auth()
                parameter("page", page)
                parameter("perPage", perPage)
                parameter("skipTotal", true)
                parameter("sort", "updated_at,id")
                if (since.isNotEmpty()) parameter("filter", "updated_at >= \"$since\"")
            }
        }) { json.decodeFromString<ListPage>(it.bodyAsText()) }

    /** VAPID public key of the server (Web Push and UnifiedPush). */
    suspend fun pushPublicKey(): String =
        call({ http.get(url("/api/push/config")) { auth() } }) {
            json
                .decodeFromString<JsonObject>(it.bodyAsText())["public_key"]
                ?.jsonPrimitive
                ?.content
                .orEmpty()
        }

    /** Users visible to the current one (co-members), no updated_at field. */
    suspend fun users(): List<JsonObject> =
        call({
            http.get(url("/api/collections/users/records")) {
                auth()
                parameter("perPage", 200)
                parameter("skipTotal", true)
            }
        }) { json.decodeFromString<ListPage>(it.bodyAsText()).items }

    suspend fun create(
        collection: String,
        body: JsonObject,
    ): JsonObject =
        call({
            http.post(url("/api/collections/$collection/records")) {
                auth()
                contentType(ContentType.Application.Json)
                setBody(body.toString())
            }
        }) { json.decodeFromString<JsonObject>(it.bodyAsText()) }

    suspend fun update(
        collection: String,
        id: String,
        body: JsonObject,
    ): JsonObject =
        call({
            http.patch(url("/api/collections/$collection/records/$id")) {
                auth()
                contentType(ContentType.Application.Json)
                setBody(body.toString())
            }
        }) { json.decodeFromString<JsonObject>(it.bodyAsText()) }

    /** Adds a photo to a task (multipart "photos+"). */
    suspend fun uploadPhoto(
        taskId: String,
        bytes: ByteArray,
        fileName: String,
    ): JsonObject =
        call({
            http.submitFormWithBinaryData(
                url = url("/api/collections/tasks/records/$taskId"),
                formData =
                    formData {
                        append(
                            "photos+",
                            bytes,
                            Headers.build {
                                append(HttpHeaders.ContentType, "image/jpeg")
                                append(HttpHeaders.ContentDisposition, "filename=\"$fileName\"")
                            },
                        )
                    },
            ) {
                method = HttpMethod.Patch
                auth()
            }
        }) { json.decodeFromString<JsonObject>(it.bodyAsText()) }

    /** Count and size (records and photos) of the trash. */
    suspend fun trashStats(): JsonObject =
        call({
            http.get(url("/api/trash")) { auth() }
        }) { json.decodeFromString<JsonObject>(it.bodyAsText()) }

    /** Deletes the trash for good on the server. */
    suspend fun emptyTrash(): JsonObject =
        call({ http.post(url("/api/trash/empty")) { auth() } }) { json.decodeFromString<JsonObject>(it.bodyAsText()) }

    /** Short-lived token to read protected files (task photos). */
    suspend fun fileToken(): String =
        call({ http.post(url("/api/files/token")) { auth() } }) {
            json
                .decodeFromString<JsonObject>(it.bodyAsText())["token"]
                ?.jsonPrimitive
                ?.content
                .orEmpty()
        }

    /** A task photo (thumbnail when [thumb] is set, e.g. "240x240"). */
    suspend fun photoBytes(
        taskId: String,
        name: String,
        token: String,
        thumb: String = "",
    ): ByteArray =
        call({
            http.get(url("/api/files/tasks/$taskId/$name")) {
                parameter("token", token)
                if (thumb.isNotEmpty()) parameter("thumb", thumb)
            }
        }) { it.body<ByteArray>() }

    suspend fun delete(
        collection: String,
        id: String,
    ) {
        call({ http.delete(url("/api/collections/$collection/records/$id")) { auth() } }) { }
    }

    suspend fun complete(
        taskId: String,
        occurrenceDate: String,
        deviceId: String,
    ): JsonObject =
        call({
            http.post(url("/api/tasks/$taskId/complete")) {
                auth()
                contentType(ContentType.Application.Json)
                setBody(
                    buildJsonObject {
                        put("occurrence_date", occurrenceDate)
                        put("device_id", deviceId)
                    }.toString(),
                )
            }
        }) { json.decodeFromString<JsonObject>(it.bodyAsText()) }

    suspend fun parse(
        text: String,
        now: String,
        timezone: String,
        multiple: Boolean = false,
    ): JsonObject =
        call({
            http.post(url("/api/parse")) {
                auth()
                contentType(ContentType.Application.Json)
                setBody(
                    buildJsonObject {
                        put("text", text)
                        put("now", now)
                        put("timezone", timezone)
                        if (multiple) put("multiple", true)
                    }.toString(),
                )
            }
        }) { json.decodeFromString<JsonObject>(it.bodyAsText()) }
}
