package com.procam.geotag

import android.Manifest
import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Looper
import android.provider.MediaStore
import android.util.Base64
import android.webkit.GeolocationPermissions
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.exifinterface.media.ExifInterface
import androidx.webkit.WebViewAssetLoader
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream

class MainActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private lateinit var fusedLocationClient: FusedLocationProviderClient
    private var locationCallback: LocationCallback? = null
    private var latestLocation: Location? = null
    private var fileUploadCallback: ValueCallback<Array<Uri>>? = null
    private var pendingWebPermissionRequest: PermissionRequest? = null

    private val fileChooserLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val callback = fileUploadCallback
        fileUploadCallback = null
        if (callback == null) return@registerForActivityResult
        val data = result.data
        val uris = if (result.resultCode == RESULT_OK && data != null) {
            WebChromeClient.FileChooserParams.parseResult(result.resultCode, data)
        } else {
            null
        }
        callback.onReceiveValue(uris)
    }

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val camGranted = grants[Manifest.permission.CAMERA] == true ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        pendingWebPermissionRequest?.let { req ->
            if (camGranted) req.grant(req.resources) else req.deny()
            pendingWebPermissionRequest = null
        }
        startNativeLocationUpdates()
        webView.evaluateJavascript("window.onNativePermissionsUpdated && window.onNativePermissionsUpdated();", null)
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        fusedLocationClient = LocationServices.getFusedLocationProviderClient(this)
        webView = WebView(this)
        setContentView(webView)

        val assetLoader = WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this))
            .build()

        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            setGeolocationEnabled(true)
            mediaPlaybackRequiresUserGesture = false
            allowFileAccess = false
            allowContentAccess = true
            cacheMode = WebSettings.LOAD_DEFAULT
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        }

        webView.addJavascriptInterface(ProCamBridge(), "ProCamAndroid")

        webView.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(
                view: WebView,
                request: WebResourceRequest
            ): WebResourceResponse? {
                return assetLoader.shouldInterceptRequest(request.url)
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                latestLocation?.let { pushLocationToWeb(it) }
            }
        }

        webView.webChromeClient = object : WebChromeClient() {
            override fun onPermissionRequest(request: PermissionRequest) {
                runOnUiThread {
                    val needsCamera = request.resources.contains(PermissionRequest.RESOURCE_VIDEO_CAPTURE)
                    if (needsCamera && ContextCompat.checkSelfPermission(
                            this@MainActivity,
                            Manifest.permission.CAMERA
                        ) != PackageManager.PERMISSION_GRANTED
                    ) {
                        pendingWebPermissionRequest = request
                        requestAppPermissions()
                    } else {
                        request.grant(request.resources)
                    }
                }
            }

            override fun onGeolocationPermissionsShowPrompt(
                origin: String,
                callback: GeolocationPermissions.Callback
            ) {
                callback.invoke(origin, true, false)
            }

            override fun onShowFileChooser(
                webView: WebView,
                filePathCallback: ValueCallback<Array<Uri>>,
                fileChooserParams: FileChooserParams
            ): Boolean {
                fileUploadCallback?.onReceiveValue(null)
                fileUploadCallback = filePathCallback
                return try {
                    fileChooserLauncher.launch(fileChooserParams.createIntent())
                    true
                } catch (e: Exception) {
                    fileUploadCallback = null
                    false
                }
            }
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                webView.evaluateJavascript(
                    "(function(){ return window.handleAndroidBack ? window.handleAndroidBack() : false; })()"
                ) { res ->
                    if (res != "true") {
                        isEnabled = false
                        onBackPressedDispatcher.onBackPressed()
                    }
                }
            }
        })

        requestAppPermissions()
        webView.loadUrl("https://appassets.androidplatform.net/assets/www/index.html")
    }

    override fun onResume() {
        super.onResume()
        startNativeLocationUpdates()
    }

    override fun onPause() {
        super.onPause()
        stopNativeLocationUpdates()
    }

    private fun hasLocationPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            this, Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(
                this, Manifest.permission.ACCESS_COARSE_LOCATION
            ) == PackageManager.PERMISSION_GRANTED
    }

    @SuppressLint("MissingPermission")
    private fun startNativeLocationUpdates() {
        if (!hasLocationPermission()) return
        stopNativeLocationUpdates()

        val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 2000L)
            .setMinUpdateIntervalMillis(1000L)
            .setWaitForAccurateLocation(false)
            .build()

        val cb = object : LocationCallback() {
            override fun onLocationResult(result: LocationResult) {
                val loc = result.lastLocation ?: return
                latestLocation = loc
                pushLocationToWeb(loc)
            }
        }
        locationCallback = cb
        fusedLocationClient.requestLocationUpdates(request, cb, Looper.getMainLooper())
        requestSingleFreshFix()
    }

    @SuppressLint("MissingPermission")
    private fun requestSingleFreshFix() {
        if (!hasLocationPermission()) return
        val cts = CancellationTokenSource()
        fusedLocationClient.getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, cts.token)
            .addOnSuccessListener { loc ->
                if (loc != null) {
                    latestLocation = loc
                    pushLocationToWeb(loc)
                }
            }
    }

    private fun stopNativeLocationUpdates() {
        locationCallback?.let { fusedLocationClient.removeLocationUpdates(it) }
        locationCallback = null
    }

    private fun pushLocationToWeb(loc: Location) {
        val altStr = if (loc.hasAltitude() && !loc.altitude.isNaN()) loc.altitude.toString() else "null"
        val js = "window.onNativeLocationUpdate && window.onNativeLocationUpdate(${loc.latitude}, ${loc.longitude}, ${loc.accuracy}, $altStr);"
        runOnUiThread {
            webView.evaluateJavascript(js, null)
        }
    }

    private fun requestAppPermissions() {
        val perms = mutableListOf(
            Manifest.permission.CAMERA,
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION
        )
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) {
            perms.add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }
        val missing = perms.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) {
            permissionLauncher.launch(missing.toTypedArray())
        }
    }

    private fun sanitizeFileName(raw: String): String {
        val cleaned = raw.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        return if (cleaned.lowercase().endsWith(".jpg") || cleaned.lowercase().endsWith(".jpeg")) {
            cleaned
        } else {
            "$cleaned.jpg"
        }
    }

    private fun writeStampedJpegToCache(
        base64Jpeg: String,
        fileName: String,
        lat: Double,
        lon: Double,
        alt: Double,
        hasGps: Boolean,
        dateTimeExif: String,
        areaText: String
    ): File {
        val pureBase64 = if (base64Jpeg.contains(",")) base64Jpeg.substringAfter(",") else base64Jpeg
        val bytes = Base64.decode(pureBase64, Base64.DEFAULT)

        val shareDir = File(cacheDir, "shared_photos").apply { mkdirs() }
        val safeName = sanitizeFileName(fileName)
        val outFile = File(shareDir, safeName)
        FileOutputStream(outFile).use { it.write(bytes) }

        try {
            val exif = ExifInterface(outFile.absolutePath)
            if (hasGps && !lat.isNaN() && !lon.isNaN()) {
                exif.setLatLong(lat, lon)
                if (!alt.isNaN()) {
                    exif.setAltitude(alt)
                }
            }
            if (dateTimeExif.isNotBlank()) {
                exif.setAttribute(ExifInterface.TAG_DATETIME, dateTimeExif)
                exif.setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, dateTimeExif)
                exif.setAttribute(ExifInterface.TAG_DATETIME_DIGITIZED, dateTimeExif)
            }
            if (areaText.isNotBlank()) {
                exif.setAttribute(ExifInterface.TAG_IMAGE_DESCRIPTION, areaText)
            }
            exif.setAttribute(ExifInterface.TAG_SOFTWARE, "Pro Cam Android")
            exif.saveAttributes()
        } catch (_: Exception) {
        }
        return outFile
    }

    inner class ProCamBridge {

        @JavascriptInterface
        fun isAndroidApp(): Boolean = true

        @JavascriptInterface
        fun requestPermissions() {
            runOnUiThread { requestAppPermissions() }
        }

        @JavascriptInterface
        fun requestFreshLocation() {
            runOnUiThread {
                startNativeLocationUpdates()
                requestSingleFreshFix()
            }
        }

        @JavascriptInterface
        fun getNativeLocation(): String {
            val obj = JSONObject()
            val loc = latestLocation
            if (loc != null) {
                obj.put("ok", true)
                obj.put("lat", loc.latitude)
                obj.put("lon", loc.longitude)
                obj.put("accuracy", loc.accuracy.toDouble())
                if (loc.hasAltitude()) obj.put("altitude", loc.altitude)
                obj.put("timestamp", loc.time)
            } else {
                obj.put("ok", false)
                obj.put("error", "waiting_for_fix")
            }
            return obj.toString()
        }

        @JavascriptInterface
        fun savePhotoToGallery(
            base64Jpeg: String,
            fileName: String,
            lat: Double,
            lon: Double,
            alt: Double,
            hasGps: Boolean,
            dateTimeExif: String,
            areaText: String
        ): String {
            val res = JSONObject()
            try {
                val cachedFile = writeStampedJpegToCache(
                    base64Jpeg, fileName, lat, lon, alt, hasGps, dateTimeExif, areaText
                )
                val safeName = cachedFile.name

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val values = ContentValues().apply {
                        put(MediaStore.Images.Media.DISPLAY_NAME, safeName)
                        put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                        put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/ProCam")
                        put(MediaStore.Images.Media.IS_PENDING, 1)
                    }
                    val uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                        ?: throw IllegalStateException("MediaStore insert returned null")
                    contentResolver.openOutputStream(uri)?.use { out ->
                        cachedFile.inputStream().use { inp -> inp.copyTo(out) }
                    }
                    values.clear()
                    values.put(MediaStore.Images.Media.IS_PENDING, 0)
                    contentResolver.update(uri, values, null, null)
                    res.put("ok", true)
                    res.put("savedTo", "Pictures/ProCam/$safeName")
                } else {
                    val dir = File(
                        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES),
                        "ProCam"
                    ).apply { mkdirs() }
                    val dest = File(dir, safeName)
                    cachedFile.copyTo(dest, overwrite = true)
                    MediaScannerConnection.scanFile(
                        this@MainActivity,
                        arrayOf(dest.absolutePath),
                        arrayOf("image/jpeg"),
                        null
                    )
                    res.put("ok", true)
                    res.put("savedTo", dest.absolutePath)
                }
            } catch (e: Exception) {
                res.put("ok", false)
                res.put("error", e.message ?: "Save failed")
            }
            return res.toString()
        }

        @JavascriptInterface
        fun shareToWhatsApp(
            base64Jpeg: String,
            fileName: String,
            caption: String,
            asDocument: Boolean,
            lat: Double,
            lon: Double,
            alt: Double,
            hasGps: Boolean,
            dateTimeExif: String,
            areaText: String
        ): Boolean {
            return try {
                val outFile = writeStampedJpegToCache(
                    base64Jpeg, fileName, lat, lon, alt, hasGps, dateTimeExif, areaText
                )
                val uri = FileProvider.getUriForFile(
                    this@MainActivity,
                    "${packageName}.fileprovider",
                    outFile
                )

                val mimeType = if (asDocument) "application/octet-stream" else "image/jpeg"
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = mimeType
                    putExtra(Intent.EXTRA_STREAM, uri)
                    if (caption.isNotBlank()) {
                        putExtra(Intent.EXTRA_TEXT, caption)
                    }
                    clipData = ClipData.newRawUri(outFile.name, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }

                val whatsappPkg = when {
                    packageManager.getLaunchIntentForPackage("com.whatsapp") != null -> "com.whatsapp"
                    packageManager.getLaunchIntentForPackage("com.whatsapp.w4b") != null -> "com.whatsapp.w4b"
                    else -> null
                }

                runOnUiThread {
                    if (whatsappPkg != null) {
                        intent.setPackage(whatsappPkg)
                        try {
                            startActivity(intent)
                        } catch (_: Exception) {
                            intent.setPackage(null)
                            startActivity(Intent.createChooser(intent, "Share Pro Cam Photo"))
                        }
                    } else {
                        startActivity(Intent.createChooser(intent, "Share Pro Cam Photo"))
                    }
                }
                true
            } catch (e: Exception) {
                runOnUiThread {
                    Toast.makeText(this@MainActivity, "Share error: ${e.message}", Toast.LENGTH_SHORT).show()
                }
                false
            }
        }
    }
}
