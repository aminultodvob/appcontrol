package com.appcontrol.family.ui

import android.graphics.Bitmap
import android.text.format.DateUtils
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Page(
    title: String,
    onBack: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
    bottomBar: @Composable () -> Unit = {},
    content: @Composable (PaddingValues) -> Unit,
) = Scaffold(
    containerColor = MaterialTheme.colorScheme.background,
    topBar = {
        CenterAlignedTopAppBar(
            title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            navigationIcon = {
                if (onBack != null) IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
            },
            actions = actions,
            colors = TopAppBarDefaults.centerAlignedTopAppBarColors(
                containerColor = MaterialTheme.colorScheme.background,
                titleContentColor = MaterialTheme.colorScheme.onBackground,
            ),
        )
    },
    bottomBar = bottomBar,
    content = content,
)

/** Centres its content and stops it getting too wide on tablets and TVs. */
@Composable
fun Centered(padding: PaddingValues = PaddingValues(), maxWidth: Dp = 640.dp, content: @Composable () -> Unit) =
    Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.TopCenter) {
        Box(Modifier.widthIn(max = maxWidth).fillMaxSize()) { content() }
    }

@Composable
fun Panel(modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.surfaceContainerLow, content: @Composable ColumnScope.() -> Unit) =
    Card(
        modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = color),
        elevation = CardDefaults.cardElevation(defaultElevation = 3.dp),
    ) { Column(Modifier.padding(vertical = 8.dp), content = content) }

/** A small filled circle that shows at a glance whether a device is connected. */
@Composable
fun StatusDot(online: Boolean, modifier: Modifier = Modifier) = Box(
    modifier.size(10.dp).clip(CircleShape).background(
        if (online) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
    ),
)

@Composable
fun SectionTitle(text: String) = Text(
    text, Modifier.padding(start = 4.dp, top = 12.dp, bottom = 2.dp),
    style = MaterialTheme.typography.titleMedium,
)

@Composable
fun Hint(text: String, modifier: Modifier = Modifier) = Text(
    text, modifier, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
)

/** A line with an icon or badge, two texts and something at the end. */
@Composable
fun Line(
    title: String,
    detail: String = "",
    icon: ImageVector? = null,
    tint: Color = MaterialTheme.colorScheme.primary,
    onClick: (() -> Unit)? = null,
    trailing: @Composable () -> Unit = {},
) = Row(
    (if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
        .fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 8.dp),
    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
) {
    if (icon != null) Badge(icon, tint)
    Column(Modifier.weight(1f)) {
        Text(title, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (detail.isNotEmpty()) Hint(detail)
    }
    trailing()
}

@Composable
fun Badge(icon: ImageVector, tint: Color, size: Dp = 38.dp) = Box(
    Modifier.size(size).clip(CircleShape).background(tint.copy(alpha = 0.13f)), contentAlignment = Alignment.Center,
) { Icon(icon, null, Modifier.size(size * 0.54f), tint = tint) }

@Composable
fun SwitchLine(
    title: String,
    detail: String = "",
    checked: Boolean,
    icon: ImageVector? = null,
    tint: Color = MaterialTheme.colorScheme.primary,
    enabled: Boolean = true,
    onChange: (Boolean) -> Unit,
) = Row(
    Modifier.toggleable(checked, enabled = enabled, role = Role.Switch, onValueChange = onChange)
        .fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 8.dp),
    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
) {
    if (icon != null) Badge(icon, tint)
    Column(Modifier.weight(1f)) {
        Text(title, style = MaterialTheme.typography.bodyLarge)
        if (detail.isNotEmpty()) Hint(detail)
    }
    Switch(checked, null, enabled = enabled)
}

/** A text field with an Add button. [onAdd] returns an error to show, or null when the entry was taken. */
@Composable
fun AddField(label: String, busy: Boolean = false, onAdd: (String) -> String?) {
    var text by rememberSaveable { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    fun add() {
        if (text.isBlank() || busy) return
        error = onAdd(text)
        if (error == null) text = ""
    }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Top,
    ) {
        OutlinedTextField(
            text, { text = it; error = null }, Modifier.weight(1f), label = { Text(label) }, singleLine = true,
            isError = error != null, supportingText = error?.let { { Text(it) } },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done, autoCorrectEnabled = false),
            keyboardActions = KeyboardActions(onDone = { add() }),
        )
        FilledTonalButton({ add() }, Modifier.padding(top = 12.dp), enabled = !busy) { Text(if (busy) "Adding" else "Add") }
    }
}

@Composable
fun RemovableLine(text: String, icon: ImageVector, tint: Color, onRemove: () -> Unit) =
    Line(text, icon = icon, tint = tint) {
        IconButton(onRemove) { Icon(Icons.Filled.Close, "Remove $text") }
    }

@Composable
fun Notice(text: String, icon: ImageVector, warning: Boolean = true, action: @Composable () -> Unit = {}) {
    val bg = if (warning) MaterialTheme.colorScheme.tertiaryContainer else MaterialTheme.colorScheme.secondaryContainer
    val fg = if (warning) MaterialTheme.colorScheme.onTertiaryContainer else MaterialTheme.colorScheme.onSecondaryContainer
    Surface(Modifier.fillMaxWidth(), color = bg, contentColor = fg, shape = MaterialTheme.shapes.medium) {
        Row(Modifier.padding(14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(icon, null, Modifier.size(22.dp))
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(text, style = MaterialTheme.typography.bodyMedium)
                action()
            }
        }
    }
}

@Composable
fun QrCode(text: String, size: Dp) {
    val bitmap = remember(text) {
        val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.MARGIN to 2))
        val pixels = IntArray(matrix.width * matrix.height) {
            if (matrix[it % matrix.width, it / matrix.width]) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
        }
        Bitmap.createBitmap(pixels, matrix.width, matrix.height, Bitmap.Config.ARGB_8888).asImageBitmap()
    }
    Image(bitmap, "Pairing QR code", Modifier.size(size).clip(MaterialTheme.shapes.medium), filterQuality = FilterQuality.None)
}

fun minutesText(minutes: Int): String = when {
    minutes < 60 -> "$minutes min"
    minutes % 60 == 0 -> "${minutes / 60} h"
    else -> "${minutes / 60} h ${minutes % 60} min"
}

fun clockText(minuteOfDay: Int): String {
    val h = minuteOfDay / 60
    return "%d:%02d %s".format(if (h % 12 == 0) 12 else h % 12, minuteOfDay % 60, if (h < 12) "AM" else "PM")
}

fun agoText(time: Long): String {
    val age = System.currentTimeMillis() - time
    return if (age < 60_000) "just now"
    else DateUtils.getRelativeTimeSpanString(time, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString()
}
