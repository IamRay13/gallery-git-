package com.mygallery

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.webkit.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.webkit.WebViewAssetLoader
import androidx.webkit.WebViewClientCompat
import org.json.JSONArray
import org.json.JSONObject

// Setup: add androidx.webkit:webkit to Gradle, put index.html in app/src/main/assets/,
// and declare in AndroidManifest.xml:
//   READ_MEDIA_IMAGES, READ_MEDIA_VIDEO (Android 13+), READ_EXTERNAL_STORAGE maxSdkVersion="32", CAMERA, RECORD_AUDIO

class MainActivity : AppCompatActivity() {
    private lateinit var web: WebView

    private val perms = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        web.reload() // page scans automatically on load once access is granted
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        web = WebView(this)
        setContentView(web)

        val loader = WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this))
            .addPathHandler("/media/", MediaHandler(this))
            .build()

        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            mediaPlaybackRequiresUserGesture = false
        }
        web.webViewClient = object : WebViewClientCompat() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest) =
                loader.shouldInterceptRequest(request.url)
        }
        web.webChromeClient = object : WebChromeClient() {
            override fun onPermissionRequest(request: PermissionRequest) = request.grant(request.resources)
        }
        web.addJavascriptInterface(Bridge(this), "AndroidGallery")

        val needed = if (Build.VERSION.SDK_INT >= 33)
            arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)
        else arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        web.loadUrl("https://appassets.androidplatform.net/assets/index.html")
        perms.launch(needed + Manifest.permission.CAMERA)
    }

    override fun onBackPressed() {
        if (web.canGoBack()) web.goBack() else super.onBackPressed()
    }
}

/** Called from JS as AndroidGallery.scan(). Lists every image and video in MediaStore. */
class Bridge(private val ctx: Context) {
    @JavascriptInterface
    fun scan(): String {
        val out = JSONArray()
        fun query(uri: android.net.Uri, prefix: String, type: String) {
            val cols = arrayOf(
                MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME,
                MediaStore.MediaColumns.MIME_TYPE, MediaStore.MediaColumns.SIZE,
                MediaStore.MediaColumns.DATE_MODIFIED
            )
            ctx.contentResolver.query(uri, cols, null, null, "${MediaStore.MediaColumns.DATE_MODIFIED} DESC")?.use { c ->
                while (c.moveToNext()) {
                    out.put(JSONObject().apply {
                        put("id", prefix + c.getLong(0))
                        put("name", c.getString(1) ?: "unnamed")
                        put("mime", c.getString(2) ?: "")
                        put("size", c.getLong(3))
                        put("modified", c.getLong(4) * 1000)
                        put("type", type)
                    })
                }
            }
        }
        query(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, "i", "image")
        query(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, "v", "video")
        return out.toString()
    }
}

/** Serves https://appassets.androidplatform.net/media/<i|v><id> to the page. */
class MediaHandler(private val ctx: Context) : WebViewAssetLoader.PathHandler {
    override fun handle(path: String): WebResourceResponse? {
        val key = path.trim('/')
        val id = key.drop(1).toLongOrNull() ?: return null
        val base = if (key.startsWith("v")) MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                   else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val uri = ContentUris.withAppendedId(base, id)
        return try {
            val stream = ctx.contentResolver.openInputStream(uri) ?: return null
            WebResourceResponse(ctx.contentResolver.getType(uri) ?: "application/octet-stream", null, stream)
        } catch (e: Exception) { null }
    }
}
