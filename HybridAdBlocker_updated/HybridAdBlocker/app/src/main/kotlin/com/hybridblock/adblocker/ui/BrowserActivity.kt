package com.hybridblock.adblocker.ui

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.hybridblock.adblocker.R
import com.hybridblock.adblocker.core.Protection
import com.hybridblock.adblocker.core.RuleRepository
import com.hybridblock.adblocker.core.StateBus
import com.hybridblock.adblocker.core.Stats
import com.hybridblock.engine.hostOf
import org.json.JSONArray
import java.io.ByteArrayInputStream
import java.net.URLEncoder
import java.util.concurrent.atomic.AtomicInteger

/**
 * Built-in browser. This is where real network blocking happens: every sub-resource request goes through
 * [WebViewClient.shouldInterceptRequest] and is answered with an empty 403 when the rule engine says so.
 * Cosmetic rules are applied by injecting CSS after the page loads (so a brief flash of an ad is possible).
 */
class BrowserActivity : AppCompatActivity() {
    private lateinit var web: WebView
    private lateinit var urlBar: EditText
    private lateinit var progress: LinearProgressIndicator
    private lateinit var banner: TextView

    private val handler = Handler(Looper.getMainLooper())

    @Volatile
    private var pageHost: String? = null
    private var loggedCurrentLoad = false
    private val pageRequests = AtomicInteger(0)
    private val pageElements = AtomicInteger(0)
    private val listener = Runnable { updateBanner() }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_browser)
        findViewById<View>(R.id.root).applySystemBarInsets()

        web = findViewById(R.id.web)
        urlBar = findViewById(R.id.url_bar)
        progress = findViewById(R.id.progress)
        banner = findViewById(R.id.banner)

        web.settings.apply {
            javaScriptEnabled = true // required by most sites; also used for cosmetic filtering
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            setSupportMultipleWindows(false)
            javaScriptCanOpenWindowsAutomatically = false
            setGeolocationEnabled(false)
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            safeBrowsingEnabled = true
            cacheMode = WebSettings.LOAD_DEFAULT
        }
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, false)

        web.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView, newProgress: Int) {
                progress.visibility = if (newProgress in 1..99) View.VISIBLE else View.GONE
                progress.setProgressCompat(newProgress, true)
            }
        }
        web.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                val url = request.url.toString()
                if (request.isForMainFrame) {
                    pageHost = hostOf(url)
                    return null // never block the page the user asked for
                }
                if (!Protection.browserActive()) return null
                val rules = RuleRepository.current ?: return null
                if (rules.shouldBlockRequest(url, pageHost)) {
                    Stats.add(Stats.W_REQ)
                    pageRequests.incrementAndGet()
                    return WebResourceResponse("text/plain", "utf-8", 403, "Blocked", emptyMap(), ByteArrayInputStream(ByteArray(0)))
                }
                return null
            }

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val scheme = request.url.scheme?.lowercase()
                return scheme != "http" && scheme != "https" // do not let pages launch other apps
            }

            override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
                if (url != null && !urlBar.hasFocus()) urlBar.setText(url)
                if (url != null) pageHost = hostOf(url)
            }

            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                handler.removeCallbacksAndMessages(null)
                pageHost = hostOf(url)
                loggedCurrentLoad = false
                pageRequests.set(0)
                pageElements.set(0)
                if (!urlBar.hasFocus()) urlBar.setText(url)
                updateBanner()
            }

            override fun onPageFinished(view: WebView, url: String) {
                if (Protection.browserActive()) {
                    // Run a few times: many ads are inserted late. Verify URL still matches before injecting.
                    for (delay in longArrayOf(0, 1500, 4000)) {
                        handler.postDelayed({
                            if (!isFinishing && !isDestroyed && Protection.browserActive() && web.url == url) {
                                injectCosmetic(web, url)
                            }
                        }, delay)
                    }
                }
                val blocked = pageRequests.get()
                if (blocked > 0 && !loggedCurrentLoad) {
                    loggedCurrentLoad = true
                    Stats.log("Browser", "Blocked $blocked requests on ${hostOf(url) ?: "page"}")
                }
                updateBanner()
            }
        }

        urlBar.setOnEditorActionListener { _, actionId, event ->
            if (actionId == EditorInfo.IME_ACTION_GO || (event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN)) {
                load(urlBar.text.toString())
                true
            } else {
                false
            }
        }
        findViewById<MaterialButton>(R.id.btn_back).setOnClickListener { if (web.canGoBack()) web.goBack() }
        findViewById<MaterialButton>(R.id.btn_forward).setOnClickListener { if (web.canGoForward()) web.goForward() }
        findViewById<MaterialButton>(R.id.btn_reload).setOnClickListener { web.reload() }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (web.canGoBack()) {
                    web.goBack()
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })

        if (savedInstanceState == null) load("https://duckduckgo.com")
    }

    private fun load(input: String) {
        val t = input.trim().replace("\r", "").replace("\n", "")
        if (t.isEmpty()) return
        val url = when {
            t.startsWith("http://") || t.startsWith("https://") -> t
            !t.contains(' ') && t.contains('.') -> "https://$t"
            else -> "https://duckduckgo.com/?q=" + URLEncoder.encode(t, "UTF-8")
        }
        web.loadUrl(url)
        urlBar.clearFocus()
    }

    private fun updateBanner() {
        banner.text = if (Protection.browserActive()) {
            getString(R.string.browser_banner_on, pageRequests.get(), pageElements.get())
        } else {
            getString(R.string.browser_banner_off)
        }
    }

    /** Hides elements matching the cosmetic selectors for this host and counts only elements it newly matched. */
    private fun injectCosmetic(view: WebView, url: String) {
        val rules = RuleRepository.current ?: return
        val selectors = rules.cosmeticSelectorsFor(hostOf(url)).take(500)
        if (selectors.isEmpty()) return
        val js = """
            (function(sels){
              var ok=[],n=0;
              for(var i=0;i<sels.length;i++){
                try{
                  var els=document.querySelectorAll(sels[i]);
                  ok.push(sels[i]);
                  for(var j=0;j<els.length;j++){
                    if(!els[j].hasAttribute('data-hb')){els[j].setAttribute('data-hb','1');n++;}
                  }
                }catch(e){}
              }
              var s=document.getElementById('__hb_css');
              if(!s){s=document.createElement('style');s.id='__hb_css';(document.head||document.documentElement).appendChild(s);}
              s.textContent=ok.length?ok.join(',')+'{display:none!important}':'';
              return n;
            })(${JSONArray(selectors)})
        """.trimIndent()
        view.evaluateJavascript(js) { result ->
            if (isFinishing || isDestroyed) return@evaluateJavascript
            val n = result?.trim('"')?.toIntOrNull() ?: 0
            if (n > 0) {
                Stats.add(Stats.W_EL, n.toLong())
                pageElements.addAndGet(n)
                updateBanner()
            }
        }
    }

    override fun onStart() {
        super.onStart()
        StateBus.add(listener)
        updateBanner()
    }

    override fun onStop() {
        StateBus.remove(listener)
        super.onStop()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        web.stopLoading()
        web.destroy()
        super.onDestroy()
    }
}
