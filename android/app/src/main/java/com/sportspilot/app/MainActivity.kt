package com.sportspilot.app

import android.os.Bundle
import android.os.Build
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
import androidx.compose.runtime.LaunchedEffect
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 7301)
        PaperMaintenanceWorker.schedule(this)
        PaperMaintenanceWorker.runOnce(this)
        setContent { SportsPilotApp() }
    }
}

@Composable
private fun SportsPilotApp() {
    MaterialTheme {
        Scaffold { padding ->
            Column(
                Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Text("SportsPilot", style = MaterialTheme.typography.headlineLarge)
                Text("Quantitative Value Betting", style = MaterialTheme.typography.titleMedium)
                Card {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Runtime status", style = MaterialTheme.typography.titleMedium)
                        Text("PAPER: DATA INGESTION ONLY")
                        Text("LIVE: DISABLED")
                        Text("No simulated bet is created until a validated model prediction and Rust Risk Engine authorization are connected.")
                    }
                }
                BwinConnectionCard()
            }
        }
    }
}

@Composable
private fun BwinConnectionCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val database = remember { SportsPilotDatabase.get(context) }
    val existing = remember { runCatching { BwinCredentialStore.load(context) }.getOrNull() }
    var accessId by remember { mutableStateOf(existing?.accessId.orEmpty()) }
    var token by remember { mutableStateOf(existing?.accessIdToken.orEmpty()) }
    var approved by remember { mutableStateOf(BwinCredentialStore.isEntainApprovalConfirmed(context)) }
    var busy by remember { mutableStateOf(false) }
    var status by remember {
        mutableStateOf(if (existing == null) "No conectado: faltan credenciales autorizadas."
            else "Credenciales cifradas disponibles; validación de API pendiente.")
    }
    var databaseStatus by remember { mutableStateOf("Base de datos: consultando…") }
    var diagnosticsStatus by remember { mutableStateOf("Diagnóstico: consultando…") }
    var liveMonitorStatus by remember { mutableStateOf("Monitor In-Play detenido.") }

    LaunchedEffect(Unit) {
        if (existing != null && approved) BwinIngestionWorker.schedulePeriodic(context)
        while (true) {
            val stats = withContext(Dispatchers.IO) {
                val dao = database.dao()
                listOf(dao.fixtureCount(), dao.quoteCount(), dao.snapshotCount(), dao.syncedSportCount())
            }
            val unresolved = withContext(Dispatchers.IO) { database.dao().unresolvedRuntimeErrors(3) }
            val unresolvedCount = withContext(Dispatchers.IO) { database.dao().unresolvedRuntimeErrorCount() }
            databaseStatus = "Persistencia Room: ${stats[0]} eventos · ${stats[1]} cuotas actuales · " +
                "${stats[2]} snapshots de cambio · ${stats[3]} deportes sincronizados."
            diagnosticsStatus = if (unresolved.isEmpty()) "Diagnóstico: sin errores abiertos."
                else "Errores abiertos: $unresolvedCount · último: ${unresolved.first().component}/${unresolved.first().errorCode} · " +
                    "${unresolved.first().occurrences} ocurrencias."
            delay(5_000)
        }
    }

    Card {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Bwin / Entain Sports API", style = MaterialTheme.typography.titleMedium)
            Text("Solo lectura y únicamente con aprobación escrita de Entain para el uso y almacenamiento previstos.")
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
                Checkbox(checked = approved, onCheckedChange = {
                    approved = it
                    BwinCredentialStore.setEntainApprovalConfirmed(context, it)
                })
                Text("Tengo aprobación escrita de Entain para investigación, PAPER y almacenamiento.", modifier = Modifier.padding(top = 12.dp))
            }
            Button(
                enabled = !busy && approved && accessId.isNotBlank() && token.isNotBlank(),
                onClick = {
                    scope.launch {
                        busy = true
                        status = "Guardando credenciales y encolando sincronización…"
                        try {
                            withContext(Dispatchers.IO) {
                                BwinCredentialStore.save(context, BwinCredentials(accessId.trim(), token.trim()))
                            }
                            BwinIngestionWorker.schedulePeriodic(context)
                            BwinIngestionWorker.runOnce(context)
                            status = "Ingesta encolada. El primer resultado aparecerá cuando WorkManager complete la consulta."
                        } catch (error: Exception) {
                            status = error.message ?: "No se pudo iniciar la ingesta."
                        } finally {
                            busy = false
                        }
                    }
                }
            ) {
                if (busy) CircularProgressIndicator() else Text("Guardar y activar ingesta")
            }
            Button(enabled = !busy && approved && accessId.isNotBlank() && token.isNotBlank(), onClick = {
                try {
                    BwinInPlayMonitoringService.start(context)
                    liveMonitorStatus = "Monitor In-Play iniciado: captura de cuotas y marcadores en primer plano. La evaluación requiere un modelo In-Play aprobado."
                } catch (error: Exception) {
                    liveMonitorStatus = "No se pudo iniciar el monitor: " + (error.message ?: error.javaClass.simpleName)
                }
            }) { Text("Iniciar monitor en directo") }
            Button(enabled = !busy, onClick = {
                BwinInPlayMonitoringService.stop(context)
                liveMonitorStatus = "Monitor In-Play detenido."
            }) { Text("Detener monitor en directo") }
            Text(liveMonitorStatus, style = MaterialTheme.typography.bodySmall)
            Button(enabled = !busy, onClick = {
                BwinIngestionWorker.cancel(context)
                status = "Ingesta periódica detenida. Los datos históricos se conservan."
            }) { Text("Detener ingesta") }
            Button(enabled = !busy, onClick = {
                scope.launch {
                    withContext(Dispatchers.IO) { BwinCredentialStore.clear(context) }
                    accessId = ""
                    token = ""
                    approved = false
                    BwinIngestionWorker.cancel(context)
                    status = "Credenciales eliminadas y sincronización detenida."
                }
            }) { Text("Eliminar credenciales") }
            Text(databaseStatus, style = MaterialTheme.typography.bodySmall)
            Text(diagnosticsStatus, style = MaterialTheme.typography.bodySmall)
            Text(status, style = MaterialTheme.typography.bodySmall)
            Text(
                "WorkManager aplica una cadencia periódica mínima de 15 minutos y reintentos con backoff. " +
                    "Android no garantiza streaming ni polling sub-minuto en segundo plano. Los snapshots " +
                    "se registran cuando cambia el contenido de la cuota; lastSeenAt se actualiza en cada captura.",
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}
