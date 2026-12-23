package pl.wrzuta

import android.annotation.SuppressLint
import android.app.Activity
import android.content.pm.ActivityInfo
import android.graphics.Color
import android.view.View
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect

/** YouTube asks embedding apps to identify themselves with their application id as the origin. */
private const val EMBED_ORIGIN = "https://pl.wrzuta"

/** A video to show in YouTube's own embedded player, starting at [startSeconds]. */
internal data class EmbeddedVideo(val url: String, val startSeconds: Long = 0)

/** Page holding YouTube's embedded player, or null when [EmbeddedVideo.url] is not a YouTube video. */
internal fun embedPage(video: EmbeddedVideo, language: String): String? {
    val id = youtubeVideoId(video.url) ?: return null
    val hl = language.takeIf { it.matches(Regex("[a-zA-Z]{2,3}")) } ?: "en"
    val source = "https://www.youtube.com/embed/$id?autoplay=1&amp;playsinline=1&amp;rel=0&amp;hl=$hl" +
        "&amp;start=${video.startSeconds.coerceAtLeast(0)}&amp;enablejsapi=1&amp;origin=$EMBED_ORIGIN"
    return """<!DOCTYPE html><html><head><meta name="viewport" content="width=device-width,initial-scale=1">
<style>html,body{margin:0;height:100%;background:#000;overflow:hidden}iframe{border:0;width:100%;height:100%}</style></head>
<body><iframe id="p" src="$source" allow="autoplay; encrypted-media; fullscreen" allowfullscreen
referrerpolicy="strict-origin-when-cross-origin"></iframe>
<script>var player;function onYouTubeIframeAPIReady(){player=new YT.Player('p')}
function seconds(){return player&&player.getCurrentTime?Math.floor(player.getCurrentTime()||0):0}</script>
<script src="https://www.youtube.com/iframe_api"></script></body></html>"""
}

/**
 * YouTube's official embedded player. Used when YouTube refuses to give this network's address a
 * stream, because its own player may still be served there. It pauses when the app is left.
 */
@SuppressLint("SetJavaScriptEnabled") // The page is built here and only frames youtube.com.
@Composable
internal fun YouTubeEmbed(
    video: EmbeddedVideo,
    onOpenExternally: (String) -> Unit,
    onPosition: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    val activity = LocalActivity.current ?: return
    val openLink by rememberUpdatedState(onOpenExternally)
    val report by rememberUpdatedState(onPosition)
    key(video) {
        var web by remember { mutableStateOf<WebView?>(null) }
        var isFullscreen by remember { mutableStateOf(false) }
        val fullscreen = remember { EmbedFullscreen(activity) { isFullscreen = it } }
        LifecycleEventEffect(Lifecycle.Event.ON_STOP) { web?.onPause() }
        LifecycleEventEffect(Lifecycle.Event.ON_START) { web?.onResume() }
        // Remembered so that Wrzuta's own player can continue from the same place.
        LaunchedEffect(web) {
            while (web != null) {
                kotlinx.coroutines.delay(2_000)
                web?.evaluateJavascript("window.seconds?seconds():0") { value ->
                    value?.toDoubleOrNull()?.toLong()?.takeIf { it > 0 }?.let(report)
                }
            }
        }
        AndroidView(
            factory = { context ->
                WebView(context).apply {
                    setBackgroundColor(Color.BLACK)
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.mediaPlaybackRequiresUserGesture = false
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    webChromeClient = fullscreen
                    webViewClient = object : WebViewClient() {
                        // Links such as "Watch on YouTube" leave the player instead of replacing it.
                        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                            if (!request.isForMainFrame) return false
                            if (request.url.scheme == "https" && request.hasGesture()) openLink(request.url.toString())
                            return true
                        }

                        // Without this a crash of the WebView process would take the whole app down.
                        override fun onRenderProcessGone(
                            view: WebView, detail: android.webkit.RenderProcessGoneDetail
                        ): Boolean {
                            fullscreen.exit()
                            (view.parent as? ViewGroup)?.removeView(view)
                            if (web === view) web = null
                            view.destroy()
                            return true
                        }
                    }
                    embedPage(video, java.util.Locale.getDefault().language)?.let {
                        loadDataWithBaseURL(EMBED_ORIGIN, it, "text/html", "utf-8", null)
                    }
                    web = this
                }
            },
            modifier = modifier,
            onRelease = { view ->
                fullscreen.exit()
                if (web != null) {
                    web = null
                    view.destroy()
                }
            }
        )
        BackHandler(isFullscreen) { fullscreen.exit() }
    }
}

/** Puts the embedded player's own full-screen view over the activity. */
private class EmbedFullscreen(
    private val activity: Activity,
    private val onChange: (Boolean) -> Unit
) : WebChromeClient() {
    private var shown: View? = null
    private var callback: CustomViewCallback? = null

    override fun onShowCustomView(view: View, callback: CustomViewCallback) {
        if (shown != null) {
            callback.onCustomViewHidden()
            return
        }
        shown = view
        this.callback = callback
        view.setBackgroundColor(Color.BLACK)
        (activity.window.decorView as ViewGroup).addView(view, FrameLayout.LayoutParams(-1, -1))
        view.keepScreenOn = true
        activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        with(WindowCompat.getInsetsController(activity.window, activity.window.decorView)) {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
        onChange(true)
    }

    override fun onHideCustomView() = exit()

    fun exit() {
        val view = shown ?: return
        val done = callback
        shown = null
        callback = null
        (view.parent as? ViewGroup)?.removeView(view)
        activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        WindowCompat.getInsetsController(activity.window, activity.window.decorView)
            .show(WindowInsetsCompat.Type.systemBars())
        onChange(false)
        done?.onCustomViewHidden()
    }
}
