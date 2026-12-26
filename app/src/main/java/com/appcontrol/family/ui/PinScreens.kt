package com.appcontrol.family.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.appcontrol.family.core.AppPrefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
private fun PinField(value: String, label: String, onChange: (String) -> Unit, onDone: () -> Unit, modifier: Modifier = Modifier, error: String? = null, last: Boolean = true) =
    OutlinedTextField(
        value, { v -> if (v.length <= 8 && v.all(Char::isDigit)) onChange(v) },
        modifier.widthIn(max = 280.dp).fillMaxWidth(), label = { Text(label) }, singleLine = true,
        visualTransformation = PasswordVisualTransformation(), isError = error != null,
        supportingText = error?.let { { Text(it) } },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword, imeAction = if (last) ImeAction.Done else ImeAction.Next),
        keyboardActions = KeyboardActions(onDone = { onDone() }),
    )

@Composable
fun CreatePinScreen(title: String, why: String, onBack: () -> Unit, onDone: (String) -> Unit) {
    var first by remember { mutableStateOf("") }
    var second by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    fun save() {
        error = when {
            first.length < 4 -> "Use at least 4 digits"
            first.toSet().size == 1 || first in "0123456789" -> "That PIN is too easy to guess"
            first != second -> "The two PINs are different"
            else -> null
        }
        if (error == null) onDone(first)
    }
    Page(title, onBack) { padding ->
        Centered(padding) {
            Column(
                Modifier.verticalScroll(rememberScrollState()).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Hint(why)
                PinField(first, "PIN, 4 to 8 digits", { first = it; error = null }, {}, last = false)
                PinField(second, "Type it again", { second = it; error = null }, ::save, error = error)
                Button(::save) { Text("Save PIN") }
            }
        }
    }
}

@Composable
fun EnterPinScreen(prefs: AppPrefs, onBack: (() -> Unit)? = null, onOk: () -> Unit) {
    var pin by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var wait by remember { mutableIntStateOf(prefs.pinWaitSeconds()) }
    var checking by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    LaunchedEffect(wait > 0) { while (wait > 0) { delay(1000); wait = prefs.pinWaitSeconds() } }
    fun check() {
        if (checking || wait > 0 || pin.length < 4) return
        checking = true
        scope.launch {
            val ok = withContext(Dispatchers.Default) { prefs.checkPin(pin) }
            checking = false
            if (ok) onOk() else { error = "Wrong PIN"; pin = ""; wait = prefs.pinWaitSeconds() }
        }
    }
    Page("AppControl", onBack) { padding ->
        Centered(padding) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Badge(Icons.Filled.Lock, MaterialTheme.colorScheme.primary, 56.dp)
                Text("Enter the parent PIN", style = MaterialTheme.typography.headlineSmall)
                PinField(
                    pin, "PIN", { pin = it; error = null }, ::check, Modifier.focusRequester(focus),
                    if (wait > 0) "Too many tries. Wait $wait seconds." else error,
                )
                Button(::check, enabled = !checking && wait == 0) { Text("Unlock") }
            }
        }
    }
}
