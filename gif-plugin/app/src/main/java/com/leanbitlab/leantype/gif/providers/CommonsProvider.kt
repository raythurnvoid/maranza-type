package com.leanbitlab.leantype.gif.providers

import com.leanbitlab.leantype.gif.Contract
import com.leanbitlab.leantype.gif.GifItem
import com.leanbitlab.leantype.gif.ProviderInfo
import com.leanbitlab.leantype.gif.net.Downloader
import com.leanbitlab.leantype.gif.storage.ThumbRegistry
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONObject
import java.io.IOException

class CommonsProvider(private val registry: ThumbRegistry) : GifProvider {
    override val info = ProviderInfo(
        id = "commons",
        displayName = "Wikimedia Commons",
        kinds = Contract.KINDS_IMAGE,
        capabilities = Contract.CAP_SEARCH,
        credentialFields = emptyList(),
        configured = true,
        needsNetwork = true,
        attribution = "Wikimedia Commons"
    )

    override suspend fun search(query: String, offset: String?, kind: Int): ProviderResult {
        if (kind != Contract.KIND_IMAGE || query.isBlank()) return trending(offset, kind)
        val deadline = ThumbPrefetcher.pageDeadline()
        val terms = query.trim().split(Regex("\\s+")).joinToString(" ") { "intitle:$it" }
        val url = "https://commons.wikimedia.org/w/api.php".toHttpUrl().newBuilder()
            .addQueryParameter("action", "query")
            .addQueryParameter("format", "json")
            .addQueryParameter("formatversion", "2")
            .addQueryParameter("generator", "search")
            .addQueryParameter("gsrnamespace", "6")
            .addQueryParameter("gsrsearch", "$terms filetype:bitmap")
            .addQueryParameter("gsrlimit", "20")
            .addQueryParameter("gsroffset", offset.orEmpty().ifEmpty { "0" })
            .addQueryParameter("prop", "imageinfo")
            .addQueryParameter("iiprop", "url|mime|size")
            .addQueryParameter("iiurlwidth", "330")
            .build()
        val networkError = ProviderResult.Error(Contract.ERR_NETWORK, "Wikimedia Commons unavailable")
        val json = try {
            Downloader.get(url).use { response ->
                if (!response.isSuccessful) return networkError
                JSONObject(response.body?.string() ?: return networkError)
            }
        } catch (_: IOException) {
            return networkError
        } catch (_: org.json.JSONException) {
            return networkError
        }
        if (json.has("error")) return networkError
        val images = commonsImages(json)
        val items = coroutineScope {
            images.map { image ->
                async {
                    val uri = ThumbPrefetcher.prefetchAndRegister(registry, info.id, image.preview, deadline)
                        ?: return@async null
                    GifItem(image.id, info.id, Contract.KIND_IMAGE, uri, image.width, image.height,
                        isPack = false, attribution = image.title, extra = image.full)
                }
            }.awaitAll().filterNotNull()
        }
        if (items.isEmpty() && images.isNotEmpty()) return networkError
        return ProviderResult.Success(items, json.optJSONObject("continue")?.optString("gsroffset"))
    }

    override suspend fun trending(offset: String?, kind: Int) = ProviderResult.Success(emptyList(), null)

    override suspend fun resolveFullMediaUrl(item: GifItem): String? = item.extra
}

internal data class CommonsImage(
    val id: String, val title: String, val preview: String, val full: String, val width: Int, val height: Int
)

internal fun commonsImages(json: JSONObject): List<CommonsImage> {
    val pages = json.optJSONObject("query")?.optJSONArray("pages") ?: return emptyList()
    // The generator returns pages in page ID order. The index is the search rank.
    return (0 until pages.length()).mapNotNull { pages.optJSONObject(it) }
        .sortedBy { it.optInt("index") }.mapNotNull { page ->
            val image = page.optJSONArray("imageinfo")?.optJSONObject(0) ?: return@mapNotNull null
            val mime = image.optString("mime")
            if (mime != "image/jpeg" && mime != "image/png") return@mapNotNull null
            val preview = image.optString("thumburl").ifEmpty { return@mapNotNull null }
            val full = image.optJSONObject("responsiveUrls")?.optString("2")?.takeIf { it.isNotEmpty() }
                ?: image.optString("url").ifEmpty { return@mapNotNull null }
            CommonsImage("commons_${page.getLong("pageid")}", page.optString("title").removePrefix("File:"),
                preview, full, image.optInt("thumbwidth"), image.optInt("thumbheight"))
        }
}
