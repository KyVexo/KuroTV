package com.kurotv.app.data

import android.util.Base64
import org.json.JSONObject
import java.net.URL
import java.net.URLEncoder
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Port of all 5 stream hoster resolvers from kino-plugin-animeav1:
 * Voe (H.264 720p HLS), UPNShare (AES-128-CBC HLS), MP4Upload, YourUpload, StreamTape.
 */
object VideoResolvers {

    private const val BASE = "https://animeav1.com"
    private const val UPN_KEY = "kiemtienmua911ca"
    private const val UPN_IV = "1234567890oiuytr"
    private val VOE_JUNK = listOf("@$", "^^", "~@", "%?", "*~", "!!", "#&")

    fun resolveServer(server: String, embedUrl: String, language: String): StreamSource {
        return when (server) {
            "Voe" -> fromVoe(embedUrl, language)
            "UPNShare" -> fromUpnShare(embedUrl, language)
            "MP4Upload" -> fromMp4Upload(embedUrl, language)
            "YourUpload" -> fromYourUpload(embedUrl, language)
            "StreamTape" -> fromStreamTape(embedUrl, language)
            else -> throw AnimeAv1Exception("unsupported", "Unsupported server: $server")
        }
    }

    private fun decodeEscapes(s: String): String {
        val unicode = Regex("""\\u([0-9a-fA-F]{4})""").replace(s) { m ->
            m.groupValues[1].toInt(16).toChar().toString()
        }
        return unicode.replace("\\/", "/")
    }

    private fun decodeHtml(s: String): String = s
        .replace("&amp;", "&")
        .replace("&#x2F;", "/", ignoreCase = true)
        .replace("&#39;", "'")
        .replace("&quot;", "\"")

    private fun resolveUrl(base: String, rel: String): String = try {
        URL(URL(base), rel).toString()
    } catch (_: Exception) {
        rel
    }

    private fun checkVideo(url: String, headers: Map<String, String>): HttpResponse {
        val h = HashMap(headers)
        h["Range"] = "bytes=0-1"
        val res = HttpClient.get(url, headers = h, timeoutMs = 8_000)
        if (res.status != 200 && res.status != 206) {
            throw RuntimeException("HTTP ${res.status}")
        }
        return res
    }

    private fun checkHls(url: String, headers: Map<String, String>) {
        var playlistUrl = url
        val first = HttpClient.get(playlistUrl, headers = headers, timeoutMs = 8_000)
        if (first.status != 200 && first.status != 206) throw RuntimeException("HTTP ${first.status}")
        var text = first.body
        if (!text.contains("#EXTM3U")) throw RuntimeException("not a playlist")
        var lines = text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
        if (lines.any { it.startsWith("#EXT-X-STREAM-INF") }) {
            val variant = lines.firstOrNull { !it.startsWith("#") }
                ?: throw RuntimeException("empty master playlist")
            playlistUrl = resolveUrl(playlistUrl, variant)
            val second = HttpClient.get(playlistUrl, headers = headers, timeoutMs = 8_000)
            if (second.status != 200 && second.status != 206) throw RuntimeException("HTTP ${second.status}")
            text = second.body
            lines = text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
        }
        val seg = lines.firstOrNull { !it.startsWith("#") }
            ?: throw RuntimeException("no segments in playlist")
        val segHeaders = HashMap(headers)
        segHeaders["Range"] = "bytes=0-1"
        val segRes = HttpClient.get(resolveUrl(playlistUrl, seg), headers = segHeaders, timeoutMs = 8_000)
        if (segRes.status != 200 && segRes.status != 206) throw RuntimeException("seg HTTP ${segRes.status}")
    }

    private fun base64DecodeToString(input: String): String {
        val bytes = Base64.decode(input, Base64.DEFAULT)
        return String(bytes, Charsets.ISO_8859_1)
    }

    // 1. Voe: rot13 -> strip junk -> base64 -> char-3 -> reverse -> base64 -> JSON.source
    private fun voeDecode(packed: String): JSONObject {
        val rot13 = buildString(packed.length) {
            for (c in packed) {
                when (c) {
                    in 'A'..'Z' -> append((((c - 'A') + 13) % 26 + 'A'.code).toChar())
                    in 'a'..'z' -> append((((c - 'a') + 13) % 26 + 'a'.code).toChar())
                    else -> append(c)
                }
            }
        }
        var cleaned = rot13
        for (junk in VOE_JUNK) cleaned = cleaned.replace(junk, "")
        val decoded1 = base64DecodeToString(cleaned)
        val shifted = buildString(decoded1.length) {
            for (c in decoded1) append((c.code - 3).toChar())
        }
        val reversed = shifted.reversed()
        val jsonStr = String(Base64.decode(reversed, Base64.DEFAULT), Charsets.UTF_8)
        return JSONObject(jsonStr)
    }

    private fun voeSourceFrom(html: String): String? {
        val packed = Regex("""<script type="application/json">\s*\[\s*"([^"]+)"\s*\]\s*</script>""")
            .find(html)?.groupValues?.get(1)
        if (!packed.isNullOrEmpty()) {
            try {
                val data = voeDecode(packed)
                val src = data.optString("source", "")
                if (src.isNotEmpty()) return src
            } catch (_: Exception) {
                // fall through to older Voe pattern
            }
        }
        val hls = Regex("""["']hls["']\s*:\s*["']([^"']+)["']""").find(html)?.groupValues?.get(1)
        if (!hls.isNullOrEmpty()) {
            return if (hls.startsWith("http")) hls
            else String(Base64.decode(hls, Base64.DEFAULT), Charsets.UTF_8)
        }
        return null
    }

    private fun fromVoe(embedUrl: String, language: String): StreamSource {
        var url = embedUrl
        val headers = mapOf("User-Agent" to HttpClient.BROWSER_UA)
        for (hop in 0 until 3) {
            val res = HttpClient.get(url, headers = headers)
            if (!res.isOk) throw RuntimeException("voe HTTP ${res.status}")
            val source = voeSourceFrom(res.body)
            if (source != null) {
                return StreamSource(
                    url = source,
                    mimeType = "application/vnd.apple.mpegurl",
                    headers = headers,
                    serverName = "Voe",
                    language = language
                )
            }
            val next = Regex("""window\.location\.href\s*=\s*['"]([^'"]+)['"]""")
                .find(res.body)?.groupValues?.get(1) ?: break
            url = resolveUrl(url, next)
        }
        throw RuntimeException("voe: no source in page")
    }

    // 2. MP4Upload: progressive MP4 (AV1 10-bit on newer uploads)
    private fun fromMp4Upload(embedUrl: String, language: String): StreamSource {
        val res = HttpClient.get(embedUrl, headers = mapOf("User-Agent" to HttpClient.BROWSER_UA))
        if (!res.isOk) throw RuntimeException("mp4upload HTTP ${res.status}")
        val html = res.body
        val m = Regex("""<video[^>]+src\s*=\s*["'](https?://[^"']+)["']""", RegexOption.IGNORE_CASE).find(html)
            ?: Regex("""src\s*:\s*["'](https?://[^"']+\.mp4[^"']*)["']""", RegexOption.IGNORE_CASE).find(html)
            ?: Regex("""["']?file["']?\s*:\s*["'](https?://[^"']+)["']""", RegexOption.IGNORE_CASE).find(html)
            ?: Regex("""<source[^>]+src\s*=\s*["'](https?://[^"']+)["']""", RegexOption.IGNORE_CASE).find(html)
            ?: throw RuntimeException("mp4upload: no video in embed")
        val url = decodeHtml(decodeEscapes(m.groupValues[1]))
        val headers = mapOf(
            "Referer" to "https://www.mp4upload.com/",
            "User-Agent" to HttpClient.BROWSER_UA
        )
        checkVideo(url, headers)
        return StreamSource(
            url = url,
            mimeType = "video/mp4",
            headers = headers,
            serverName = "MP4Upload",
            language = language
        )
    }

    // 3. YourUpload: og:video meta tag + Referer check
    private fun fromYourUpload(embedUrl: String, language: String): StreamSource {
        val res = HttpClient.get(
            embedUrl,
            headers = mapOf("User-Agent" to HttpClient.BROWSER_UA, "Referer" to "$BASE/")
        )
        if (!res.isOk) throw RuntimeException("yourupload HTTP ${res.status}")
        val html = res.body
        val m = Regex("""<meta[^>]+og:video["'][^>]*content=["']([^"']+)["']""", RegexOption.IGNORE_CASE).find(html)
            ?: Regex("""<meta[^>]+content=["']([^"']+)["'][^>]+og:video["']""", RegexOption.IGNORE_CASE).find(html)
            ?: Regex("""file\s*:\s*["'](https?://[^"']+)["']""", RegexOption.IGNORE_CASE).find(html)
            ?: throw RuntimeException("yourupload: no video in embed")
        val url = decodeHtml(decodeEscapes(m.groupValues[1]))
        val headers = mapOf(
            "Referer" to "https://www.yourupload.com/",
            "User-Agent" to HttpClient.BROWSER_UA
        )
        checkVideo(url, headers)
        return StreamSource(
            url = url,
            mimeType = "video/mp4",
            headers = headers,
            serverName = "YourUpload",
            language = language
        )
    }

    // 4. StreamTape: robotlink / ideoolink JS concat + redirect target
    private fun fromStreamTape(embedUrl: String, language: String): StreamSource {
        val res = HttpClient.get(
            embedUrl,
            headers = mapOf("User-Agent" to HttpClient.BROWSER_UA, "Referer" to "$BASE/")
        )
        if (!res.isOk) throw RuntimeException("streamtape HTTP ${res.status}")
        val re = Regex(
            """getElementById\(\s*['"](?:robotlink|ideoolink|norobotlink)['"]\s*\)\.innerHTML\s*=\s*['"]([^'"]*)['"]\s*\+\s*\(\s*['"]([^'"]*)['"]\s*\)((?:\s*\.substring\(\s*\d+\s*\))*)"""
        )
        val links = ArrayList<String>()
        for (m in re.findAll(res.body)) {
            val head = m.groupValues[1]
            var tail = m.groupValues[2]
            val cuts = Regex("""\d+""").findAll(m.groupValues[3]).map { it.value.toInt() }.toList()
            for (cut in cuts) {
                if (cut <= tail.length) tail = tail.substring(cut)
            }
            val full = (if (head.startsWith("//")) "https:" else "") + head + tail
            links.add(full)
        }
        if (links.isEmpty()) throw RuntimeException("streamtape: no link in embed")
        var lastErr: Exception? = null
        val headers = mapOf("User-Agent" to HttpClient.BROWSER_UA)
        for (link in links.take(3)) {
            try {
                val checked = checkVideo(link, headers)
                return StreamSource(
                    url = checked.finalUrl.ifEmpty { link },
                    mimeType = "video/mp4",
                    headers = headers,
                    serverName = "StreamTape",
                    language = language
                )
            } catch (e: Exception) {
                lastErr = e
            }
        }
        throw lastErr ?: RuntimeException("streamtape: no working link")
    }

    // 5. UPNShare: AES-128-CBC hex decrypt using Android built-in Cipher
    private fun aesCbcDecryptHex(hex: String, keyText: String, ivText: String): String {
        val clean = hex.trim()
        if (!Regex("^[0-9a-fA-F]+$").matches(clean) || clean.length % 32 != 0) {
            throw RuntimeException("not AES-CBC hex")
        }
        val bytes = ByteArray(clean.length / 2)
        for (i in bytes.indices) {
            bytes[i] = clean.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        val keySpec = SecretKeySpec(keyText.toByteArray(Charsets.UTF_8), "AES")
        val ivSpec = IvParameterSpec(ivText.toByteArray(Charsets.UTF_8))
        cipher.init(Cipher.DECRYPT_MODE, keySpec, ivSpec)
        val plain = cipher.doFinal(bytes)
        return String(plain, Charsets.UTF_8)
    }

    private fun fromUpnShare(embedUrl: String, language: String): StreamSource {
        val id = embedUrl.substringAfter("#", "").removePrefix("/")
        val origin = Regex("""^https?://[^/#?]+""").find(embedUrl)?.value
        if (id.isEmpty() || origin.isNullOrEmpty()) {
            throw RuntimeException("upnshare: bad embed url")
        }
        val headers = mapOf("Referer" to "$origin/", "User-Agent" to HttpClient.BROWSER_UA)
        val api = "$origin/api/v1/video?id=${URLEncoder.encode(id, "UTF-8")}&w=1920&h=1080&r=${URLEncoder.encode("$BASE/", "UTF-8")}"
        val res = HttpClient.get(api, headers = headers)
        if (!res.isOk) throw RuntimeException("upnshare api HTTP ${res.status}")
        val info = JSONObject(aesCbcDecryptHex(res.body, UPN_KEY, UPN_IV))
        val candidates = listOf(info.optString("cfNative", ""), info.optString("source", ""))
            .filter { it.isNotEmpty() }
            .map { resolveUrl("$origin/", it) }
        if (candidates.isEmpty()) throw RuntimeException("upnshare: no playlist in reply")
        var lastErr: Exception? = null
        for (url in candidates) {
            try {
                checkHls(url, headers)
                return StreamSource(
                    url = url,
                    mimeType = "application/vnd.apple.mpegurl",
                    headers = headers,
                    serverName = "UPNShare",
                    language = language
                )
            } catch (e: Exception) {
                lastErr = e
            }
        }
        throw lastErr ?: RuntimeException("upnshare: no playable link")
    }
}
