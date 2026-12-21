package com.fivebroz.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.fivebroz.android.data.Api
import com.fivebroz.android.data.Prefs
import kotlinx.coroutines.launch
import androidx.compose.ui.focus.focusProperties

@OptIn(ExperimentalLayoutApi::class)
/** A single-line input that looks like the rest of the app and works with a remote. */
@Composable
fun Field(
    value: String,
    onChange: (String) -> Unit,
    placeholder: String,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
    secret: Boolean = false,
    numeric: Boolean = false,
    plainText: Boolean = false, // names: any script, emoji, symbols
    arabic: Boolean = false, // search: ordinary text, and the keyboard opens in Arabic
    focusRequester: FocusRequester? = null,
    center: Boolean = true,
    light: Boolean = false,
    label: String? = null, // outside the field, above it — the placeholder stays an example only
    onFocusChanged: ((Boolean) -> Unit)? = null,
) {
    var focused by remember { mutableStateOf(false) }
    var counted by remember { mutableStateOf(false) }
    androidx.compose.runtime.DisposableEffect(Unit) {
        onDispose { if (counted) RemoteFocus.focused-- }
    }
    val isTv = LocalIsTv.current
    // On TV (TCL etc.) a merely focused field must NOT raise the IME: the
    // on-screen keyboard captured the remote and never went away, trapping
    // profile creation. The field stays read-only for D-pad navigation until
    // OK/Enter explicitly starts editing; Done/Back ends editing, hides the
    // keyboard, and D-pad navigation resumes without reopening it.
    var editing by remember { mutableStateOf(!isTv) }
    val own = remember { FocusRequester() }
    val req = focusRequester ?: own
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    // If the TV keyboard is dismissed by the system (Back on the IME itself),
    // leave editing mode too, so focus alone never reopens it.
    val imeVisible = WindowInsets.isImeVisible
    var sawIme by remember { mutableStateOf(false) }
    LaunchedEffect(imeVisible) {
        if (imeVisible) sawIme = true
        else if (sawIme) { sawIme = false; if (isTv) editing = false }
    }
    val fr = Modifier.focusRequester(req)
    Column(modifier) {
    if (label != null) {
        Text(
            label,
            Modifier.padding(start = 4.dp, bottom = 7.dp),
            color = if (light) Sport.InkMuted else C.Muted,
            style = MaterialTheme.typography.labelLarge,
        )
    }
    Box(
        Modifier.fillMaxWidth()
            // The box is a tap target only; the field inside is the one focus
            // target (two nested targets meant one invisible stop for the remote).
            .focusProperties { canFocus = false }
            .clickable(remember { MutableInteractionSource() }, indication = null) {
                editing = true
                runCatching { req.requestFocus() }
                keyboard?.show()
            }
            .background(if (light) Color(0xFF1E1E22) else C.Ink800, RoundedCornerShape(50))
            .border(1.dp, if (light) (if (focused) Sport.Pink else Color(0xFF2B2B30)) else if (focused) C.Paper.copy(alpha = 0.7f) else C.Paper.copy(alpha = 0.1f), RoundedCornerShape(50))
            .padding(horizontal = 16.dp, vertical = 13.dp),
        contentAlignment = if (center) Alignment.Center else Alignment.CenterStart,
    ) {
        if (value.isEmpty()) {
            Text(placeholder, color = if (light) Sport.InkMuted else C.Muted, style = MaterialTheme.typography.bodyLarge)
        }
        BasicTextField(
            value = value,
            onValueChange = onChange,
            readOnly = isTv && !editing,
            singleLine = true,
            cursorBrush = SolidColor(if (light) Sport.Pink else C.Gold),
            textStyle = TextStyle(
                color = if (light) Sport.InkText else C.Paper,
                fontSize = 17.sp,
                fontFamily = Cairo,
                textAlign = if (center) TextAlign.Center else TextAlign.Start,
            ),
            visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
            keyboardOptions = KeyboardOptions(
                keyboardType = when {
                    numeric -> KeyboardType.NumberPassword
                    plainText || arabic -> KeyboardType.Text
                    else -> KeyboardType.Password
                },
                imeAction = if (arabic) ImeAction.Search else ImeAction.Done,
                autoCorrectEnabled = false,
                hintLocales = if (arabic) androidx.compose.ui.text.intl.LocaleList("ar") else null,
            ),
            keyboardActions = KeyboardActions(
                onDone = { editing = false; keyboard?.hide(); onDone() },
                onSearch = { editing = false; keyboard?.hide(); onDone() },
            ),
            modifier = Modifier.fillMaxWidth().then(fr)
                // A single-line field swallows DPAD up/down as cursor moves, which trapped
                // the remote in the search box (Live/Football on TV: the menu below was
                // unreachable). Up/down leave the field; left/right keep editing the text.
                .onPreviewKeyEvent { e ->
                    if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    when (e.key) {
                        Key.DirectionDown -> { if (editing) { editing = false; keyboard?.hide() }; focusManager.moveFocus(FocusDirection.Down); true }
                        Key.DirectionUp -> { if (editing) { editing = false; keyboard?.hide() }; focusManager.moveFocus(FocusDirection.Up); true }
                        Key.Enter, Key.NumPadEnter, Key.DirectionCenter -> {
                            if (isTv && !editing) { editing = true; keyboard?.show(); true } else false
                        }
                        Key.Back, Key.Escape -> {
                            if (editing) { editing = false; keyboard?.hide(); true } else false
                        }
                        else -> false
                    }
                }
                .onFocusChanged {
                    if (it.isFocused && !counted) { counted = true; RemoteFocus.focused++ }
                    if (!it.isFocused && counted) { counted = false; RemoteFocus.focused-- }
                    focused = it.isFocused
                    onFocusChanged?.invoke(it.isFocused)
                    if (!it.isFocused) { editing = !isTv; keyboard?.hide() }
                },
        )
    }
    }
}

@Composable
fun GateScreen(onPass: () -> Unit) {
    var code by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val fr = remember { FocusRequester() }

    fun submit() {
        if (code.isBlank() || busy) return
        busy = true
        error = ""
        scope.launch {
            val ok = Api.checkCode(code.trim())
            busy = false
            if (ok) {
                Prefs.gatePassed = true
                onPass()
            } else error = "رمز غير صحيح."
        }
    }

    LaunchedEffect(Unit) { fr.focusWithRetry() }

    Box(Modifier.fillMaxSize().imePadding().padding(24.dp), contentAlignment = Alignment.Center) {
        Column(
            Modifier.widthIn(max = 360.dp).fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Wordmark(52)
            Field(code, { code = it; error = "" }, "", ::submit, Modifier.fillMaxWidth(), focusRequester = fr, label = "رمز الدخول")
            if (error.isNotEmpty()) Text(error, color = C.Danger, style = MaterialTheme.typography.bodyMedium)
            GoldButton(if (busy) "…" else "دخول", ::submit, Modifier.fillMaxWidth(), fill = true)
        }
    }
}

/** Asks for the household access code (used to leave a kids profile). */
@Composable
fun CodeDialog(title: String, onDismiss: () -> Unit, onOk: () -> Unit) {
    var code by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val fr = remember { FocusRequester() }
    fun submit() {
        scope.launch {
            if (Api.checkCode(code.trim())) onOk() else error = "رمز غير صحيح."
        }
    }
    LaunchedEffect(Unit) { fr.focusWithRetry() }
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier.background(C.Ink900, RoundedCornerShape(18.dp)).padding(24.dp).widthIn(max = 340.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Field(code, { code = it; error = "" }, "", ::submit, Modifier.fillMaxWidth(), secret = true, focusRequester = fr, label = "رمز الدخول")
            if (error.isNotEmpty()) Text(error, color = C.Danger, style = MaterialTheme.typography.bodyMedium)
            GoldButton("تأكيد", ::submit, Modifier.fillMaxWidth(), fill = true)
        }
    }
}

/** Enter a room code and jump into that watch party (works with rooms made on the website too). */
@Composable
fun JoinPartyDialog(onDismiss: () -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var code by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val fr = remember { FocusRequester() }
    fun submit() {
        if (code.length < 4 || busy) return
        busy = true
        error = ""
        scope.launch {
            val p = com.fivebroz.android.data.Parties.join(code)
            if (p?.videoId == null || p.metaId == null) {
                busy = false
                error = "لا توجد غرفة بهذا الرمز."
                return@launch
            }
            val type = if (p.type == "series") "series" else "movie"
            val d = runCatching { Api.detail(type, p.metaId) }.getOrNull()
            busy = false
            onDismiss()
            com.fivebroz.android.player.PlayerActivity.start(
                ctx,
                com.fivebroz.android.player.PlayArgs(
                    type = type,
                    metaId = d?.base?.id ?: p.metaId,
                    name = d?.base?.name ?: "غرفة ${p.code}",
                    poster = d?.base?.poster,
                    videoId = p.videoId,
                    label = "",
                    partyId = p.id,
                    partyHost = false,
                ),
            )
        }
    }
    LaunchedEffect(Unit) { fr.focusWithRetry() }
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier.background(C.Ink900, RoundedCornerShape(18.dp)).padding(24.dp).widthIn(max = 340.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("انضمام لغرفة مشاهدة", style = MaterialTheme.typography.titleMedium)
            Text("اكتب الرمز الذي أرسله المضيف", color = C.Muted, style = MaterialTheme.typography.bodyMedium)
            Field(
                code, { code = it.uppercase().filter { c -> c.isLetterOrDigit() }.take(6); error = "" }, "ABC123", ::submit,
                Modifier.fillMaxWidth(), plainText = true, focusRequester = fr, label = "رمز الغرفة",
            )
            if (error.isNotEmpty()) Text(error, color = C.Danger, style = MaterialTheme.typography.bodyMedium)
            GoldButton(if (busy) "…" else "دخول", ::submit, Modifier.fillMaxWidth(), fill = true)
        }
    }
}
