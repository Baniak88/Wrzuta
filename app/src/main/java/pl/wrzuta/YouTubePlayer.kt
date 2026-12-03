package pl.wrzuta

import android.annotation.SuppressLint
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import org.json.JSONObject
import java.net.URI
import java.util.Locale

private val videoIdPattern = Regex("[a-zA-Z0-9_-]{11}")

internal fun youtubeVideoId(url: String): String? {
    val uri = runCatching { URI(url) }.getOrNull() ?: return null
    if (uri.scheme != "https" || uri.rawUserInfo != null || uri.port !in listOf(-1, 443)) return null
    val segments = uri.path.orEmpty().split('/').filter(String::isNotEmpty)
    val id = when (uri.host?.lowercase(Locale.ROOT)) {
        "youtu.be" -> segments.singleOrNull()
        "youtube.com", "www.youtube.com", "m.youtube.com" -> when {
            segments == listOf("watch") -> uri.rawQuery.orEmpty().split('&')
                .singleOrNull { it.startsWith("v=") }?.substringAfter('=')
            segments.size == 2 && segments.first() in listOf("shorts", "live", "embed") -> segments.last()
            else -> null
        }
        else -> null
    }
    return id?.takeIf(videoIdPattern::matches)
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun YouTubePlayer(videoId: String, portrait: Boolean) {
    key(videoId) {
        val errorText = stringResource(R.string.youtube_embed_unavailable)
        var webView by remember { mutableStateOf<WebView?>(null) }
        var failed by remember { mutableStateOf(false) }

        LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) {
            webView?.evaluateJavascript("window.pauseVideo && window.pauseVideo()", null)
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            if (failed) {
                Text(errorText)
            } else {
                val playerHeight = if (portrait) maxWidth * 1.25f else maxWidth * (9f / 16f)
                AndroidView(
                    modifier = Modifier.fillMaxWidth().height(playerHeight.coerceAtLeast(200.dp)),
                    factory = { context ->
                        val origin = "https://${context.packageName}"
                        WebView(context).apply {
                            webView = this
                            setBackgroundColor(android.graphics.Color.BLACK)
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.allowFileAccess = false
                            settings.allowContentAccess = false
                            settings.mediaPlaybackRequiresUserGesture = false
                            webViewClient = object : WebViewClient() {
                                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                                    request.isForMainFrame

                                override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                                    if (request.isForMainFrame) failed = true
                                }
                            }
                            loadDataWithBaseURL(origin, embedPage(videoId, origin, errorText), "text/html", "UTF-8", null)
                        }
                    },
                    onRelease = { view ->
                        webView = null
                        view.stopLoading()
                        view.destroy()
                    },
                    update = {}
                )
            }
        }
    }
}

private fun embedPage(videoId: String, origin: String, errorText: String): String = """
    <!doctype html>
    <html><head><meta name="viewport" content="width=device-width, initial-scale=1">
    <meta name="referrer" content="strict-origin-when-cross-origin">
    <style>
    html,body,#player { margin:0; width:100%; height:100%; background:#000; color:#fff }
    #error { position:absolute; inset:0; padding:16px; box-sizing:border-box; font:16px sans-serif }
    </style></head><body>
    <div id="player"></div><p id="error" hidden></p>
    <script>
    let player;
    function showError() {
        const message = document.getElementById('error');
        message.textContent = ${JSONObject.quote(errorText).replace("<", "\\u003c")};
        message.hidden = false;
    }
    function pauseVideo() { if (player && player.pauseVideo) player.pauseVideo(); }
    function onYouTubeIframeAPIReady() {
        player = new YT.Player('player', {
            height: '100%', width: '100%', videoId: '$videoId',
            playerVars: { autoplay: 1, playsinline: 1, fs: 0, origin: '$origin' },
            events: { onError: showError, onReady: () => { if (document.hidden) pauseVideo(); } }
        });
    }
    document.addEventListener('visibilitychange', () => { if (document.hidden) pauseVideo(); });
    </script>
    <script src="https://www.youtube.com/iframe_api" onerror="showError()"></script>
    </body></html>
""".trimIndent()
