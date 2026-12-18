package org.schabi.newpipe.euphrates.auth

import android.annotation.SuppressLint
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.FrameLayout
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import org.schabi.newpipe.R
import org.schabi.newpipe.euphrates.settings.EuphratesPrefs

class YouTubeLoginActivity : AppCompatActivity() {
    private lateinit var webView: WebView

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        supportActionBar?.setTitle(R.string.euphrates_yt_login_title)

        val root = FrameLayout(this)
        webView = WebView(this)
        val cm = CookieManager.getInstance()
        cm.setAcceptCookie(true)
        cm.setAcceptThirdPartyCookies(webView, true)

        webView.settings.javaScriptEnabled = true
        webView.settings.domStorageEnabled = true
        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(
                view: WebView?,
                request: WebResourceRequest?
            ): Boolean = false

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                val cookies = CookieManager.getInstance().getCookie("https://www.youtube.com")
                if (!cookies.isNullOrBlank() &&
                    (cookies.contains("SAPISID=") || cookies.contains("__Secure-3PAPISID="))
                ) {
                    EuphratesPrefs.setYouTubeCookies(this@YouTubeLoginActivity, cookies)
                }
            }
        }
        webView.loadUrl("https://accounts.google.com/ServiceLogin?service=youtube&continue=https%3A%2F%2Fwww.youtube.com%2F")

        val saveBtn = Button(this).apply {
            setText(R.string.euphrates_yt_login_save)
            setOnClickListener {
                CookieManager.getInstance().flush()
                val cookies = CookieManager.getInstance().getCookie("https://www.youtube.com").orEmpty()
                if (cookies.contains("SAPISID=") || cookies.contains("__Secure-3PAPISID=")) {
                    EuphratesPrefs.setYouTubeCookies(this@YouTubeLoginActivity, cookies)
                    Toast.makeText(
                        this@YouTubeLoginActivity,
                        R.string.euphrates_yt_login_saved,
                        Toast.LENGTH_SHORT
                    ).show()
                    finish()
                } else {
                    Toast.makeText(
                        this@YouTubeLoginActivity,
                        R.string.euphrates_yt_login_none,
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
        val btnParams = FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
            gravity = Gravity.BOTTOM or Gravity.END
            val margin = (16 * resources.displayMetrics.density).toInt()
            setMargins(margin, margin, margin, margin)
        }
        root.addView(webView, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        root.addView(saveBtn, btnParams)
        setContentView(root)
    }

    override fun onSupportNavigateUp(): Boolean {
        finish()
        return true
    }

    override fun onDestroy() {
        webView.destroy()
        super.onDestroy()
    }
}
