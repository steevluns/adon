package acr.browser.lightning.browser.tab

import acr.browser.lightning.browser.tab.settings.RenderingMode
import acr.browser.lightning.browser.tab.settings.TabSettings
import acr.browser.lightning.browser.tab.settings.TextSize
import acr.browser.lightning.browser.view.CompositeTouchListener
import acr.browser.lightning.di.IncognitoMode
import acr.browser.lightning.log.Logger
import acr.browser.lightning.preference.UserPreferencesDataStore
import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.content.Context
import android.os.Build
import android.view.ActionMode
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.webkit.CookieManager
import android.webkit.WebSettings
import android.webkit.WebView
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature
import javax.inject.Inject

/**
 * Filters WebView's native editing action mode without replacing its text-selection
 * implementation. This keeps Android's selection handles and editing behavior intact.
 */
private class FilteredActionModeWebView(context: Context) : WebView(context) {

    override fun startActionMode(callback: ActionMode.Callback): ActionMode? {
        return super.startActionMode(filterEditingActions(callback))
    }

    override fun startActionMode(callback: ActionMode.Callback, type: Int): ActionMode? {
        return super.startActionMode(filterEditingActions(callback), type)
    }

    private fun filterEditingActions(original: ActionMode.Callback): ActionMode.Callback =
        object : ActionMode.Callback {
            override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean {
                val created = original.onCreateActionMode(mode, menu)
                if (created) keepEditingActions(menu)
                return created
            }

            override fun onPrepareActionMode(mode: ActionMode, menu: Menu): Boolean {
                val prepared = original.onPrepareActionMode(mode, menu)
                keepEditingActions(menu)
                return prepared
            }

            override fun onActionItemClicked(mode: ActionMode, item: MenuItem): Boolean =
                original.onActionItemClicked(mode, item)

            override fun onDestroyActionMode(mode: ActionMode) {
                original.onDestroyActionMode(mode)
            }
        }

    private fun keepEditingActions(menu: Menu) {
        fun normalizedTitle(item: MenuItem): String =
            item.title?.toString()?.trim()?.lowercase().orEmpty()

        fun isCopy(item: MenuItem): Boolean =
            item.itemId == android.R.id.copy ||
                normalizedTitle(item).let { it == "copy" || it == "نسخ" }

        fun isSelectAll(item: MenuItem): Boolean =
            item.itemId == android.R.id.selectAll ||
                normalizedTitle(item).let {
                    it == "select all" || it == "select_all" ||
                        it == "تحديد الكل" || it == "تحديد الجميع"
                }

        fun isPaste(item: MenuItem): Boolean =
            item.itemId == android.R.id.paste ||
                normalizedTitle(item).let { it == "paste" || it == "لصق" }

        val hasSelectionActions = (0 until menu.size()).any { index ->
            val item = menu.getItem(index)
            isCopy(item) || isSelectAll(item)
        }
        val hasPaste = (0 until menu.size()).any { isPaste(menu.getItem(it)) }

        // WebView implementations may use non-framework IDs for their native
        // editing actions. Match localized titles as well as framework IDs.
        // If this Android/WebView version exposes an unknown menu format, leave
        // it intact rather than accidentally hiding the entire action mode.
        if (!hasSelectionActions && !hasPaste) return

        for (index in menu.size() - 1 downTo 0) {
            val item = menu.getItem(index)
            val keep = when {
                hasSelectionActions -> isCopy(item) || isSelectAll(item)
                else -> isPaste(item)
            }
            if (!keep) menu.removeItem(item.itemId)
        }
    }
}

/**
 * Constructs [WebView] instances configured for the browser based on user's preferences and create
 * the headers we will send with requests.
 */
class WebViewFactory @Inject constructor(
    private val activity: Activity,
    private val logger: Logger,
    private val userPreferencesDataStore: UserPreferencesDataStore,
    @IncognitoMode private val incognitoMode: Boolean,
) {

    /**
     * Create the request headers that notify websites of various privacy and data preferences.
     */
    suspend fun createRequestHeaders(): Map<String, String> {
        val requestHeaders = mutableMapOf<String, String>()
        if (userPreferencesDataStore.doNotTrackEnabled.get()) {
            requestHeaders[HEADER_DNT] = "1"
        } else {
            requestHeaders.remove(HEADER_DNT)
        }

        if (userPreferencesDataStore.saveDataEnabled.get()) {
            requestHeaders[HEADER_SAVEDATA] = "on"
        } else {
            requestHeaders.remove(HEADER_SAVEDATA)
        }

        if (userPreferencesDataStore.removeIdentifyingHeadersEnabled.get()) {
            requestHeaders[HEADER_REQUESTED_WITH] = ""
            requestHeaders[HEADER_WAP_PROFILE] = ""
        } else {
            requestHeaders.remove(HEADER_REQUESTED_WITH)
            requestHeaders.remove(HEADER_WAP_PROFILE)
        }

        return requestHeaders
    }

    /**
     * Construct a [WebView] based on the user's preferences.
     */
    @SuppressLint("SetJavaScriptEnabled")
    fun createWebView(tabSettings: TabSettings): WebView = FilteredActionModeWebView(activity).apply {
        tag = CompositeTouchListener().also(::setOnTouchListener)

        // Keep native long-press handling for text fields and text selection.
        // Consume the native long-click only for images so WebView cannot start its
        // built-in image drag/context action; the browser's GestureDetector still
        // displays the app's image long-press menu.
        setOnLongClickListener {
            val hitType = hitTestResult?.type
            hitType == WebView.HitTestResult.IMAGE_TYPE ||
                hitType == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE
        }

        isFocusableInTouchMode = true
        isFocusable = true
        setBackgroundColor(Color.WHITE)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_YES
        }

        isScrollbarFadingEnabled = true
        isSaveEnabled = true
        overScrollMode = View.OVER_SCROLL_NEVER
        setNetworkAvailable(true)

        if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)) {
            WebSettingsCompat.setAlgorithmicDarkeningAllowed(
                settings,
                tabSettings.algorithmicDarkeningEnabled
            )
        } else if (WebViewFeature.isFeatureSupported(WebViewFeature.FORCE_DARK)) {
            // Remove when minSdk >= 33
            @Suppress("DEPRECATION")
            WebSettingsCompat.setForceDark(settings, WebSettingsCompat.FORCE_DARK_ON)
        }
        settings.mediaPlaybackRequiresUserGesture = true

        // Block insecure HTTP subresources inside HTTPS pages in both normal and incognito tabs.
        // Top-level HTTP navigation remains available after the browser's explicit warning.
        settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW

        settings.domStorageEnabled = true
        // Remove when minSdk >= 35
        @Suppress("DEPRECATION")
        settings.databaseEnabled = true
        settings.cacheMode = WebSettings.LOAD_DEFAULT

        settings.setSupportZoom(true)
        settings.builtInZoomControls = true
        settings.displayZoomControls = false
        settings.allowContentAccess = true
        settings.allowFileAccess = true
        settings.offscreenPreRaster = false

        val modifiesHeaders = tabSettings.doNotTrackEnabled
            || tabSettings.saveDataEnabled
            || tabSettings.removeIdentifyingHeadersEnabled

        settings.defaultTextEncodingName = tabSettings.textEncoding
        setColorMode(Paint(), tabSettings.renderingMode)

        if (!incognitoMode) {
            settings.setGeolocationEnabled(tabSettings.locationEnabled)
        } else {
            settings.setGeolocationEnabled(false)
        }

        settings.userAgentString = tabSettings.userAgent

        if (tabSettings.javaScriptEnabled) {
            settings.javaScriptEnabled = true
            settings.javaScriptCanOpenWindowsAutomatically = true
        } else {
            settings.javaScriptEnabled = false
            settings.javaScriptCanOpenWindowsAutomatically = false
        }

        if (tabSettings.textReflowEnabled) {
            settings.layoutAlgorithm = WebSettings.LayoutAlgorithm.NORMAL
            try {
                settings.layoutAlgorithm = WebSettings.LayoutAlgorithm.TEXT_AUTOSIZING
            } catch (e: Exception) {
                // This shouldn't be necessary, but there are a number
                // of KitKat devices that crash trying to set this
                logger.log(TAG, "Problem setting LayoutAlgorithm to TEXT_AUTOSIZING")
            }
        } else {
            settings.layoutAlgorithm = WebSettings.LayoutAlgorithm.NORMAL
        }

        settings.blockNetworkImage = tabSettings.blockImagesEnabled
        // Modifying headers causes SEGFAULTS, so disallow multi window if headers are enabled.
        settings.setSupportMultipleWindows(tabSettings.popupsEnabled && !modifiesHeaders)

        settings.useWideViewPort = tabSettings.useWideViewPortEnabled
        settings.loadWithOverviewMode = tabSettings.overviewModeEnabled
        settings.textZoom = when (tabSettings.textSize) {
            TextSize.XX_LARGE -> 200
            TextSize.X_LARGE -> 150
            TextSize.LARGE -> 125
            TextSize.MEDIUM -> 100
            TextSize.SMALL -> 75
            TextSize.X_SMALL -> 50
        }

        // Preserve first-party login sessions; third-party cookies remain controlled by the
        // existing user preference rather than being disabled globally.
        CookieManager.getInstance().setAcceptCookie(tabSettings.cookiesEnabled)

        CookieManager.getInstance().setAcceptThirdPartyCookies(
            this,
            !tabSettings.blockThirdPartyCookiesEnabled
        )
    }

    private fun WebView.setColorMode(paint: Paint, mode: RenderingMode) {
        when (mode) {
            RenderingMode.NORMAL -> {
                paint.colorFilter = null
                // setLayerType(View.LAYER_TYPE_SOFTWARE, null) // Some devices get segfaults
                // in the WebView with Hardware Acceleration enabled,
                // the only fix is to disable hardware rendering
                setLayerType(View.LAYER_TYPE_NONE, null)
            }

            RenderingMode.INVERTED -> {
                val filterInvert = ColorMatrixColorFilter(
                    negativeColorArray
                )
                paint.colorFilter = filterInvert
                setLayerType(View.LAYER_TYPE_HARDWARE, paint)
            }

            RenderingMode.GRAYSCALE -> {
                val cm = ColorMatrix()
                cm.setSaturation(0f)
                val filterGray = ColorMatrixColorFilter(cm)
                paint.colorFilter = filterGray
                setLayerType(View.LAYER_TYPE_HARDWARE, paint)
            }

            RenderingMode.INVERTED_GRAYSCALE -> {
                val matrix = ColorMatrix()
                matrix.set(negativeColorArray)
                val matrixGray = ColorMatrix()
                matrixGray.setSaturation(0f)
                val concat = ColorMatrix()
                concat.setConcat(matrix, matrixGray)
                val filterInvertGray = ColorMatrixColorFilter(concat)
                paint.colorFilter = filterInvertGray
                setLayerType(View.LAYER_TYPE_HARDWARE, paint)
            }

            RenderingMode.INCREASE_CONTRAST -> {
                val increaseHighContrast = ColorMatrixColorFilter(increaseContrastColorArray)
                paint.colorFilter = increaseHighContrast
                setLayerType(View.LAYER_TYPE_HARDWARE, paint)
            }
        }
    }

    companion object {
        private const val TAG = "WebViewFactory"

        const val HEADER_REQUESTED_WITH = "X-Requested-With"
        const val HEADER_WAP_PROFILE = "X-Wap-Profile"
        private const val HEADER_DNT = "DNT"
        private const val HEADER_SAVEDATA = "Save-Data"

        private val negativeColorArray = floatArrayOf(
            -1.0f, 0f, 0f, 0f, 255f, // red
            0f, -1.0f, 0f, 0f, 255f, // green
            0f, 0f, -1.0f, 0f, 255f, // blue
            0f, 0f, 0f, 1.0f, 0f // alpha
        )
        private val increaseContrastColorArray = floatArrayOf(
            2.0f, 0f, 0f, 0f, -160f, // red
            0f, 2.0f, 0f, 0f, -160f, // green
            0f, 0f, 2.0f, 0f, -160f, // blue
            0f, 0f, 0f, 1.0f, 0f // alpha
        )
    }

}
