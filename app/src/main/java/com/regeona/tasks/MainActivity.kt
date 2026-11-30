package com.regeona.tasks

import android.Manifest
import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.speech.RecognizerIntent
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.webkit.WebViewAssetLoader
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import org.json.JSONObject
import java.io.File

class MainActivity : ComponentActivity() {

    lateinit var web: WebView
    private var pageReady = false
    private var fileCallback: ValueCallback<Array<Uri>>? = null
    private var cameraFile: File? = null
    private var cameraUri: Uri? = null
    private var pendingSaveText: String? = null
    private var pendingSaveBytes: ByteArray? = null
    private var waitingForLocation = false

    private val fileLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        val cb = fileCallback
        fileCallback = null
        if (cb == null) return@registerForActivityResult
        var result: Array<Uri>? = null
        if (res.resultCode == RESULT_OK) {
            val data = res.data
            val clip = data?.clipData
            val single = data?.data
            val cam = cameraFile
            result = when {
                clip != null && clip.itemCount > 0 -> Array(clip.itemCount) { clip.getItemAt(it).uri }
                single != null -> arrayOf(single)
                cam != null && cam.exists() && cam.length() > 0 && cameraUri != null -> arrayOf(cameraUri!!)
                else -> null
            }
        }
        cb.onReceiveValue(result)
        cameraFile = null
        cameraUri = null
    }

    private val speechLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        val text = if (res.resultCode == RESULT_OK) {
            res.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull() ?: ""
        } else ""
        js("window.__speech&&window.__speech(" + JSONObject.quote(text) + ")")
    }

    private val saveLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri ->
        val text = pendingSaveText
        val bytes = pendingSaveBytes
        pendingSaveText = null
        pendingSaveBytes = null
        if (uri != null && bytes != null) {
            try {
                contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                js("window.toastApp&&window.toastApp('Файл сохранён')")
            } catch (e: Exception) {
                js("window.toastApp&&window.toastApp('Не удалось сохранить файл')")
            }
        } else if (uri != null && text != null) {
            try {
                contentResolver.openOutputStream(uri)?.use { it.write(text.toByteArray(Charsets.UTF_8)) }
                js("window.toastApp&&window.toastApp('Файл сохранён')")
            } catch (e: Exception) {
                js("window.toastApp&&window.toastApp('Не удалось сохранить файл')")
            }
        }
    }

    private val permLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (waitingForLocation) {
            waitingForLocation = false
            fetchLocation()
        }
        js("window.__resume&&window.__resume()")
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Notifs.ensureChannel(this)

        web = WebView(this)
        setContentView(web)
        // Долгое нажатие обрабатывает само приложение (перенос карточек), а не WebView
        web.setOnLongClickListener { true }
        web.isLongClickable = false
        web.isHapticFeedbackEnabled = false

        val s = web.settings
        s.javaScriptEnabled = true
        s.domStorageEnabled = true
        s.mediaPlaybackRequiresUserGesture = false
        s.allowFileAccess = false
        s.allowContentAccess = true
        s.textZoom = 100
        s.setSupportMultipleWindows(false)
        s.userAgentString = s.userAgentString + " RegeonaTasks/1.0"

        val loader = WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this))
            .build()

        web.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                return loader.shouldInterceptRequest(request.url)
            }

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val u = request.url
                if (u.host == ASSET_HOST) return false
                openExternal(u)
                return true
            }

            override fun onPageFinished(view: WebView, url: String) {
                pageReady = true
                handleIntent(intent)
            }
        }

        web.webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(
                webView: WebView,
                filePathCallback: ValueCallback<Array<Uri>>,
                fileChooserParams: FileChooserParams
            ): Boolean {
                fileCallback?.onReceiveValue(null)
                fileCallback = filePathCallback
                launchChooser(fileChooserParams)
                return true
            }
        }

        web.addJavascriptInterface(Bridge(this), "Android")
        web.loadUrl("https://$ASSET_HOST/assets/web/index.html")

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                web.evaluateJavascript("(window.appBack&&window.appBack())?'1':'0'") { r ->
                    if (r == null || !r.contains("1")) {
                        isEnabled = false
                        onBackPressedDispatcher.onBackPressed()
                        isEnabled = true
                    }
                }
            }
        })

        if (Build.VERSION.SDK_INT >= 33 && !granted(Manifest.permission.POST_NOTIFICATIONS)) {
            permLauncher.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS))
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        if (pageReady) js("window.__resume&&window.__resume()")
    }

    override fun onPause() {
        if (pageReady) js("window.__flush&&window.__flush()")
        super.onPause()
    }

    private fun handleIntent(i: Intent?) {
        if (i == null || !pageReady) return
        val task = i.getStringExtra("taskId")
        val node = i.getStringExtra("nodeId")
        when {
            i.action == ACTION_QUICK -> js("window.__openQuick&&window.__openQuick()")
            task != null -> js("window.__openTask&&window.__openTask(" + JSONObject.quote(task) + ")")
            node != null -> js("window.__openNode&&window.__openNode(" + JSONObject.quote(node) + ")")
        }
        i.removeExtra("taskId")
        i.removeExtra("nodeId")
        if (i.action == ACTION_QUICK) i.action = Intent.ACTION_MAIN
    }

    fun js(code: String) {
        web.post { web.evaluateJavascript(code, null) }
    }

    fun granted(p: String): Boolean =
        ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED

    private fun openExternal(u: Uri) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, u).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(this, "Нет приложения для этой ссылки", Toast.LENGTH_SHORT).show()
        }
    }

    private fun launchChooser(p: WebChromeClient.FileChooserParams) {
        val accept = p.acceptTypes.joinToString(",")
        val isImage = accept.contains("image")
        val pick = Intent(Intent.ACTION_GET_CONTENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = if (isImage) "image/*" else "*/*"
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, p.mode == WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE)
        }
        var launch: Intent = pick
        if (isImage) {
            try {
                val dir = File(cacheDir, "photos").apply { mkdirs() }
                val f = File(dir, "cam_" + System.currentTimeMillis() + ".jpg")
                val uri = FileProvider.getUriForFile(this, "$packageName.files", f)
                cameraFile = f
                cameraUri = uri
                val cam = Intent(MediaStore.ACTION_IMAGE_CAPTURE).apply {
                    putExtra(MediaStore.EXTRA_OUTPUT, uri)
                    addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                launch = Intent.createChooser(pick, "Фото").apply {
                    putExtra(Intent.EXTRA_INITIAL_INTENTS, arrayOf(cam))
                }
            } catch (e: Exception) {
                cameraFile = null
                cameraUri = null
            }
        }
        try {
            fileLauncher.launch(launch)
        } catch (e: ActivityNotFoundException) {
            fileCallback?.onReceiveValue(null)
            fileCallback = null
        }
    }

    fun startSpeech(lang: String) {
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, lang)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, lang)
            putExtra(RecognizerIntent.EXTRA_PROMPT, if (lang.startsWith("he")) "דברו עכשיו" else "Говорите…")
        }
        try {
            speechLauncher.launch(i)
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(this, "Распознавание речи недоступно", Toast.LENGTH_SHORT).show()
            js("window.__speech&&window.__speech('')")
        }
    }

    fun requestLocation() {
        if (!granted(Manifest.permission.ACCESS_FINE_LOCATION)) {
            waitingForLocation = true
            permLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
        } else {
            fetchLocation()
        }
    }

    @SuppressLint("MissingPermission")
    private fun fetchLocation() {
        if (!granted(Manifest.permission.ACCESS_FINE_LOCATION) && !granted(Manifest.permission.ACCESS_COARSE_LOCATION)) {
            js("window.__loc&&window.__loc(null)")
            return
        }
        LocationServices.getFusedLocationProviderClient(this)
            .getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, null)
            .addOnSuccessListener { l ->
                if (l != null) js("window.__loc&&window.__loc(${l.latitude},${l.longitude},${l.accuracy.toInt()})")
                else js("window.__loc&&window.__loc(null)")
            }
            .addOnFailureListener { js("window.__loc&&window.__loc(null)") }
    }

    fun saveBytes(name: String, bytes: ByteArray) {
        pendingSaveText = null
        pendingSaveBytes = bytes
        try {
            saveLauncher.launch(name)
        } catch (e: ActivityNotFoundException) {
            pendingSaveBytes = null
        }
    }

    fun saveFile(name: String, text: String) {
        pendingSaveText = text
        try {
            saveLauncher.launch(name)
        } catch (e: ActivityNotFoundException) {
            pendingSaveText = null
        }
    }

    fun requestPermissionsFor(kinds: Array<String>) {
        permLauncher.launch(kinds)
    }

    companion object {
        const val ASSET_HOST = "appassets.androidplatform.net"
        const val ACTION_QUICK = "com.regeona.tasks.QUICK"
    }
}
