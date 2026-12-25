package com.streamtorrent.app

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.StringReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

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

    val defaultSources = listOf(
        FeedSource(
            id = "nyaa_en",
            name = "Nyaa (Anime EN)",
            urlTemplate = "https://nyaa.si/?page=rss&c=1_2&f=0&q={query}"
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
                val xml = httpGet(finalUrl)
                    ?: return@withContext Result.failure(Exception("Could not reach ${source.name}"))
                Result.success(parseNyaaRss(xml, source.name))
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

    private fun parseNyaaRss(xml: String, sourceName: String): List<SearchResultItem> {
        val results = mutableListOf<SearchResultItem>()
        val parser = XmlPullParserFactory.newInstance().apply {
            isNamespaceAware = false
        }.newPullParser()
        parser.setInput(StringReader(xml))

        var inItem = false
        var tag = ""
        var title = ""
        var link = ""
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
                        infoHash = ""
                        sizeText = ""
                        seeders = ""
                    }
                }
                XmlPullParser.TEXT -> if (inItem) {
                    val text = parser.text.orEmpty().trim()
                    if (text.isNotEmpty()) {
                        when {
                            tag == "title" && title.isEmpty() -> title = text
                            tag == "link" && link.isEmpty() -> link = text
                            tag.endsWith("infohash") -> infoHash = text
                            tag.endsWith("size") -> sizeText = text
                            tag.endsWith("seeders") -> seeders = text
                        }
                    }
                }
                XmlPullParser.END_TAG -> {
                    val endTag = parser.name.lowercase()
                    if (endTag == "item" && inItem) {
                        val magnet = when {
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
