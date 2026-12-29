package com.ns.airscope

import android.Manifest
import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import android.view.View
import android.view.WindowManager
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.webkit.WebViewAssetLoader
import java.io.File
import java.io.FileOutputStream

/**
 * AirScope 10. Hosts the on-device processing page in a WebView and supplies
 * the camera permission, file saving, fullscreen and keep-awake functions.
 */
class MainActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private var pendingRequest: PermissionRequest? = null

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        val request = pendingRequest
        pendingRequest = null
        if (!granted) {
            Toast.makeText(this, "Camera permission is required to run AirScope.", Toast.LENGTH_LONG).show()
        }
        if (request != null) {
            if (granted) request.grant(arrayOf(PermissionRequest.RESOURCE_VIDEO_CAPTURE)) else request.deny()
        } else {
            loadAirScope()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        setFullscreen(false)
        setContentView(R.layout.activity_main)
        webView = findViewById(R.id.webView)

        // Keep content clear of the camera cutout and navigation bar.
        ViewCompat.setOnApplyWindowInsetsListener(webView.parent as View) { view, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        configureWebView()

        if (savedInstanceState == null) {
            val splash = SplashView(this)
            addContentView(splash, android.view.ViewGroup.LayoutParams(-1, -1))
            splash.postDelayed({
                splash.animate().alpha(0f).setDuration(400).withEndAction {
                    (splash.parent as? android.view.ViewGroup)?.removeView(splash)
                }
            }, 2000)
        }

        if (hasCamera()) loadAirScope() else permissionLauncher.launch(Manifest.permission.CAMERA)
    }

    private fun hasCamera() = ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
        PackageManager.PERMISSION_GRANTED

    @SuppressLint("SetJavaScriptEnabled")
    private fun configureWebView() {
        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            allowFileAccess = false
            allowContentAccess = false
            setSupportZoom(false)
        }

        // Serve assets from a secure https origin so camera APIs behave reliably.
        val assetLoader = WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this))
            .build()

        webView.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(
                view: WebView,
                request: WebResourceRequest
            ): WebResourceResponse? = assetLoader.shouldInterceptRequest(request.url)

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                request.url.host != HOST
        }

        webView.webChromeClient = object : WebChromeClient() {
            override fun onPermissionRequest(request: PermissionRequest) {
                runOnUiThread {
                    val wantsVideo = PermissionRequest.RESOURCE_VIDEO_CAPTURE in request.resources
                    if (request.origin.host != HOST || !wantsVideo) {
                        request.deny()
                    } else if (hasCamera()) {
                        request.grant(arrayOf(PermissionRequest.RESOURCE_VIDEO_CAPTURE))
                    } else {
                        pendingRequest = request
                        permissionLauncher.launch(Manifest.permission.CAMERA)
                    }
                }
            }
        }

        webView.addJavascriptInterface(Bridge(), "AirScopeNative")
    }

    private fun loadAirScope() {
        webView.loadUrl("https://$HOST/assets/index.html")
    }

    private fun setFullscreen(full: Boolean) {
        WindowInsetsControllerCompat(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.statusBars())
            if (full) hide(WindowInsetsCompat.Type.navigationBars())
            else show(WindowInsetsCompat.Type.navigationBars())
        }
    }

    /** Called from the page. Methods run on the WebView bridge thread. */
    private inner class Bridge {
        private var temp: File? = null
        private var out: FileOutputStream? = null
        private var fileName = ""
        private var mimeType = ""

        @JavascriptInterface
        fun startSave(name: String, mime: String): Boolean = runCatching {
            out?.close()
            fileName = name.replace(Regex("[^A-Za-z0-9._-]"), "_")
            mimeType = mime
            val file = File(cacheDir, fileName)
            temp = file
            out = FileOutputStream(file)
        }.isSuccess

        @JavascriptInterface
        fun append(base64: String): Boolean = runCatching {
            out!!.write(Base64.decode(base64, Base64.DEFAULT))
        }.isSuccess

        /** Returns where the file was saved, or an empty string on failure. */
        @JavascriptInterface
        fun finishSave(): String {
            val source = temp ?: return ""
            return try {
                out?.close()
                publish(source)
            } catch (e: Exception) {
                ""
            } finally {
                source.delete()
                temp = null
                out = null
            }
        }

        private fun publish(source: File): String {
            val video = mimeType.startsWith("video/")
            val table = mimeType.startsWith("text/")
            val folder = when {
                video -> Environment.DIRECTORY_MOVIES
                table -> Environment.DIRECTORY_DOWNLOADS
                else -> Environment.DIRECTORY_PICTURES
            }
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                val target = File(getExternalFilesDir(folder), fileName)
                source.copyTo(target, overwrite = true)
                return target.absolutePath
            }
            val collection: Uri =
                if (video) MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                else if (table) MediaStore.Downloads.EXTERNAL_CONTENT_URI
                else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
                put(MediaStore.MediaColumns.RELATIVE_PATH, "$folder/AirScope")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = contentResolver.insert(collection, values) ?: return ""
            try {
                contentResolver.openOutputStream(uri)!!.use { sink ->
                    source.inputStream().use { it.copyTo(sink) }
                }
                values.clear()
                values.put(MediaStore.MediaColumns.IS_PENDING, 0)
                contentResolver.update(uri, values, null, null)
            } catch (e: Exception) {
                contentResolver.delete(uri, null, null)
                return ""
            }
            return "$folder/AirScope"
        }

        @JavascriptInterface
        fun openNative() = runOnUiThread {
            startActivity(android.content.Intent(this@MainActivity, NativeActivity::class.java))
        }

        @JavascriptInterface
        fun keepAwake(on: Boolean) = runOnUiThread {
            if (on) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }

        @JavascriptInterface
        fun fullscreen(on: Boolean) = runOnUiThread { setFullscreen(on) }
    }

    override fun onResume() {
        super.onResume()
        webView.onResume()
    }

    override fun onPause() {
        webView.onPause()
        super.onPause()
    }

    override fun onStop() {
        // Release the camera and stop the tone when the app leaves the screen.
        webView.evaluateJavascript("window.airscopePause && window.airscopePause()", null)
        super.onStop()
    }

    override fun onDestroy() {
        webView.destroy()
        super.onDestroy()
    }

    private companion object {
        const val HOST = "appassets.androidplatform.net"
    }
}
