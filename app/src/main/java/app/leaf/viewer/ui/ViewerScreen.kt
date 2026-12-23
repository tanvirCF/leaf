package app.leaf.viewer.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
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
    open: OpenDocument, onBack: () -> Unit, onUnlock: (String) -> Unit, onShare: () -> Unit, onChooseAnother: () -> Unit,
    onLink: (Uri) -> Unit, onRenderingFailed: () -> Unit,
) {
    val document = (open.status as? ViewerStatus.Ready)?.document
    val pdfState = (document as? LoadedDocument.Pdf)?.viewState
    val scope = rememberCoroutineScope()
    val find = remember(document) {
        when (document) {
            is LoadedDocument.Pdf -> if (document.pdf.readsText) PdfFind(document.pdf, document.viewState, scope) else null
            is LoadedDocument.Html -> HtmlFind()
            null -> null
        }
    }
    var finding by remember(document) { mutableStateOf(false) }
    val stopFinding = { finding = false; find?.clear(); Unit }
    if (finding) BackHandler(onBack = stopFinding)
    val selection = pdfState?.selection
    if (selection != null) BackHandler(onBack = pdfState::clearSelection)
    var choosingPage by rememberSaveable(open.uri) { mutableStateOf(false) }
    if (choosingPage && pdfState != null) {
        PageDialog(pdfState.currentPage + 1, pdfState.pageCount, { choosingPage = false }) { choosingPage = false; pdfState.goTo(it - 1) }
    }

    Scaffold(
        topBar = {
            if (selection != null) SelectionBar(selection.text, pdfState::clearSelection)
            else if (finding && find != null) FindBar(find, stopFinding)
            else TopAppBar(
                title = {
                    val goToPage = stringResource(R.string.go_to_page)
                    val canJump = pdfState != null && pdfState.pageCount > 1
                    Column(
                        if (!canJump) Modifier
                        else Modifier.offset(x = (-8).dp).clip(MaterialTheme.shapes.small)
                            .clickable(onClickLabel = goToPage) { choosingPage = true }.padding(8.dp, 4.dp),
                    ) {
                        Text(open.title, fontSize = 17.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                        if (pdfState != null) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                val color = MaterialTheme.colorScheme.onSurfaceVariant
                                Text(stringResource(R.string.page_of, pdfState.currentPage + 1, pdfState.pageCount), color = color, fontSize = 13.sp)
                                if (canJump) Icon(painterResource(R.drawable.ic_down), null, Modifier.padding(start = 2.dp).size(16.dp), color)
                            }
                        }
                    }
                },
                navigationIcon = { Action(R.drawable.ic_back, R.string.back, onBack) },
                actions = {
                    if (find != null) Action(R.drawable.ic_search, R.string.find, { finding = true })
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
                is ViewerStatus.Locked -> Unlock(status.wrong, onUnlock)
                is ViewerStatus.Failed -> Failure(status.error, onChooseAnother)
                is ViewerStatus.Ready -> when (val d = status.document) {
                    is LoadedDocument.Pdf -> PdfView(d.pdf, d.viewState, onLink, Modifier.background(MaterialTheme.colorScheme.surfaceContainerHighest))
                    is LoadedDocument.Html -> Pages(d, find as HtmlFind, onLink, onRenderingFailed)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Pages(loaded: LoadedDocument.Html, find: HtmlFind, onLink: (Uri) -> Unit, onFailed: () -> Unit) {
    val pages = loaded.document.pages
    val selected = loaded.page
    Column {
        if (pages.size > 1) {
            PrimaryScrollableTabRow(selected, edgePadding = 8.dp) {
                pages.forEachIndexed { i, page ->
                    Tab(i == selected, { loaded.page = i }, text = { Text(page.title, maxLines = 1) }, unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        HtmlView(loaded, find, onLink, onFailed, Modifier.fillMaxWidth().weight(1f))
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SelectionBar(text: String, onClose: () -> Unit) {
    val context = LocalContext.current
    TopAppBar(
        title = { Text(stringResource(R.string.text_selected), fontSize = 17.sp, fontWeight = FontWeight.Medium) },
        navigationIcon = { Action(R.drawable.ic_close, R.string.selection_close, onClose) },
        actions = {
            TextButton({
                context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(null, text))
                // Newer versions of Android confirm this themselves.
                if (Build.VERSION.SDK_INT < 33) Toast.makeText(context, R.string.copied, Toast.LENGTH_SHORT).show()
                onClose()
            }) { Text(stringResource(R.string.copy)) }
        },
    )
}

@Composable
private fun PageDialog(current: Int, count: Int, onDismiss: () -> Unit, onGo: (Int) -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    val page = text.toIntOrNull()?.takeIf { it in 1..count }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    AlertDialog(
        onDismiss,
        confirmButton = { TextButton({ page?.let(onGo) }, enabled = page != null) { Text(stringResource(R.string.go)) } },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } },
        title = { Text(stringResource(R.string.go_to_page)) },
        text = {
            OutlinedTextField(
                text, { text = it.filter(Char::isDigit).take(6) }, Modifier.fillMaxWidth().focusRequester(focus),
                label = { Text(stringResource(R.string.page_range, count)) },
                placeholder = { Text(current.toString()) },
                isError = text.isNotEmpty() && page == null, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions { page?.let(onGo) },
            )
        },
    )
}

@Composable
private fun Unlock(wrong: Boolean, onUnlock: (String) -> Unit) {
    var password by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val submit = { if (password.isNotEmpty()) onUnlock(password) }
    Column(
        Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 40.dp),
        verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(stringResource(R.string.locked), Modifier.widthIn(max = 380.dp), textAlign = TextAlign.Center, lineHeight = 24.sp)
        OutlinedTextField(
            password, { password = it }, Modifier.padding(top = 20.dp).widthIn(max = 380.dp).fillMaxWidth().focusRequester(focus),
            label = { Text(stringResource(R.string.password)) },
            supportingText = if (wrong) ({ Text(stringResource(R.string.password_wrong)) }) else null,
            isError = wrong && password.isEmpty(), singleLine = true, visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Go),
            keyboardActions = KeyboardActions { submit() },
        )
        Button(submit, Modifier.padding(top = 20.dp), enabled = password.isNotEmpty()) { Text(stringResource(R.string.unlock)) }
    }
}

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
