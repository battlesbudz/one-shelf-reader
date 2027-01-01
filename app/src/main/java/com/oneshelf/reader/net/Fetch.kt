package com.oneshelf.reader.net

import java.net.HttpURLConnection
import java.net.URL

data class FetchResult(val status: Int, val body: ByteArray, val finalUrl: String) {
    val text: String get() = body.decodeToString()
    val ok: Boolean get() = status in 200..299
}

fun fetch(url: String, maxBytes: Int = 8 * 1024 * 1024): FetchResult {
    var current = url
    var redirects = 0
    while (true) {
        val connection = URL(current).openConnection() as HttpURLConnection
        connection.instanceFollowRedirects = false
        connection.connectTimeout = 20_000
        connection.readTimeout = 30_000
        connection.setRequestProperty("User-Agent", "OneShelf/1.0 (personal reader)")
        connection.setRequestProperty("Accept", "*/*")
        val status = connection.responseCode
        if (status in 301..308 && redirects < 6) {
            val next = connection.getHeaderField("Location")
            connection.disconnect()
            if (next == null) return FetchResult(status, ByteArray(0), current)
            current = URL(URL(current), next).toString()
            redirects++
            continue
        }
        val stream = if (status in 200..299) connection.inputStream else connection.errorStream
        val body = stream?.use { input ->
            val out = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(32 * 1024)
            var total = 0
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                total += read
                if (total > maxBytes) break
                out.write(buffer, 0, read)
            }
            out.toByteArray()
        } ?: ByteArray(0)
        connection.disconnect()
        return FetchResult(status, body, current)
    }
}

fun fetchText(url: String): FetchResult = fetch(url, 4 * 1024 * 1024)
