package com.leanbitlab.leantype.gif.providers

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class CommonsProviderTest {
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
