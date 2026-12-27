package com.kurotv.app.data

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

data class HttpResponse(
    val status: Int,
    val body: String,
    val finalUrl: String
) {
    val isOk: Boolean get() = status in 200..299
}

object HttpClient {

    const val BROWSER_UA =
        "Mozilla/5.0 (Linux; Android 11) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Safari/537.36"

    fun get(
        url: String,
        headers: Map<String, String> = emptyMap(),
        timeoutMs: Int = 12_000,
        followRedirects: Boolean = true
    ): HttpResponse {
        var currentUrl = url
        var redirects = 0
        while (true) {
            val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", headers["User-Agent"] ?: BROWSER_UA)
                headers.forEach { (k, v) -> setRequestProperty(k, v) }
            }
            try {
                val status = conn.responseCode
                if (followRedirects && status in 300..399 && redirects < 6) {
                    val loc = conn.getHeaderField("Location")
                    if (!loc.isNullOrBlank()) {
                        currentUrl = URL(URL(currentUrl), loc).toString()
                        redirects++
                        conn.disconnect()
                        continue
                    }
                }
                val stream = if (status in 200..299) conn.inputStream else conn.errorStream
                val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
                return HttpResponse(status = status, body = text, finalUrl = currentUrl)
            } finally {
                conn.disconnect()
            }
        }
    }

    fun getBytes(
        url: String,
        headers: Map<String, String> = emptyMap(),
        timeoutMs: Int = 12_000
    ): Pair<Int, ByteArray> {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = timeoutMs
            readTimeout = timeoutMs
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", headers["User-Agent"] ?: BROWSER_UA)
            headers.forEach { (k, v) -> setRequestProperty(k, v) }
        }
        return try {
            val status = conn.responseCode
            val bytes = if (status in 200..299) conn.inputStream.use { it.readBytes() } else ByteArray(0)
            status to bytes
        } finally {
            conn.disconnect()
        }
    }

    fun headOk(url: String, timeoutMs: Int = 4_000): Boolean {
        return try {
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "HEAD"
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", BROWSER_UA)
            }
            try {
                conn.responseCode in 200..299
            } finally {
                conn.disconnect()
            }
        } catch (_: IOException) {
            false
        }
    }
}
