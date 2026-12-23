package acr.browser.lightning.search.engine

import acr.browser.lightning.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import org.jsoup.Jsoup
import java.net.URLEncoder
import java.net.URLDecoder

class VideoSearch : BaseSearchEngine("file:///android_asset/lightning.png", "https://www.google.com/search?tbm=vid&q=", R.string.search_engine_video) {
    private data class Engine(val name: String, val url: (String) -> String)
    private data class Item(val title: String, val url: String, val image: String, val source: String)
    private val engines = listOf(
        Engine("YouTube") { "https://www.youtube.com/results?search_query=" + it },
        Engine("Google Videos") { "https://www.google.com/search?tbm=vid&q=" + it },
        Engine("Bing Videos") { "https://www.bing.com/videos/search?q=" + it },
        Engine("DuckDuckGo Videos") { "https://duckduckgo.com/?q=" + it + "&iax=videos&ia=videos" },
        Engine("Yahoo Videos") { "https://video.search.yahoo.com/search/video?p=" + it },
        Engine("Yandex Videos") { "https://yandex.com/video/search?text=" + it }
    )

    suspend fun searchAll(query: String): String {
        val q = URLEncoder.encode(query, "UTF-8")
        val groups = coroutineScope {
            engines.map { engine -> async(Dispatchers.IO) {
                runCatching { scrape(engine, engine.url(q)) }.getOrDefault(emptyList())
            } }.awaitAll()
        }
        val seen = HashSet<String>()
        val items = groups.flatten().filter { seen.add(canonical(it.url)) }
        return html(query, items)
    }

    private fun scrape(engine: Engine, url: String): List<Item> {
        val doc = Jsoup.connect(url)
            .userAgent("Mozilla/5.0 (Linux; Android 10) AppleWebKit/537.36 Chrome/131.0 Mobile Safari/537.36")
            .timeout(14000).maxBodySize(3000000).get()
        val selector = when (engine.name) {
            "YouTube" -> "a#video-title, a[href*='/watch?v=']"
            "Google Videos" -> "a:has(h3), a:has(img)"
            "Bing Videos" -> "a[href*='/videos/watch'], a:has(img)"
            else -> "a:has(img), a[href*='/video/'], a[href*='/watch']"
        }
        val result = LinkedHashMap<String, Item>()
        for (a in doc.select(selector)) {
            var link = a.absUrl("href").ifBlank { a.attr("href") }
            if (link.startsWith("//")) link = "https:" + link
            if (link.contains("google.com/url?")) {
                val target = link.substringAfter("?", "").split("&").firstOrNull { it.startsWith("q=") || it.startsWith("url=") }?.substringAfter("=")
                if (target != null) link = runCatching { URLDecoder.decode(target, "UTF-8") }.getOrDefault(link)
            }
            if (!link.startsWith("http")) continue
            val lower = link.lowercase()
            if (lower.contains("search?") || lower.contains("/results?") ||
                lower.contains("duckduckgo.com/?") || lower.contains("search.yahoo.com") ||
                lower.contains("yandex.com/video/search")) continue
            val img = a.selectFirst("img")
            val title = a.attr("title").ifBlank { a.text().ifBlank { img?.attr("alt").orEmpty() } }.trim()
            if (title.length < 4) continue
            val image = img?.let { it.absUrl("src").ifBlank { it.absUrl("data-src") } }.orEmpty()
            val key = canonical(link)
            if (key.isNotBlank()) result.putIfAbsent(key, Item(title.take(220), link, image, engine.name))
            if (result.size >= 30) break
        }
        return result.values.toList()
    }

    private fun canonical(url: String): String = runCatching {
        val uri = java.net.URI(url)
        (uri.host ?: "") + (uri.path ?: "") + (uri.rawQuery ?: "")
    }.getOrDefault(url).lowercase().trimEnd('/')

    private fun html(query: String, items: List<Item>): String {
        fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
            .replace("\"", "&quot;").replace("'", "&#39;")
        val cards = items.joinToString("") { item ->
            val thumb = if (item.image.isBlank()) "<div class='thumb'>VIDEO</div>" else "<img src='" + esc(item.image) + "'>"
            "<a class='item' href='" + esc(item.url) + "'>" + thumb +
                "<div><b>" + esc(item.title) + "</b><small>" + esc(item.source) + "</small></div></a>"
        }
        val empty = if (items.isEmpty()) "<p>لم يتم استخراج نتائج. قد تمنع بعض المحركات الطلب أو تكون غيّرت تصميم الصفحة.</p>" else ""
        return """<!doctype html><html lang="ar" dir="rtl"><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1"><title>نتائج الفيديو</title>
<style>body{margin:0;background:#101318;color:#f4f5f7;font-family:Arial}
header{padding:18px;background:#1c222b;position:sticky;top:0}h3{margin:0 0 8px}.q{color:#aeb9c8;font-size:14px}
main{padding:12px;max-width:850px;margin:auto}.item{display:flex;gap:12px;padding:10px;margin-bottom:10px;border-radius:12px;background:#1c222b;color:inherit;text-decoration:none;min-height:90px}
img,.thumb{width:132px;height:82px;object-fit:cover;border-radius:8px;background:#303844;flex-shrink:0}.thumb{display:grid;place-items:center;color:#aeb9c8}
.item div{display:flex;flex-direction:column;justify-content:center;gap:9px;min-width:0}b{font-size:14px;line-height:1.5}small{color:#8ebcff}</style>
<header><h3>نتائج الفيديو (${items.size})</h3><div class="q">${esc(query)}</div>
<div class="q">YouTube · Google Videos · Bing Videos · DuckDuckGo Videos · Yahoo Videos · Yandex Videos</div></header>
<main>${cards}${empty}</main></html>"""
    }
}
