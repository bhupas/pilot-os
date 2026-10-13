package dev.omalauncher.ui

import androidx.compose.foundation.Image
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.draw.shadow
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** A dialog as libadwaita's alert dialog: a floating rounded card, its heading and text centered. */
@Composable
private fun DialogFrame(
    onDismiss: () -> Unit,
    content: @Composable () -> Unit,
) {
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .entrance()
                .fillMaxWidth()
                .shadow(16.dp, LauncherStyle.shape(28.dp))
                .clip(LauncherStyle.shape(28.dp))
                .background(Palette.popover)
                .padding(horizontal = 22.dp, vertical = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) { content() }
    }
}

/** The heading of a dialog: bold, centered, in header capitalization. */
@Composable
private fun DialogHeading(title: String) =
    BasicText(sentenceCase(title), style = Mono.copy(fontSize = 20.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center))

/** A dialog's text under its heading, centered. */
@Composable
private fun DialogBody(text: String) = BasicText(sentenceCase(text), style = Mono.copy(color = Palette.muted, textAlign = TextAlign.Center))

/** The responses at a dialog's foot, sharing its width: Cancel first, the action last. */
@Composable
private fun DialogResponses(content: @Composable RowScope.() -> Unit) =
    Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), content = content)

@Composable
internal fun TextDialog(
    title: String,
    initial: String,
    confirm: String,
    hint: String? = null,
    /** Whether an empty field confirms too (meaning "none"); otherwise it's ignored. */
    allowBlank: Boolean = false,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var text by remember { mutableStateOf(initial) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    fun submit() {
        if (allowBlank || text.isNotBlank()) onConfirm(text.trim())
    }
    DialogFrame(onDismiss) {
        DialogHeading(title)
        hint?.let { DialogBody(it) }
        BasicTextField(
            value = text,
            onValueChange = { text = it },
            singleLine = true,
            textStyle = Mono.copy(fontSize = TextSize.Large),
            cursorBrush = SolidColor(Palette.accent),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { submit() }),
            modifier =
                Modifier
                    .fillMaxWidth()
                    .focusRequester(focus)
                    .clip(LauncherStyle.shape(16.dp))
                    .background(Palette.surface)
                    .border(2.dp, Palette.accent.copy(alpha = 0.5f), LauncherStyle.shape(16.dp))
                    .padding(horizontal = 14.dp, vertical = 12.dp),
        )
        DialogResponses {
            TextButton("cancel", Palette.muted, Modifier.weight(1f), onDismiss)
            TextButton(confirm, Palette.accent, Modifier.weight(1f)) { submit() }
        }
    }
}

@Composable
internal fun ConfirmDialog(
    title: String,
    message: String,
    confirm: String,
    onDismiss: () -> Unit,
    /** Red by default: most confirmations are for something that can't be undone. */
    confirmColor: Color = Palette.red,
    onConfirm: () -> Unit,
) {
    DialogFrame(onDismiss) {
        DialogHeading(title)
        DialogBody(message)
        DialogResponses {
            TextButton("cancel", Palette.muted, Modifier.weight(1f), onDismiss)
            TextButton(confirm, confirmColor, Modifier.weight(1f), onConfirm)
        }
    }
}

@Composable
internal fun ImageViewer(
    file: File,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val bitmap by produceState<ImageBitmap?>(null, file) {
        value = withContext(Dispatchers.IO) { runCatching { decodeForScreen(file, context)?.asImageBitmap() }.getOrNull() }
    }
    Box(
        Modifier.fillMaxSize().background(Color.Black).pointerInput(Unit) { detectTapGestures(onTap = { onClose() }) },
        contentAlignment = Alignment.Center,
    ) {
        bitmap?.let { Image(it, file.name, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
        BasicText(
            file.name,
            Modifier.align(Alignment.TopStart).systemBarsPadding().padding(16.dp),
            style = Mono.copy(color = Color.White),
        )
    }
}
