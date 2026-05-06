package com.gitemail

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration

object Github {
    private const val API = "https://api.github.com"
    private val client: HttpClient = HttpClient.newBuilder()
        .followRedirects(HttpClient.Redirect.NORMAL)
        .connectTimeout(Duration.ofSeconds(10))
        .build()
    private val json = Json { ignoreUnknownKeys = true }

    fun get(path: String, token: String?, params: Map<String, Any?> = emptyMap()): JsonElement? {
        val query = params.entries
            .filter { it.value != null }
            .joinToString("&") { (k, v) ->
                "${URLEncoder.encode(k, "UTF-8")}=${URLEncoder.encode(v.toString(), "UTF-8")}"
            }
        val url = API + path + if (query.isNotEmpty()) "?$query" else ""

        val builder = HttpRequest.newBuilder()
            .uri(URI.create(url))
            .timeout(Duration.ofSeconds(20))
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "gitemail")
            .header("X-GitHub-Api-Version", "2022-11-28")
        if (!token.isNullOrBlank()) builder.header("Authorization", "Bearer $token")

        return try {
            val resp = client.send(builder.build(), HttpResponse.BodyHandlers.ofString())
            when (val code = resp.statusCode()) {
                in 200..299 -> json.parseToJsonElement(resp.body())
                404 -> null
                403 -> {
                    val body = resp.body().lowercase()
                    if ("rate limit" in body || "secondary rate" in body) {
                        System.err.println("[!] Rate limited on $path — set GITHUB_TOKEN or wait")
                    }
                    null
                }
                else -> {
                    System.err.println("[!] HTTP $code on $path")
                    null
                }
            }
        } catch (e: Exception) {
            System.err.println("[!] ${e::class.simpleName} on $path: ${e.message}")
            null
        }
    }

    fun page(
        path: String,
        token: String?,
        params: Map<String, Any?> = emptyMap(),
        perPage: Int = 100,
    ): JsonArray {
        val full = params + ("per_page" to perPage) + ("page" to 1)
        val r = get(path, token, full) ?: return JsonArray(emptyList())
        return r as? JsonArray ?: JsonArray(emptyList())
    }
}

internal fun JsonObject.str(key: String): String? =
    (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

internal fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject

internal fun JsonObject.arr(key: String): JsonArray? = this[key] as? JsonArray

internal fun JsonObject.bool(key: String): Boolean? =
    (this[key] as? JsonPrimitive)?.booleanOrNull

internal fun JsonObject.int(key: String): Int? =
    (this[key] as? JsonPrimitive)?.intOrNull
