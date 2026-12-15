package com.bluedeck.ui.car3d

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color as AColor
import android.os.Build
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

    internal class Owner(val container: FrameLayout, val key: String) {
        var config: Car3DConfig = Car3DConfig("hero")
        /** A still of the car, shown while this screen does not hold the live view (leaving, or a back-swipe preview). */
        val snap = android.widget.ImageView(container.context).apply {
            scaleType = android.widget.ImageView.ScaleType.FIT_XY
            visibility = android.view.View.GONE
            container.addView(this, FrameLayout.LayoutParams(-1, -1))
        }
    }

    /** Last still of the car per screen, so a screen shows its car even while it does not hold the live view. */
    private val snaps = LinkedHashMap<String, android.graphics.Bitmap>()

    /** What the page currently has, so re-attaching a screen never replays a camera move. */
    private var applied: Car3DConfig? = null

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
                applied = null
                relocate(animate = false)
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

    // ---- ownership: the screen on top of the back stack holds the WebView ----

    internal fun attach(owner: Owner) {
        owners.remove(owner)
        owners.addLast(owner)
        relocate(animate = true)
    }

    internal fun detach(owner: Owner) {
        owners.remove(owner)
        relocate(animate = true)
    }

    /** A screen that is not holding the live car shows its last still instead (or nothing, if it has none). */
    internal fun showSnap(owner: Owner) {
        val holds = web?.parent === owner.container
        val bmp = snaps[owner.key]
        if (!holds && bmp != null) { owner.snap.setImageBitmap(bmp); owner.snap.visibility = android.view.View.VISIBLE }
        else if (!holds) owner.snap.visibility = android.view.View.GONE
    }

    internal fun configure(owner: Owner, config: Car3DConfig) {
        owner.config = config
        if (owners.lastOrNull() === owner && web?.parent === owner.container) send(config, animate = true)
    }

    private var moving = false

    /**
     * Puts the live car in the top screen. If another screen has it, that screen first keeps a still of
     * it (so it fades out with its car in place), then the live view moves. The view arrives fully
     * visible and rides the new screen's own transition; the camera only moves if the view changed.
     */
    private fun relocate(animate: Boolean) {
        if (moving) return
        val target = owners.lastOrNull() ?: return
        val w = webView(target.container.context)
        val from = owners.firstOrNull { it.container === w.parent } ?: allOwners[w.parent]
        if (w.parent === target.container) { send(target.config, animate); return }
        val finish = {
            moving = false
            val t = owners.lastOrNull()
            if (t != null && w.parent !== t.container) {
                (w.parent as? ViewGroup)?.removeView(w)
                w.animate().cancel(); w.alpha = 1f
                t.container.addView(w, FrameLayout.LayoutParams(-1, -1))
                send(t.config, animate)
                // the still underneath stays a moment so there is no blank frame while the live view draws
                main.postDelayed({ if (w.parent === t.container) t.snap.visibility = android.view.View.GONE }, 120L)
            }
        }
        if (from != null && w.isAttachedToWindow && w.width > 0 && w.height > 0) {
            moving = true
            capture(w, from) { finish() }
        } else finish()
    }

    /** Every owner by its container, including ones no longer on top (for snapshots on the way out). */
    private val allOwners = java.util.WeakHashMap<Any, Owner>()
    internal fun register(owner: Owner) { allOwners[owner.container] = owner }

    private fun capture(w: WebView, owner: Owner, done: () -> Unit) {
        val activity = generateSequence(owner.container.context) { (it as? android.content.ContextWrapper)?.baseContext }
            .firstOrNull { it is android.app.Activity } as? android.app.Activity
        if (activity == null || Build.VERSION.SDK_INT < 26) { done(); return }
        val loc = IntArray(2).also { w.getLocationInWindow(it) }
        val bmp = android.graphics.Bitmap.createBitmap(w.width, w.height, android.graphics.Bitmap.Config.ARGB_8888)
        var called = false
        val once = { if (!called) { called = true; done() } }
        try {
            android.view.PixelCopy.request(activity.window,
                android.graphics.Rect(loc[0], loc[1], loc[0] + w.width, loc[1] + w.height), bmp, { r ->
                    if (r == android.view.PixelCopy.SUCCESS) {
                        snaps.remove(owner.key); snaps[owner.key] = bmp
                        while (snaps.size > 6) snaps.remove(snaps.keys.first())
                        owner.snap.setImageBitmap(bmp); owner.snap.visibility = android.view.View.VISIBLE
                    }
                    once()
                }, main)
        } catch (e: Exception) { once() }
        main.postDelayed({ once() }, 80L)   // never hold the move up for long
    }

    /** Sends only what the page does not already have; a moving frame or a re-attach never restarts a glide. */
    private fun send(c: Car3DConfig, animate: Boolean) {
        val a = applied
        if (c.paint != null && c.paint != a?.paint) eval("car.setPaint('#%06x')".format(c.paint and 0xFFFFFF))
        if (a == null || c.frame != a.frame) eval(frameJs(c.frame))
        if (a == null || c.photoMode != a.photoMode) eval("car.setPhotoMode(${c.photoMode})")
        if (a == null || c.view != a.view) eval("car.setView('${c.view}',${animate && a != null})")
        applied = c.copy(paint = c.paint ?: a?.paint)
    }

    private fun frameJs(f: Car3DFrame?) = if (f == null) "car.setFrame(null)" else "car.setFrame({x:${f.x},y:${f.y},w:${f.w},h:${f.h}})"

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
    val key = LocalCarKey.current
    val owner = remember {
        Car3DHost.Owner(object : FrameLayout(context) {
            override fun onInterceptTouchEvent(ev: MotionEvent) = true
            @SuppressLint("ClickableViewAccessibility")
            override fun onTouchEvent(event: MotionEvent) = false
        }.apply { importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS }, key)
            .also { it.config = config; Car3DHost.register(it); Car3DHost.showSnap(it) }
    }
    // Only the screen on top of the back stack holds the live car. A back-swipe preview of the screen
    // underneath shows that screen's last still instead, and a cancelled swipe changes nothing.
    val isTop = LocalCarIsTop.current
    if (isTop) {
        DisposableEffect(owner) {
            owner.config = config
            Car3DHost.attach(owner)
            onDispose { Car3DHost.detach(owner) }
        }
    }
    LaunchedEffect(config) { Car3DHost.configure(owner, config) }
    LaunchedEffect(status) { Car3DHost.setStatus(status) }
    AndroidView(factory = { owner.container }, modifier = modifier)
}

/** Which screen (back-stack entry) the car is being composed for; its still is kept under this key. */
val LocalCarKey = staticCompositionLocalOf { "default" }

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
    CompositionLocalProvider(LocalCarTransition provides transition, LocalCarIsTop provides isTop, LocalCarKey provides entry.id) { content(entry) }
}
