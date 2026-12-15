package com.bluedeck.ui.car3d

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color as AColor
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.compose.animation.AnimatedContentScope
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.core.Transition
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import com.bluedeck.data.models.VehicleStatusData
import java.io.IOException

/** Where the photo sits inside the view, as fractions of its width and height. */
data class Car3DFrame(val x: Float, val y: Float, val w: Float, val h: Float)

/** What one screen wants from the shared 3D car. */
data class Car3DConfig(
    val view: String,             // "hero" or "top"
    val frame: Car3DFrame? = null,
    val photoMode: Boolean = false,
    val paint: Int? = null
)

/**
 * One WebView, shared by every screen that shows the 3D car, so moving between screens moves
 * the camera of the same car instead of loading a new one. The page and its files are packed in
 * assets/car3d and served from the appassets host; nothing is fetched from the network.
 */
object Car3DHost {
    private const val HOST = "appassets.androidplatform.net"
    private const val URL = "https://$HOST/assets/car3d/index.html?embed=1&model=car.glb&charger=charger.glb&cy=0.408&caz=-0.05&chs=1.25"

    private var web: WebView? = null
    private val main = Handler(Looper.getMainLooper())
    private val pending = mutableListOf<String>()
    private val owners = ArrayDeque<Owner>()

    /** True once the model has loaded. */
    var ready by mutableStateOf(false)
        private set

    /** True while the page has faded its canvas out because the top-down photo should show. */
    var photoShown by mutableStateOf(false)
        private set

    private var lastState: String? = null
    private var lastPhoto: androidx.compose.ui.graphics.ImageBitmap? = null
    private var photoJs: String? = null

    /** The top-down photo (paint and interior baked in) becomes a sheet inside the 3D scene. */
    suspend fun setPhoto(bmp: androidx.compose.ui.graphics.ImageBitmap?) {
        if (bmp == null || bmp === lastPhoto) return
        val js = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            val out = java.io.ByteArrayOutputStream()
            bmp.asAndroidBitmap().compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out)
            "car.setPhoto('data:image/png;base64," + android.util.Base64.encodeToString(out.toByteArray(), android.util.Base64.NO_WRAP) + "')"
        }
        lastPhoto = bmp
        photoJs = js
        eval(js)
    }

    internal class Owner(val container: FrameLayout) {
        var config: Car3DConfig = Car3DConfig("hero")
        var shown = true   // false while its screen is navigating away
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun webView(context: Context): WebView = web ?: WebView(context.applicationContext).also { w ->
        web = w
        w.setBackgroundColor(AColor.TRANSPARENT)
        w.isVerticalScrollBarEnabled = false
        w.isHorizontalScrollBarEnabled = false
        w.overScrollMode = WebView.OVER_SCROLL_NEVER
        w.isFocusable = false
        w.settings.apply {
            javaScriptEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            domStorageEnabled = false
            mediaPlaybackRequiresUserGesture = true
        }
        val assets = context.applicationContext.assets
        w.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, req: WebResourceRequest): WebResourceResponse? {
                val u = req.url
                // only our own files; anything else is refused rather than fetched
                if (u.host != HOST) return WebResourceResponse("text/plain", "utf-8", 403, "Forbidden", emptyMap(), null)
                val path = u.path?.removePrefix("/assets/") ?: return null
                if (path.contains("..")) return null
                return try {
                    WebResourceResponse(mime(path), if (mime(path).startsWith("text") || path.endsWith(".js")) "utf-8" else null, assets.open(path))
                } catch (e: IOException) {
                    WebResourceResponse("text/plain", "utf-8", 404, "Not Found", emptyMap(), null)
                }
            }

            override fun shouldOverrideUrlLoading(view: WebView, req: WebResourceRequest) = true

            // The renderer can be killed under memory pressure; unhandled, that takes the app down.
            // Drop this WebView and build a fresh one for whichever screen is showing the car.
            override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail?): Boolean {
                (view.parent as? ViewGroup)?.removeView(view)
                view.destroy()
                if (web === view) web = null
                ready = false
                photoShown = false
                pending.clear()
                owners.lastOrNull()?.let { moveTo(it, view.context, animate = false) }
                lastState?.let { eval(it) }   // queued until the new page is ready
                photoJs?.let { eval(it) }
                return true
            }
        }
        w.addJavascriptInterface(Bridge(), "Car3DBridge")
        w.loadUrl(URL)
    }

    private fun mime(path: String) = when (path.substringAfterLast('.').lowercase()) {
        "html" -> "text/html"
        "js", "mjs" -> "text/javascript"
        "json" -> "application/json"
        "glb" -> "model/gltf-binary"
        "png" -> "image/png"
        "webp" -> "image/webp"
        else -> "application/octet-stream"
    }

    private class Bridge {
        @JavascriptInterface fun ready() = main.post {
            ready = true
            pending.forEach { eval(it, force = true) }
            pending.clear()
        }.let { }

        @JavascriptInterface fun photo(on: Boolean) = main.post { photoShown = on }.let { }
    }

    private fun eval(js: String, force: Boolean = false) {
        val w = web ?: return
        if (!ready && !force) { pending += js; return }
        w.evaluateJavascript("window.car&&($js)", null)
    }

    // ---- ownership: the most recently shown screen holds the WebView ----

    internal fun attach(owner: Owner, context: Context) {
        owners.remove(owner)
        owners.addLast(owner)
        moveTo(owner, context, animate = true)
    }

    /** Screens fade the car with their own enter/exit, so it never sits on top of another screen. */
    internal fun setShown(owner: Owner, shown: Boolean) {
        if (owner.shown == shown) return
        owner.shown = shown
        if (owners.lastOrNull() === owner) fade(shown)
    }

    private fun fade(inOut: Boolean) {
        val w = web ?: return
        w.animate().cancel()
        w.animate().alpha(if (inOut) 1f else 0f).setDuration(if (inOut) 450L else 220L).start()
    }

    internal fun detach(owner: Owner, context: Context) {
        val wasTop = owners.lastOrNull() === owner
        owners.remove(owner)
        val w = web ?: return
        if (w.parent === owner.container) owner.container.removeView(w)
        if (wasTop) owners.lastOrNull()?.let { moveTo(it, context, animate = true) }
    }

    internal fun configure(owner: Owner, config: Car3DConfig) {
        val old = owner.config
        owner.config = config
        if (old == config || owners.lastOrNull() !== owner) return
        // send only what changed: a moving frame (Climate's sheet) must not restart the camera glide
        if (old.paint != config.paint) config.paint?.let { eval("car.setPaint('#%06x')".format(it and 0xFFFFFF)) }
        if (old.frame != config.frame) eval(frameJs(config.frame))
        if (old.photoMode != config.photoMode) eval("car.setPhotoMode(${config.photoMode})")
        if (old.view != config.view) eval("car.setView('${config.view}',true)")
    }

    private fun frameJs(f: Car3DFrame?) = if (f == null) "car.setFrame(null)" else "car.setFrame({x:${f.x},y:${f.y},w:${f.w},h:${f.h}})"

    private fun moveTo(owner: Owner, context: Context, animate: Boolean) {
        val w = webView(context)
        (w.parent as? ViewGroup)?.takeIf { it !== owner.container }?.removeView(w)
        if (w.parent == null) {
            owner.container.addView(w, FrameLayout.LayoutParams(-1, -1))
            // arrive invisible, then fade in with the screen (or stay hidden if it is already leaving)
            w.animate().cancel()
            w.alpha = 0f
            if (owner.shown) fade(true)
        }
        apply(owner.config, animate)
    }

    private fun apply(c: Car3DConfig, animate: Boolean) {
        c.paint?.let { eval("car.setPaint('#%06x')".format(it and 0xFFFFFF)) }
        eval(frameJs(c.frame))
        eval("car.setPhotoMode(${c.photoMode})")
        eval("car.setView('${c.view}',$animate)")
    }

    /** Doors, trunk, handles and lights follow the car's reported status. */
    fun setStatus(status: VehicleStatusData?) {
        status ?: return
        val d = status.doorOpenStatus
        fun b(v: Int?) = if (v == 1) 1 else 0
        val ev = status.evStatus
        val plugged = ev != null && ev.batteryPlugin != 0
        val charging = ev != null && (ev.batteryCharge || (ev.chargingPowerKw ?: 0.0) > 0.0)
        val js = "car.setState({unlocked:${!status.doorsLocked}," +
            "doors:{FL:${b(d?.frontLeft)},FR:${b(d?.frontRight)},RL:${b(d?.backLeft)},RR:${b(d?.backRight)}}," +
            "trunk:${if (status.trunkOpenStatus) 1 else 0}," +
            "plugged:${if (plugged) 1 else 0},charging:${if (charging) 1 else 0},soc:${ev?.batteryStatus ?: 0}})"
        if (js == lastState) return
        lastState = js
        eval(js)
    }
}

/**
 * The shared 3D car, placed here. Touches pass through to whatever is under or around it
 * (scrolling, the paint chooser's long-press); the car itself is not draggable in the app.
 */
@Composable
fun Car3DView(config: Car3DConfig, status: VehicleStatusData?, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val owner = remember {
        Car3DHost.Owner(object : FrameLayout(context) {
            override fun onInterceptTouchEvent(ev: MotionEvent) = true
            @SuppressLint("ClickableViewAccessibility")
            override fun onTouchEvent(event: MotionEvent) = false
        }.apply { importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS })
    }
    // Only the screen on top of the back stack holds the car. While a back swipe is being dragged the
    // screen underneath is drawn as a preview, but it is not on top until the swipe is let go, so the
    // car stays where it is; a cancelled swipe changes nothing.
    val isTop = LocalCarIsTop.current
    if (isTop) {
        DisposableEffect(owner) {
            owner.config = config
            Car3DHost.attach(owner, context)
            onDispose { Car3DHost.detach(owner, context) }
        }
    }
    LaunchedEffect(config) { Car3DHost.configure(owner, config) }
    LaunchedEffect(isTop) { Car3DHost.setShown(owner, isTop) }
    LaunchedEffect(status) { Car3DHost.setStatus(status) }
    AndroidView(factory = { owner.container }, modifier = modifier)
}

/** The enter/exit transition of the screen being composed, so the car can fade with it. */
val LocalCarTransition = staticCompositionLocalOf<Transition<EnterExitState>?> { null }

/** Whether the screen being composed is the top of the back stack (false for a back-swipe preview). */
val LocalCarIsTop = staticCompositionLocalOf { true }

/** The nav controller whose back stack decides which screen holds the car. */
val LocalCarNav = staticCompositionLocalOf<androidx.navigation.NavController?> { null }

/** composable() that also tells the 3D car when its screen is entering or leaving, and whether it is on top. */
fun NavGraphBuilder.carComposable(
    route: String,
    content: @Composable AnimatedContentScope.(NavBackStackEntry) -> Unit
) = composable(route) { entry ->
    val nav = LocalCarNav.current
    val top = nav?.currentBackStackEntryAsState()?.value
    val isTop = top == null || top.id == entry.id
    CompositionLocalProvider(LocalCarTransition provides transition, LocalCarIsTop provides isTop) { content(entry) }
}
