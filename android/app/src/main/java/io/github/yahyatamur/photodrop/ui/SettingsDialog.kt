package io.github.yahyatamur.photodrop.ui

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import io.github.yahyatamur.photodrop.BuildConfig
import io.github.yahyatamur.photodrop.SettingsStore
import org.json.JSONObject

/** What `setup_tool.py qr` (in the plugin) puts in its QR code. */
private data class QrSettings(val repo: String, val tag: String, val token: String, val api: String?)

private fun parseQr(raw: String?): QrSettings? = runCatching {
    val o = JSONObject(raw!!)
    require(o.optInt("photo-drop") == 1)
    QrSettings(
        repo = o.getString("repo"),
        tag = o.optString("tag", "inbox"),
        token = o.getString("token"),
        api = if (o.has("api")) o.getString("api") else null,
    )
}.getOrNull()

/** Google's ready-made scanner screen (Play services). It needs no camera permission of ours. */
private fun scanQr(context: Context, onError: () -> Unit, onResult: (QrSettings?) -> Unit) {
    val options = GmsBarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).build()
    GmsBarcodeScanning.getClient(context, options).startScan()
        .addOnSuccessListener { onResult(parseQr(it.rawValue)) }
        .addOnCanceledListener { }
        .addOnFailureListener { onError() }
}

@Composable
fun SettingsDialog(store: SettingsStore, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val saved = remember { store.load() }
    var repo by remember { mutableStateOf(saved.repo) }
    var token by remember { mutableStateOf("") }
    var tag by remember { mutableStateOf(saved.tag) }
    var api by remember { mutableStateOf(saved.apiOverride) }
    var scanNote by remember { mutableStateOf<String?>(null) }
    val hasToken = remember { store.hasToken }
    var maxEdge by remember { mutableStateOf(store.maxEdge?.toString().orEmpty()) }
    val maxEdgeValid = maxEdge.isBlank() || (maxEdge.trim().toIntOrNull() ?: 0) > 0
    val inboxValid = repo.trim().matches(Regex("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+")) && (hasToken || token.isNotBlank())
    // Without an inbox (Share only), Save still keeps the photo size.
    val noInbox = saved.repo.isBlank() && repo.isBlank() && token.isBlank()
    val canSave = maxEdgeValid && (inboxValid || noInbox)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Settings") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        scanQr(context, onError = { scanNote = "Couldn't open the scanner" }) { qr ->
                            if (qr == null) {
                                scanNote = "That isn't a Photo Drop code"
                            } else {
                                repo = qr.repo; tag = qr.tag; token = qr.token
                                if (qr.api != null) api = qr.api
                                scanNote = null
                            }
                        }
                    },
                ) { Text("Scan QR code") }
                scanNote?.let { Text(it, fontSize = 12.sp) }
                OutlinedTextField(
                    value = repo, onValueChange = { repo = it },
                    label = { Text("Repository") },
                    placeholder = { Text("owner/photo-drop-inbox") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next),
                )
                OutlinedTextField(
                    value = token, onValueChange = { token = it },
                    label = { Text("Access token") },
                    placeholder = { Text(if (hasToken) "Saved. Leave empty to keep" else "github_pat_…") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Next),
                )
                OutlinedTextField(
                    value = maxEdge, onValueChange = { v -> maxEdge = v.filter { it.isDigit() }.take(5) },
                    label = { Text("Downscale to (px)") },
                    placeholder = { Text("Full size") },
                    supportingText = { Text("Long edge of each photo. Empty: full size.") },
                    isError = !maxEdgeValid,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                )
                if (BuildConfig.ALLOW_API_OVERRIDE) {
                    OutlinedTextField(
                        value = api, onValueChange = { api = it },
                        label = { Text("API URL (debug)") },
                        placeholder = { Text("empty = GitHub") },
                        singleLine = true,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(enabled = canSave, onClick = {
                if (inboxValid) store.save(repo, token, api, tag)
                store.maxEdge = maxEdge.trim().toIntOrNull()?.takeIf { it > 0 }
                onDismiss()
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
