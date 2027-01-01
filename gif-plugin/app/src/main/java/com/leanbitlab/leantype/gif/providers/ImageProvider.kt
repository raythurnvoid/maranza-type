package com.leanbitlab.leantype.gif.providers

import com.leanbitlab.leantype.gif.Contract
import com.leanbitlab.leantype.gif.GifItem
import com.leanbitlab.leantype.gif.ProviderInfo
import com.leanbitlab.leantype.gif.net.Downloader
import com.leanbitlab.leantype.gif.net.UrlFilter
import com.leanbitlab.leantype.gif.storage.ThumbRegistry
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException

class ImageProvider(private val registry: ThumbRegistry) : GifProvider {
    private val search = ImageSearch { url ->
        Downloader.get(url, timeoutMs = 2_500).use { response ->
            if (!response.isSuccessful) throw IOException()
            response.body?.string() ?: throw IOException()
        }
    }

    override val info = ProviderInfo(
        // Keep the ID so older keyboards and saved images can still fetch their files.
        id = "commons",
        displayName = "Sources",
        kinds = Contract.KINDS_IMAGE,
        capabilities = Contract.CAP_SEARCH,
        credentialFields = emptyList(),
        configured = true,
        needsNetwork = true,
        attribution = "Wikimedia Commons, Wikipedia, WordPress, TVmaze, Memegen"
    )

    override suspend fun search(query: String, offset: String?, kind: Int): ProviderResult {
        if (kind != Contract.KIND_IMAGE || query.isBlank()) return trending(offset, kind)
        val deadline = ThumbPrefetcher.pageDeadline()
        val networkError = ProviderResult.Error(Contract.ERR_NETWORK, "Image search unavailable")
        val page = search.page(query.trim(), offset) ?: return networkError
        val items = page.loadPreviews(info.id) { preview ->
            ThumbPrefetcher.prefetchAndRegister(registry, info.id, preview, deadline)
        }
        if (items.isEmpty() && page.images.isNotEmpty()) return networkError
        return ProviderResult.Success(items, page.next)
    }

    override suspend fun trending(offset: String?, kind: Int) = ProviderResult.Success(emptyList(), null)

    override suspend fun resolveFullMediaUrl(item: GifItem): String? = item.extra
}

internal data class ImageHit(
    val id: String, val title: String, val preview: String, val full: String, val width: Int, val height: Int
)

internal data class ImagePage(val images: List<ImageHit>, val next: String? = null) {
    suspend fun loadPreviews(provider: String, fetch: suspend (String) -> String?) = coroutineScope {
        images.map { image ->
            async {
                if (UrlFilter.validateUrl(image.full) == null) return@async null
                // Include time queued behind other previews in the limit for extra sources.
                val uri = if (image.id.startsWith("commons_")) fetch(image.preview)
                    else withTimeoutOrNull(2_500) { fetch(image.preview) }
                GifItem(image.id, provider, Contract.KIND_IMAGE, uri ?: return@async null, image.width, image.height,
                    isPack = false, attribution = image.title, extra = image.full)
            }
        }.awaitAll().filterNotNull()
    }
}

internal class ImageSearch(private val read: suspend (HttpUrl) -> String) {
    @Volatile private var templates: JSONArray? = null

    suspend fun page(query: String, offset: String?): ImagePage? = coroutineScope {
        fun source(block: suspend () -> ImagePage) = async {
            try {
                block()
            } catch (_: IOException) {
                null
            } catch (_: JSONException) {
                null
            }
        }

        val words = query.split(Regex("\\s+"))
        val commons = source {
            val terms = words.joinToString(" ") { "intitle:$it" }
            val url = wikiSearch("commons.wikimedia.org")
                .addQueryParameter("gsrnamespace", "6")
                .addQueryParameter("gsrlimit", "20")
                .addQueryParameter("prop", "imageinfo")
                .addQueryParameter("iiprop", "url|mime|size")
                .addQueryParameter("iiurlwidth", "330")
                .addQueryParameter("gsrsearch", "$terms filetype:bitmap")
                .addQueryParameter("gsroffset", offset.orEmpty().ifEmpty { "0" }).build()
            val json = JSONObject(read(url))
            if (json.has("error")) throw IOException()
            ImagePage(commonsImages(json), json.optJSONObject("continue")?.optString("gsroffset"))
        }
        if (!offset.isNullOrEmpty()) return@coroutineScope commons.await()

        val topic = query.replace(Regex("(?i)\\s+memes?$"), "")
        val extras = listOf(
            source { ImagePage(memes(topic, topic != query)) },
            source { ImagePage(photos(query, words)) },
            source { ImagePage(articles(query, topic)) },
            source { ImagePage(shows(query)) }
        )
        val main = commons.await()
        // Give slow sources more time when the main search found nothing.
        if (!main?.images.isNullOrEmpty() && withTimeoutOrNull(800) { extras.awaitAll() } == null) {
            extras.filterNot { it.isCompleted }.forEach { it.cancel() }
        }
        val groups = listOfNotNull(main) + extras.filterNot { it.isCancelled }.awaitAll().filterNotNull()
        val images = buildList {
            for (i in 0 until (groups.maxOfOrNull { it.images.size } ?: 0)) {
                for (group in groups) group.images.getOrNull(i)?.let { add(it) }
            }
        }.distinctBy { it.preview.substringBefore('?') }
        if (images.isEmpty() && main == null) return@coroutineScope null
        ImagePage(images, main?.next)
    }

    private fun wikiSearch(host: String) =
        "https://$host/w/api.php?action=query&format=json&formatversion=2&generator=search".toHttpUrl().newBuilder()

    private suspend fun memes(topic: String, explicitlyRequested: Boolean): List<ImageHit> {
        // Search the small catalogue locally. Filtering on the server takes several seconds.
        val index = templates ?: JSONArray(read("https://api.memegen.link/templates".toHttpUrl())).also { templates = it }
        return index.objects().filter { template ->
            val name = template.optString("name")
            name.equals(topic, true) || (explicitlyRequested && name.contains(topic, true)) ||
                template.optJSONArray("keywords")?.let { tags ->
                    (0 until tags.length()).any { tags.optString(it).equals(topic, true) }
                } == true
        }.map { template ->
            val full = template.getString("blank")
            ImageHit("meme_${template.getString("id")}", "Memegen · ${template.getString("name")}",
                "$full?width=240&height=240", full, 240, 240)
        }
    }

    private suspend fun shows(query: String): List<ImageHit> {
        val url = "https://api.tvmaze.com/search/shows".toHttpUrl().newBuilder().addQueryParameter("q", query).build()
        return JSONArray(read(url)).objects().mapNotNull { result ->
            val show = result.optJSONObject("show") ?: return@mapNotNull null
            val title = show.optString("name")
            if (!title.equals(query, true) && !(' ' in query && title.contains(query, true))) return@mapNotNull null
            val image = show.optJSONObject("image") ?: return@mapNotNull null
            ImageHit("tvmaze_${show.getLong("id")}", "TVmaze · $title", image.getString("medium"),
                image.getString("original"), 210, 295)
        }
    }

    private suspend fun photos(query: String, words: List<String>): List<ImageHit> {
        val url = "https://wordpress.org/photos/wp-json/wp/v2/photos?_embed=wp:featuredmedia&_fields=id,content,_links,_embedded"
            .toHttpUrl().newBuilder().addQueryParameter("search", query).build()
        // The directory also returns substring matches like "intricate" for "cat".
        val terms = words.map { Regex("\\b${Regex.escape(it)}s?\\b", RegexOption.IGNORE_CASE) }
        return JSONArray(read(url)).objects().mapNotNull { photo ->
            val caption = photo.optJSONObject("content")?.optString("rendered") ?: return@mapNotNull null
            if (!terms.all { it.containsMatchIn(caption) }) return@mapNotNull null
            val sizes = photo.optJSONObject("_embedded")?.optJSONArray("wp:featuredmedia")?.optJSONObject(0)
                ?.optJSONObject("media_details")?.optJSONObject("sizes") ?: return@mapNotNull null
            val thumb = sizes.optJSONObject("medium") ?: return@mapNotNull null
            val full = sizes.optJSONObject("large") ?: return@mapNotNull null
            val id = photo.getLong("id")
            ImageHit("wp_$id", "WordPress · $id", thumb.getString("source_url"),
                full.getString("source_url"), thumb.getInt("width"), thumb.getInt("height"))
        }
    }

    private suspend fun articles(query: String, topic: String): List<ImageHit> {
        val url = wikiSearch("en.wikipedia.org")
            .addQueryParameter("gsrlimit", "10")
            .addQueryParameter("prop", "pageimages")
            .addQueryParameter("pilicense", "free")
            .addQueryParameter("piprop", "thumbnail|original")
            .addQueryParameter("pithumbsize", "330")
            .addQueryParameter("gsrsearch", query).build()
        val pages = JSONObject(read(url)).optJSONObject("query")?.optJSONArray("pages") ?: return emptyList()
        return pages.objects().sortedBy { it.optInt("index") }.mapNotNull { page ->
            val title = page.optString("title")
            if (!title.substringBefore(" (").equals(topic, true)) return@mapNotNull null
            val thumb = page.optJSONObject("thumbnail") ?: return@mapNotNull null
            val full = page.optJSONObject("original")?.optString("source") ?: return@mapNotNull null
            if (full.substringBefore('?').substringAfterLast('.').lowercase() !in listOf("jpg", "jpeg", "png")) return@mapNotNull null
            ImageHit("wiki_${page.getLong("pageid")}", "Wikipedia · $title", thumb.getString("source"), full,
                thumb.getInt("width"), thumb.getInt("height"))
        }
    }
}

private fun JSONArray.objects() = (0 until length()).mapNotNull { optJSONObject(it) }

internal fun commonsImages(json: JSONObject): List<ImageHit> {
    val pages = json.optJSONObject("query")?.optJSONArray("pages") ?: return emptyList()
    // The generator returns pages in page ID order. The index is the search rank.
    return pages.objects().sortedBy { it.optInt("index") }
        .mapNotNull { page ->
            val image = page.optJSONArray("imageinfo")?.optJSONObject(0) ?: return@mapNotNull null
            val mime = image.optString("mime")
            if (mime != "image/jpeg" && mime != "image/png") return@mapNotNull null
            val preview = image.optString("thumburl").ifEmpty { return@mapNotNull null }
            val full = image.optJSONObject("responsiveUrls")?.optString("2")?.takeIf { it.isNotEmpty() }
                ?: image.optString("url").ifEmpty { return@mapNotNull null }
            ImageHit("commons_${page.getLong("pageid")}", "Commons · " + page.optString("title").removePrefix("File:"),
                preview, full, image.optInt("thumbwidth"), image.optInt("thumbheight"))
        }
}
