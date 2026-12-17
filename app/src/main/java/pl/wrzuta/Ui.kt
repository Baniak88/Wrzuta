package pl.wrzuta

import androidx.core.graphics.get
import android.icu.text.CompactDecimalFormat
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.imageLoader
import coil.request.ImageRequest
import java.util.Locale

/** Accent green from the design and the neutral greys used for secondary text. */
internal val Green: Color @Composable get() = MaterialTheme.colorScheme.primary
internal val Muted = Color(0xFF8C8C8C)

internal fun wrzutaDarkScheme() = darkColorScheme(
    primary = Color(0xFF5ECC6E), onPrimary = Color.White, secondary = Color(0xFF5ECC6E), onSecondary = Color.White,
    background = Color.Black, onBackground = Color.White, surface = Color.Black, onSurface = Color.White,
    surfaceVariant = Color(0xFF1A1A1A), onSurfaceVariant = Color(0xFFBDBDBD),
    surfaceContainer = Color(0xFF121212), surfaceContainerHigh = Color(0xFF1C1C1C),
    surfaceContainerHighest = Color(0xFF242424), surfaceContainerLow = Color(0xFF0C0C0C),
    secondaryContainer = Color(0xFF1F3B24), onSecondaryContainer = Color(0xFFCFF5D5),
    outline = Color(0xFF3A3A3A), outlineVariant = Color(0xFF262626)
)

internal fun wrzutaLightScheme() = lightColorScheme(
    primary = Color(0xFF2E9E43), onPrimary = Color.White, secondary = Color(0xFF2E9E43),
    background = Color(0xFFF7F8F7), surface = Color(0xFFF7F8F7), surfaceVariant = Color(0xFFE9ECE9),
    surfaceContainer = Color(0xFFEFF1EF), surfaceContainerHigh = Color(0xFFE9ECE9),
    secondaryContainer = Color(0xFFD4F1D9), onSecondaryContainer = Color(0xFF0B3814)
)

/** Best artwork for a card. Wide YouTube cards ask for the larger "hq" frame so posters stay sharp. */
internal fun Video.artwork(large: Boolean = false): Any? = when {
    url == Catalog.sample.url -> R.drawable.bunny_frame
    large && !shorts -> youtubeVideoId(url)?.let { "https://i.ytimg.com/vi/$it/hqdefault.jpg" } ?: image.ifBlank { null }
    else -> image.ifBlank { null }
}

internal fun compactNumber(value: Long): String =
    CompactDecimalFormat.getInstance(Locale.getDefault(), CompactDecimalFormat.CompactStyle.SHORT).format(value)

@Composable
internal fun viewsLabel(views: Long): String =
    if (views < 0) "" else stringResource(R.string.views_count, compactNumber(views))

/** Upload time in epoch milliseconds when known, for sorting by newest. */
internal fun Video.uploadedMillis(): Long? = when {
    uploaded.startsWith("@") -> uploaded.drop(1).toLongOrNull()
    Regex("""\d{4}-\d{2}-\d{2}T.*""").matches(uploaded) ->
        runCatching { java.time.OffsetDateTime.parse(uploaded).toInstant().toEpochMilli() }.getOrNull()
    else -> null
}

/** 0 = as delivered (relevance/recommended), 1 = newest first, 2 = most viewed first. */
internal fun List<Video>.sortedBy(order: Int): List<Video> = when (order) {
    1 -> sortedByDescending { it.uploadedMillis() ?: Long.MIN_VALUE }
    2 -> sortedByDescending { it.views }
    else -> this
}

/** Relative upload time ("2 tyg. temu") for stored "@epoch" values; plain text is shown as it is. */
internal fun uploadedText(value: String): String {
    val millis = when {
        value.startsWith("@") -> value.drop(1).toLongOrNull() ?: return ""
        // Watch pages give an ISO date such as 2026-11-15T03:00:09-08:00.
        Regex("""\d{4}-\d{2}-\d{2}T.*""").matches(value) ->
            runCatching { java.time.OffsetDateTime.parse(value).toInstant().toEpochMilli() }.getOrNull() ?: return value
        else -> return value
    }
    return android.text.format.DateUtils.getRelativeTimeSpanString(
        millis, System.currentTimeMillis(), android.text.format.DateUtils.MINUTE_IN_MILLIS
    ).toString()
}

@Composable
internal fun metaLine(video: Video, withChannel: Boolean = true): String = listOfNotNull(
    video.channel.takeIf { withChannel && it.isNotBlank() },
    viewsLabel(video.views).ifBlank { null },
    uploadedText(video.uploaded).ifBlank { null }
).joinToString(" • ")

@Composable
internal fun Artwork(model: Any?, modifier: Modifier = Modifier) {
    Box(modifier.background(MaterialTheme.colorScheme.surfaceVariant)) {
        if (model != null) AsyncImage(
            model = ImageRequest.Builder(LocalContext.current).data(model).crossfade("motion" !in LocalOptions.current.hidden).build(),
            contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop
        )
    }
}

@Composable
internal fun DurationBadge(video: Video, modifier: Modifier = Modifier) {
    if (video.duration < 0 && !video.direct) {
        Text(
            stringResource(R.string.live), modifier.padding(8.dp).clip(RoundedCornerShape(6.dp))
                .background(Color(0xFFE53935)).padding(horizontal = 6.dp, vertical = 2.dp),
            color = Color.White, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold
        )
        return
    }
    val duration = durationLabel(video.duration)
    if (duration.isNotBlank()) Text(
        duration, modifier.padding(8.dp).clip(RoundedCornerShape(6.dp))
            .background(Color.Black.copy(alpha = .78f)).padding(horizontal = 6.dp, vertical = 2.dp),
        color = Color.White, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold
    )
}

/** Four-dot menu glyph used in the design's headers. */
@Composable
internal fun DotsButton(onClick: () -> Unit, description: String) {
    IconButton(onClick, Modifier.semanticsLabel(description)) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            repeat(2) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    repeat(2) { Box(Modifier.size(4.dp).clip(CircleShape).background(MaterialTheme.colorScheme.onBackground)) }
                }
            }
        }
    }
}

internal fun Modifier.semanticsLabel(label: String) =
    semantics { contentDescription = label }

private val avatarColors = listOf(
    Color(0xFF2E7D32), Color(0xFF6A1B9A), Color(0xFFAD1457), Color(0xFF1565C0),
    Color(0xFFEF6C00), Color(0xFF00838F), Color(0xFF4E342E), Color(0xFF283593)
)

@Composable
internal fun Avatar(name: String, image: String, size: Dp, modifier: Modifier = Modifier) {
    Box(
        modifier.size(size).clip(CircleShape)
            .background(avatarColors[(name.hashCode() and Int.MAX_VALUE) % avatarColors.size]),
        contentAlignment = Alignment.Center
    ) {
        Text(
            name.trim().firstOrNull()?.uppercase() ?: "W", color = Color.White,
            fontWeight = FontWeight.Bold, fontSize = (size.value * .42f).sp
        )
        if (image.isNotBlank()) AsyncImage(
            model = ImageRequest.Builder(LocalContext.current).data(image).crossfade("motion" !in LocalOptions.current.hidden).build(),
            contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop
        )
    }
}

@Composable
internal fun SectionHeader(title: String, onSeeAll: (() -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 20.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (onSeeAll != null) TextButton(onSeeAll, colors = ButtonDefaults.textButtonColors(
            contentColor = MaterialTheme.colorScheme.onBackground)) {
            Text(stringResource(R.string.see_all), fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
internal fun ScreenTitle(title: String, modifier: Modifier = Modifier, actions: @Composable RowScope.() -> Unit = {}) {
    Row(modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 12.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        actions()
    }
}

/** Green pill call to action, as on the design's Play button. */
@Composable
internal fun GreenPill(text: String, icon: ImageVector?, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Button(
        onClick, modifier, shape = CircleShape,
        colors = ButtonDefaults.buttonColors(containerColor = Green, contentColor = Color.White),
        contentPadding = PaddingValues(horizontal = 22.dp, vertical = 10.dp)
    ) {
        if (icon != null) {
            Icon(icon, null, Modifier.size(20.dp))
            Spacer(Modifier.width(6.dp))
        }
        Text(text, fontWeight = FontWeight.Bold, fontSize = 16.sp)
    }
}

/** Dark rounded chip used for secondary actions. */
@Composable
internal fun PillAction(text: String, icon: ImageVector?, onClick: () -> Unit, active: Boolean = false) {
    Surface(
        onClick = onClick, shape = CircleShape,
        color = if (active) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = if (active) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurface
    ) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) {
                Icon(icon, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
            }
            Text(text, style = MaterialTheme.typography.labelLarge, maxLines = 1)
        }
    }
}

@Composable
internal fun GreenChip(text: String, selected: Boolean, onClick: () -> Unit) {
    Surface(
        onClick = onClick, shape = CircleShape,
        color = if (selected) Green else MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = if (selected) Color.White else MaterialTheme.colorScheme.onSurface
    ) {
        Text(text, Modifier.padding(horizontal = 16.dp, vertical = 8.dp), style = MaterialTheme.typography.labelLarge,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium)
    }
}

/** Portrait poster card from the "Popular on" carousel. */
@Composable
internal fun PosterCard(video: Video, onOpen: () -> Unit, width: Dp = 168.dp, height: Dp = 212.dp) {
    Column(Modifier.width(width).clickable(onClick = onOpen)) {
        Box(Modifier.fillMaxWidth().height(height).clip(RoundedCornerShape(20.dp))) {
            Artwork(video.artwork(large = true), Modifier.fillMaxSize())
            DurationBadge(video, Modifier.align(Alignment.BottomEnd))
        }
        Spacer(Modifier.height(10.dp))
        Text(metaLine(video, withChannel = true).ifBlank { " " }, Modifier.padding(horizontal = 2.dp), color = Muted,
            style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(2.dp))
        Text(video.title, Modifier.padding(horizontal = 2.dp), style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

/** Large round artwork like the design's "Soon" row. */
@Composable
internal fun RoundCard(video: Video, subtitle: String, onOpen: () -> Unit) {
    Column(Modifier.width(118.dp).clickable(onClick = onOpen),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Artwork(video.artwork(large = true), Modifier.size(104.dp).clip(CircleShape))
        Spacer(Modifier.height(10.dp))
        Text(video.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (subtitle.isNotBlank()) Text(subtitle, color = Muted, style = MaterialTheme.typography.bodySmall,
            textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
internal fun ChannelBubble(name: String, image: String, subtitle: String, onOpen: () -> Unit) {
    Column(Modifier.width(84.dp).clickable(onClick = onOpen),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Avatar(name, image, 64.dp)
        Spacer(Modifier.height(8.dp))
        Text(name, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center,
            maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(subtitle, color = Muted, style = MaterialTheme.typography.labelSmall, maxLines = 1)
    }
}

/** YouTube-style feed row: full-width thumbnail, channel avatar, title and metadata. */
@Composable
internal fun VideoRow(video: Video, onOpen: () -> Unit, onChannel: (() -> Unit)? = null, edgeToEdge: Boolean = false) {
    Column(Modifier.fillMaxWidth().clickable(onClick = onOpen)
        .padding(horizontal = if (edgeToEdge) 0.dp else 16.dp, vertical = if (edgeToEdge) 6.dp else 8.dp)) {
        Box(Modifier.fillMaxWidth(listOf(.65f, .82f, 1f)[LocalOptions.current.size]).align(Alignment.CenterHorizontally).aspectRatio(16f / 9f).clip(RoundedCornerShape(if (edgeToEdge) 0.dp else 18.dp))) {
            Artwork(video.artwork(large = true), Modifier.fillMaxSize())
            DurationBadge(video, Modifier.align(Alignment.BottomEnd))
            if (video.shorts) Text(
                stringResource(R.string.shorts), Modifier.align(Alignment.TopStart).padding(8.dp)
                    .clip(CircleShape).background(Green).padding(horizontal = 8.dp, vertical = 2.dp),
                color = Color.White, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold
            )
        }
        Row(Modifier.padding(top = 10.dp, start = if (edgeToEdge) 12.dp else 0.dp, end = if (edgeToEdge) 12.dp else 0.dp,
            bottom = if (edgeToEdge) 10.dp else 0.dp), verticalAlignment = Alignment.Top) {
            if (video.channel.isNotBlank()) {
                Avatar(video.channel, video.avatar, 36.dp,
                    if (onChannel != null && video.channelUrl.isNotBlank()) Modifier.clickable(onClick = onChannel) else Modifier)
                Spacer(Modifier.width(12.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(video.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                val meta = metaLine(video)
                if (meta.isNotBlank()) Text(meta, color = Muted, style = MaterialTheme.typography.bodySmall,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** Compact row used for "Up next" under the player. */
@Composable
internal fun CompactVideoRow(video: Video, onOpen: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onOpen).padding(horizontal = 16.dp, vertical = 6.dp)) {
        Box(Modifier.width(164.dp).aspectRatio(16f / 9f).clip(RoundedCornerShape(12.dp))) {
            Artwork(video.artwork(large = true), Modifier.fillMaxSize())
            DurationBadge(video, Modifier.align(Alignment.BottomEnd))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(video.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (video.channel.isNotBlank()) Text(video.channel, color = Muted, style = MaterialTheme.typography.bodySmall,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            val meta = metaLine(video, withChannel = false)
            if (meta.isNotBlank()) Text(meta, color = Muted, style = MaterialTheme.typography.bodySmall, maxLines = 1,
                overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Vertical short card with the title over a dark gradient. */
@Composable
internal fun ShortCard(video: Video, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    Box(modifier.aspectRatio(9f / 16f).clip(RoundedCornerShape(18.dp)).clickable(onClick = onOpen)) {
        Artwork(video.artwork(), Modifier.fillMaxSize())
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(
            0f to Color.Transparent, .55f to Color.Transparent, 1f to Color.Black.copy(alpha = .85f))))
        Column(Modifier.align(Alignment.BottomStart).padding(10.dp)) {
            Text(video.title, color = Color.White, style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val views = viewsLabel(video.views)
            if (views.isNotBlank()) Text(views, color = Color.White.copy(alpha = .8f), style = MaterialTheme.typography.labelSmall)
        }
        Icon(Icons.Filled.PlayArrow, null, Modifier.align(Alignment.TopEnd).padding(8.dp).size(20.dp), tint = Color.White)
    }
}

/** Pulsing placeholder shown while content is on its way. */
@Composable
internal fun Skeleton(modifier: Modifier) {
    if ("motion" in LocalOptions.current.hidden) {
        Box(modifier.background(MaterialTheme.colorScheme.surfaceContainerHighest))
        return
    }
    val transition = rememberInfiniteTransition(label = "skeleton")
    val alpha by transition.animateFloat(
        .35f, .8f, infiniteRepeatable(tween(750), RepeatMode.Reverse), label = "alpha"
    )
    Box(modifier.alpha(alpha).background(MaterialTheme.colorScheme.surfaceContainerHighest))
}

@Composable
internal fun SkeletonRows(count: Int = 3) {
    Column {
        repeat(count) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                Skeleton(Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(18.dp)))
                Row(Modifier.padding(top = 10.dp)) {
                    Skeleton(Modifier.size(36.dp).clip(CircleShape))
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Skeleton(Modifier.fillMaxWidth(.9f).height(14.dp).clip(RoundedCornerShape(4.dp)))
                        Skeleton(Modifier.fillMaxWidth(.55f).height(12.dp).clip(RoundedCornerShape(4.dp)))
                    }
                }
            }
        }
    }
}

@Composable
internal fun ErrorRow(onRetry: () -> Unit) {
    Surface(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Row(Modifier.padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.catalog_error), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            TextButton(onRetry) { Text(stringResource(R.string.retry), color = Green, fontWeight = FontWeight.Bold) }
        }
    }
}

@Composable
internal fun EmptyText(text: String) {
    Text(text, Modifier.fillMaxWidth().padding(32.dp), color = Muted, textAlign = TextAlign.Center,
        style = MaterialTheme.typography.bodyLarge)
}

// Sample a tiny software bitmap once per title, without capturing frames from the player.
@Composable
internal fun ambientTint(video: Video): Color {
    val context = LocalContext.current
    val fallback = Green
    val tint by androidx.compose.runtime.produceState(fallback, video.url, fallback) {
        value = fallback
        val request = ImageRequest.Builder(context).data(video.artwork()).size(16, 9)
            .allowHardware(false).build()
        val image = context.imageLoader.execute(request).drawable as? android.graphics.drawable.BitmapDrawable
        val bitmap = image?.bitmap ?: return@produceState
        val sample = (1..3).map {
            Color(bitmap[bitmap.width * it / 4, bitmap.height / 2])
        }
        value = sample.maxBy { maxOf(it.red, it.green, it.blue) - minOf(it.red, it.green, it.blue) }
    }
    return if ("motion" in LocalOptions.current.hidden) tint
    else androidx.compose.animation.animateColorAsState(tint, tween(500), label = "ambient").value
}
