// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.gif

import android.content.Context
import android.os.Looper
import android.view.View
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.widget.TextView
import androidx.core.content.edit
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ApplicationProvider
import com.leanbitlab.leantype.gif.Contract
import com.leanbitlab.leantype.gif.GifItem
import com.leanbitlab.leantype.gif.IGifEngine
import com.leanbitlab.leantype.gif.ProviderInfo
import helium314.keyboard.latin.R
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.utils.prefs
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.lang.reflect.Proxy
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import kotlin.test.Test
import kotlin.test.assertEquals

/** The plugin answers on another thread, maybe after the panel was closed. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class GifPickerProviderTest {
    private val context = ContextThemeWrapper(ApplicationProvider.getApplicationContext<Context>(), R.style.platformActivityTheme)
    private val asked = CountDownLatch(1)
    private val answer = CountDownLatch(1)
    private val searches = LinkedBlockingQueue<List<Any>>()

    private fun field(target: Any, name: String) = target.javaClass.getDeclaredField(name).apply { isAccessible = true }

    @Test
    @Config(qualifiers = "560dpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun sourceLabelsFitNarrowPostersAndPackCountsSurviveReuse() {
        Settings.init(context)
        val picker = LayoutInflater.from(context).inflate(R.layout.gif_picker_view, null)
        val recycler = picker.findViewById<RecyclerView>(R.id.recycler)
        @Suppress("UNCHECKED_CAST")
        val adapter = recycler.adapter as RecyclerView.Adapter<RecyclerView.ViewHolder>
        val holder = adapter.createViewHolder(recycler, 0)
        val tile = holder.itemView
        val badge = tile.findViewById<TextView>(R.id.packCount)
        val poster = GifItem("tvmaze_2993", "commons", Contract.KIND_IMAGE,
            "content://${GifPluginManager.PLUGIN_PACKAGE}.thumbs/poster.jpg", 210, 295, false)
        fun bind(item: GifItem) {
            field(adapter, "items").set(adapter, listOf(item))
            adapter.onBindViewHolder(holder, 0)
            val lp = tile.layoutParams
            tile.measure(View.MeasureSpec.makeMeasureSpec(lp.width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(lp.height, View.MeasureSpec.EXACTLY))
            tile.layout(0, 0, lp.width, lp.height)
        }

        for (name in listOf("TVmaze", "WordPress", "Wikipedia", "Commons", "Memegen")) {
            bind(poster.copy(attribution = "$name · Poster"))
            assertEquals(179, tile.height * poster.width / poster.height)
            assertEquals(name, badge.text.toString())
            assertEquals(1, badge.lineCount, name)
            assertEquals(0, badge.layout.getEllipsisCount(0), name)
        }
        bind(poster.copy(kind = Contract.KIND_GIF, isPack = true, extra = "24"))
        assertEquals("24", badge.text.toString())
        assertEquals(tile.height, tile.width)
    }

    private fun loadingPicker(withImages: Boolean = false, saved: String = "klipy"): GifPickerView {
        context.prefs().edit(commit = true) { putString(Settings.PREF_GIF_PROVIDER, saved) }
        Settings.init(context)
        val picker = LayoutInflater.from(context).inflate(R.layout.gif_picker_view, null) as GifPickerView
        val manager = GifPluginManager.get(context)
        val provider = ProviderInfo("klipy", "Klipy", Contract.KINDS_GIF, 0, emptyList(), true, true, "")
        val images = ProviderInfo("commons", "Sources", Contract.KINDS_IMAGE, Contract.CAP_SEARCH, emptyList(), true, true, "Wikimedia Commons, TVmaze")
        val engine = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(IGifEngine::class.java)) { _, method, args ->
            if (method.name == "searchKind") searches.add(listOf(args[1], args[2], args[3]))
            if (method.name != "listProviders") return@newProxyInstance null
            asked.countDown()
            answer.await()
            if (withImages) listOf(images, provider) else listOf(provider)
        }
        field(manager, "currentContractVersion").set(manager, 2)
        field(manager, "engineRef").set(manager, engine)
        @Suppress("UNCHECKED_CAST")
        (field(manager, "_state").get(manager) as MutableStateFlow<GifPluginManager.State>).value = GifPluginManager.State.CONNECTED
        field(picker, "opened").set(picker, true)
        GifPickerView::class.java.getDeclaredMethod("reload", Boolean::class.java).apply { isAccessible = true }.invoke(picker, false)
        shadowOf(Looper.getMainLooper()).idle()
        asked.await()
        return picker
    }

    private fun provider(picker: GifPickerView): Any? {
        answer.countDown()
        repeat(10) {
            Thread.sleep(50)
            shadowOf(Looper.getMainLooper()).idle()
        }
        return field(picker, "activeProviderId").get(picker)
    }

    @Test fun `old plugin keeps GIFs without an image tab`() {
        val picker = loadingPicker()
        assertEquals("klipy", provider(picker))
        assertEquals(View.GONE, picker.findViewById<View>(R.id.tabImages).visibility)
    }

    @Test fun `image search and GIF search keep the same words`() {
        val picker = loadingPicker(withImages = true)
        assertEquals("klipy", provider(picker))
        val images = picker.findViewById<View>(R.id.tabImages)
        assertEquals(View.VISIBLE, images.visibility)
        picker.onHostText("red panda")
        images.performClick()
        shadowOf(Looper.getMainLooper()).idle()
        val badge = picker.findViewById<android.widget.TextView>(R.id.providerBadge)
        assertEquals("Sources", badge.text.toString())
        assertEquals(true, badge.isClickable)
        assertEquals(listOf("commons", Contract.KIND_IMAGE, "red panda"), searches.poll(3, java.util.concurrent.TimeUnit.SECONDS))
        picker.findViewById<View>(R.id.tabGifs).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(listOf("klipy", Contract.KIND_GIF, "red panda"), searches.poll(3, java.util.concurrent.TimeUnit.SECONDS))
        picker.close()
    }

    @Test fun `an image provider saved by an older keyboard does not disable GIFs`() {
        assertEquals("klipy", provider(loadingPicker(withImages = true, saved = "commons")))
    }

    @Test fun `leaving image search for disabled GIFs stops loading`() {
        val picker = loadingPicker(withImages = true, saved = "disabled")
        assertEquals("disabled", provider(picker))
        picker.onHostText("pizza")
        picker.findViewById<View>(R.id.tabImages).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        val progress = picker.findViewById<View>(R.id.progress)
        assertEquals(View.VISIBLE, progress.visibility)
        picker.findViewById<View>(R.id.tabGifs).performClick()
        assertEquals(View.GONE, progress.visibility)
        picker.close()
    }

    @Test fun `an answer after closing is not used`() {
        val picker = loadingPicker()
        picker.close()
        assertEquals("", provider(picker))
    }
}
