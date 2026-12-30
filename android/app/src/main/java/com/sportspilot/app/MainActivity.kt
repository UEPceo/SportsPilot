package com.sportspilot.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { SportsPilotApp() }
    }
}

@Composable
private fun SportsPilotApp() {
    MaterialTheme {
        Scaffold { padding ->
            Column(
                Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Text("SportsPilot", style = MaterialTheme.typography.headlineLarge)
                Text("Quantitative Value Betting", style = MaterialTheme.typography.titleMedium)
                Card {
                    Column(
                        Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text("Runtime status", style = MaterialTheme.typography.titleMedium)
                        Text("PAPER: STOPPED")
                        Text("LIVE: DISABLED")
                        Text("PAPER ingestion is not yet a continuous background service.")
                    }
                }
                BwinConnectionCard()
                Text("Research dashboard", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Bankroll, opportunities and performance will appear after a validated " +
                        "data source and model are configured."
                )
                Text(
                    "No real-money execution is available in this build.",
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
    }
}

@Composable
private fun BwinConnectionCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val client = remember { BwinSportsApiClient(context) }
    val existing = remember { runCatching { BwinCredentialStore.load(context) }.getOrNull() }
    var accessId by remember { mutableStateOf(existing?.accessId.orEmpty()) }
    var token by remember { mutableStateOf(existing?.accessIdToken.orEmpty()) }
    var approved by remember {
        mutableStateOf(BwinCredentialStore.isEntainApprovalConfirmed(context))
    }
    var busy by remember { mutableStateOf(false) }
    var status by remember {
        mutableStateOf(
            if (existing == null) "No conectado: faltan credenciales autorizadas."
            else "Credenciales guardadas de forma cifrada; conexión aún no probada."
        )
    }

    Card {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text("Bwin / Entain Sports API", style = MaterialTheme.typography.titleMedium)
            Text(
                "Solo para partners aprobados por Entain. La API se usa en modo lectura; " +
                    "no realiza apuestas."
            )
            OutlinedTextField(
                value = accessId,
                onValueChange = { accessId = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("AccessId") },
                singleLine = true
            )
            OutlinedTextField(
                value = token,
                onValueChange = { token = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("AccessIdToken") },
                visualTransformation = PasswordVisualTransformation(),
                singleLine = true
            )
            Row {
                Checkbox(
                    checked = approved,
                    onCheckedChange = {
                        approved = it
                        BwinCredentialStore.setEntainApprovalConfirmed(context, it)
                    }
                )
                Text(
                    "Tengo aprobación escrita de Entain para este uso de SportsPilot " +
                        "(investigación, PAPER y almacenamiento previsto).",
                    modifier = Modifier.padding(top = 12.dp)
                )
            }
            Button(
                enabled = !busy && approved && accessId.isNotBlank() && token.isNotBlank(),
                onClick = {
                    scope.launch {
                        busy = true
                        status = "Guardando credenciales y consultando el catálogo de deportes…"
                        try {
                            withContext(Dispatchers.IO) {
                                BwinCredentialStore.save(
                                    context,
                                    BwinCredentials(accessId.trim(), token.trim())
                                )
                                BwinCredentialStore.setEntainApprovalConfirmed(context, true)
                            }
                            val summary = client.syncCurrentOffer()
                            status = "Consulta correcta: " + summary.sportsDiscovered +
                                " deportes, " + summary.fixturesReceived + " eventos, " +
                                summary.marketsReceived + " mercados y " +
                                summary.pricedSelectionsReceived + " selecciones con cuota. " +
                                "Errores por deporte: " + summary.failedSports.size +
                                ". Datos solo en memoria; PAPER continuo aún no está activado."
                        } catch (error: Exception) {
                            status = error.message ?: "No se pudo completar la conexión con Bwin."
                        } finally {
                            busy = false
                        }
                    }
                }
            ) {
                if (busy) {
                    CircularProgressIndicator()
                } else {
                    Text("Guardar y sincronizar oferta")
                }
            }
            Button(
                enabled = !busy,
                onClick = {
                    scope.launch {
                        withContext(Dispatchers.IO) { BwinCredentialStore.clear(context) }
                        accessId = ""
                        token = ""
                        approved = false
                        status = "Credenciales eliminadas del almacenamiento local."
                    }
                }
            ) {
                Text("Eliminar credenciales")
            }
            Text(status, style = MaterialTheme.typography.bodySmall)
            Text(
                "Las credenciales se cifran con Android Keystore. No las compartas por el chat " +
                    "ni las incluyas en Git. La sincronización actual es manual y de una captura; " +
                    "persistencia y servicio continuo son el siguiente bloque.",
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}
