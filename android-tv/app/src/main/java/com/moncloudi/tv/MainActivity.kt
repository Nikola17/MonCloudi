package com.moncloudi.tv

import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.mutableStateOf
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.moncloudi.tv.ui.MonCloudiTvRoot

class MainActivity : ComponentActivity() {
    private val pendingDeepLink = mutableStateOf<Pair<String, String>?>(null)

    private fun parseDeepLink(intent: Intent?): Pair<String, String>? =
        intent?.data?.takeIf { it.scheme == "moncloudi" && it.host == "open" }?.let { uri ->
            val api = uri.getQueryParameter("api")?.takeIf { it.isNotBlank() }
            val url = uri.getQueryParameter("url")?.takeIf { it.isNotBlank() }
            if (api != null && url != null) api to url else null
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        pendingDeepLink.value = parseDeepLink(intent)
        setContent {
            MonCloudiTvRoot(
                deepLink = pendingDeepLink.value,
                onDeepLinkConsumed = { pendingDeepLink.value = null },
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        parseDeepLink(intent)?.let { pendingDeepLink.value = it }
    }
}
