package com.bluedeck.ui.screens

import android.annotation.SuppressLint
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.ui.platform.LocalView
import androidx.compose.runtime.SideEffect
import com.bluedeck.data.models.SurroundViewSnapshot
import java.io.ByteArrayOutputStream
import java.io.IOException

private const val HOST = "appassets.androidplatform.net"

private fun dataUri(bmp: android.graphics.Bitmap?): String? {
    bmp ?: return null
    val out = ByteArrayOutputStream()
    bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 85, out)
    return "data:image/jpeg;base64," + android.util.Base64.encodeToString(out.toByteArray(), android.util.Base64.NO_WRAP)
}

/**
 * The four camera pictures stood up around the 3D car, with the car's own stitched top-down picture
 * as the ground. Drag to orbit, pinch to zoom. Everything stays on the phone: the page and its libraries
 * are bundled, and the images are handed to it directly.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun Surround360(snap: SurroundViewSnapshot, paint: Int?, onClose: () -> Unit) {
    val context = LocalContext.current
    // every image as a data: uri, built off the main thread
    var payload by remember(snap) { mutableStateOf<String?>(null) }
    LaunchedEffect(snap) {
        payload = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            fun q(k: String, b: android.graphics.Bitmap?) = dataUri(b)?.let { "$k:\"$it\"" }
            "{" + listOfNotNull(q("top", snap.top), q("front", snap.front), q("rear", snap.rear), q("left", snap.left), q("right", snap.right)).joinToString(",") + "}"
        }
    }
    var page by remember { mutableStateOf<WebView?>(null) }
    var loaded by remember { mutableStateOf(false) }
    val hex = String.format("#%06X", (paint ?: 0xFFD9DADF.toInt()) and 0xFFFFFF)
    LaunchedEffect(payload, loaded) {
        val w = page ?: return@LaunchedEffect
        val p = payload ?: return@LaunchedEffect
        if (!loaded) return@LaunchedEffect
        w.evaluateJavascript("(function t(){if(window.s360){s360.setPaint('$hex');s360.setImages($p)}else setTimeout(t,100)})()", null)
    }
    DisposableEffect(Unit) { onDispose { page?.destroy() } }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        // the dialog's own window must be hardware accelerated or the WebGL picture is never shown
        val dialogWindow = (LocalView.current.parent as? DialogWindowProvider)?.window
        SideEffect { dialogWindow?.addFlags(android.view.WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED) }
        Box(Modifier.fillMaxSize().background(Color(0xFF0F1012))) {
            AndroidView(modifier = Modifier.fillMaxSize(), factory = { ctx ->
                try { WebView(ctx).apply {
                    setBackgroundColor(android.graphics.Color.parseColor("#0F1012"))
                    setLayerType(android.view.View.LAYER_TYPE_HARDWARE, null)
                    settings.javaScriptEnabled = true
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    settings.domStorageEnabled = false
                    val assets = ctx.applicationContext.assets
                    webViewClient = object : WebViewClient() {
                        override fun shouldInterceptRequest(view: WebView, req: WebResourceRequest): WebResourceResponse? {
                            val u = req.url
                            if (u.scheme == "data") return null
                            if (u.host != HOST) return WebResourceResponse("text/plain", "utf-8", 403, "Forbidden", emptyMap(), null)
                            val path = u.path?.removePrefix("/assets/") ?: return null
                            if (path.contains("..")) return null
                            val mime = when {
                                path.endsWith(".html") -> "text/html"
                                path.endsWith(".js") || path.endsWith(".mjs") -> "text/javascript"
                                path.endsWith(".glb") -> "model/gltf-binary"
                                else -> "application/octet-stream"
                            }
                            return try {
                                WebResourceResponse(mime, if (mime.startsWith("text")) "utf-8" else null, assets.open(path))
                            } catch (e: IOException) {
                                WebResourceResponse("text/plain", "utf-8", 404, "Not Found", emptyMap(), null)
                            }
                        }
                        override fun shouldOverrideUrlLoading(view: WebView, req: WebResourceRequest) = true
                        override fun onPageFinished(view: WebView, url: String?) { loaded = true }
                        override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail?): Boolean {
                            onClose(); return true
                        }
                    }
                    loadUrl("https://$HOST/assets/car3d/surround360.html?model=car.glb")
                    page = this
                } } catch (e: Throwable) {
                    // No system WebView (missing or mid-update): say so and close instead of crashing.
                    android.widget.Toast.makeText(ctx.applicationContext, "The 360 view needs Android System WebView. Update or enable it, then try again.", android.widget.Toast.LENGTH_LONG).show()
                    android.os.Handler(android.os.Looper.getMainLooper()).post { onClose() }
                    android.view.View(ctx)
                }
            })
            IconButton(
                onClick = onClose,
                modifier = Modifier.align(Alignment.TopStart).windowInsetsPadding(WindowInsets.safeDrawing).padding(8.dp)
            ) { Icon(Icons.Filled.Close, "Close 360 view", tint = Color.White) }
        }
    }
}
