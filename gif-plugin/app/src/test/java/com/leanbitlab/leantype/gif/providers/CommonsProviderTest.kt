package com.leanbitlab.leantype.gif.providers

import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.IOException

class CommonsProviderTest {
    @Test
    fun findsTheShowPosterWhenCommonsIsDown() = runBlocking {
        val search = ImageSearch { url ->
            when (url.host) {
                "api.tvmaze.com" -> {
                    assertEquals("Stranger Things", url.queryParameter("q"))
                    """[{"show":{"id":2993,"name":"Stranger Things","image":{"medium":"poster.jpg","original":"full.jpg"}}},
                        {"show":{"id":14,"name":"Strange Things","image":{"medium":"other.jpg","original":"other.jpg"}}}]"""
                }
                "wordpress.org" -> "not JSON"
                else -> throw IOException()
            }
        }
        val images = search.page("Stranger Things", "")?.images
        assertEquals(listOf("tvmaze_2993"), images?.map { it.id })
        assertEquals("full.jpg", images?.single()?.full)
    }

    @Test
    fun matchesTemplatesLocallyAndKeepsTheOriginalImage() = runBlocking {
        var requests = 0
        val search = ImageSearch { url ->
            if (url.host != "api.memegen.link") throw IOException()
            assertNull(url.query)
            requests++
            """[{"id":"db","name":"Distracted Boyfriend","blank":"https://api.memegen.link/images/db.jpg"},
                {"id":"drake","name":"Drakeposting","keywords":["Drake"],"blank":"https://api.memegen.link/images/drake.jpg"}]"""
        }
        assertEquals("https://api.memegen.link/images/db.jpg", search.page("distracted boyfriend", null)?.images?.single()?.full)
        assertEquals("meme_drake", search.page("Drake meme", null)?.images?.single()?.id)
        assertEquals(1, requests)
    }

    @Test
    fun mixesRelevantPhotosOnceAndPagesOnlyCommons() = runBlocking {
        val hosts = mutableListOf<String>()
        val search = ImageSearch { url ->
            hosts.add(url.host)
            when (url.host) {
                "commons.wikimedia.org" -> """{"continue":{"gsroffset":20},"query":{"pages":[
                    {"pageid":1,"imageinfo":[{"mime":"image/jpeg","thumburl":"cat.jpg?utm_source=commons","url":"full.jpg"}]},
                    {"pageid":2,"imageinfo":[{"mime":"image/jpeg","thumburl":"kitten.jpg","url":"kitten2.jpg"}]}]}}"""
                "en.wikipedia.org" -> """{"query":{"pages":[
                    {"pageid":8,"title":"Cat","thumbnail":{"source":"cat.jpg?utm_source=en","width":330,"height":220},
                    "original":{"source":"original.jpg"}}]}}"""
                "wordpress.org" -> """[{"id":3,"content":{"rendered":"Tabby cat"},"_embedded":{"wp:featuredmedia":[
                    {"media_details":{"sizes":{"medium":{"source_url":"tabby.jpg","width":225,"height":300},
                    "large":{"source_url":"tabby2.jpg"}}}}]}},
                    {"id":4,"content":{"rendered":"Intricate pattern"},"_embedded":{"wp:featuredmedia":[
                    {"media_details":{"sizes":{"medium":{"source_url":"pattern.jpg","width":225,"height":300},
                    "large":{"source_url":"pattern2.jpg"}}}}]}}]"""
                else -> "[]"
            }
        }
        val page = search.page("cat", null)
        assertEquals(listOf("commons_1", "wp_3", "commons_2"), page?.images?.map { it.id })
        assertEquals("WordPress · 3", page?.images?.get(1)?.title)
        assertEquals("20", page?.next)
        hosts.clear()
        search.page("cat", page?.next)
        assertEquals(listOf("commons.wikimedia.org"), hosts)
    }

    @Test
    fun keepsReadyPhotosWhenAThumbnailHostStalls() = runBlocking {
        val stalled = List(10) { ImageHit("wp_$it", "Photo", "slow", "https://pd.w.org/$it.jpg", 225, 300) }
        val ready = ImageHit("commons_1", "Photo", "ready", "https://upload.wikimedia.org/cat.jpg", 330, 220)
        val items = withTimeout(5_000) {
            ImagePage(stalled + ready).loadPreviews("commons") { preview ->
                if (preview == "slow") awaitCancellation()
                "content://thumbs/cat.jpg"
            }
        }
        assertEquals("commons_1", items.single().id)
    }

    @Test
    fun stopsWaitingForAHungSourceWhenCommonsHasPhotos() = runBlocking {
        val search = ImageSearch { url ->
            if (url.host != "commons.wikimedia.org") awaitCancellation()
            """{"query":{"pages":[{"pageid":1,"imageinfo":[{"mime":"image/jpeg","thumburl":"cat.jpg","url":"full.jpg"}]}]}}"""
        }
        val page = withTimeout(3_000) { search.page("cat", null) }
        assertEquals("commons_1", page?.images?.single()?.id)
    }

    @Test
    fun keepsRankedStillsAndUsesTheLargerImageForInsertion() {
        val result = JSONObject("""
            {"query":{"pages":[
                {"pageid":12,"index":3,"title":"File:Pizza.png","imageinfo":[{
                    "mime":"image/png","thumburl":"small.png","url":"pizza.png"}]},
                {"pageid":16,"index":2,"imageinfo":[{
                    "mime":"image/gif","thumburl":"small.gif","url":"movie.gif"}]},
                {"pageid":19,"index":1,"title":"File:Pizza.jpg","imageinfo":[{
                    "mime":"image/jpeg","thumbwidth":330,"thumbheight":220,
                    "thumburl":"small.jpg","responsiveUrls":{"2":"large.jpg"},"url":"original.jpg"}]},
                {"pageid":25,"index":4,"imageinfo":[{"mime":"image/jpeg","url":"no-preview.jpg"}]}
            ]}}
        """)
        val images = commonsImages(result)
        assertEquals(listOf("commons_19", "commons_12"), images.map { it.id })
        assertEquals("small.jpg", images.first().preview)
        assertEquals(listOf("large.jpg", "pizza.png"), images.map { it.full })
    }
}
