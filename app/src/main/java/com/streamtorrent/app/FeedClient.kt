package com.streamtorrent.app

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.StringReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlin.math.roundToLong

data class FeedSource(
    val id: String,
    val name: String,
    val urlTemplate: String
)

data class SearchResultItem(
    val title: String,
    val magnetUri: String,
    val sizeText: String = "",
    val seeders: String = "",
    val sourceName: String = ""
)

object FeedClient {

    fun buildJackettUrl(host: String, apiKey: String): String {
        val cleanHost = host.trim()
            .removePrefix("http://")
            .removePrefix("https://")
            .trimEnd('/')
        val base = if (cleanHost.isEmpty()) "127.0.0.1:9117" else cleanHost
        val key = URLEncoder.encode(apiKey.trim(), "UTF-8")
        return "http://$base/api/v2.0/indexers/all/results/torznab/api?apikey=$key&t=search&q={query}"
    }

    val defaultSources = listOf(
        FeedSource(
            id = "jackett_all",
            name = "Jackett (All Indexers)",
            urlTemplate = buildJackettUrl("127.0.0.1:9117", "")
        ),
        FeedSource(
            id = "nyaa_en",
            name = "Nyaa (Anime EN)",
            urlTemplate = "https://nyaa.si/?page=rss&c=1_2&f=0&q={query}"
        ),
        FeedSource(
            id = "yts",
            name = "YTS (Movies)",
            urlTemplate = "https://yts.ag/api/v2/list_movies.json?query_term={query}"
        ),
        FeedSource(
            id = "tpb",
            name = "The Pirate Bay",
            urlTemplate = "https://apibay.org/q.php?q={query}"
        ),
        FeedSource(
            id = "nyaa_all",
            name = "Nyaa (All)",
            urlTemplate = "https://nyaa.si/?page=rss&f=0&q={query}"
        )
    )

    private val defaultTrackers = listOf(
        "udp://tracker.opentrackr.org:1337/announce",
        "udp://open.stealth.si:80/announce",
        "udp://tracker.torrent.eu.org:451/announce",
        "udp://exodus.desync.com:6969/announce"
    ).joinToString("") { "&tr=" + URLEncoder.encode(it, "UTF-8") }

    suspend fun search(source: FeedSource, query: String): Result<List<SearchResultItem>> =
        withContext(Dispatchers.IO) {
            try {
                val encoded = URLEncoder.encode(query.trim(), "UTF-8")
                val finalUrl = source.urlTemplate.replace("{query}", encoded)
                val body = httpGet(finalUrl)
                    ?: return@withContext Result.failure(
                        Exception("Could not reach ${source.name}. Check connection or host/API key.")
                    )

                val results = when (source.id) {
                    "yts" -> parseYtsJson(body, source.name)
                    "tpb" -> parseTpbJson(body, source.name)
                    else -> parseFeedXml(body, source.name)
                }
                Result.success(results)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    private fun httpGet(urlString: String): String? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
                connectTimeout = 10_000
                readTimeout = 10_000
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

    private fun formatBytes(bytes: Long): String {
        if (bytes <= 0L) return ""
        val mb = bytes / (1024.0 * 1024.0)
        return if (mb >= 1024.0) {
            val gb = (mb / 1024.0 * 100.0).roundToLong() / 100.0
            "$gb GB"
        } else {
            val rounded = (mb * 10.0).roundToLong() / 10.0
            "$rounded MB"
        }
    }

    private fun parseYtsJson(json: String, sourceName: String): List<SearchResultItem> {
        val results = mutableListOf<SearchResultItem>()
        val root = JSONObject(json)
        val data = root.optJSONObject("data") ?: return results
        val movies = data.optJSONArray("movies") ?: return results

        for (i in 0 until movies.length()) {
            val movie = movies.optJSONObject(i) ?: continue
            val movieTitle = movie.optString("title_long").ifBlank { movie.optString("title") }
            val torrents = movie.optJSONArray("torrents") ?: continue

            for (j in 0 until torrents.length()) {
                val t = torrents.optJSONObject(j) ?: continue
                val hash = t.optString("hash")
                if (hash.isBlank()) continue
                val quality = t.optString("quality")
                val type = t.optString("type")
                val label = listOf(quality, type).filter { it.isNotBlank() }.joinToString(" ")
                val fullTitle = if (label.isNotBlank()) "$movieTitle [$label]" else movieTitle
                val dn = URLEncoder.encode(fullTitle, "UTF-8")
                val magnet = "magnet:?xt=urn:btih:$hash&dn=$dn$defaultTrackers"

                results.add(
                    SearchResultItem(
                        title = fullTitle,
                        magnetUri = magnet,
                        sizeText = t.optString("size"),
                        seeders = t.optInt("seeds", 0).toString(),
                        sourceName = sourceName
                    )
                )
            }
        }
        return results
    }

    private fun parseTpbJson(json: String, sourceName: String): List<SearchResultItem> {
        val results = mutableListOf<SearchResultItem>()
        val array = JSONArray(json)
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val name = obj.optString("name")
            val hash = obj.optString("info_hash")
            if (name.isBlank() || hash.isBlank() || name == "No results returned") continue

            val sizeBytes = obj.optString("size").toLongOrNull() ?: 0L
            val seeders = obj.optString("seeders")
            val dn = URLEncoder.encode(name, "UTF-8")
            val magnet = "magnet:?xt=urn:btih:$hash&dn=$dn$defaultTrackers"

            results.add(
                SearchResultItem(
                    title = name,
                    magnetUri = magnet,
                    sizeText = formatBytes(sizeBytes),
                    seeders = seeders,
                    sourceName = sourceName
                )
            )
        }
        return results
    }

    private fun parseFeedXml(xml: String, sourceName: String): List<SearchResultItem> {
        val results = mutableListOf<SearchResultItem>()
        val parser = XmlPullParserFactory.newInstance().apply {
            isNamespaceAware = false
        }.newPullParser()
        parser.setInput(StringReader(xml))

        var inItem = false
        var tag = ""
        var title = ""
        var link = ""
        var magnetAttr = ""
        var infoHash = ""
        var sizeText = ""
        var seeders = ""

        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> {
                    tag = parser.name.lowercase()
                    if (tag == "item") {
                        inItem = true
                        title = ""
                        link = ""
                        magnetAttr = ""
                        infoHash = ""
                        sizeText = ""
                        seeders = ""
                    } else if (inItem && tag.endsWith("attr")) {
                        val attrName = parser.getAttributeValue(null, "name")?.lowercase().orEmpty()
                        val attrVal = parser.getAttributeValue(null, "value").orEmpty().trim()
                        when (attrName) {
                            "seeders" -> if (attrVal.isNotEmpty()) seeders = attrVal
                            "magneturl" -> if (attrVal.startsWith("magnet:?")) magnetAttr = attrVal
                            "infohash" -> if (attrVal.isNotEmpty()) infoHash = attrVal
                            "size" -> if (sizeText.isEmpty()) {
                                attrVal.toLongOrNull()?.let { sizeText = formatBytes(it) }
                            }
                        }
                    } else if (inItem && tag == "enclosure") {
                        val encUrl = parser.getAttributeValue(null, "url").orEmpty()
                        if (encUrl.startsWith("magnet:?")) magnetAttr = encUrl
                        val encLen = parser.getAttributeValue(null, "length")?.toLongOrNull()
                        if (sizeText.isEmpty() && encLen != null) {
                            sizeText = formatBytes(encLen)
                        }
                    }
                }
                XmlPullParser.TEXT -> if (inItem) {
                    val text = parser.text.orEmpty().trim()
                    if (text.isNotEmpty()) {
                        when {
                            tag == "title" && title.isEmpty() -> title = text
                            tag == "link" && link.isEmpty() -> link = text
                            tag.endsWith("infohash") -> infoHash = text
                            tag.endsWith("size") -> {
                                sizeText = text.toLongOrNull()?.let { formatBytes(it) } ?: text
                            }
                            tag.endsWith("seeders") -> seeders = text
                        }
                    }
                }
                XmlPullParser.END_TAG -> {
                    val endTag = parser.name.lowercase()
                    if (endTag == "item" && inItem) {
                        val magnet = when {
                            magnetAttr.startsWith("magnet:?") -> magnetAttr
                            link.startsWith("magnet:?") -> link
                            infoHash.isNotEmpty() -> {
                                val dn = URLEncoder.encode(title, "UTF-8")
                                "magnet:?xt=urn:btih:$infoHash&dn=$dn$defaultTrackers"
                            }
                            else -> ""
                        }
                        if (title.isNotEmpty() && magnet.isNotEmpty()) {
                            results.add(
                                SearchResultItem(
                                    title = title,
                                    magnetUri = magnet,
                                    sizeText = sizeText,
                                    seeders = seeders,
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
        return results
    }
}
