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
                        Text("Modo operativo", style = MaterialTheme.typography.titleMedium)
                        Text("LIVE · recomendaciones y ejecución manual")
                        Text("Sin colocación automática de apuestas. Las recomendaciones quedan bloqueadas hasta disponer de datos autorizados y modelos validados.")
                    }
                }
                BankrollCard()
                BwinConnectionCard()
                OddsApiConnectionCard()
                ManualExecutionCard()
                ManualExecutionLifecycleCard()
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
                Text("Tengo autorización escrita de Entain para acceder y almacenar los datos usados por SportsPilot.", modifier = Modifier.padding(top = 12.dp))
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


@Composable
private fun OddsApiConnectionCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var apiKey by remember { mutableStateOf(OddsApiCredentialStore.load(context).orEmpty()) }
    var leagueKey by remember { mutableStateOf("soccer_spain_la_liga") }
    var client by remember { mutableStateOf<TheOddsApiClient?>(null) }
    var sports by remember { mutableStateOf(emptyList<OddsApiSport>()) }
    var status by remember { mutableStateOf("Clave pendiente. La consulta del catálogo /sports es gratuita.") }
    var quota by remember { mutableStateOf("Cuota no consultada.") }
    var eventSummary by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }

    Card {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("The Odds API · referencia Pinnacle", style = MaterialTheme.typography.titleMedium)
            Text(
                "Solo lectura. La clave se cifra con Android Keystore. No se consulta la API automáticamente. " +
                    "El catálogo /sports no consume créditos; cada consulta de un mercado 1X2 con Pinnacle se reserva como 1 crédito.",
                style = MaterialTheme.typography.bodySmall
            )
            OutlinedTextField(
                value = apiKey,
                onValueChange = { apiKey = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("API key (no la compartas por el chat)") },
                visualTransformation = PasswordVisualTransformation(),
                singleLine = true
            )
            Button(enabled = !busy && apiKey.isNotBlank(), onClick = {
                scope.launch {
                    busy = true
                    try {
                        withContext(Dispatchers.IO) {
                            OddsApiCredentialStore.save(context, apiKey.trim())
                        }
                        client = TheOddsApiClient(apiKey.trim())
                        status = "Clave guardada cifrada. Consulta el catálogo para comprobar acceso."
                    } catch (error: Exception) {
                        status = error.message ?: "No se pudo guardar la clave."
                    } finally {
                        busy = false
                    }
                }
            }) { Text("Guardar clave de forma segura") }
            Button(enabled = !busy && apiKey.isNotBlank(), onClick = {
                scope.launch {
                    busy = true
                    try {
                        val activeClient = TheOddsApiClient(apiKey.trim())
                        val result = withContext(Dispatchers.IO) {
                            OddsApiCredentialStore.save(context, apiKey.trim())
                            activeClient.getSports()
                        }
                        client = activeClient
                        sports = result.first
                        quota = "Créditos restantes: ${result.second ?: "no informado"} · usados: ${result.third ?: "no informado"} · coste catálogo: 0"
                        status = "Catálogo recibido: ${sports.size} deportes/competiciones."
                    } catch (error: Exception) {
                        status = error.message ?: "Fallo consultando catálogo."
                    } finally {
                        busy = false
                    }
                }
            }) { Text("Comprobar catálogo gratuito") }
            val soccerSports = sports.filter { it.key.startsWith("soccer_") }
            if (soccerSports.isNotEmpty()) {
                Text("Claves de fútbol detectadas: " + soccerSports.take(12).joinToString { it.key }, style = MaterialTheme.typography.bodySmall)
            }
            OutlinedTextField(
                value = leagueKey,
                onValueChange = { leagueKey = it.trim() },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Sport key (ej. soccer_spain_la_liga)") },
                singleLine = true
            )
            Button(enabled = !busy && client != null && leagueKey.startsWith("soccer_"), onClick = {
                scope.launch {
                    busy = true
                    try {
                        val result = withContext(Dispatchers.IO) { client!!.getPinnacle1x2(leagueKey) }
                        eventSummary = "Eventos: ${result.events} · eventos con Pinnacle: ${result.pinnacleEvents} · mercados 1X2 completos: ${result.completeOneXTwoMarkets}"
                        quota = "Créditos restantes: ${result.creditsRemaining ?: "no informado"} · usados: ${result.creditsUsed ?: "no informado"} · coste última llamada: ${result.lastRequestCost ?: "no informado"}"
                        status = if (result.pinnacleEvents > 0) "Respuesta recibida. Datos de referencia transitorios; todavía no son oportunidades operativas."
                            else "Respuesta válida, pero no se han recibido cuotas Pinnacle para esta competición."
                    } catch (error: Exception) {
                        status = error.message ?: "Fallo consultando cuotas."
                    } finally {
                        busy = false
                    }
                }
            }) { Text("Consultar Pinnacle 1X2 · 1 crédito") }
            if (busy) CircularProgressIndicator()
            Text(quota, style = MaterialTheme.typography.bodySmall)
            if (eventSummary.isNotBlank()) Text(eventSummary, style = MaterialTheme.typography.bodySmall)
            Text(status, style = MaterialTheme.typography.bodySmall)
            Button(enabled = !busy, onClick = {
                OddsApiCredentialStore.clear(context)
                apiKey = ""
                client = null
                sports = emptyList()
                eventSummary = ""
                quota = "Cuota no consultada."
                status = "Clave eliminada del almacenamiento seguro."
            }) { Text("Eliminar API key") }
        }
    }
}

@Composable
private fun BankrollCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val paperDb = remember { SportsPilotDatabase.get(context) }
    val manualDb = remember { ManualExecutionDatabase.get(context) }
    val repository = remember { ManualExecutionRepository(paperDb.dao(), manualDb.dao()) }
    var snapshot by remember { mutableStateOf(BankrollSnapshot(0.0, 0.0, 0.0, false)) }
    var amount by remember { mutableStateOf("") }
    var adjustment by remember { mutableStateOf("") }
    var reason by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("Introduce el saldo completo actual de tu cuenta Bwin para inicializar el bankroll.") }
    var busy by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        while (true) {
            snapshot = withContext(Dispatchers.IO) { repository.bankrollSnapshot() }
            delay(5_000)
        }
    }

    Card {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Bankroll & Risk", style = MaterialTheme.typography.titleLarge)
            if (snapshot.initialized) {
                Text("Saldo Bwin registrado: ${"%.2f".format(java.util.Locale.US, snapshot.balance)} €")
                Text("Exposición abierta: ${"%.2f".format(java.util.Locale.US, snapshot.openStake)} €")
                Text("Equity estimada: ${"%.2f".format(java.util.Locale.US, snapshot.equity)} €")
                Text("El saldo disponible ya descuenta los stakes debitados de las apuestas abiertas.")
                OutlinedTextField(
                    value = adjustment, onValueChange = { adjustment = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Ajuste de saldo (+ ingreso / − retirada)") }, singleLine = true
                )
                OutlinedTextField(
                    value = reason, onValueChange = { reason = it },
                    modifier = Modifier.fillMaxWidth(), label = { Text("Motivo del ajuste") }, singleLine = true
                )
                Button(enabled = !busy && adjustment.replace(',', '.').toDoubleOrNull()?.let { it.isFinite() && it != 0.0 } == true && reason.isNotBlank(),
                    onClick = {
                        scope.launch {
                            busy = true
                            val delta = adjustment.replace(',', '.').toDoubleOrNull() ?: 0.0
                            val ok = withContext(Dispatchers.IO) { repository.adjustBankroll(delta, reason, System.currentTimeMillis()) }
                            status = if (ok) "Ajuste registrado en el ledger." else "Ajuste rechazado: revisa saldo, importe y motivo."
                            adjustment = ""; reason = ""
                            snapshot = withContext(Dispatchers.IO) { repository.bankrollSnapshot() }
                            busy = false
                        }
                    }) { Text("Registrar ajuste de cuenta") }
            } else {
                OutlinedTextField(
                    value = amount, onValueChange = { amount = it },
                    modifier = Modifier.fillMaxWidth(), label = { Text("Saldo completo actual de Bwin (€)") },
                    singleLine = true
                )
                Button(enabled = !busy && amount.replace(',', '.').toDoubleOrNull()?.let { it.isFinite() && it > 0.0 } == true,
                    onClick = {
                        scope.launch {
                            busy = true
                            val balance = amount.replace(',', '.').toDoubleOrNull() ?: 0.0
                            val ok = withContext(Dispatchers.IO) { repository.initializeBankroll(balance, System.currentTimeMillis()) }
                            status = if (ok) "Bankroll Bwin inicializado. Los movimientos posteriores se registrarán en el ledger."
                                else "No se pudo inicializar: la cuenta ya existe o el importe no es válido."
                            snapshot = withContext(Dispatchers.IO) { repository.bankrollSnapshot() }
                            busy = false
                        }
                    }) { Text("Establecer bankroll completo") }
            }
            Text("Riesgo: Kelly 0,25× · apuesta 2 % · evento 5 % · deporte 10 % · mercado 8 % · bookmaker 15 % · grupo de riesgo 5 % · exposición total 20 %. Stop: 3 % de pérdidas en 24 h, 6 % en 7 días o 4 pérdidas seguidas.")
            Text(status, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun ManualExecutionCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val paperDb = remember { SportsPilotDatabase.get(context) }
    val manualDb = remember { ManualExecutionDatabase.get(context) }
    var decisions by remember { mutableStateOf(emptyList<PaperDecisionRecord>()) }
    var selectedDecisionKey by remember { mutableStateOf("") }
    var minimumOdds by remember { mutableStateOf("") }
    var acceptedOdds by remember { mutableStateOf("") }
    var acceptedStake by remember { mutableStateOf("") }
    var recommendedStake by remember { mutableStateOf(0.0) }
    var stakeManuallyEdited by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("Selecciona una oportunidad disponible y registra la cuota y el stake realmente aceptados.") }
    var dispositionReason by remember { mutableStateOf("user_skipped") }
    var observedDispositionOdds by remember { mutableStateOf("") }
    var history by remember { mutableStateOf(emptyList<ManualExecutionRecord>()) }
    var busy by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        while (true) {
            decisions = withContext(Dispatchers.IO) {
                paperDb.dao().allPaperDecisions().filter { it.status == "open" && it.settledAtMs == null }.take(20)
            }
            history = withContext(Dispatchers.IO) { manualDb.dao().recent(10) }
            delay(5_000)
        }
    }

    Card {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Registro de ejecución manual", style = MaterialTheme.typography.titleMedium)
            Text(
                "Cuando hayas confirmado la apuesta en Bwin, pulsa «He apostado» en su oportunidad e introduce la cuota y el stake que Bwin aceptó. No se registra nada hasta que confirmes esos dos datos.",
                style = MaterialTheme.typography.bodySmall
            )
            OutlinedTextField(
                value = dispositionReason, onValueChange = { dispositionReason = it.trim().lowercase() },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Motivo si no se ejecuta: user_skipped / expired / price_changed / price_below_minimum / bookmaker_rejected / not_placed") },
                singleLine = true
            )
            OutlinedTextField(
                value = observedDispositionOdds, onValueChange = { observedDispositionOdds = it },
                modifier = Modifier.fillMaxWidth(), label = { Text("Cuota observada al descartar (opcional)") }, singleLine = true
            )
            if (decisions.isEmpty()) {
                Text("No hay oportunidades elegibles disponibles.", style = MaterialTheme.typography.bodySmall)
            } else {
                Text("Oportunidades disponibles", style = MaterialTheme.typography.titleSmall)
                decisions.forEach { decision ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Column(Modifier.weight(1f)) {
                            Text("${decision.eventId} · ${decision.marketId} · ${decision.selectionId}")
                            Text(
                                "Cuota Bwin/ref. ${"%.3f".format(java.util.Locale.US, decision.executableOdds)} · ${decision.bookmakerId}",
                                style = MaterialTheme.typography.bodySmall
                            )
                            Text(decision.idempotencyKey.take(16), style = MaterialTheme.typography.labelSmall)
                        }
                        Button(onClick = {
                            selectedDecisionKey = decision.idempotencyKey
                            minimumOdds = "%.3f".format(java.util.Locale.US,
                                ManualExecutionPolicy.minimumOdds(decision.modelProbability))
                            // User must enter the actual Bwin-accepted price.
                            acceptedOdds = ""
                            acceptedStake = ""
                            stakeManuallyEdited = false
                            scope.launch {
                                val suggested = withContext(Dispatchers.IO) {
                                    ManualExecutionRepository(paperDb.dao(), manualDb.dao())
                                        .recommendedStake(decision.idempotencyKey, decision.executableOdds)
                                }
                                recommendedStake = suggested
                                if (!stakeManuallyEdited) acceptedStake = "%.2f".format(java.util.Locale.US, suggested)
                            }
                            status = "Oportunidad seleccionada. Stake calculado sobre el bankroll Bwin y límites de riesgo."
                        }) { Text("He apostado") }
                        Button(onClick = {
                            scope.launch {
                                busy = true
                                val result = withContext(Dispatchers.IO) {
                                    ManualExecutionRepository(paperDb.dao(), manualDb.dao()).recordDisposition(
                                        decision.idempotencyKey, dispositionReason,
                                        observedDispositionOdds.takeIf { it.isNotBlank() }?.replace(',', '.')?.toDoubleOrNull(),
                                        System.currentTimeMillis()
                                    )
                                }
                                status = when (result) {
                                    is ManualExecutionResult.Disposed -> "Oportunidad registrada como no ejecutada."
                                    is ManualExecutionResult.Rejected -> "No se pudo registrar: ${result.reason}"
                                    else -> "Estado inesperado."
                                }
                                busy = false
                            }
                        }, enabled = !busy && dispositionReason in setOf(
                            "not_placed", "price_below_minimum", "price_changed",
                            "bookmaker_rejected", "expired", "user_skipped"
                        ) && (observedDispositionOdds.isBlank() ||
                            (observedDispositionOdds.replace(',', '.').toDoubleOrNull()?.let { it.isFinite() && it > 1.0 } == true))
                        ) { Text("No ejecutada") }
                    }
                }
            }
            if (selectedDecisionKey.isNotBlank()) {
                Text("Confirmar apuesta tomada · ${selectedDecisionKey.take(12)}", style = MaterialTheme.typography.titleSmall)
                Text("Comprueba en Bwin el precio final y el importe aceptado. La cuota recomendada no se copia como si fuera una ejecución real.")
                OutlinedTextField(
                    value = minimumOdds, onValueChange = {},
                    modifier = Modifier.fillMaxWidth(), label = { Text("Cuota mínima calculada (EV neto ≥ 2 %)") },
                    readOnly = true, singleLine = true
                )
                Text("Stake máximo autorizado por Risk Engine: ${"%.2f".format(java.util.Locale.US, recommendedStake)} €")
                OutlinedTextField(
                    value = acceptedOdds, onValueChange = {
                        acceptedOdds = it
                        val parsedOdds = it.replace(',', '.').toDoubleOrNull()
                        if (parsedOdds != null && parsedOdds > 1.0 && selectedDecisionKey.isNotBlank()) {
                            scope.launch {
                                val suggested = withContext(Dispatchers.IO) {
                                    ManualExecutionRepository(paperDb.dao(), manualDb.dao())
                                        .recommendedStake(selectedDecisionKey, parsedOdds)
                                }
                                recommendedStake = suggested
                                if (!stakeManuallyEdited) acceptedStake = "%.2f".format(java.util.Locale.US, suggested)
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth(), label = { Text("Cuota realmente aceptada") }, singleLine = true
                )
                OutlinedTextField(
                    value = acceptedStake, onValueChange = {
                        acceptedStake = it
                        stakeManuallyEdited = true
                    },
                    modifier = Modifier.fillMaxWidth(), label = { Text("Stake realmente aceptado (€)") }, singleLine = true
                )
                Button(enabled = !busy, onClick = {
                    selectedDecisionKey = ""
                    minimumOdds = ""
                    acceptedOdds = ""
                    acceptedStake = ""
                    recommendedStake = 0.0
                    stakeManuallyEdited = false
                }) { Text("Cancelar") }
                Button(
                    enabled = !busy && minimumOdds.replace(',', '.').toDoubleOrNull() != null &&
                        acceptedOdds.replace(',', '.').toDoubleOrNull() != null &&
                        acceptedStake.replace(',', '.').toDoubleOrNull() != null,
                    onClick = {
                        scope.launch {
                            busy = true
                            val result = withContext(Dispatchers.IO) {
                                ManualExecutionRepository(paperDb.dao(), manualDb.dao()).recordAccepted(
                                    selectedDecisionKey, minimumOdds.replace(',', '.').toDoubleOrNull() ?: Double.NaN,
                                    acceptedOdds.replace(',', '.').toDoubleOrNull() ?: Double.NaN,
                                    acceptedStake.replace(',', '.').toDoubleOrNull() ?: Double.NaN,
                                    System.currentTimeMillis()
                                )
                            }
                            status = when (result) {
                                is ManualExecutionResult.Accepted ->
                                    "Ejecución registrada. EV neto: ${"%.2f".format(java.util.Locale.US, result.netEv * 100)} % · slippage: ${"%.2f".format(java.util.Locale.US, result.slippageFraction * 100)} %."
                                is ManualExecutionResult.Rejected -> "Registro rechazado: ${result.reason}"
                                is ManualExecutionResult.Settled -> "Liquidación registrada."
                                is ManualExecutionResult.Disposed -> "Oportunidad registrada como no ejecutada."
                            }
                            if (result is ManualExecutionResult.Accepted) {
                                selectedDecisionKey = ""
                                stakeManuallyEdited = false
                            }
                            history = withContext(Dispatchers.IO) { manualDb.dao().recent(10) }
                            busy = false
                        }
                    }
                ) { Text(if (busy) "Guardando…" else "Confirmar y guardar apuesta") }
            }
            Text(status, style = MaterialTheme.typography.bodySmall)
            if (history.isNotEmpty()) {
                Text("Últimas ejecuciones registradas", style = MaterialTheme.typography.titleSmall)
                history.forEach { execution ->
                    Text(
                        "${execution.status} · ${execution.bookmakerId} · cuota ${"%.3f".format(java.util.Locale.US, execution.acceptedOdds)} · stake ${"%.2f".format(java.util.Locale.US, execution.acceptedStake)} · EV ${"%.2f".format(java.util.Locale.US, execution.netEvAtAcceptedPrice * 100)} %",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }
    }
}


@Composable
private fun ManualExecutionLifecycleCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val paperDb = remember { SportsPilotDatabase.get(context) }
    val manualDb = remember { ManualExecutionDatabase.get(context) }
    var openExecutions by remember { mutableStateOf(emptyList<ManualExecutionRecord>()) }
    var analytics by remember { mutableStateOf<ManualExecutionAnalytics?>(null) }
    var selectedExecutionId by remember { mutableStateOf("") }
    var outcome by remember { mutableStateOf("won") }
    var resultSource by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("Las apuestas aceptadas permanecen abiertas hasta registrar su liquidación.") }
    var busy by remember { mutableStateOf(false) }

    suspend fun refresh() {
        val repository = ManualExecutionRepository(paperDb.dao(), manualDb.dao())
        openExecutions = withContext(Dispatchers.IO) { repository.openAccepted() }
        analytics = withContext(Dispatchers.IO) { repository.analytics() }
    }

    LaunchedEffect(Unit) {
        while (true) {
            refresh()
            delay(5_000)
        }
    }

    Card {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Liquidación, reconciliación y aprendizaje", style = MaterialTheme.typography.titleMedium)
            analytics?.let { a ->
                Text("Ejecuciones aceptadas: ${a.accepted} · liquidadas: ${a.settled} · abiertas: ${a.open}")
                Text("Ganadas: ${a.won} · perdidas: ${a.lost} · anuladas/devueltas: ${a.voided} · no ejecutadas: ${a.disposed}")
                Text("Conversión: ${a.conversionRate?.let { "%.1f".format(java.util.Locale.US, it * 100) + "%" } ?: "n/d"}")
                Text("Stake: ${"%.2f".format(java.util.Locale.US, a.totalStake)} total · ${"%.2f".format(java.util.Locale.US, a.settledStake)} liquidado · ${"%.2f".format(java.util.Locale.US, a.openStake)} abierto")
                Text("P/L neto: ${"%.2f".format(java.util.Locale.US, a.netProfit)}")
                Text("ROI: ${a.roi?.let { "%.2f".format(java.util.Locale.US, it * 100) + "%" } ?: "n/d"} · Slippage medio: ${a.averageSlippage?.let { "%.2f".format(java.util.Locale.US, it * 100) + "%" } ?: "n/d"}")
                Text("Brier (solo ganadas/perdidas): ${a.brierScore?.let { "%.4f".format(java.util.Locale.US, it) } ?: "n/d"}")
                Text(
                    if (a.reconciled) "Ledger manual: reconciliado."
                    else "ALERTA: ledger manual inconsistente: ${a.reconciliationIssues.joinToString()}",
                    color = if (a.reconciled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
                )
            }
            if (openExecutions.isEmpty()) {
                Text("No hay apuestas manuales pendientes de liquidación.")
            } else {
                Text("Apuestas pendientes de liquidación", style = MaterialTheme.typography.titleSmall)
                openExecutions.forEach { execution ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Column(Modifier.weight(1f)) {
                            Text("${execution.eventId} · ${execution.selectionId}")
                            Text(
                                "Cuota ${"%.3f".format(java.util.Locale.US, execution.acceptedOdds)} · Stake ${"%.2f".format(java.util.Locale.US, execution.acceptedStake)}",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        Button(onClick = {
                            selectedExecutionId = execution.executionId
                            outcome = "won"
                            resultSource = ""
                        }) { Text("Liquidar") }
                    }
                }
            }
            if (selectedExecutionId.isNotBlank()) {
                Text("Liquidación: ${selectedExecutionId.take(16)}", style = MaterialTheme.typography.labelMedium)
                OutlinedTextField(
                    value = outcome, onValueChange = { outcome = it.trim().lowercase() },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Resultado: won / lost / void / push") }, singleLine = true
                )
                OutlinedTextField(
                    value = resultSource, onValueChange = { resultSource = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Identificador de fuente del resultado") }, singleLine = true
                )
                Text("Introduce una referencia que permita auditar el resultado. SportsPilot no verifica automáticamente esa fuente.")
                Button(
                    enabled = !busy && resultSource.isNotBlank() &&
                        outcome in setOf("won", "lost", "void", "push"),
                    onClick = {
                        scope.launch {
                            busy = true
                            val result = withContext(Dispatchers.IO) {
                                ManualExecutionRepository(paperDb.dao(), manualDb.dao()).settle(
                                    selectedExecutionId, outcome, resultSource, System.currentTimeMillis()
                                )
                            }
                            status = when (result) {
                                is ManualExecutionResult.Settled -> "Liquidación guardada. P/L neto: ${"%.2f".format(java.util.Locale.US, result.netProfit)}."
                                is ManualExecutionResult.Rejected -> "Liquidación rechazada: ${result.reason}"
                                else -> "Estado inesperado."
                            }
                            if (result is ManualExecutionResult.Settled) selectedExecutionId = ""
                            refresh()
                            busy = false
                        }
                    }
                ) { Text(if (busy) "Guardando…" else "Registrar liquidación") }
            }
            Text(status, style = MaterialTheme.typography.bodySmall)
        }
    }
}
