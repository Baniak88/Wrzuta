package pl.wrzuta

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.comments.CommentsExtractor
import org.schabi.newpipe.extractor.comments.CommentsInfoItem
import org.schabi.newpipe.extractor.stream.Description

data class Comment(
    val author: String,
    val avatar: String,
    val text: String,
    val likes: Int,
    val uploaded: String,
    val replies: Int,
    val pinned: Boolean,
    val hearted: Boolean
)

internal class CommentPage(val comments: List<Comment>, val disabled: Boolean, val next: (() -> CommentPage)?)

/** Comments as the YouTube app shows them, a page at a time. */
internal object YouTubeComments {
    fun first(url: String): CommentPage {
        val extractor = NewPipe.getService(0).getCommentsExtractor(url)
        Catalog.fetch(extractor)
        val page = extractor.initialPage
        return CommentPage(page.items.map { it.comment() }, extractor.isCommentsDisabled,
            page.nextPage?.let { next -> { more(extractor, next) } })
    }

    private fun more(extractor: CommentsExtractor, page: Page): CommentPage {
        val result = extractor.getPage(page)
        return CommentPage(result.items.map { it.comment() }, false, result.nextPage?.let { next -> { more(extractor, next) } })
    }

    private fun CommentsInfoItem.comment() = Comment(
        author = uploaderName.orEmpty(),
        avatar = runCatching { uploaderAvatars.bestImage(88) }.getOrDefault(""),
        text = commentText.plain(),
        likes = likeCount,
        uploaded = uploadedLabel(runCatching { uploadDate?.offsetDateTime()?.toInstant()?.toEpochMilli() }.getOrNull(),
            textualUploadDate),
        replies = replyCount,
        pinned = isPinned,
        hearted = isHeartedByUploader
    )
}

internal fun Description?.plain(): String {
    val content = this?.content.orEmpty()
    val text = if (Regex("</?(a|br|b|i|p|span)\\b", RegexOption.IGNORE_CASE).containsMatchIn(content)) {
        androidx.core.text.HtmlCompat.fromHtml(content, androidx.core.text.HtmlCompat.FROM_HTML_MODE_LEGACY).toString().trim()
    } else content
    return plainText(text)
}

data class CommentFeed(
    val url: String = "",
    val comments: List<Comment> = emptyList(),
    val loading: Boolean = false,
    val failed: Boolean = false,
    val disabled: Boolean = false,
    val loadingMore: Boolean = false,
    val hasMore: Boolean = false
)

/** YouTube's comments teaser under the description: title, count so far and the top comment. */
@Composable
internal fun CommentsTeaser(feed: CommentFeed, onOpen: () -> Unit, onRetry: () -> Unit) {
    Surface(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
        shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh,
        onClick = { if (feed.failed) onRetry() else if (feed.comments.isNotEmpty()) onOpen() }) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.comments), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleSmall)
                if (feed.comments.isNotEmpty()) Text("  " + feed.comments.size + if (feed.hasMore) "+" else "",
                    color = Muted, style = MaterialTheme.typography.bodySmall)
            }
            Spacer(Modifier.height(8.dp))
            val top = feed.comments.firstOrNull()
            when {
                feed.loading -> LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp), color = Green)
                feed.disabled -> Text(stringResource(R.string.comments_off), color = Muted, style = MaterialTheme.typography.bodySmall)
                feed.failed -> Text(stringResource(R.string.comments_failed), color = Muted, style = MaterialTheme.typography.bodySmall)
                top == null -> Text(stringResource(R.string.no_comments), color = Muted, style = MaterialTheme.typography.bodySmall)
                else -> Row(verticalAlignment = Alignment.CenterVertically) {
                    Avatar(top.author, top.avatar, 26.dp)
                    Text(top.text, Modifier.padding(start = 10.dp), maxLines = 2, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

/** Full comments list in a bottom sheet, loading further pages while scrolling. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CommentsSheet(feed: CommentFeed, onMore: () -> Unit, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surfaceContainer) {
        Text(stringResource(R.string.comments), Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
            style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        HorizontalDivider(Modifier.padding(top = 8.dp))
        val state = rememberLazyListState()
        val nearEnd by remember {
            derivedStateOf {
                val info = state.layoutInfo
                (info.visibleItemsInfo.lastOrNull()?.index ?: 0) >= info.totalItemsCount - 5
            }
        }
        LaunchedEffect(nearEnd, feed.comments.size) { if (nearEnd && feed.hasMore) onMore() }
        LazyColumn(Modifier.fillMaxWidth().fillMaxHeight(.9f), state = state, contentPadding = PaddingValues(bottom = 24.dp)) {
            items(feed.comments) { CommentRow(it) }
            if (feed.loadingMore) item {
                Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(Modifier.size(26.dp), color = Green, strokeWidth = 3.dp)
                }
            }
        }
    }
}

@Composable
private fun CommentRow(comment: Comment) {
    var expanded by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
        Avatar(comment.author, comment.avatar, 34.dp)
        Column(Modifier.padding(start = 12.dp).weight(1f)) {
            val meta = listOf(comment.author, uploadedText(comment.uploaded)).filter(String::isNotBlank).joinToString(" • ")
            Text((if (comment.pinned) "📌 " else "") + meta, color = Muted, style = MaterialTheme.typography.labelMedium,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(comment.text, Modifier.padding(top = 2.dp), style = MaterialTheme.typography.bodyMedium,
                maxLines = if (expanded) Int.MAX_VALUE else 6, overflow = TextOverflow.Ellipsis)
            if (!expanded && comment.text.length > 280) TextButton({ expanded = true }, contentPadding = PaddingValues(0.dp)) {
                Text(stringResource(R.string.show_more), color = Muted)
            }
            Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.ThumbUp, null, Modifier.size(15.dp), tint = Muted)
                if (comment.likes > 0) Text(" " + compactNumber(comment.likes.toLong()), color = Muted,
                    style = MaterialTheme.typography.labelMedium)
                if (comment.hearted) Icon(Icons.Filled.Favorite, null, Modifier.padding(start = 14.dp).size(15.dp), tint = Green)
                if (comment.replies > 0) Text(pluralStringResource(R.plurals.replies, comment.replies, comment.replies),
                    Modifier.padding(start = 14.dp), color = Green, style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold)
            }
        }
    }
}
