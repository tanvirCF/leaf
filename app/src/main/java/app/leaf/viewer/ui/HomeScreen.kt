package app.leaf.viewer.ui

import android.text.format.DateUtils
import android.text.format.Formatter
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.leaf.viewer.R
import app.leaf.viewer.RecentFile
import app.leaf.viewer.doc.DocKind
import app.leaf.viewer.update.UpdateState

@Composable
fun HomeScreen(
    recents: List<RecentFile>, update: UpdateState, onOpen: () -> Unit, onSelect: (RecentFile) -> Unit,
    onRemove: (RecentFile) -> Unit, onUpdate: () -> Unit,
) {
    Scaffold(
        bottomBar = {
            Column(
                Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background)
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
                    .padding(horizontal = 24.dp, vertical = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                UpdateBar(update, onUpdate)
                Button(onOpen, Modifier.widthIn(max = 480.dp).fillMaxWidth().heightIn(min = 56.dp)) {
                    Text(stringResource(R.string.open_file), fontSize = 16.sp)
                }
            }
        },
    ) { padding ->
        if (recents.isEmpty()) Empty(Modifier.padding(padding)) else LazyColumn(
            Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)),
            contentPadding = PaddingValues(
                top = padding.calculateTopPadding() + 32.dp, bottom = padding.calculateBottomPadding() + 8.dp,
            ),
        ) {
            item {
                Text(
                    stringResource(R.string.recent),
                    Modifier.padding(horizontal = 24.dp).padding(bottom = 16.dp).semantics { heading() },
                    fontSize = 28.sp, fontWeight = FontWeight.SemiBold,
                )
            }
            items(recents, key = { it.uri.toString() }) { file ->
                RecentRow(file, { onSelect(file) }, { onRemove(file) }, Modifier.animateItem())
            }
        }
    }
}

@Composable
private fun UpdateBar(update: UpdateState, onUpdate: () -> Unit) {
    val (title, body) = when (update) {
        UpdateState.None -> return
        is UpdateState.Installing -> stringResource(R.string.update_installing, update.versionName) to stringResource(R.string.update_closes)
        is UpdateState.Ready -> stringResource(R.string.update_ready, update.versionName) to
            if (update.failed) stringResource(R.string.update_failed) else null
    }
    Row(
        Modifier.padding(bottom = 12.dp).widthIn(max = 480.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer).heightIn(min = 56.dp).padding(start = 16.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(vertical = 10.dp)) {
            Text(title, fontSize = 15.sp)
            if (body != null) Text(body, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
        }
        if (update is UpdateState.Ready) TextButton(onUpdate) { Text(stringResource(R.string.update_action)) }
    }
}

@Composable
private fun Empty(modifier: Modifier) {
    Column(
        modifier.fillMaxSize().padding(horizontal = 40.dp),
        verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(stringResource(R.string.empty_title), fontSize = 22.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
        Text(
            stringResource(R.string.empty_body), Modifier.padding(top = 8.dp).widthIn(max = 360.dp),
            color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center, lineHeight = 22.sp,
        )
    }
}

@Composable
private fun RecentRow(file: RecentFile, onClick: () -> Unit, onRemove: () -> Unit, modifier: Modifier) {
    val context = LocalContext.current
    val now = System.currentTimeMillis()
    val time = if (now - file.openedAt < DateUtils.MINUTE_IN_MILLIS) stringResource(R.string.just_now)
    else DateUtils.getRelativeTimeSpanString(file.openedAt, now, DateUtils.MINUTE_IN_MILLIS).toString()
    val size = file.size?.let { Formatter.formatShortFileSize(context, it) }
    Row(
        modifier.fillMaxWidth().clickable(onClick = onClick).padding(start = 24.dp, end = 12.dp).heightIn(min = 72.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        KindBadge(file.kind)
        Column(Modifier.weight(1f).padding(horizontal = 16.dp, vertical = 12.dp)) {
            Text(file.name, maxLines = 1, overflow = TextOverflow.MiddleEllipsis, fontSize = 16.sp)
            Text(
                listOfNotNull(size, time).joinToString(" · "), color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        IconButton(onRemove) {
            Icon(
                painterResource(R.drawable.ic_close), stringResource(R.string.remove_recent, file.name),
                Modifier.size(18.dp), tint = MaterialTheme.colorScheme.outline,
            )
        }
    }
}

@Composable
private fun KindBadge(kind: DocKind) {
    val (light, dark) = when (kind) {
        DocKind.Pdf -> Color(0xFFB3372B) to Color(0xFFF2A096)
        DocKind.Word -> Color(0xFF2A5DA8) to Color(0xFF9DBEF0)
        DocKind.Sheet, DocKind.Csv -> Color(0xFF1F6F54) to Color(0xFF8ACBB1)
        DocKind.Slides -> Color(0xFFA85518) to Color(0xFFEFB287)
        else -> Color(0xFF5D6461) to Color(0xFFA3ABA7)
    }
    val color = if (isSystemInDarkTheme()) dark else light
    Box(
        Modifier.size(44.dp).clip(RoundedCornerShape(10.dp)).background(color.copy(alpha = .12f)),
        contentAlignment = Alignment.Center,
    ) {
        // The file name already says the type, so screen readers can skip this.
        Text(kind.label, Modifier.clearAndSetSemantics { }, color = color, fontSize = 11.sp, fontWeight = FontWeight.Bold)
    }
}
