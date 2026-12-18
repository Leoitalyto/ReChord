package com.music.bitchord.premium

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.music.bitchord.ui.icons.SfIcons
import com.music.bitchord.ui.screens.SettingsRow

private tailrec fun Context.activity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.activity()
    else -> null
}

/**
 * Shown whenever something asks [PremiumGate.requestUnlock]: choosing a paid
 * layout (or the Giradischi's full-disc cover) while locked, or the account
 * row in that layout's options. Placed once, beside the app's root content.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PremiumUnlockHost() {
    val requested by PremiumGate.unlockRequested.collectAsStateWithLifecycle()
    val product = requested ?: return
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = {
            PremiumGate.dismissRequest()
            PremiumAccess.clearMessage()
        },
        sheetState = sheetState,
    ) {
        UnlockContent(product)
    }
}

private fun PremiumProduct.headline(unlocked: Boolean): String = when (this) {
    PremiumProduct.GIRADISCHI -> if (unlocked) "Giradischi sbloccato" else "Sblocca il Giradischi"
    PremiumProduct.AURALIS -> if (unlocked) "Auralis sbloccato" else "Sblocca Auralis"
    PremiumProduct.TELEVISORE -> if (unlocked) "Televisore sbloccato" else "Sblocca il Televisore"
}

private fun PremiumProduct.offer(): String = when (this) {
    PremiumProduct.GIRADISCHI ->
        "Il layout Giradischi e «Copertina su tutto il disco» si sbloccano con un'offerta di 5 €, una volta per sempre."
    PremiumProduct.AURALIS -> "Il layout Auralis si sblocca con un'offerta di 5 €, una volta per sempre."
    PremiumProduct.TELEVISORE ->
        "Video musicali e i tuoi video dentro un televisore d'epoca. Si sblocca con un'offerta di 5 €, una volta per sempre."
}

@Composable
private fun UnlockContent(product: PremiumProduct) {
    val state by PremiumAccess.state.collectAsStateWithLifecycle()
    val unlockedSet by PremiumGate.unlocked.collectAsStateWithLifecycle()
    val unlocked = product in unlockedSet
    val activity = LocalContext.current.activity()
    Column(
        Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp)
            .padding(bottom = 24.dp)
            .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.displayCutout))
            .imePadding(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            product.headline(unlocked),
            style = MaterialTheme.typography.headlineSmall,
        )
        if (!unlocked) {
            Text(
                product.offer(),
                style = MaterialTheme.typography.bodyLarge,
            )
        }
        when {
            !state.configured -> Text("Lo sblocco non è disponibile in questa versione dell'app.")
            state.email == null -> {
                Button(
                    onClick = { activity?.let(PremiumAccess::signIn) },
                    enabled = !state.busy && activity != null,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Accedi con Google") }
                Text(
                    "Accedendo, il tuo nome, la tua email e le date di accesso e di pagamento vengono registrati solo per gestire lo sblocco.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            else -> {
                Text("Account: ${state.email}", style = MaterialTheme.typography.bodyMedium)
                when (state.status(product)) {
                    PremiumStatus.EXEMPT -> Text("Il tuo account è abilitato senza pagamento.")
                    PremiumStatus.PAID -> Text("Grazie per l'offerta!")
                    PremiumStatus.DEVICE_LIMIT -> Text("Questo account è già usato su 2 telefoni. Chiedi allo sviluppatore di liberarne uno.")
                    else -> Button(
                        onClick = { activity?.let { PremiumAccess.startPayment(it, product) } },
                        enabled = !state.busy && activity != null,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Paga 5 € con PayPal") }
                }
                TextButton(
                    onClick = { activity?.let(PremiumAccess::signOut) },
                    enabled = !state.busy && activity != null,
                ) { Text("Esci dall'account") }
            }
        }
        if (state.busy) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                Text("Attendi…")
            }
        }
        state.message?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
        if (state.admin && activity != null) OwnerTools(activity, state.busy)
    }
}

/** Only for the owner's account (ADMIN_EMAIL on the server). */
@Composable
private fun OwnerTools(activity: Activity, busy: Boolean) {
    var email by rememberSaveable { mutableStateOf("") }
    HorizontalDivider(Modifier.padding(vertical = 4.dp))
    Text("Gestione", style = MaterialTheme.typography.titleMedium)
    OutlinedButton(
        onClick = { PremiumAccess.exportRegistry(activity) },
        enabled = !busy,
        modifier = Modifier.fillMaxWidth(),
    ) { Text("Scarica il registro (CSV)") }
    OutlinedTextField(
        value = email,
        onValueChange = { email = it.take(254) },
        label = { Text("Email Google") },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
        modifier = Modifier.fillMaxWidth(),
    )
    val valid = email.contains('@') && !busy
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = { PremiumAccess.setExempt(email, true) }, enabled = valid) { Text("Esente") }
        OutlinedButton(onClick = { PremiumAccess.setExempt(email, false) }, enabled = valid) { Text("Togli esente") }
    }
    OutlinedButton(onClick = { PremiumAccess.resetDevices(email) }, enabled = valid, modifier = Modifier.fillMaxWidth()) {
        Text("Libera i telefoni di questo account")
    }
}

/** The account row in a paid layout's options; opens the sheet above. */
@Composable
internal fun PremiumAccountRow(product: PremiumProduct) {
    val state by PremiumAccess.state.collectAsStateWithLifecycle()
    SettingsRow(
        icon = SfIcons.Lock,
        title = "Account ${product.title}",
        subtitle = state.email ?: "Accedi con Google",
        onClick = { PremiumGate.requestUnlock(product) },
    )
}
