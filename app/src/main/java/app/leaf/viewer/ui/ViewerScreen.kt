package app.leaf.viewer.ui

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.leaf.viewer.OpenDocument
import app.leaf.viewer.R
import app.leaf.viewer.ViewerStatus
import app.leaf.viewer.doc.DocError
import app.leaf.viewer.doc.LoadedDocument

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ViewerScreen(
    open: OpenDocument, onBack: () -> Unit, onShare: () -> Unit, onChooseAnother: () -> Unit,
    onLink: (Uri) -> Unit, onRenderingFailed: () -> Unit,
) {
    val document = (open.status as? ViewerStatus.Ready)?.document
    val pdfState = (document as? LoadedDocument.Pdf)?.viewState
    val find = remember(open.uri) { FindState() }
    var finding by remember(open.uri) { mutableStateOf(false) }
    val stopFinding = { finding = false; find.clear() }
    if (finding) BackHandler(onBack = stopFinding)

    Scaffold(
        topBar = {
            if (finding) FindBar(find, stopFinding) else TopAppBar(
                title = {
                    Column {
                        Text(open.title, fontSize = 17.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                        if (pdfState != null) {
                            Text(
                                stringResource(R.string.page_of, pdfState.currentPage + 1, pdfState.pageCount),
                                color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp,
                            )
                        }
                    }
                },
                navigationIcon = { Action(R.drawable.ic_back, R.string.back, onBack) },
                actions = {
                    if (document is LoadedDocument.Html) Action(R.drawable.ic_search, R.string.find, { finding = true })
                    if (document != null) Action(R.drawable.ic_share, R.string.share, onShare)
                },
            )
        },
    ) { padding ->
        Box(
            Modifier.fillMaxSize().padding(top = padding.calculateTopPadding())
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)),
        ) {
            when (val status = open.status) {
                ViewerStatus.Loading -> {
                    val label = stringResource(R.string.loading)
                    CircularProgressIndicator(Modifier.align(Alignment.Center).semantics { contentDescription = label })
                }
                is ViewerStatus.Failed -> Failure(status.error, onChooseAnother)
                is ViewerStatus.Ready -> when (val d = status.document) {
                    is LoadedDocument.Pdf -> PdfView(d.pdf, d.viewState, Modifier.background(MaterialTheme.colorScheme.surfaceContainerHighest))
                    is LoadedDocument.Html -> Pages(d, find, onLink, onRenderingFailed)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Pages(loaded: LoadedDocument.Html, find: FindState, onLink: (Uri) -> Unit, onFailed: () -> Unit) {
    val pages = loaded.document.pages
    var selected by rememberSaveable { mutableIntStateOf(0) }
    Column {
        if (pages.size > 1) {
            PrimaryScrollableTabRow(selected, edgePadding = 8.dp) {
                pages.forEachIndexed { i, page ->
                    Tab(i == selected, { selected = i }, text = { Text(page.title, maxLines = 1) }, unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        HtmlView(loaded.document, selected.coerceIn(pages.indices), find, onLink, onFailed, Modifier.fillMaxWidth().weight(1f))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FindBar(find: FindState, onClose: () -> Unit) {
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) { focus.requestFocus() }
    TopAppBar(
        title = {
            val hint = stringResource(R.string.find_hint)
            BasicTextField(
                find.query, find::search,
                Modifier.fillMaxWidth().focusRequester(focus).semantics { contentDescription = hint },
                singleLine = true,
                textStyle = TextStyle(MaterialTheme.colorScheme.onSurface, fontSize = 17.sp),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions { keyboard?.hide(); find.next(true) },
                decorationBox = { field ->
                    if (find.query.isEmpty()) Text(hint, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 17.sp)
                    field()
                },
            )
        },
        navigationIcon = { Action(R.drawable.ic_close, R.string.find_close, onClose) },
        actions = {
            if (find.query.isNotEmpty()) {
                Text("${find.active}/${find.matches}", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
            }
            Action(R.drawable.ic_up, R.string.find_previous, { find.next(false) }, find.matches > 0)
            Action(R.drawable.ic_down, R.string.find_next, { find.next(true) }, find.matches > 0)
        },
    )
}

@Composable
private fun Action(icon: Int, label: Int, onClick: () -> Unit, enabled: Boolean = true) =
    IconButton(onClick, enabled = enabled) { Icon(painterResource(icon), stringResource(label)) }

@Composable
private fun Failure(error: DocError, onChooseAnother: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(horizontal = 40.dp),
        verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            stringResource(
                when (error) {
                    DocError.Legacy -> R.string.error_legacy
                    DocError.Password -> R.string.error_password
                    DocError.Unsupported -> R.string.error_unsupported
                    DocError.Missing -> R.string.error_missing
                    DocError.Damaged -> R.string.error_damaged
                    DocError.TooLarge -> R.string.error_too_large
                },
            ),
            Modifier.widthIn(max = 380.dp), textAlign = TextAlign.Center, lineHeight = 24.sp,
        )
        Button(onChooseAnother, Modifier.padding(top = 24.dp)) { Text(stringResource(R.string.choose_another)) }
    }
}
