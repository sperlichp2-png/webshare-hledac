package cz.sperlich.webshare

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.onFocusedBoundsChanged
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldColors
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.neverEqualPolicy
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

private val FOCUS_COLOR = Color(0xFFFFD600)

/**
 * Na televizi nakreslí přes obsah velký žlutý rámeček kolem prvku, na kterém je právě ovladač.
 * Dává se na kořen obrazovky a na každé samostatné okno (dialog, panel, nabídka).
 */
@OptIn(ExperimentalFoundationApi::class)
fun Modifier.tvFocusFrame(): Modifier = composed {
    val ctx = LocalContext.current
    val isTv = remember { isTvDevice(ctx) }
    if (!isTv) return@composed Modifier
    var own by remember { mutableStateOf<LayoutCoordinates?>(null, neverEqualPolicy()) }
    var target by remember { mutableStateOf<LayoutCoordinates?>(null, neverEqualPolicy()) }
    Modifier
        .onGloballyPositioned { own = it }
        .drawWithContent {
            drawContent()
            val o = own
            val t = target
            if (o == null || t == null || !o.isAttached || !t.isAttached) return@drawWithContent
            val r = o.localBoundingBoxOf(t)
            if (r.width <= 0f || r.height <= 0f) return@drawWithContent
            val out = 3.dp.toPx()
            val topLeft = Offset(r.left - out, r.top - out)
            val box = Size(r.width + 2 * out, r.height + 2 * out)
            val corner = CornerRadius(14.dp.toPx())
            drawRoundRect(FOCUS_COLOR.copy(alpha = 0.18f), topLeft, box, corner)
            drawRoundRect(Color.Black, topLeft, box, corner, style = Stroke(8.dp.toPx()))
            drawRoundRect(FOCUS_COLOR, topLeft, box, corner, style = Stroke(5.dp.toPx()))
        }
        .onFocusedBoundsChanged { target = it }
}

private class TvTyping(val readOnly: Boolean, val modifier: Modifier)

/** Na televizi se klávesnice otevře až po stisku OK, ne při pouhém přejetí přes pole. */
@Composable
private fun tvTyping(): TvTyping {
    val ctx = LocalContext.current
    val isTv = remember { isTvDevice(ctx) }
    val keyboard = LocalSoftwareKeyboardController.current
    var editing by remember { mutableStateOf(false) }
    var fieldFocused by remember { mutableStateOf(false) }
    LaunchedEffect(editing) {
        if (editing) {
            delay(150)
            keyboard?.show()
        }
    }
    if (!isTv) return TvTyping(false, Modifier)
    val modifier = Modifier
        .onFocusChanged {
            // isFocused = pole samotné; tlačítka uvnitř (mikrofon, křížek) mají jen hasFocus.
            fieldFocused = it.isFocused
            if (!it.isFocused) editing = false
        }
        .onPreviewKeyEvent { e ->
            val ok = e.key == Key.DirectionCenter || e.key == Key.Enter || e.key == Key.NumPadEnter
            when {
                !ok || !fieldFocused -> false
                !editing -> {
                    if (e.type == KeyEventType.KeyUp) editing = true
                    true
                }
                e.key == Key.DirectionCenter -> {
                    if (e.type == KeyEventType.KeyUp) keyboard?.show()
                    true
                }
                else -> false
            }
        }
    return TvTyping(!editing, modifier)
}

@Composable
fun TvTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    label: @Composable (() -> Unit)? = null,
    placeholder: @Composable (() -> Unit)? = null,
    leadingIcon: @Composable (() -> Unit)? = null,
    trailingIcon: @Composable (() -> Unit)? = null,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    singleLine: Boolean = false,
    shape: Shape = TextFieldDefaults.shape,
    colors: TextFieldColors = TextFieldDefaults.colors(),
) {
    val tv = tvTyping()
    TextField(
        value = value, onValueChange = onValueChange, modifier = modifier.then(tv.modifier), readOnly = tv.readOnly,
        label = label, placeholder = placeholder, leadingIcon = leadingIcon, trailingIcon = trailingIcon,
        visualTransformation = visualTransformation, keyboardOptions = keyboardOptions,
        keyboardActions = keyboardActions, singleLine = singleLine, shape = shape, colors = colors,
    )
}

@Composable
fun TvOutlinedTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    label: @Composable (() -> Unit)? = null,
    placeholder: @Composable (() -> Unit)? = null,
    leadingIcon: @Composable (() -> Unit)? = null,
    trailingIcon: @Composable (() -> Unit)? = null,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    singleLine: Boolean = false,
    shape: Shape = OutlinedTextFieldDefaults.shape,
    colors: TextFieldColors = OutlinedTextFieldDefaults.colors(),
) {
    val tv = tvTyping()
    OutlinedTextField(
        value = value, onValueChange = onValueChange, modifier = modifier.then(tv.modifier), readOnly = tv.readOnly,
        label = label, placeholder = placeholder, leadingIcon = leadingIcon, trailingIcon = trailingIcon,
        visualTransformation = visualTransformation, keyboardOptions = keyboardOptions,
        keyboardActions = keyboardActions, singleLine = singleLine, shape = shape, colors = colors,
    )
}
