package com.example

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.Uri
import android.net.http.SslError
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.*
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.ui.theme.MyApplicationTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

class MainActivity : ComponentActivity() {

    // File Chooser state for <input type="file">
    var fileChooserCallback: ValueCallback<Array<Uri>>? = null

    // Permission and Geolocation states for HTML5 camera/mic/location APIs
    var permissionRequest: PermissionRequest? = null
    var geolocationOrigin: String? = null
    var geolocationCallback: GeolocationPermissions.Callback? = null

    // Network connectivity stream
    private val _isNetworkAvailable = MutableStateFlow(true)
    val isNetworkAvailableState = _isNetworkAvailable.asStateFlow()
    private lateinit var connectivityManager: ConnectivityManager

    // Activity Result Launcher for File upload
    val fileChooserLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val intentData = result.data
        val uris = WebChromeClient.FileChooserParams.parseResult(result.resultCode, intentData)
        fileChooserCallback?.onReceiveValue(uris)
        fileChooserCallback = null
    }

    // Activity Result Launcher for Camera and Microphone HTML5 permissions
    val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val grantedList = mutableListOf<String>()
        results.forEach { (perm, isGranted) ->
            if (isGranted) {
                if (perm == Manifest.permission.CAMERA) {
                    grantedList.add(PermissionRequest.RESOURCE_VIDEO_CAPTURE)
                }
                if (perm == Manifest.permission.RECORD_AUDIO) {
                    grantedList.add(PermissionRequest.RESOURCE_AUDIO_CAPTURE)
                }
            }
        }
        if (grantedList.isNotEmpty()) {
            permissionRequest?.grant(grantedList.toTypedArray())
        } else {
            permissionRequest?.deny()
        }
        permissionRequest = null
    }

    // Activity Result Launcher for HTML5 Geolocation API
    val locationLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val fineGranted = results[Manifest.permission.ACCESS_FINE_LOCATION] ?: false
        val coarseGranted = results[Manifest.permission.ACCESS_COARSE_LOCATION] ?: false
        if (fineGranted || coarseGranted) {
            geolocationCallback?.invoke(geolocationOrigin, true, false)
        } else {
            geolocationCallback?.invoke(geolocationOrigin, false, false)
        }
        geolocationOrigin = null
        geolocationCallback = null
    }

    // Network callback to detect connectivity state in real-time
    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            _isNetworkAvailable.value = true
        }

        override fun onLost(network: Network) {
            _isNetworkAvailable.value = false
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        connectivityManager = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        checkInitialNetworkState()
        registerNetworkCallback()

        setContent {
            MyApplicationTheme {
                val isDark = isSystemInDarkTheme()
                val isNetworkAvailable by isNetworkAvailableState.collectAsState()

                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    BigBajarAppShell(
                        activity = this@MainActivity,
                        isSystemDarkMode = isDark,
                        isNetworkConnected = isNetworkAvailable
                    )
                }
            }
        }
    }

    private fun checkInitialNetworkState() {
        val activeNetwork = connectivityManager.activeNetwork
        val capabilities = connectivityManager.getNetworkCapabilities(activeNetwork)
        _isNetworkAvailable.value = capabilities?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    }

    private fun registerNetworkCallback() {
        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()
        connectivityManager.registerNetworkCallback(request, networkCallback)
    }

    override fun onDestroy() {
        super.onDestroy()
        try {
            connectivityManager.unregisterNetworkCallback(networkCallback)
        } catch (e: Exception) {
            // Callback might not be registered or already released
        }
    }

    /**
     * Prevents screenshots only on pages requiring sensitive forms or auth flows.
     */
    fun updateSecurityFlags(url: String) {
        val isSensitive = url.contains("login", ignoreCase = true) ||
                url.contains("signin", ignoreCase = true) ||
                url.contains("register", ignoreCase = true) ||
                url.contains("signup", ignoreCase = true) ||
                url.contains("profile", ignoreCase = true) ||
                url.contains("account", ignoreCase = true) ||
                url.contains("checkout", ignoreCase = true)

        if (isSensitive) {
            window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }
}

/**
 * Main application shell managing Splash Screen, WebView integration, and Offline Handling.
 */
@Composable
fun BigBajarAppShell(
    activity: MainActivity,
    isSystemDarkMode: Boolean,
    isNetworkConnected: Boolean
) {
    var isSplashVisible by remember { mutableStateOf(true) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var isLoading by remember { mutableStateOf(true) }
    var progress by remember { mutableStateOf(0) }
    var hasError by remember { mutableStateOf(false) }
    var canGoBack by remember { mutableStateOf(false) }
    var currentUrl by remember { mutableStateOf("https://bigbajar.vercel.app") }

    // Start a splash timer of 2.5 seconds (2500ms)
    LaunchedEffect(Unit) {
        delay(2500)
        isSplashVisible = false
    }

    // Dynamic error state handling when network reconnects
    LaunchedEffect(isNetworkConnected) {
        if (isNetworkConnected && hasError) {
            hasError = false
            webViewRef?.reload()
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        // Main Web View and Application Interface
        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
        ) {
            // Linear loading progress indicator
            if (isLoading && !hasError && !isSplashVisible) {
                LinearProgressIndicator(
                    progress = { progress / 100f },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp)
                        .testTag("loading_progress_bar"),
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.surfaceVariant
                )
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            ) {
                if (hasError || !isNetworkConnected) {
                    NoInternetScreen(
                        modifier = Modifier.fillMaxSize(),
                        onRetry = {
                            if (isNetworkConnected) {
                                hasError = false
                                webViewRef?.reload()
                            } else {
                                Toast.makeText(activity, "Still no internet connection", Toast.LENGTH_SHORT).show()
                            }
                        }
                    )
                } else {
                    WebViewContainer(
                        url = "https://bigbajar.vercel.app",
                        activity = activity,
                        isSystemDarkMode = isSystemDarkMode,
                        onWebViewCreated = { webViewRef = it },
                        onLoadingStateChanged = { loading, currentProgress ->
                            isLoading = loading
                            progress = currentProgress
                        },
                        onErrorOccurred = { hasError = true },
                        onNavigationHistoryChanged = { backAvailable, url ->
                            canGoBack = backAvailable
                            currentUrl = url
                        }
                    )
                }
            }
        }

        // Back Handler implementation - Go back inside WebView if possible, otherwise exit
        BackHandler(enabled = canGoBack && !hasError && !isSplashVisible) {
            if (webViewRef?.canGoBack() == true) {
                webViewRef?.goBack()
            }
        }

        // Animated overlay for the brand Splash Screen
        AnimatedVisibility(
            visible = isSplashVisible,
            enter = fadeIn(),
            exit = fadeOut()
        ) {
            SplashScreen(modifier = Modifier.fillMaxSize())
        }
    }
}

/**
 * Android WebView Composable integration.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun WebViewContainer(
    url: String,
    activity: MainActivity,
    isSystemDarkMode: Boolean,
    onWebViewCreated: (WebView) -> Unit,
    onLoadingStateChanged: (Boolean, Int) -> Unit,
    onErrorOccurred: () -> Unit,
    onNavigationHistoryChanged: (Boolean, String) -> Unit
) {
    val context = LocalContext.current

    AndroidView(
        factory = { ctx ->
            WebView(ctx).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )

                // Transparent background to prevent raw white flashes
                setBackgroundColor(android.graphics.Color.TRANSPARENT)

                // Enable Cookies and Third-party Cookies
                val webViewInstance = this
                CookieManager.getInstance().apply {
                    setAcceptCookie(true)
                    setAcceptThirdPartyCookies(webViewInstance, true)
                }

                // Core WebView Settings
                settings.apply {
                    javaScriptEnabled = true
                    domStorageEnabled = true
                    useWideViewPort = true
                    loadWithOverviewMode = true
                    setSupportZoom(true)
                    builtInZoomControls = true
                    displayZoomControls = false // Hide the standard system zoom overlay controls
                    cacheMode = WebSettings.LOAD_DEFAULT
                    mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                    allowFileAccess = true
                    allowContentAccess = true
                }

                // Apply dynamic Force Dark Mode for system theme integration
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    @Suppress("DEPRECATION")
                    settings.forceDark = if (isSystemDarkMode) {
                        WebSettings.FORCE_DARK_ON
                    } else {
                        WebSettings.FORCE_DARK_OFF
                    }
                }

                // Download Listener using system DownloadManager
                setDownloadListener { downloadUrl, userAgent, contentDisposition, mimeType, _ ->
                    try {
                        val request = DownloadManager.Request(Uri.parse(downloadUrl)).apply {
                            setMimeType(mimeType)
                            addRequestHeader("User-Agent", userAgent)
                            // Retain cookie sessions for downloads
                            val cookies = CookieManager.getInstance().getCookie(downloadUrl)
                            addRequestHeader("Cookie", cookies)
                            setDescription("Downloading file...")
                            setTitle(URLUtil.guessFileName(downloadUrl, contentDisposition, mimeType))
                            setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                            setDestinationInExternalPublicDir(
                                Environment.DIRECTORY_DOWNLOADS,
                                URLUtil.guessFileName(downloadUrl, contentDisposition, mimeType)
                            )
                        }
                        val dm = ctx.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
                        dm.enqueue(request)
                        Toast.makeText(ctx, "Download started...", Toast.LENGTH_SHORT).show()
                    } catch (e: Exception) {
                        Toast.makeText(ctx, "Download failed: ${e.message}", Toast.LENGTH_LONG).show()
                    }
                }

                // Attach WebChromeClient to process permissions, progress, and file uploads
                webChromeClient = object : WebChromeClient() {
                    override fun onProgressChanged(view: WebView?, newProgress: Int) {
                        super.onProgressChanged(view, newProgress)
                        onLoadingStateChanged(newProgress < 100, newProgress)
                    }

                    override fun onShowFileChooser(
                        webView: WebView?,
                        filePathCallback: ValueCallback<Array<Uri>>?,
                        fileChooserParams: FileChooserParams?
                    ): Boolean {
                        activity.fileChooserCallback?.onReceiveValue(null)
                        activity.fileChooserCallback = filePathCallback
                        try {
                            val intent = fileChooserParams?.createIntent()
                            if (intent != null) {
                                activity.fileChooserLauncher.launch(intent)
                            } else {
                                activity.fileChooserCallback?.onReceiveValue(null)
                                activity.fileChooserCallback = null
                                return false
                            }
                        } catch (e: Exception) {
                            activity.fileChooserCallback?.onReceiveValue(null)
                            activity.fileChooserCallback = null
                            return false
                        }
                        return true
                    }

                    override fun onPermissionRequest(request: PermissionRequest?) {
                        val resources = request?.resources ?: return
                        activity.permissionRequest = request
                        val androidPermissions = mutableListOf<String>()
                        for (res in resources) {
                            if (res == PermissionRequest.RESOURCE_VIDEO_CAPTURE) {
                                androidPermissions.add(Manifest.permission.CAMERA)
                            }
                            if (res == PermissionRequest.RESOURCE_AUDIO_CAPTURE) {
                                androidPermissions.add(Manifest.permission.RECORD_AUDIO)
                            }
                        }
                        if (androidPermissions.isNotEmpty()) {
                            activity.permissionLauncher.launch(androidPermissions.toTypedArray())
                        } else {
                            request.grant(resources)
                        }
                    }

                    override fun onGeolocationPermissionsShowPrompt(
                        origin: String?,
                        callback: GeolocationPermissions.Callback?
                    ) {
                        activity.geolocationOrigin = origin
                        activity.geolocationCallback = callback
                        activity.locationLauncher.launch(
                            arrayOf(
                                Manifest.permission.ACCESS_FINE_LOCATION,
                                Manifest.permission.ACCESS_COARSE_LOCATION
                            )
                        )
                    }
                }

                // Attach WebViewClient to override navigation and handle SSL issues safely
                webViewClient = object : WebViewClient() {
                    override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                        super.onPageStarted(view, url, favicon)
                        onLoadingStateChanged(true, 15)
                        url?.let {
                            activity.updateSecurityFlags(it)
                            onNavigationHistoryChanged(view?.canGoBack() == true, it)
                        }
                    }

                    override fun onPageFinished(view: WebView?, url: String?) {
                        super.onPageFinished(view, url)
                        onLoadingStateChanged(false, 100)
                        url?.let {
                            activity.updateSecurityFlags(it)
                            onNavigationHistoryChanged(view?.canGoBack() == true, it)
                        }
                    }

                    override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                        super.doUpdateVisitedHistory(view, url, isReload)
                        url?.let {
                            activity.updateSecurityFlags(it)
                            onNavigationHistoryChanged(view?.canGoBack() == true, it)
                        }
                    }

                    @Deprecated("Deprecated in Java", ReplaceWith("shouldOverrideUrlLoading"))
                    override fun shouldOverrideUrlLoading(view: WebView?, url: String?): Boolean {
                        if (url == null) return false
                        return handleLinkOverride(ctx, url)
                    }

                    override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                        val requestUrl = request?.url?.toString() ?: return false
                        return handleLinkOverride(ctx, requestUrl)
                    }

                    override fun onReceivedError(
                        view: WebView?,
                        request: WebResourceRequest?,
                        error: WebResourceError?
                    ) {
                        super.onReceivedError(view, request, error)
                        // Only trigger main-frame load failures (ignore minor asset load errors)
                        if (request?.isForMainFrame == true) {
                            onErrorOccurred()
                        }
                    }

                    @SuppressLint("WebViewClientOnReceivedSslError")
                    override fun onReceivedSslError(
                        view: WebView?,
                        handler: SslErrorHandler?,
                        error: SslError?
                    ) {
                        // Display a professional Material Alert Dialog warning the user of SSL issues
                        val builder = AlertDialog.Builder(ctx)
                        builder.setTitle("Security Warning")
                        builder.setMessage("This connection is not secure. A security certificate error occurred. Would you like to proceed anyway?")
                        builder.setPositiveButton("Proceed") { _, _ -> handler?.proceed() }
                        builder.setNegativeButton("Cancel") { _, _ -> handler?.cancel() }
                        builder.setCancelable(false)
                        val dialog = builder.create()
                        dialog.show()
                    }
                }

                loadUrl(url)
                onWebViewCreated(this)
            }
        },
        modifier = Modifier.fillMaxSize()
    )
}

/**
 * Custom intent router to handle telephone calls, emails, WhatsApp, Telegram, Google Maps, etc.
 */
private fun handleLinkOverride(context: Context, url: String): Boolean {
    // Keep user inside the app if URL belongs to BigBajar
    if (url.startsWith("http://bigbajar.vercel.app") ||
        url.startsWith("https://bigbajar.vercel.app") ||
        (url.contains("vercel.app") && url.contains("bigbajar"))
    ) {
        return false // Load inside WebView
    }

    // Launch external URLs or native integrations (Maps, WhatsApp, Phone, Emails, YouTube)
    try {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
        context.startActivity(intent)
        return true
    } catch (e: Exception) {
        if (url.startsWith("intent:")) {
            try {
                val parsedIntent = Intent.parseUri(url, Intent.URI_INTENT_SCHEME)
                val fallbackUrl = parsedIntent.getStringExtra("browser_fallback_url")
                if (fallbackUrl != null) {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(fallbackUrl)))
                    return true
                }
                val pkgName = parsedIntent.`package`
                if (pkgName != null) {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$pkgName")))
                    return true
                }
            } catch (ex: Exception) {
                Toast.makeText(context, "No app available to handle this request", Toast.LENGTH_SHORT).show()
            }
        } else {
            Toast.makeText(context, "Could not open external link", Toast.LENGTH_SHORT).show()
        }
    }
    return true
}

/**
 * Beautiful, modern Material 3 No Internet Connection Composable Screen.
 */
@Composable
fun NoInternetScreen(
    modifier: Modifier = Modifier,
    onRetry: () -> Unit
) {
    Column(
        modifier = modifier
            .background(MaterialTheme.colorScheme.background)
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .size(96.dp)
                .background(MaterialTheme.colorScheme.errorContainer, shape = CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Default.Warning,
                contentDescription = "No Internet Connection",
                modifier = Modifier.size(48.dp),
                tint = MaterialTheme.colorScheme.onErrorContainer
            )
        }

        Spacer(modifier = Modifier.height(24.dp))

        Text(
            text = "No Connection Available",
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onBackground,
            textAlign = TextAlign.Center
        )

        Spacer(modifier = Modifier.height(8.dp))

        Text(
            text = "Please check your network settings and try again. BigBajar will automatically reload once connection is restored.",
            fontSize = 15.sp,
            color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.7f),
            textAlign = TextAlign.Center,
            lineHeight = 20.sp,
            modifier = Modifier.padding(horizontal = 16.dp)
        )

        Spacer(modifier = Modifier.height(32.dp))

        Button(
            onClick = onRetry,
            modifier = Modifier
                .fillMaxWidth(0.6f)
                .height(48.dp)
                .testTag("retry_connection_button"),
            colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary
            ),
            shape = RoundedCornerShape(24.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                Icon(
                    imageVector = Icons.Default.Refresh,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "Retry Now",
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 16.sp
                )
            }
        }
    }
}

/**
 * Premium custom Splash Screen Composable with high-quality animated transition.
 */
@Composable
fun SplashScreen(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier.background(Color(0xFF0B192C)), // Beautiful brand deep blue background
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Box(
                modifier = Modifier
                    .size(140.dp)
                    .clip(RoundedCornerShape(32.dp))
                    .background(Color(0xFF1E3E62))
                    .padding(4.dp),
                contentAlignment = Alignment.Center
            ) {
                Image(
                    painter = painterResource(id = R.drawable.bigbajar_logo),
                    contentDescription = "BigBajar Logo",
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(RoundedCornerShape(28.dp)),
                    contentScale = ContentScale.Crop
                )
            }

            Spacer(modifier = Modifier.height(24.dp))

            Text(
                text = "BigBajar",
                fontSize = 28.sp,
                fontWeight = FontWeight.ExtraBold,
                color = Color.White,
                letterSpacing = 1.sp
            )

            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = "Your Ultimate Shopping Destination",
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                color = Color.White.copy(alpha = 0.6f)
            )

            Spacer(modifier = Modifier.height(48.dp))

            CircularProgressIndicator(
                modifier = Modifier.size(36.dp),
                color = Color(0xFFFF7648), // Warm primary orange indicator
                strokeWidth = 3.dp
            )
        }
    }
}
