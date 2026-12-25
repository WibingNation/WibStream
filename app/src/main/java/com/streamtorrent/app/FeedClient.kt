package com.streamtorrent.app

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.StringReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class FeedSource(
    val id: String,
    val name: String,
    /** Use {query} where the search term belongs, e.g. https://example.com/rss?q={query} */
    val urlTemplate: String,
    val isJson: Boolean = false
)

data class SearchResultItem(
    val title: String,
    val magnetUri: String,
    val sizeText: String = "",
    val sourceName: String = ""
)

object FeedClient {

    suspend fun search(source: FeedSource, query: String): List<SearchResultItem> =
        withContext(Dispatchers.IO) {
            val encoded = URLEncoder.encode(query.trim(), "UTF-8")
            val finalUrl = source.urlTemplate.replace("{query}", encoded)
            val body = httpGet(finalUrl) ?: return@withContext emptyList()

            return@withContext if (source.isJson) {
                parseJson(body, source.name)
            } else {
                parseRss(body, source.name)
            }
        }

    private fun httpGet(urlString: String): String? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
                connectTimeout = 8000
                readTimeout = 8000
                requestMethod = "GET"
                setRequestProperty("User-Agent", "WibStream/1.0")
            }
            if (conn.responseCode in 200..299) {
                conn.inputStream.bufferedReader().use { it.readText() }
            } else null
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    /** Parses standard RSS/Atom items that include <title> and a magnet link in <link>, <enclosure>, or <description>. */
    private fun parseRss(xml: String, sourceName: String): List<SearchResultItem> {
        val results = mutableListOf<SearchResultItem>()
        try {
            val parser = XmlPullParserFactory.newInstance().newPullParser()
            parser.setInput(StringReader(xml))

            var inItem = false
            var title = ""
            var magnet = ""
            var sizeText = ""
            var tag = ""

            var event = parser.eventType
            while (event != XmlPullParser.END_DOCUMENT) {
                when (event) {
                    XmlPullParser.START_TAG -> {
                        tag = parser.name.lowercase()
                        if (tag == "item" || tag == "entry") {
                            inItem = true
                            title = ""
                            magnet = ""
                            sizeText = ""
                        } else if (inItem && tag == "enclosure") {
                            val urlAttr = parser.getAttributeValue(null, "url").orEmpty()
                            if (urlAttr.startsWith("magnet:?")) magnet = urlAttr
                        }
                    }
                    XmlPullParser.TEXT -> if (inItem) {
                        val text = parser.text.orEmpty().trim()
                        if (text.isNotEmpty()) {
                            when (tag) {
                                "title" -> if (title.isEmpty()) title = text
                                "link" -> if (text.startsWith("magnet:?")) magnet = text
                                "size" -> sizeText = text
                                "description" -> if (magnet.isEmpty()) {
                                    Regex("magnet:\\?[^\"'\\s<]+").find(text)?.value?.let {
                                        magnet = it.replace("&amp;", "&")
                                    }
                                }
                            }
                        }
                    }
                    XmlPullParser.END_TAG -> {
                        val endTag = parser.name.lowercase()
                        if ((endTag == "item" || endTag == "entry") && inItem) {
                            if (title.isNotEmpty() && magnet.startsWith("magnet:?")) {
                                results.add(
                                    SearchResultItem(
                                        title = title,
                                        magnetUri = magnet,
                                        sizeText = sizeText,
                                        sourceName = sourceName
                                    )
                                )
                            }
                            inItem = false
                        }
                        tag = ""
                    }
                }
                event = parser.next()
            }
        } catch (_: Exception) {
            // Return whatever parsed cleanly
        }
        return results
    }

    /** Parses a generic JSON object with a "results" or "items" array containing "title" and "magnet". */
    private fun parseJson(json: String, sourceName: String): List<SearchResultItem> {
        val results = mutableListOf<SearchResultItem>()
        try {
            val root = JSONObject(json)
            val arr = root.optJSONArray("results") ?: root.optJSONArray("items") ?: return emptyList()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val title = obj.optString("title").ifBlank { obj.optString("name") }
                val magnet = obj.optString("magnet").ifBlank { obj.optString("magnetUri") }
                val size = obj.optString("size")
                if (title.isNotEmpty() && magnet.startsWith("magnet:?")) {
                    results.add(SearchResultItem(title, magnet, size, sourceName))
                }
            }
        } catch (_: Exception) {
            // Ignore malformed JSON
        }
        return results
    }
}
