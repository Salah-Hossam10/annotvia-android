package com.annotvia.app

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.app.NotificationManager
import android.provider.MediaStore
import android.util.Base64
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.browser.customtabs.CustomTabsIntent
import com.google.firebase.messaging.FirebaseMessaging
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

/**
 * Annotvia for Android: the portal (panel.annotvia.com) in a full-screen web view, plus what a website can't do on a phone:
 *  - calls use the phone's own microphone or wired earphones, or Bluetooth earphones, chosen by itself (AudioRouter)
 *  - the call and the recording keep running when the screen turns off or the phone is locked (CallService)
 *  - Google sign-in opens in Chrome (Google refuses sign-in inside apps' web views) and comes back here
 *  - files the portal saves (recordings, ZIPs, CSVs) go to the phone's Downloads folder
 *  - v1.5 alerts on the phone when the app is closed, once the person turns them on in the bell (AlertService)
 *  - v1.3 without internet: a clear page that opens the portal by itself when the connection is back; and when the phone is out
 *    of memory and Android ends the web page, the page opens again instead of the app closing
 * Everything else is the live website, so every website update reaches the app without an app update.
 */
class MainActivity : Activity() {

    private lateinit var root: FrameLayout
    private lateinit var web: WebView
    private var offline: View? = null
    private var offlineText: TextView? = null
    private var pageFailed = false
    private var lastCrash = 0L
    private var netWatch: ConnectivityManager.NetworkCallback? = null
    private lateinit var router: AudioRouter
    private var callCode: String? = null
    private var pendingPermission: PermissionRequest? = null
    private var fileCallback: ValueCallback<Array<Uri>>? = null
    private val main = Handler(Looper.getMainLooper())
    private val portal = Uri.parse(BuildConfig.PORTAL)

    companion object {
        private const val REQ_MIC = 11
        private const val REQ_FILE = 12
        private const val REQ_NOTIFY = 13
        private const val REQ_ALERTS = 14
        private val PAGE = Regex("[a-z][a-z-]{1,30}")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // during a call: earphones in or out also decides whether the screen turns off at the ear
        router = AudioRouter(this) { route -> callCode?.let { CallService.start(this@MainActivity, it, route == "builtin") } }
        root = FrameLayout(this)
        root.setBackgroundColor(getColor(R.color.night_bg))
        setContentView(root)
        buildWeb()

        // a saved page that can't be restored (or nothing saved) opens the portal
        if (savedInstanceState == null || web.restoreState(savedInstanceState) == null) web.loadUrl(startUrl(intent))
        watchNetwork()

        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIFY)
        }
        checkForUpdate()
    }

    /** The web view with all its settings. Called again when Android ended the page because the phone ran out of memory. */
    @SuppressLint("SetJavaScriptEnabled")
    private fun buildWeb() {
        web = WebView(this)
        // v1.1 the page's own light/dark colours, no white flash in dark mode (the portal draws its real dark theme itself)
        web.setBackgroundColor(getColor(R.color.night_bg))
        if (Build.VERSION.SDK_INT >= 33) web.settings.isAlgorithmicDarkeningAllowed = false
        root.addView(web, 0, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        with(web.settings) {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            mediaPlaybackRequiresUserGesture = false
            allowFileAccess = false
            allowContentAccess = true
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            // the portal recognises the app by this tag (and by window.AnnotviaApp)
            userAgentString = "$userAgentString AnnotviaApp/${BuildConfig.VERSION_NAME}"
        }
        // keep the page's sound and microphone running at full priority while it is not on screen (screen off at the ear)
        web.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false)
        web.addJavascriptInterface(Bridge(), "AnnotviaApp")

        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val u = request.url
                if (u.scheme == "https" && u.host == portal.host) return false
                // any other site (Supabase/Google sign-in, links in guides) opens in the phone's browser
                openOutside(u)
                return true
            }

            override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) { pageFailed = false }

            override fun onPageFinished(view: WebView, url: String?) { if (!pageFailed) hideOffline() }

            // only when the page itself can't open; one failed picture or request inside a working page changes nothing
            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (!request.isForMainFrame) return
                pageFailed = true
                showOffline()
            }

            // Android ended the page (almost always: the phone is out of memory). Without this the whole app closes.
            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                if (view === web) pageGone()
                return true
            }
        }
        web.webChromeClient = object : WebChromeClient() {
            override fun onPermissionRequest(request: PermissionRequest) {
                main.post {
                    if (request.origin.host != portal.host) { request.deny(); return@post }
                    val wantsMic = request.resources.contains(PermissionRequest.RESOURCE_AUDIO_CAPTURE)
                    if (!wantsMic) { request.deny(); return@post }
                    if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                        router.start()
                        request.grant(arrayOf(PermissionRequest.RESOURCE_AUDIO_CAPTURE))
                    } else {
                        pendingPermission = request
                        requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_MIC)
                    }
                }
            }

            override fun onShowFileChooser(view: WebView, callback: ValueCallback<Array<Uri>>, params: FileChooserParams): Boolean {
                fileCallback?.onReceiveValue(null)
                fileCallback = callback
                return try {
                    startActivityForResult(params.createIntent(), REQ_FILE); true
                } catch (e: ActivityNotFoundException) {
                    fileCallback = null; false
                }
            }
        }
    }

    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()

    private fun online(): Boolean {
        val cm = getSystemService(ConnectivityManager::class.java)
        val caps = cm.getNetworkCapabilities(cm.activeNetwork ?: return false) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    private fun retry() {
        pageFailed = false
        // the address of the page that failed; the portal's first page when there is none
        val u = web.url
        if (u.isNullOrEmpty() || Uri.parse(u).host != portal.host) web.loadUrl(BuildConfig.PORTAL + "/") else web.reload()
    }

    private fun showOffline() {
        val text = getString(if (online()) R.string.off_text_net else R.string.off_text)
        if (offline != null) { offlineText?.text = text; return }
        val ink = getColor(R.color.off_ink)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(32), dp(32), dp(32), dp(32))
            setBackgroundColor(getColor(R.color.night_bg))
            isClickable = true   // nothing underneath can be pressed
        }
        val title = TextView(this).apply { setText(R.string.off_title); textSize = 20f; gravity = Gravity.CENTER; setTextColor(ink) }
        val body = TextView(this).apply { this.text = text; textSize = 15f; gravity = Gravity.CENTER; setTextColor(ink); alpha = 0.8f; setPadding(0, dp(10), 0, dp(20)) }
        val go = Button(this).apply { setText(R.string.off_retry); isAllCaps = false; setOnClickListener { retry() } }
        for (v in listOf<View>(title, body, go))
            box.addView(v, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        root.addView(box, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        offline = box
        offlineText = body
    }

    private fun hideOffline() {
        offline?.let { root.removeView(it) }
        offline = null
        offlineText = null
    }

    /** The connection is back while the "no internet" page shows: open the portal without a tap. */
    private fun watchNetwork() {
        val w = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                main.postDelayed({ if (offline != null && !isFinishing && !isDestroyed) retry() }, 800)
            }
        }
        try {
            getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(w)
            netWatch = w
        } catch (_: Exception) { }
    }

    /** The page is gone: end what belonged to it (call notification, sound route, screen on), then open the portal again. */
    private fun pageGone() {
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        callCode = null
        CallService.stop(this)
        router.release()
        pendingPermission = null
        fileCallback = null
        val old = web
        root.removeView(old)
        old.destroy()
        if (isFinishing || isDestroyed) return
        buildWeb()
        val now = SystemClock.elapsedRealtime()
        val again = lastCrash > 0 && now - lastCrash < 15000
        lastCrash = now
        // twice in a few seconds: wait for a tap instead of trying for ever
        if (again) { showOffline(); return }
        web.loadUrl(BuildConfig.PORTAL + "/")
        Toast.makeText(this, R.string.page_restarted, Toast.LENGTH_LONG).show()
    }

    /** annotvia://auth?code=… (Google sign-in finished in Chrome) → the portal finishes the sign-in with that code */
    private fun startUrl(i: Intent?): String {
        val d = i?.data
        if (d != null && d.scheme == "annotvia" && d.host == "auth") {
            val q = d.encodedQuery
            return if (q.isNullOrEmpty()) BuildConfig.PORTAL + "/" else BuildConfig.PORTAL + "/?" + q
        }
        alertPage(i)?.let { return BuildConfig.PORTAL + "/#" + it }
        return BuildConfig.PORTAL + "/"
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val d = intent.data
        if (d != null && d.scheme == "annotvia") { web.loadUrl(startUrl(intent)); return }
        // an alert was tapped while the portal is open: the page itself decides, so a call or half-typed text is never lost
        alertPage(intent)?.let { tell("annotvia-open", JSONObject().put("page", it)) }
    }

    private fun alertPage(i: Intent?): String? = i?.getStringExtra(AlertService.PAGE)?.takeIf { PAGE.matches(it) }

    /** sends an event to the portal's page; JSONObject escapes every value */
    private fun tell(event: String, detail: JSONObject) = main.post {
        if (isFinishing || isDestroyed || Uri.parse(web.url ?: "").host != portal.host) return@post
        web.evaluateJavascript("window.dispatchEvent(new CustomEvent('$event',{detail:$detail}))", null)
    }.let { }

    private fun alertsAllowed() = getSystemService(NotificationManager::class.java).areNotificationsEnabled()

    /** the address of this phone at Google's alert service, handed to the portal, which keeps it for the person signed in */
    private fun alertToken() {
        try {
            FirebaseMessaging.getInstance().token.addOnCompleteListener { t ->
                if (t.isSuccessful && !t.result.isNullOrEmpty()) tell("annotvia-alerts", JSONObject().put("token", t.result))
                else tell("annotvia-alerts", JSONObject().put("error", "failed"))
            }
        } catch (_: Exception) { tell("annotvia-alerts", JSONObject().put("error", "failed")) }
    }

    private fun openOutside(u: Uri) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, u).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(this, "No app can open this link", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_MIC) {
            val p = pendingPermission ?: return
            pendingPermission = null
            if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                router.start()
                p.grant(arrayOf(PermissionRequest.RESOURCE_AUDIO_CAPTURE))
            } else p.deny()
        }
        if (requestCode == REQ_ALERTS) {
            if (alertsAllowed()) alertToken() else tell("annotvia-alerts", JSONObject().put("error", "blocked"))
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_FILE) {
            fileCallback?.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(resultCode, data))
            fileCallback = null
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        web.saveState(outState)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (offline == null && web.canGoBack()) web.goBack() else super.onBackPressed()
    }

    // The page is NOT paused when the activity goes to the background: a call must keep going with the screen off.
    override fun onDestroy() {
        netWatch?.let { try { getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(it) } catch (_: Exception) { } }
        netWatch = null
        CallService.stop(this)
        router.release()
        web.destroy()
        super.onDestroy()
    }

    /** Called by the portal through window.AnnotviaApp. Runs on a background thread, so UI work is posted to the main thread. */
    inner class Bridge {
        @JavascriptInterface fun version(): String = BuildConfig.VERSION_NAME
        @JavascriptInterface fun versionCode(): Int = BuildConfig.VERSION_CODE

        /** a call screen opened: the connected earphones or the phone itself, screen on, keep running in the background, screen off at the ear */
        @JavascriptInterface fun callStarted(code: String) = main.post {
            router.start()
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            // the screen turns off at the ear only when there are no earphones (with earphones a hand over the sensor would black it out)
            callCode = code
            CallService.start(this@MainActivity, code, router.route() == "builtin")
        }.let { }

        /** the microphone check closed: the phone's audio back to normal */
        @JavascriptInterface fun micReleased() = main.post { router.release() }.let { }

        @JavascriptInterface fun callEnded() = main.post {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            callCode = null
            CallService.stop(this@MainActivity)
            router.release()
        }.let { }

        /** where the call's sound goes: "wired", "bluetooth", "builtin" (phone's own mic, voice at the ear) or "other" */
        @JavascriptInterface fun audioRoute(): String = router.route()

        /** Google sign-in: open Supabase's sign-in page in Chrome (Custom Tab); it comes back as annotvia://auth?code=… */
        @JavascriptInterface fun openAuth(url: String) = main.post {
            val u = Uri.parse(url)
            if (u.scheme != "https") return@post
            try {
                CustomTabsIntent.Builder().setShowTitle(true).build().launchUrl(this@MainActivity, u)
            } catch (e: Exception) {
                openOutside(u)
            }
        }.let { }

        /** v1.5 alerts: true when Android lets this app show notifications */
        @JavascriptInterface fun alertsAllowed(): Boolean = this@MainActivity.alertsAllowed()

        /** v1.5 turn alerts on. The answer comes as the event "annotvia-alerts": {token} or {error:"blocked"|"failed"} */
        @JavascriptInterface fun alertsOn(ask: Boolean) = main.post {
            AlertService.channels(this@MainActivity)
            if (alertsAllowed()) alertToken()
            else if (ask && Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_ALERTS)
            else tell("annotvia-alerts", JSONObject().put("error", "blocked"))
        }.let { }

        /** v1.5 this phone gives its address back, so nothing more can reach it */
        @JavascriptInterface fun alertsOff() {
            try { FirebaseMessaging.getInstance().deleteToken() } catch (_: Exception) { }
        }

        /** v1.6 how many things are unread in the bell: the number on the app's icon */
        @JavascriptInterface fun badge(n: Int) = main.post { AlertService.badge(this@MainActivity, n) }.let { }

        /** v1.5 the phone's own settings page for this app's notifications */
        @JavascriptInterface fun alertSettings() = main.post {
            try { startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName)) } catch (_: Exception) { }
        }.let { }

        @JavascriptInterface fun openExternal(url: String) = main.post {
            val u = Uri.parse(url)
            if (u.scheme == "https" || u.scheme == "mailto") openOutside(u)
        }.let { }

        /** a file the portal made (recording, ZIP, CSV): saved to Downloads */
        @JavascriptInterface fun saveFile(name: String, mime: String, base64: String): Boolean {
            return try {
                val bytes = Base64.decode(base64, Base64.DEFAULT)
                val safe = name.replace(Regex("[^A-Za-z0-9._ ()\\-\\u0600-\\u06FF]"), "_").take(120).ifEmpty { "annotvia-file" }
                val where: String
                if (Build.VERSION.SDK_INT >= 29) {
                    val values = ContentValues().apply {
                        put(MediaStore.MediaColumns.DISPLAY_NAME, safe)
                        put(MediaStore.MediaColumns.MIME_TYPE, mime.ifEmpty { "application/octet-stream" })
                        put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Annotvia")
                    }
                    val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return false
                    contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                    where = "Downloads/Annotvia"
                } else {
                    // Android 8–9: the app's own Downloads folder (no storage permission needed)
                    val dir = getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: return false
                    java.io.File(dir, safe).writeBytes(bytes)
                    where = dir.absolutePath
                }
                main.post { Toast.makeText(this@MainActivity, "Saved to $where: $safe", Toast.LENGTH_LONG).show() }
                true
            } catch (e: Exception) {
                main.post { Toast.makeText(this@MainActivity, "Could not save the file", Toast.LENGTH_LONG).show() }
                false
            }
        }
    }

    /** The website's /app/version.json says which app build is the newest; if this one is older, offer the update. */
    private fun checkForUpdate() {
        thread {
            try {
                val c = URL(BuildConfig.PORTAL + "/api/app/version").openConnection() as HttpURLConnection
                c.connectTimeout = 6000; c.readTimeout = 6000; c.useCaches = false
                if (c.responseCode != 200) return@thread
                val j = JSONObject(c.inputStream.bufferedReader().use { it.readText() })
                val newest = j.optInt("versionCode", 0)
                val apk = j.optString("apk", "/app/annotvia.apk")
                val notes = j.optString("notes", "")
                if (newest > BuildConfig.VERSION_CODE) main.post {
                    if (isFinishing) return@post
                    AlertDialog.Builder(this)
                        .setTitle("A new version of the Annotvia app is available")
                        .setMessage(if (notes.isEmpty()) "Update now to keep calls and recordings working well." else notes)
                        .setPositiveButton("Update") { _, _ -> openOutside(Uri.parse(if (apk.startsWith("http")) apk else BuildConfig.PORTAL + apk)) }
                        .setNegativeButton("Later", null)
                        .show()
                }
            } catch (_: Exception) { }
        }
    }
}
