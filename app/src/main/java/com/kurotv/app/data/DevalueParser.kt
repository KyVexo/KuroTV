package com.kurotv.app.data

import org.json.JSONArray
import org.json.JSONObject

/**
 * Port of SvelteKit devalue unflatten() from kino-plugin-animeav1.
 * Rebuilds a flattened `__data.json` data array into standard Map / List / primitive structures.
 */
object DevalueParser {

    fun parseLastDataNode(jsonText: String): Map<String, Any?> {
        val body = JSONObject(jsonText)
        val type = body.optString("type", "")
        if (type == "redirect" || type == "error") {
            throw AnimeAv1Exception("not_found", "SvelteKit $type")
        }
        val nodes = body.optJSONArray("nodes")
            ?: throw AnimeAv1Exception("unavailable", "Empty __data.json")
        var lastData: JSONArray? = null
        for (i in 0 until nodes.length()) {
            val node = nodes.optJSONObject(i) ?: continue
            if (node.optString("type") == "data") {
                val data = node.optJSONArray("data")
                if (data != null) lastData = data
            }
        }
        val flat = lastData ?: throw AnimeAv1Exception("unavailable", "No data node in __data.json")
        val root = unflatten(flat)
        @Suppress("UNCHECKED_CAST")
        return root as? Map<String, Any?> ?: emptyMap()
    }

    fun unflatten(flat: JSONArray): Any? {
        val cache = HashMap<Int, Any?>()

        fun resolve(index: Int): Any? {
            if (index < 0 || index >= flat.length()) return null
            if (cache.containsKey(index)) return cache[index]

            val raw = flat.opt(index)
            if (raw == null || raw === JSONObject.NULL) {
                cache[index] = null
                return null
            }

            if (raw is JSONArray) {
                // Typed sentinel such as ["Date", "..."] or ["Map", ...]
                if (raw.length() >= 1 && raw.opt(0) is String) {
                    val value = raw.opt(1)?.takeUnless { it === JSONObject.NULL }
                    cache[index] = value
                    return value
                }
                val out = ArrayList<Any?>(raw.length())
                cache[index] = out
                for (i in 0 until raw.length()) {
                    val elemIdx = raw.optInt(i, -1)
                    out.add(resolve(elemIdx))
                }
                return out
            }

            if (raw is JSONObject) {
                val out = LinkedHashMap<String, Any?>()
                cache[index] = out
                val keys = raw.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val vIdx = raw.optInt(k, -1)
                    out[k] = resolve(vIdx)
                }
                return out
            }

            cache[index] = raw
            return raw
        }

        return resolve(0)
    }
}

class AnimeAv1Exception(val code: String, message: String) : Exception(message)
