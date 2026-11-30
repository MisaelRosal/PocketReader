package com.rosales.pocketreader.data.network

import android.content.Context
import android.util.Xml
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParser
import org.json.JSONArray
import org.json.JSONObject
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

object RssParser {

    /** Preferencias donde viven los artículos cacheados (offline-first). */
    private const val CACHE_PREFS = "news_cache"
    private const val CACHE_KEY = "articles"

    /** Descarga y parsea el feed RSS; devuelve una lista vacía si falla. */
    suspend fun fetchNews(feedUrl: String): List<NewsItem> = withContext(Dispatchers.IO) {
        val newsList = mutableListOf<NewsItem>()
        var connection: HttpURLConnection? = null
        try {
            val url = URL(feedUrl)
            connection = url.openConnection() as HttpURLConnection
            connection.requestMethod = "GET"
            connection.connectTimeout = 5000
            connection.readTimeout = 5000

            val inputStream: InputStream = connection.inputStream
            val parser: XmlPullParser = Xml.newPullParser()
            parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
            parser.setInput(inputStream, null)

            var eventType = parser.eventType
            var currentTitle = ""
            var currentLink = ""
            var currentImageUrl: String? = null
            var currentPubDate = ""
            var insideItem = false

            while (eventType != XmlPullParser.END_DOCUMENT) {
                when (eventType) {
                    XmlPullParser.START_TAG -> {
                        val name = parser.name
                        if (name.equals("item", ignoreCase = true)) {
                            insideItem = true
                            currentTitle = ""
                            currentLink = ""
                            currentImageUrl = null
                            currentPubDate = ""
                        } else if (insideItem) {
                            when (name.lowercase()) {
                                "title" -> currentTitle = parser.nextText()
                                "link" -> currentLink = parser.nextText()
                                "pubdate" -> currentPubDate = parser.nextText()
                                "enclosure" -> {
                                    val type = parser.getAttributeValue(null, "type")
                                    if (type != null && type.startsWith("image")) {
                                        currentImageUrl = parser.getAttributeValue(null, "url")
                                    }
                                }
                                "media:content" -> {
                                    val medium = parser.getAttributeValue(null, "medium")
                                    if (medium == "image") {
                                        currentImageUrl = parser.getAttributeValue(null, "url")
                                    }
                                }
                            }
                        }
                    }
                    XmlPullParser.END_TAG -> {
                        val name = parser.name
                        if (name.equals("item", ignoreCase = true) && insideItem) {
                            newsList.add(NewsItem(currentTitle.trim(), currentLink.trim(), currentImageUrl, currentPubDate.trim()))
                            insideItem = false
                        }
                    }
                }
                eventType = parser.next()
            }
        } catch (e: Exception) {
            e.printStackTrace()
        } finally {
            connection?.disconnect()
        }
        newsList
    }

    /** Guarda los artículos recién descargados en caché para abrir la app sin conexión. */
    fun cacheNews(context: Context, items: List<NewsItem>) {
        val array = JSONArray()
        items.forEach { item ->
            array.put(
                JSONObject()
                    .put("title", item.title)
                    .put("link", item.link)
                    .put("imageUrl", item.imageUrl ?: JSONObject.NULL)
                    .put("pubDate", item.pubDate)
            )
        }
        prefs(context).edit().putString(CACHE_KEY, array.toString()).apply()
    }

    /** Devuelve los artículos cacheados de la última carga; lista vacía si no hay caché. */
    fun loadCachedNews(context: Context): List<NewsItem> {
        val raw = prefs(context).getString(CACHE_KEY, null) ?: return emptyList()
        return try {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { i ->
                val obj = array.optJSONObject(i) ?: return@mapNotNull null
                val title = obj.optString("title")
                if (title.isEmpty()) return@mapNotNull null
                NewsItem(
                    title = title,
                    link = obj.optString("link"),
                    imageUrl = obj.optString("imageUrl")
                        .takeIf { it.isNotEmpty() && it != "null" },
                    pubDate = obj.optString("pubDate")
                )
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    /** Preferencias con la caché de noticias. */
    private fun prefs(context: Context) =
        context.applicationContext
            .getSharedPreferences(CACHE_PREFS, Context.MODE_PRIVATE)
}
