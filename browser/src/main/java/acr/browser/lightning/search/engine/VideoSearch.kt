package acr.browser.lightning.search.engine

import acr.browser.lightning.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import org.jsoup.Jsoup
import java.net.URLDecoder
import java.net.URLEncoder

class VideoSearch : BaseSearchEngine(
    "file:///android_asset/lightning.png",
    "https://www.google.com/search?tbm=vid&q=",
    R.string.search_engine_video
) {
    private data class Engine(val name: String, val url: (String) -> String)
    private data class Item(val title: String, val url: String, val image: String, val source: String)
    private data class EngineResults(val name: String, val items: List<Item>, val failed: Boolean)

    private val engines = listOf(
        Engine("YouTube") { "https://www.youtube.com/results?search_query=" + it },
        Engine("Google Videos") { "https://www.google.com/search?tbm=vid&q=" + it },
        Engine("Bing Videos") { "https://www.bing.com/videos/search?q=" + it },
        Engine("DuckDuckGo Videos") { "https://duckduckgo.com/?q=" + it + "&iax=videos&ia=videos" },
        Engine("Yahoo Videos") { "https://video.search.yahoo.com/search/video?p=" + it },
        Engine("Yandex Videos") { "https://yandex.com/video/search?text=" + it }
    )

    suspend fun searchAll(query: String): String {
        val encodedQuery = URLEncoder.encode(query, "UTF-8")
        val groups = coroutineScope {
            engines.map { engine ->
                async(Dispatchers.IO) {
                    runCatching {
                        EngineResults(engine.name, scrape(engine, engine.url(encodedQuery)), false)
                    }.getOrElse {
                        EngineResults(engine.name, emptyList(), true)
                    }
                }
            }.awaitAll()
        }

        val seen = HashSet<String>()
        val uniqueItems = groups.flatMap { it.items }.filter { seen.add(canonical(it.url)) }
        return html(query, groups, uniqueItems)
    }

    private fun scrape(engine: Engine, url: String): List<Item> {
        val document = Jsoup.connect(url)
            .userAgent("Mozilla/5.0 (Linux; Android 10) AppleWebKit/537.36 Chrome/131.0 Mobile Safari/537.36")
            .referrer("https://www.google.com/")
            .timeout(14000)
            .maxBodySize(3000000)
            .get()

        // Search pages use different markup (and often lazy-load thumbnails).
        // Keep provider-specific selectors, then include common video-card/link patterns.
        val selector = when (engine.name) {
            "YouTube" -> "a#video-title, a#thumbnail[href*='/watch'], ytd-video-renderer a[href*='/watch'], a[href*='/watch?v=']"
            "Google Videos" -> "a:has(h3), a:has(img), a[href*='youtube.com/watch'], a[href*='youtu.be/']"
            "Bing Videos" -> "a[href*='/videos/watch'], .mc_vtvc a, .mc_vtvc, a:has(img)"
            "Yahoo Videos" -> "a:has(img), a[href*='/video/'], a[href*='watch']"
            "Yandex Videos" -> "a:has(img), a[href*='/video/'], a[href*='watch']"
            else -> "a:has(img), a[href*='/video/'], a[href*='/watch']"
        }

        val results = LinkedHashMap<String, Item>()
        for (anchor in document.select(selector)) {
            val link = resolveDestination(anchor.absUrl("href").ifBlank { anchor.attr("href") })
            if (!link.startsWith("http")) continue

            val lowerLink = link.lowercase()
            if (isSearchOrNavigationLink(lowerLink)) continue

            val imageElement = anchor.selectFirst("img")
                ?: anchor.parent()?.selectFirst("img")
                ?: anchor.parent()?.parent()?.selectFirst("img")
            val title = anchor.attr("title")
                .ifBlank { anchor.attr("aria-label") }
                .ifBlank { anchor.text() }
                .ifBlank { imageElement?.attr("alt").orEmpty() }
                .ifBlank { anchor.parent()?.text().orEmpty() }
                .ifBlank { anchor.parent()?.parent()?.text().orEmpty() }
                .trim()
                .replace(Regex("\\s+"), " ")
            if (title.length < 4) continue

            val image = imageElement?.let { img ->
                img.absUrl("src")
                    .ifBlank { img.absUrl("data-src") }
                    .ifBlank { img.absUrl("data-lazy-src") }
                    .ifBlank { img.absUrl("data-thumb") }
                    .ifBlank { img.absUrl("data-original") }
                    .ifBlank { img.attr("srcset").substringBefore(" ").let { candidate ->
                        if (candidate.startsWith("//")) "https:$candidate" else candidate
                    } }
            }.orEmpty()

            val key = canonical(link)
            if (key.isNotBlank()) {
                results.putIfAbsent(key, Item(title.take(220), link, image, engine.name))
            }
            // Collect a larger set per provider before merging and de-duplicating.
            if (results.size >= 60) break
        }
        return results.values.toList()
    }

    private fun resolveDestination(rawLink: String): String {
        var link = rawLink.trim()
        if (link.startsWith("//")) link = "https:$link"
        if (link.contains("google.com/url?")) {
            val query = link.substringAfter("?", "")
            val destination = query.split("&")
                .firstOrNull { it.startsWith("q=") || it.startsWith("url=") }
                ?.substringAfter("=")
            if (destination != null) {
                link = runCatching { URLDecoder.decode(destination, "UTF-8") }.getOrDefault(link)
            }
        }
        return link
    }

    private fun isSearchOrNavigationLink(url: String): Boolean =
        url.contains("google.com/search?") ||
            url.contains("bing.com/videos/search?") ||
            url.contains("duckduckgo.com/?") ||
            url.contains("search.yahoo.com") ||
            url.contains("yandex.com/video/search") ||
            url.contains("youtube.com/results?") ||
            url.contains("/results?")

    private fun canonical(url: String): String = runCatching {
        val uri = java.net.URI(url)
        (uri.host ?: "") + (uri.path ?: "") + (uri.rawQuery ?: "")
    }.getOrDefault(url).lowercase().trimEnd('/')

    private fun html(query: String, groups: List<EngineResults>, items: List<Item>): String {
        fun escape(value: String) = value
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
            .replace("'", "&#39;")

        val cards = items.joinToString("") { item ->
            val thumbnail = if (item.image.isBlank()) {
                "<div class='thumb'>VIDEO</div>"
            } else {
                "<img src='" + escape(item.image) + "'>"
            }
            "<a class='item' href='" + escape(item.url) + "'>" + thumbnail +
                "<div><b>" + escape(item.title) + "</b><small>" +
                escape(item.source) + "</small></div></a>"
        }

        val sourceStatuses = groups.joinToString("") { group ->
            val status = when {
                group.failed -> "تعذّر الاتصال"
                group.items.isEmpty() -> "0 نتيجة"
                else -> group.items.size.toString() + " نتيجة"
            }
            "<span class='source'>" + escape(group.name) + ": " + status + "</span>"
        }
        val emptyMessage = if (items.isEmpty()) {
            "<p class='empty'>لم يتم العثور على نتائج قابلة للاستخراج. قد تمنع بعض المحركات الطلبات الآلية أو تغيّر تصميم صفحة البحث.</p>"
        } else {
            ""
        }

        return """<!doctype html><html lang="ar" dir="rtl"><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1"><title>نتائج الفيديو</title>
<style>
body{margin:0;background:#101318;color:#f4f5f7;font-family:Arial}
header{padding:18px;background:#1c222b;position:sticky;top:0}
h3{margin:0 0 8px}.q{color:#aeb9c8;font-size:14px}
.sources{display:flex;flex-wrap:wrap;gap:7px;margin-top:12px}
.source{font-size:12px;color:#b9d5ff;background:#303844;padding:5px 8px;border-radius:7px}
main{padding:12px;max-width:850px;margin:auto}
.item{display:flex;gap:12px;padding:10px;margin-bottom:10px;border-radius:12px;background:#1c222b;color:inherit;text-decoration:none;min-height:90px}
img,.thumb{width:132px;height:82px;object-fit:cover;border-radius:8px;background:#303844;flex-shrink:0}
.thumb{display:grid;place-items:center;color:#aeb9c8}
.item div{display:flex;flex-direction:column;justify-content:center;gap:9px;min-width:0}
b{font-size:14px;line-height:1.5}small{color:#8ebcff}.empty{line-height:1.8;color:#c5ccd6}
</style>
<header><h3>نتائج الفيديو (${items.size})</h3><div class="q">${escape(query)}</div>
<div class="sources">${sourceStatuses}</div></header>
<main>${cards}${emptyMessage}</main></html>"""
    }
}
