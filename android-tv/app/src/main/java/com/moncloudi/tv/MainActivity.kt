package com.moncloudi.tv

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.moncloudi.tv.ui.MonCloudiTvRoot

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        val deepLink: Pair<String, String>? = intent?.data?.takeIf { it.scheme == "moncloudi" && it.host == "open" }?.let { uri ->
            val api = uri.getQueryParameter("api")?.takeIf { it.isNotBlank() }
            val url = uri.getQueryParameter("url")?.takeIf { it.isNotBlank() }
            if (api != null && url != null) api to url else null
        }
        setContent {
            MonCloudiTvRoot(initialDeepLink = deepLink)
        }
    }
}
