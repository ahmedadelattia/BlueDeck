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
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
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

    /** One screen that wants the car, and where it wants it (window pixels). */
    internal class Owner {
        var config: Car3DConfig = Car3DConfig("hero")
        var rect: android.graphics.RectF? = null     // the car's box, as laid out
        var clip: android.graphics.RectF? = null     // the part of it that is visible (scrolling parents clip it)
        var cover = 0f                               // px at the bottom of the box that a sheet drawn above the car covers
    }

    /** What the page currently has, so nothing is re-sent and no glide ever restarts by accident. */
    private var applied: Car3DConfig? = null
    private var lastRectJs: String? = null
    private var lastClipJs: String? = null
    private var lastTop: Owner? = null
    private var glideUntil = 0L
    private var shown = false
    private var syncPosted = false
    private var syncAnimate = false
    private var contentRef: java.lang.ref.WeakReference<ViewGroup>? = null
    private var appContext: Context? = null
    private var activityRef: java.lang.ref.WeakReference<android.app.Activity>? = null
    private val crashes = ArrayDeque<Long>()
    /** True when the 3D page can't be used (no WebView, repeated crashes, or it never loaded): screens show their photo. */
    var gaveUp by mutableStateOf(false)
        private set
    private val loadTimeout = Runnable { if (!ready) { android.util.Log.w(TAG, "3D page never became ready"); failLoad() } }
    private const val TAG = "Car3D"

    /** The shared WebView, or null when the system WebView is missing or being updated (then screens use their photo). */
    private fun webView(context: Context): WebView? {
        web?.let { return it }
        return try {
            createWebView(context)
        } catch (e: Throwable) {
            android.util.Log.w(TAG, "WebView unavailable: ${e.javaClass.simpleName}")
            web = null
            gaveUp = true
            null
        }
    }

    /** Gives up on the 3D page: removes the view and lets every screen fall back to its photo. */
    private fun failLoad() {
        main.removeCallbacks(loadTimeout)
        gaveUp = true
        ready = false
        photoShown = false
        pending.clear()
        web?.let { w ->
            runCatching { (w.parent as? ViewGroup)?.removeView(w); w.destroy() }
        }
        web = null
        applied = null; lastRectJs = null; lastClipJs = null; lastTop = null; shown = false
    }

    /** The activity is going away: take the WebView out of its window (and destroy it when the app is closing). */
    internal fun onActivityDestroyed(activity: android.app.Activity, finishing: Boolean) {
        main.removeCallbacks(loadTimeout)
        val w = web
        if (w != null) {
            runCatching { (w.parent as? ViewGroup)?.removeView(w) }
            if (finishing) {
                runCatching { w.destroy() }
                web = null
                ready = false
                photoShown = false
                pending.clear()
                applied = null; lastRectJs = null; lastClipJs = null; lastTop = null; shown = false
            }
        }
        owners.clear()
        if (activityRef?.get() === activity) activityRef = null
        contentRef = null
    }

    /** Follows the activity: a hidden activity shouldn't keep a WebGL page rendering. */
    internal fun setActive(active: Boolean) {
        val w = web ?: return
        runCatching { if (active) w.onResume() else w.onPause() }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createWebView(context: Context): WebView = web ?: object : WebView(context.applicationContext) {
        // the car is only drawn; every touch goes to the screen underneath
        override fun dispatchTouchEvent(event: MotionEvent) = false
        override fun onTouchEvent(event: MotionEvent) = false
    }.also { w ->
        web = w
        w.visibility = android.view.View.INVISIBLE
        w.alpha = 0f
        w.importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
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

            override fun onReceivedError(view: WebView, req: WebResourceRequest, error: android.webkit.WebResourceError) {
                if (req.isForMainFrame) failLoad()
            }

            // The renderer can be killed under memory pressure; unhandled, that takes the app down.
            // Drop this WebView and build a fresh one for whichever screen is showing the car.
            override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail?): Boolean {
                (view.parent as? ViewGroup)?.removeView(view)
                view.destroy()
                if (web === view) web = null
                ready = false
                photoShown = false
                pending.clear()
                applied = null; lastRectJs = null; lastClipJs = null; lastTop = null; shown = false
                val now = android.os.SystemClock.uptimeMillis()
                crashes.addLast(now); while (crashes.isNotEmpty() && now - crashes.first() > 60_000L) crashes.removeFirst()
                android.util.Log.w(TAG, "renderer gone (${crashes.size} in the last minute)")
                if (crashes.size >= 3) { gaveUp = true; android.util.Log.w(TAG, "giving up: screens fall back to their photo") }
                else main.postDelayed({ appContext?.let { install(it) }; scheduleSync(false) }, 500L)
                // Queue straight into pending: eval() would drop these while there is no WebView yet, and the
                // de-duplication in setStatus/setPhoto would then never send them again.
                lastState?.let { queue(it) }
                photoJs?.let { queue(it) }
                return true
            }
        }
        w.addJavascriptInterface(Bridge(), "Car3DBridge")
        w.loadUrl(URL)
        main.removeCallbacks(loadTimeout)
        main.postDelayed(loadTimeout, 25_000L)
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
            main.removeCallbacks(loadTimeout)
            ready = true
            val queued = pending.toList()
            pending.clear()
            queued.forEach { eval(it, force = true) }
        }.let { }

        @JavascriptInterface fun photo(on: Boolean) = main.post { photoShown = on }.let { }
    }

    /** Holds a call until the page is ready, keeping only the newest call per method so the list stays small. */
    private fun queue(js: String) {
        val method = js.substringBefore('(')
        pending.removeAll { it.substringBefore('(') == method }
        pending += js
    }

    private fun eval(js: String, force: Boolean = false) {
        val w = web
        if (w == null || (!ready && !force)) { if (!gaveUp) queue(js); return }
        w.evaluateJavascript("window.car&&($js)", null)
    }

    // ---- one full-screen car; screens only say where it goes ----

    internal fun attach(owner: Owner, context: Context) {
        if (gaveUp) return
        install(context)
        owners.remove(owner)
        owners.addLast(owner)
        scheduleSync(true)
    }

    internal fun detach(owner: Owner) {
        owners.remove(owner)
        scheduleSync(true)
    }

    internal fun configure(owner: Owner, config: Car3DConfig) {
        owner.config = config
        if (owners.lastOrNull() === owner) scheduleSync(false)
    }

    internal fun cover(owner: Owner, px: Float) {
        if (owner.cover == px) return
        owner.cover = px
        if (owners.lastOrNull() === owner) scheduleSync(false)
    }

    internal fun place(owner: Owner, rect: android.graphics.RectF, clip: android.graphics.RectF) {
        owner.rect = rect
        owner.clip = clip
        if (owners.lastOrNull() === owner) scheduleSync(false)
    }

    /** Puts the one WebView on top of the activity's content, once. It passes every touch through. */
    private fun install(context: Context) {
        appContext = context.applicationContext
        val activity = (generateSequence(context) { (it as? android.content.ContextWrapper)?.baseContext }
            .firstOrNull { it is android.app.Activity } as? android.app.Activity)
            ?: activityRef?.get() ?: return
        activityRef = java.lang.ref.WeakReference(activity)
        val content = activity.findViewById<ViewGroup>(android.R.id.content) ?: return
        val w = webView(context) ?: return
        if (w.parent !== content) {
            (w.parent as? ViewGroup)?.removeView(w)
            content.addView(w, FrameLayout.LayoutParams(-1, -1))
        }
        contentRef = java.lang.ref.WeakReference(content)
    }

    /** One sync per frame, however many screens moved or scrolled in it. */
    private fun scheduleSync(animate: Boolean) {
        if (animate) syncAnimate = true
        if (syncPosted) return
        syncPosted = true
        android.view.Choreographer.getInstance().postFrameCallback { syncPosted = false; sync() }
    }

    private val hide = Runnable {
        if (owners.isEmpty()) {
            android.util.Log.i(TAG, "hide")
            shown = false; applied = null; lastRectJs = null; lastTop = null
            web?.animate()?.cancel()
            web?.animate()?.alpha(0f)?.setDuration(200L)?.withEndAction { if (!shown) web?.visibility = android.view.View.INVISIBLE }?.start()
        }
    }

    private fun sync() {
        val animate = syncAnimate
        syncAnimate = false
        val top = owners.lastOrNull()
        if (top == null) { main.removeCallbacks(hide); main.postDelayed(hide, 120L); return }
        main.removeCallbacks(hide)
        val rect = top.rect ?: return                    // not laid out yet: the car stays where it was
        val w = web ?: return
        if (w.width == 0 || w.height == 0) { main.postDelayed({ scheduleSync(false) }, 50L); return }
        val loc = IntArray(2).also { w.getLocationInWindow(it) }
        fun fx(x: Float) = (x - loc[0]) / w.width
        fun fy(y: Float) = (y - loc[1]) / w.height
        val rectJs = "{x:%.5f,y:%.5f,w:%.5f,h:%.5f}".format(java.util.Locale.US, fx(rect.left), fy(rect.top), fx(rect.right) - fx(rect.left), fy(rect.bottom) - fy(rect.top))
        val now = android.os.SystemClock.uptimeMillis()
        val switched = top !== lastTop && lastTop != null
        val first = !shown || applied == null
        lastTop = top
        if (first || switched || animate || rectJs != lastRectJs) {
            android.util.Log.i(TAG, "sync first=$first switched=$switched animate=$animate rect=$rectJs view=${top.config.view} photo=${top.config.photoMode}")
        }
        if (first) {
            // appear in place: no glide from nowhere
            eval("car.setRect($rectJs,false)"); lastRectJs = rectJs
            send(top.config, animate = false)
            shown = true
            w.visibility = android.view.View.VISIBLE
            w.animate().cancel(); w.animate().alpha(1f).setDuration(200L).start()
        } else {
            if (rectJs != lastRectJs) { eval("car.setRect($rectJs,${switched || animate})"); lastRectJs = rectJs }
            send(top.config, animate = true)
            if (switched || animate) glideUntil = now + 1100L
        }
        // the clip follows scrolling, but never cuts a glide short
        fun android.graphics.RectF?.toJs() = this?.let {
            "[%.5f,%.5f,%.5f,%.5f]".format(java.util.Locale.US, fx(it.left), fy(it.top), fx(it.right), fy(it.bottom))
        } ?: "null"
        // a sheet drawn over the car's box (Climate) is covered at all times, even mid-glide
        val limit = top.rect?.let { it.bottom - top.cover }
        val coverClip = if (top.cover > 0f && limit != null) android.graphics.RectF(0f, 0f, (web?.width ?: 0).toFloat(), limit) else null
        val clipJs = if (now < glideUntil) coverClip.toJs() else (top.clip?.let { c ->
            if (limit != null && top.cover > 0f) android.graphics.RectF(c.left, c.top, c.right, minOf(c.bottom, limit)) else c
        }).toJs()
        if (clipJs != lastClipJs) { android.util.Log.i(TAG, "clip=$clipJs"); eval("car.setClip($clipJs)"); lastClipJs = clipJs }
        if (now < glideUntil) main.postDelayed({ scheduleSync(false) }, glideUntil - now + 60L)
    }

    /** Sends only what the page does not already have. */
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
 * Marks where the car goes on this screen. It draws nothing itself: the one shared car is a full-screen
 * overlay that moves to this box. Touches reach whatever is under it, since the overlay never takes any.
 */
@Composable
fun Car3DView(config: Car3DConfig, status: VehicleStatusData?, modifier: Modifier = Modifier, coverBottom: androidx.compose.ui.unit.Dp = androidx.compose.ui.unit.Dp(0f)) {
    val context = LocalContext.current
    val owner = remember { Car3DHost.Owner().also { it.config = config } }
    // Only the screen on top of the back stack holds the car; a back-swipe preview of the one underneath does not.
    val isTop = LocalCarIsTop.current
    if (isTop) {
        DisposableEffect(owner) {
            owner.config = config
            Car3DHost.attach(owner, context)
            onDispose { Car3DHost.detach(owner) }
        }
    }
    val coverPx = with(androidx.compose.ui.platform.LocalDensity.current) { coverBottom.toPx() }
    SideEffect { Car3DHost.cover(owner, coverPx) }
    LaunchedEffect(config) { Car3DHost.configure(owner, config) }
    LaunchedEffect(status) { Car3DHost.setStatus(status) }
    androidx.compose.foundation.layout.Box(
        modifier.onGloballyPositioned { c ->
            val p = c.positionInWindow()
            val v = c.boundsInWindow()
            Car3DHost.place(
                owner,
                android.graphics.RectF(p.x, p.y, p.x + c.size.width, p.y + c.size.height),
                android.graphics.RectF(v.left, v.top, v.right, v.bottom)
            )
        }
    )
}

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
    CompositionLocalProvider(LocalCarIsTop provides isTop) { content(entry) }
}
