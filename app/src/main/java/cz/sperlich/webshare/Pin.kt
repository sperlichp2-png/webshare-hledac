package cz.sperlich.webshare

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp

private var wrongTries = 0
private var blockedUntil = 0L

/** Přepínač 18+: zapnout jde jen s PINem, vypnout kdykoli. */
@Composable
fun AdultSwitch(vm: MainViewModel) {
    var dialog by remember { mutableStateOf("") } // "" | zadat | nastavit | zmenit
    var hasPin by remember { mutableStateOf(vm.store.pinHash.isNotEmpty()) }
    SettingSwitch(
        "🔞 Obsah pro dospělé (18+)",
        when {
            vm.showAdult -> "Odemčeno na 2 hodiny, po zavření appky se zamkne samo"
            hasPin -> "Zamčeno PINem. Kategorie Erotika je skrytá a výsledky se filtrují"
            else -> "Skryto. Při prvním zapnutí si zvolíš PIN"
        },
        vm.showAdult,
    ) { on -> if (!on) vm.setAdultVisible(false) else dialog = if (hasPin) "zadat" else "nastavit" }
    if (hasPin) TextButton(onClick = { dialog = "zmenit" }) { Text("Změnit PIN") }
    if (dialog.isNotEmpty()) PinDialog(dialog, vm.store, onClose = { dialog = "" }) { unlock ->
        hasPin = true
        dialog = ""
        if (unlock) vm.setAdultVisible(true)
    }
}

@Composable
fun PinDialog(mode: String, store: Storage, onClose: () -> Unit, title: String? = null, onDone: (unlock: Boolean) -> Unit) {
    var old by remember { mutableStateOf("") }
    var pin by remember { mutableStateOf("") }
    var again by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }

    fun verify(p: String): Boolean {
        val now = System.currentTimeMillis()
        if (now < blockedUntil) {
            error = "Moc pokusů. Zkus to za ${(blockedUntil - now) / 1000 + 1} s."
            return false
        }
        if (store.checkPin(p)) {
            wrongTries = 0
            return true
        }
        wrongTries++
        if (wrongTries >= 5) {
            wrongTries = 0
            blockedUntil = now + 60_000
        }
        error = "Špatný PIN"
        return false
    }

    fun ok() {
        when (mode) {
            "zadat" -> if (verify(pin)) onDone(true)
            else -> when {
                pin.length < 4 -> error = "PIN musí mít aspoň 4 číslice"
                pin != again -> error = "PINy se neshodují"
                mode == "zmenit" && !verify(old) -> Unit
                else -> {
                    store.setPin(pin)
                    onDone(mode == "nastavit")
                }
            }
        }
    }

    @Composable
    fun field(value: String, label: String, onChange: (String) -> Unit) = TvOutlinedTextField(
        value = value, onValueChange = { onChange(it.filter(Char::isDigit).take(8)) }, singleLine = true, label = { Text(label) },
        visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
    )

    AlertDialog(
        modifier = Modifier.tvFocusFrame(),
        onDismissRequest = onClose,
        title = { Text(title ?: if (mode == "zadat") "Zadej PIN" else if (mode == "nastavit") "Zvol si PIN pro 18+" else "Změnit PIN") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (mode == "zmenit") field(old, "Současný PIN") { old = it }
                field(pin, if (mode == "zadat") "PIN" else "Nový PIN (4 až 8 číslic)") { pin = it }
                if (mode != "zadat") field(again, "Nový PIN znovu") { again = it }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = { TextButton(enabled = pin.isNotEmpty(), onClick = { ok() }) { Text(if (mode == "zadat") (if (title != null) "Potvrdit" else "Odemknout") else "Uložit") } },
        dismissButton = { TextButton(onClick = onClose) { Text("Zrušit") } },
    )
}
