package com.sloth.browser.mobile

import android.app.Activity
import android.app.AlertDialog
import android.app.DownloadManager
import android.Manifest
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.inputmethod.EditorInfo
import android.webkit.CookieManager
import android.webkit.DownloadListener
import android.webkit.URLUtil
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject

private data class BrowserTab(
    val id: Int,
    var webView: WebView? = null,
    var title: String = "New tab",
    var url: String = ""
)

private data class SavedPage(val title: String, val url: String)

private data class PendingDownload(val url: String, val userAgent: String, val disposition: String?, val mimeType: String?)

class MainActivity : Activity() {
    private val bg = Color.rgb(9, 11, 13)
    private val panel = Color.rgb(20, 23, 26)
    private val panelLight = Color.rgb(29, 33, 37)
    private val line = Color.rgb(48, 54, 59)
    private val text = Color.rgb(238, 241, 242)
    private val muted = Color.rgb(155, 163, 167)
    private val green = Color.rgb(165, 230, 91)
    private val tabs = mutableListOf<BrowserTab>()
    private val bookmarks = mutableListOf<SavedPage>()
    private val history = mutableListOf<SavedPage>()
    private val prefs by lazy { getSharedPreferences("void-mobile", Context.MODE_PRIVATE) }
    private var nextTabId = 1
    private var activeTabId = -1
    private var desktopSite = false
    private var pendingDownload: PendingDownload? = null
    private lateinit var address: EditText
    private lateinit var pageStage: FrameLayout
    private lateinit var progress: ProgressBar
    private lateinit var tabsButton: TextView
    private lateinit var backButton: TextView
    private lateinit var forwardButton: TextView
    private var pendingFileCallback: android.webkit.ValueCallback<Array<Uri>>? = null

    private fun currentTab(): BrowserTab? = tabs.firstOrNull { it.id == activeTabId }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = bg
        window.navigationBarColor = bg
        window.decorView.systemUiVisibility = 0
        loadSavedPages()
        desktopSite = prefs.getBoolean("desktopSite", false)
        buildBrowser()
        createTab()
    }

    private fun buildBrowser() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bg)
            setPadding(dp(12), dp(7), dp(12), dp(5))
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            root.setOnApplyWindowInsetsListener { view, insets ->
                val bars = insets.getInsets(WindowInsets.Type.systemBars())
                view.setPadding(dp(12), dp(7) + bars.top, dp(12), dp(5) + bars.bottom)
                insets
            }
        }
        setContentView(root)

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val brand = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        brand.addView(label("V", 25, green, true).apply { contentDescription = "VOID Browser" })
        brand.addView(label("VOID", 18, text, true).apply { letterSpacing = 0.12f }, LinearLayout.LayoutParams(0, dp(42), 1f))
        header.addView(brand, LinearLayout.LayoutParams(0, dp(44), 1f))
        tabsButton = action("1", "Show tabs") { showTabs() }
        header.addView(tabsButton, LinearLayout.LayoutParams(dp(50), dp(40)))
        header.addView(action("⋮", "More options") { showMenu() }, LinearLayout.LayoutParams(dp(42), dp(40)))
        root.addView(header)

        val addressRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(9), 0, dp(4), 0)
            background = rounded(panel, dp(14), line)
        }
        address = EditText(this).apply {
            setSingleLine(true)
            textSize = 15f
            setTextColor(this@MainActivity.text)
            setHintTextColor(muted)
            hint = "Search or enter address"
            setPadding(dp(4), 0, dp(4), 0)
            setBackgroundColor(Color.TRANSPARENT)
            imeOptions = EditorInfo.IME_ACTION_GO
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_GO || actionId == EditorInfo.IME_ACTION_DONE) {
                    navigate(address.text.toString())
                    true
                } else false
            }
        }
        addressRow.addView(address, LinearLayout.LayoutParams(0, dp(46), 1f))
        addressRow.addView(action("☆", "Bookmark this page") { toggleBookmark() }, LinearLayout.LayoutParams(dp(42), dp(40)))
        addressRow.addView(action("Go", "Go to address") { navigate(address.text.toString()) }, LinearLayout.LayoutParams(dp(48), dp(40)))
        root.addView(addressRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)).apply {
            topMargin = dp(4)
            bottomMargin = dp(5)
        })

        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progressTintList = android.content.res.ColorStateList.valueOf(green)
            progressBackgroundTintList = android.content.res.ColorStateList.valueOf(bg)
            visibility = View.INVISIBLE
        }
        root.addView(progress, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(2)))

        pageStage = FrameLayout(this).apply { setBackgroundColor(bg) }
        root.addView(pageStage, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        val nav = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, dp(5), 0, 0)
        }
        backButton = action("‹", "Go back") { currentTab()?.webView?.let { if (it.canGoBack()) it.goBack() } }
        forwardButton = action("›", "Go forward") { currentTab()?.webView?.let { if (it.canGoForward()) it.goForward() } }
        nav.addView(backButton, LinearLayout.LayoutParams(0, dp(46), 1f).apply { marginEnd = dp(5) })
        nav.addView(action("⌂", "Home") { showHome() }, LinearLayout.LayoutParams(0, dp(46), 1f).apply { marginEnd = dp(5) })
        nav.addView(action("＋", "New tab") { createTab() }, LinearLayout.LayoutParams(0, dp(46), 1f).apply { marginEnd = dp(5) })
        nav.addView(action("▤", "Bookmarks") { showBookmarks() }, LinearLayout.LayoutParams(0, dp(46), 1f))
        root.addView(nav)
    }

    private fun createTab() {
        val tab = BrowserTab(nextTabId++)
        tabs.add(tab)
        activeTabId = tab.id
        showTab(tab)
    }

    private fun closeTab(tab: BrowserTab) {
        tab.webView?.let { view ->
            (view.parent as? ViewGroup)?.removeView(view)
            view.stopLoading()
            view.destroy()
        }
        tabs.remove(tab)
        if (tabs.isEmpty()) createTab() else {
            if (activeTabId == tab.id) activeTabId = tabs.last().id
            showTab(currentTab() ?: tabs.last())
        }
    }

    private fun showTab(tab: BrowserTab) {
        activeTabId = tab.id
        address.setText(tab.url)
        address.setSelection(address.text.length)
        pageStage.removeAllViews()
        if (tab.webView == null) {
            pageStage.addView(buildHomeView(), FrameLayout.LayoutParams(-1, -1))
        } else {
            (tab.webView?.parent as? ViewGroup)?.removeView(tab.webView)
            pageStage.addView(tab.webView, FrameLayout.LayoutParams(-1, -1))
        }
        tabsButton.text = tabs.size.toString()
        updateNavigation()
        updateBookmarkButton()
    }

    private fun showHome() {
        val tab = currentTab() ?: return
        tab.webView?.stopLoading()
        tab.webView?.let { (it.parent as? ViewGroup)?.removeView(it) }
        tab.webView?.destroy()
        tab.webView = null
        tab.url = ""
        tab.title = "New tab"
        showTab(tab)
    }

    private fun buildHomeView(): View {
        val scroll = ScrollView(this).apply { isFillViewport = true }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(20), dp(30), dp(20), dp(25))
        }
        content.addView(label("V", 48, green, true).apply { gravity = Gravity.CENTER })
        content.addView(label("VOID", 27, text, true).apply {
            gravity = Gravity.CENTER
            letterSpacing = 0.18f
            setPadding(0, dp(3), 0, 0)
        })
        content.addView(label("A little more focus. A little less noise.", 14, muted).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(6), 0, dp(24))
        })
        val search = EditText(this).apply {
            hint = "Search or enter a website"
            textSize = 15f
            setTextColor(this@MainActivity.text)
            setHintTextColor(muted)
            setSingleLine(true)
            imeOptions = EditorInfo.IME_ACTION_GO
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
            setPadding(dp(16), 0, dp(16), 0)
            background = rounded(panel, dp(16), line)
            setOnEditorActionListener { searchView, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_GO || actionId == EditorInfo.IME_ACTION_DONE) {
                    navigate(searchView.text.toString())
                    true
                } else false
            }
        }
        content.addView(search, LinearLayout.LayoutParams(-1, dp(52)))
        content.addView(label("QUICK LINKS", 11, muted, true).apply {
            letterSpacing = 0.12f
            setPadding(dp(3), dp(24), 0, dp(9))
        }, LinearLayout.LayoutParams(-1, -2))

        val links = listOf(
            "Search" to "https://duckduckgo.com/",
            "YouTube" to "https://m.youtube.com/",
            "Gmail" to "https://mail.google.com/",
            "Drive" to "https://drive.google.com/"
        )
        links.chunked(2).forEach { pair ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            pair.forEach { (title, url) ->
                row.addView(action(title, "Open $title") { navigate(url) }, LinearLayout.LayoutParams(0, dp(48), 1f).apply {
                    setMargins(dp(3), dp(3), dp(3), dp(3))
                })
            }
            if (pair.size == 1) row.addView(View(this), LinearLayout.LayoutParams(0, dp(48), 1f))
            content.addView(row)
        }

        val saved = bookmarks.take(5)
        if (saved.isNotEmpty()) {
            content.addView(label("BOOKMARKS", 11, muted, true).apply {
                letterSpacing = 0.12f
                setPadding(dp(3), dp(22), 0, dp(8))
            }, LinearLayout.LayoutParams(-1, -2))
            saved.forEach { page ->
                content.addView(action(page.title.ifBlank { page.url }, "Open bookmark") { navigate(page.url) },
                    LinearLayout.LayoutParams(-1, dp(44)).apply { topMargin = dp(3) })
            }
        }
        scroll.addView(content)
        return scroll
    }

    private fun navigate(input: String) {
        val raw = input.trim()
        if (raw.isEmpty()) return
        val url = resolveAddress(raw)
        val tab = currentTab() ?: run { createTab(); currentTab() } ?: return
        tab.url = url
        if (tab.webView == null) tab.webView = createWebView(tab)
        address.clearFocus()
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager
        imm.hideSoftInputFromWindow(address.windowToken, 0)
        showTab(tab)
        tab.webView?.loadUrl(url)
    }

    private fun resolveAddress(input: String): String {
        val hasScheme = input.startsWith("http://", true) || input.startsWith("https://", true)
        val looksLikeHost = !input.contains(' ') && (input.contains('.') || input.startsWith("localhost", true))
        return when {
            hasScheme -> input
            looksLikeHost -> "https://$input"
            else -> "https://duckduckgo.com/?q=" + Uri.encode(input)
        }
    }

    private fun createWebView(tab: BrowserTab): WebView {
        return WebView(this).apply {
            setBackgroundColor(Color.WHITE)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.loadsImagesAutomatically = true
            settings.javaScriptCanOpenWindowsAutomatically = false
            settings.setSupportMultipleWindows(false)
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            settings.allowFileAccess = false
            settings.allowContentAccess = true
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) settings.safeBrowsingEnabled = true
            applyUserAgent(settings)
            CookieManager.getInstance().setAcceptCookie(true)
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    val target = request.url
                    val scheme = target.scheme?.lowercase() ?: return true
                    if (scheme == "http" || scheme == "https") return false
                    if (scheme in setOf("mailto", "tel", "sms", "geo")) {
                        try { startActivity(Intent(Intent.ACTION_VIEW, target)) } catch (_: Exception) { }
                    }
                    return true
                }

                override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) {
                    tab.url = url
                    tab.title = view.title ?: "Loading…"
                    if (currentTab()?.id == tab.id) {
                        address.setText(url)
                        this@MainActivity.progress.visibility = View.VISIBLE
                        updateBookmarkButton()
                    }
                }

                override fun onPageFinished(view: WebView, url: String) {
                    tab.url = url
                    tab.title = view.title?.takeIf { it.isNotBlank() } ?: url
                    recordHistory(SavedPage(tab.title, url))
                    if (currentTab()?.id == tab.id) {
                        address.setText(url)
                        this@MainActivity.progress.visibility = View.INVISIBLE
                        updateNavigation()
                        updateBookmarkButton()
                    }
                }

                override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                    if (request.isForMainFrame && currentTab()?.id == tab.id) {
                        this@MainActivity.progress.visibility = View.INVISIBLE
                        Toast.makeText(this@MainActivity, "This page couldn't be loaded. Check your connection.", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            webChromeClient = object : WebChromeClient() {
                override fun onProgressChanged(view: WebView, newProgress: Int) {
                    if (currentTab()?.id == tab.id) {
                        this@MainActivity.progress.progress = newProgress
                        this@MainActivity.progress.visibility = if (newProgress >= 100) View.INVISIBLE else View.VISIBLE
                    }
                }

                override fun onReceivedTitle(view: WebView, title: String?) {
                    if (!title.isNullOrBlank()) tab.title = title
                }

                override fun onShowFileChooser(
                    webView: WebView,
                    filePathCallback: android.webkit.ValueCallback<Array<Uri>>,
                    fileChooserParams: FileChooserParams
                ): Boolean {
                    pendingFileCallback?.onReceiveValue(null)
                    pendingFileCallback = filePathCallback
                    return try {
                        val intent = fileChooserParams.createIntent().apply { addCategory(Intent.CATEGORY_OPENABLE) }
                        startActivityForResult(intent, REQUEST_FILE)
                        true
                    } catch (_: Exception) {
                        pendingFileCallback = null
                        false
                    }
                }
            }
            setDownloadListener(DownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
                download(url, userAgent, contentDisposition, mimeType)
            })
        }
    }

    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQUEST_FILE) {
            val result = if (resultCode == RESULT_OK) data?.data?.let { arrayOf(it) } else null
            pendingFileCallback?.onReceiveValue(result)
            pendingFileCallback = null
        }
    }

    private fun download(url: String, userAgent: String, contentDisposition: String?, mimeType: String?) {
        val download = PendingDownload(url, userAgent, contentDisposition, mimeType)
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P &&
            checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            pendingDownload = download
            requestPermissions(arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE), REQUEST_STORAGE)
            return
        }
        startDownload(download)
    }

    private fun startDownload(download: PendingDownload) {
        try {
            val filename = URLUtil.guessFileName(download.url, download.disposition, download.mimeType)
            val request = DownloadManager.Request(Uri.parse(download.url))
                .setMimeType(download.mimeType)
                .addRequestHeader("User-Agent", download.userAgent)
                .setTitle(filename)
                .setDescription("Downloading with VOID Browser")
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, filename)
            CookieManager.getInstance().getCookie(download.url)?.let { request.addRequestHeader("Cookie", it) }
            (getSystemService(DOWNLOAD_SERVICE) as DownloadManager).enqueue(request)
            Toast.makeText(this, "Download started", Toast.LENGTH_SHORT).show()
        } catch (_: Exception) {
            Toast.makeText(this, "Couldn't start this download", Toast.LENGTH_SHORT).show()
        }
    }

    @Suppress("DEPRECATION")
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_STORAGE) {
            val pending = pendingDownload
            pendingDownload = null
            if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED && pending != null) startDownload(pending)
            else Toast.makeText(this, "Storage access is needed to save downloads", Toast.LENGTH_SHORT).show()
        }
    }

    private fun toggleBookmark() {
        val tab = currentTab() ?: return
        if (!tab.url.startsWith("http://") && !tab.url.startsWith("https://")) return
        val existing = bookmarks.indexOfFirst { it.url == tab.url }
        if (existing >= 0) {
            bookmarks.removeAt(existing)
            Toast.makeText(this, "Bookmark removed", Toast.LENGTH_SHORT).show()
        } else {
            bookmarks.add(0, SavedPage(tab.title, tab.url))
            Toast.makeText(this, "Bookmark saved", Toast.LENGTH_SHORT).show()
        }
        persistPages("bookmarks", bookmarks)
        updateBookmarkButton()
        if (tab.webView == null) showTab(tab)
    }

    private fun updateBookmarkButton() {
        val tab = currentTab() ?: return
        val starred = bookmarks.any { it.url == tab.url && tab.url.isNotBlank() }
        val row = (address.parent as? LinearLayout) ?: return
        val star = row.getChildAt(1) as? TextView ?: return
        star.text = if (starred) "★" else "☆"
        star.setTextColor(if (starred) green else text)
    }

    private fun showBookmarks() {
        if (bookmarks.isEmpty()) {
            AlertDialog.Builder(this).setTitle("Bookmarks").setMessage("Pages you save will appear here.")
                .setPositiveButton("OK", null).show()
            return
        }
        val dialog = AlertDialog.Builder(this).setTitle("Bookmarks").create()
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), 0, dp(14), dp(10)) }
        bookmarks.toList().forEach { page ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            row.addView(action(page.title.ifBlank { page.url }, "Open ${page.title}") {
                dialog.dismiss(); navigate(page.url)
            }, LinearLayout.LayoutParams(0, dp(48), 1f))
            row.addView(action("×", "Remove bookmark") {
                bookmarks.removeAll { it.url == page.url }
                persistPages("bookmarks", bookmarks)
                updateBookmarkButton()
                dialog.dismiss()
                showBookmarks()
            }, LinearLayout.LayoutParams(dp(42), dp(42)))
            list.addView(row)
        }
        dialog.setView(list)
        dialog.setButton(AlertDialog.BUTTON_NEGATIVE, "Done") { _, _ -> }
        dialog.show()
    }

    private fun showTabs() {
        val dialog = AlertDialog.Builder(this).setTitle("Tabs (${tabs.size})").create()
        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), 0, dp(12), dp(10)) }
        tabs.toList().forEach { tab ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            row.addView(action(tab.title.ifBlank { "New tab" }, "Switch to tab") {
                dialog.dismiss(); showTab(tab)
            }, LinearLayout.LayoutParams(0, dp(48), 1f))
            row.addView(action("×", "Close tab") {
                dialog.dismiss(); closeTab(tab)
            }, LinearLayout.LayoutParams(dp(42), dp(42)))
            content.addView(row)
        }
        content.addView(action("＋  New tab", "Open a new tab") { dialog.dismiss(); createTab() },
            LinearLayout.LayoutParams(-1, dp(46)).apply { topMargin = dp(5) })
        dialog.setView(content)
        dialog.setButton(AlertDialog.BUTTON_NEGATIVE, "Done") { _, _ -> }
        dialog.show()
    }

    private fun showHistory() {
        if (history.isEmpty()) {
            AlertDialog.Builder(this).setTitle("History").setMessage("Pages you visit will appear here.")
                .setPositiveButton("OK", null).show()
            return
        }
        val dialog = AlertDialog.Builder(this).setTitle("Recent history").create()
        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), 0, dp(12), dp(10)) }
        history.take(30).forEach { page ->
            content.addView(action(page.title.ifBlank { page.url }, page.url) {
                dialog.dismiss(); navigate(page.url)
            }, LinearLayout.LayoutParams(-1, dp(46)))
        }
        dialog.setView(ScrollView(this).apply { addView(content) })
        dialog.setButton(AlertDialog.BUTTON_NEGATIVE, "Done") { _, _ -> }
        dialog.show()
    }

    private fun showMenu() {
        val options = arrayOf(
            "History",
            "Bookmarks",
            if (desktopSite) "Desktop site: on" else "Desktop site: off",
            "Share page",
            "Downloads",
            "Clear browsing data",
            "About VOID"
        )
        AlertDialog.Builder(this).setItems(options) { _, which ->
            when (which) {
                0 -> showHistory()
                1 -> showBookmarks()
                2 -> toggleDesktopSite()
                3 -> shareCurrentPage()
                4 -> openDownloads()
                5 -> confirmClearData()
                6 -> AlertDialog.Builder(this).setTitle("VOID Browser")
                    .setMessage("A focused, lightweight browser for Android.\n\nVersion 0.1.0")
                    .setPositiveButton("OK", null).show()
            }
        }.show()
    }

    private fun toggleDesktopSite() {
        desktopSite = !desktopSite
        prefs.edit().putBoolean("desktopSite", desktopSite).apply()
        tabs.forEach { tab -> tab.webView?.let { applyUserAgent(it.settings); it.reload() } }
        Toast.makeText(this, if (desktopSite) "Desktop site enabled" else "Desktop site disabled", Toast.LENGTH_SHORT).show()
    }

    private fun applyUserAgent(settings: WebSettings) {
        settings.userAgentString = if (desktopSite) {
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
        } else WebSettings.getDefaultUserAgent(this)
    }

    private fun shareCurrentPage() {
        val tab = currentTab() ?: return
        if (tab.url.isBlank()) return
        val share = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, "${tab.title}\n${tab.url}")
        }
        startActivity(Intent.createChooser(share, "Share page"))
    }

    private fun openDownloads() {
        try { startActivity(Intent(DownloadManager.ACTION_VIEW_DOWNLOADS)) }
        catch (_: Exception) { Toast.makeText(this, "Open Downloads from your Files app", Toast.LENGTH_SHORT).show() }
    }

    private fun confirmClearData() {
        AlertDialog.Builder(this).setTitle("Clear browsing data?")
            .setMessage("This clears history, cookies, cached files, and site storage. Your bookmarks stay saved.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Clear") { _, _ -> clearBrowsingData() }
            .show()
    }

    private fun clearBrowsingData() {
        history.clear()
        persistPages("history", history)
        CookieManager.getInstance().removeAllCookies(null)
        CookieManager.getInstance().flush()
        WebStorage.getInstance().deleteAllData()
        tabs.forEach { it.webView?.apply { clearCache(true); clearHistory(); clearFormData() } }
        Toast.makeText(this, "Browsing data cleared", Toast.LENGTH_SHORT).show()
    }

    private fun recordHistory(page: SavedPage) {
        if (!page.url.startsWith("http://") && !page.url.startsWith("https://")) return
        history.removeAll { it.url == page.url }
        history.add(0, page)
        while (history.size > 100) history.removeAt(history.lastIndex)
        persistPages("history", history)
    }

    private fun loadSavedPages() {
        bookmarks.addAll(readPages("bookmarks"))
        history.addAll(readPages("history"))
    }

    private fun readPages(key: String): List<SavedPage> {
        return try {
            val array = JSONArray(prefs.getString(key, "[]"))
            (0 until array.length()).mapNotNull { i ->
                val item = array.optJSONObject(i) ?: return@mapNotNull null
                val url = item.optString("url")
                if (url.isBlank()) null else SavedPage(item.optString("title", url), url)
            }
        } catch (_: Exception) { emptyList() }
    }

    private fun persistPages(key: String, pages: List<SavedPage>) {
        val array = JSONArray()
        pages.forEach { page -> array.put(JSONObject().put("title", page.title).put("url", page.url)) }
        prefs.edit().putString(key, array.toString()).apply()
    }

    private fun updateNavigation() {
        val web = currentTab()?.webView
        backButton.alpha = if (web?.canGoBack() == true) 1f else 0.4f
        forwardButton.alpha = if (web?.canGoForward() == true) 1f else 0.4f
    }

    override fun onBackPressed() {
        val web = currentTab()?.webView
        if (web?.canGoBack() == true) web.goBack() else if (tabs.size > 1) closeTab(currentTab()!!) else super.onBackPressed()
    }

    override fun onDestroy() {
        pendingFileCallback?.onReceiveValue(null)
        tabs.forEach { tab ->
            tab.webView?.let { view ->
                (view.parent as? ViewGroup)?.removeView(view)
                view.destroy()
            }
        }
        super.onDestroy()
    }

    private fun action(title: String, description: String, onClick: () -> Unit): TextView =
        label(title, 15, text).apply {
            gravity = Gravity.CENTER
            contentDescription = description
            isClickable = true
            isFocusable = true
            background = rounded(panelLight, dp(12), line)
            setOnClickListener { onClick() }
        }

    private fun label(value: String, size: Int, color: Int, bold: Boolean = false) = TextView(this).apply {
        text = value
        textSize = size.toFloat()
        setTextColor(color)
        if (bold) setTypeface(typeface, Typeface.BOLD)
        gravity = Gravity.CENTER_VERTICAL
        includeFontPadding = false
    }

    private fun rounded(color: Int, radius: Int, stroke: Int = color) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = radius.toFloat()
        setStroke(dp(1), stroke)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()

    companion object {
        private const val REQUEST_FILE = 801
        private const val REQUEST_STORAGE = 802
    }
}
