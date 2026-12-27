package com.auravyn.music.auth

import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import java.security.MessageDigest

/**
 * Native Android WebView login for YouTube Music.
 * Captures session cookies ONLY on-device so you can store them inside
 * EncryptedSharedPreferences and sign InnerTube requests locally.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun YtMusicAuthWebView(
    onCookiesCaptured: (String) -> Unit,
    onClose: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text("YouTube Music Sign In", style = MaterialTheme.typography.titleMedium)
            TextButton(onClick = onClose) { Text("Close") }
        }

        AndroidView(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            factory = { ctx ->
                WebView(ctx).apply {
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    CookieManager.getInstance().setAcceptCookie(true)
                    CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)

                    webViewClient = object : WebViewClient() {
                        override fun onPageFinished(view: WebView?, url: String?) {
                            super.onPageFinished(view, url)
                            val cookies = CookieManager.getInstance().getCookie("https://music.youtube.com").orEmpty()
                            if (cookies.contains("SAPISID=") || cookies.contains("__Secure-3PAPISID=")) {
                                onCookiesCaptured(cookies)
                            }
                        }
                    }
                    loadUrl("https://accounts.google.com/ServiceLogin?continue=https://music.youtube.com/")
                }
            }
        )
    }
}

object InnerTubeSigner {
    fun buildSapisidHash(sapisid: String, origin: String = "https://music.youtube.com"): String {
        val ts = System.currentTimeMillis() / 1000L
        val raw = "$ts $sapisid $origin"
        val digest = MessageDigest.getInstance("SHA-1").digest(raw.toByteArray())
        val hex = digest.joinToString("") { "%02x".format(it) }
        return "SAPISIDHASH ${ts}_$hex"
    }
}
