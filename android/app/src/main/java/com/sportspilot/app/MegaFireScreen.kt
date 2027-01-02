package com.sportspilot.app

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.media.projection.MediaProjectionConfig
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import org.json.JSONObject

@Composable
fun MegaFireScreen() {
    val context = LocalContext.current
    val store = remember { MegaFireStore(context) }
    var pocket by remember { mutableStateOf("") }
    var fire by remember { mutableStateOf("") }
    var report by remember { mutableStateOf<JSONObject?>(null) }
    var simulation by remember { mutableStateOf<JSONObject?>(null) }
    var simulationStatus by remember { mutableStateOf("Sin ejecutar") }
    var simulationMatrix by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    var holdoutMatrix by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    var status by remember { mutableStateOf("Preparado · Mega Fire Blaze Roulette") }
    var spinCount by remember { mutableStateOf(store.count()) }
    var candidateNumbers by remember { mutableStateOf(store.topFireNumbers(5)) }
    var candidateSampleSize by remember { mutableStateOf(store.latestSessionFireObservationCount()) }
    var liveCandidateNumbers by remember { mutableStateOf<List<Int>>(emptyList()) }
    var liveOcrStatus by remember { mutableStateOf("Esperando lectura OCR de la pantalla") }
    var ocrNumber by remember { mutableStateOf<Int?>(null) }
    var ocrConfidence by remember { mutableStateOf(0f) }
    var ocrTimestamp by remember { mutableStateOf(0L) }
    var ocrSource by remember { mutableStateOf("") }
    var ocrFireNumbers by remember { mutableStateOf<List<Int>>(emptyList()) }
    var ocrFireText by remember { mutableStateOf("") }
    var lastConfirmedOcrTimestamp by remember { mutableStateOf(context.getSharedPreferences(MegaFireCaptureService.PREFS, Context.MODE_PRIVATE).getLong("confirmed_timestamp", 0L)) }
    val manualPrefs = remember { context.getSharedPreferences("mega_fire_manual_session", Context.MODE_PRIVATE) }
    var manualSessionId by remember {
        mutableStateOf(manualPrefs.getString("session_id", null) ?: "manual-${System.currentTimeMillis()}")
    }
    LaunchedEffect(manualSessionId) {
        manualPrefs.edit().putString("session_id", manualSessionId).apply()
    }

    val captureLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            val service = Intent(context, MegaFireCaptureService::class.java).apply {
                action = MegaFireCaptureService.ACTION_START
                putExtra(MegaFireCaptureService.EXTRA_RESULT_CODE, result.resultCode)
                putExtra(MegaFireCaptureService.EXTRA_DATA, result.data)
            }
            try {
                context.getSharedPreferences(MegaFireCaptureService.PREFS, Context.MODE_PRIVATE).edit()
                    .remove(MegaFireCaptureService.KEY_STARTUP_ERROR).apply()
                if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(service) else context.startService(service)
                status = "Grabación solicitada · comprueba la notificación de Android"
            } catch (failure: Exception) {
                Log.e("MegaFireScreen", "Unable to launch capture foreground service", failure)
                val message = "${failure.javaClass.simpleName}: ${failure.message ?: "sin detalle"}"
                context.getSharedPreferences(MegaFireCaptureService.PREFS, Context.MODE_PRIVATE).edit()
                    .putString(MegaFireCaptureService.KEY_STARTUP_ERROR, "lanzamiento: $message").apply()
                status = "Android no ha podido iniciar la captura: $message"
            }
        } else status = "Captura cancelada por el usuario"
    }

    LaunchedEffect(Unit) {
        while (true) {
            spinCount = store.count()
            candidateNumbers = store.topFireNumbers(5)
            candidateSampleSize = store.latestSessionFireObservationCount()
            val prefs = context.getSharedPreferences(MegaFireCaptureService.PREFS, Context.MODE_PRIVATE)
            val startupError = prefs.getString(MegaFireCaptureService.KEY_STARTUP_ERROR, "").orEmpty()
            if (startupError.isNotBlank()) status = "Captura no iniciada: $startupError"
            val liveAt = prefs.getLong(MegaFireCaptureService.KEY_LIVE_OCR_AT, 0L)
            val liveCsv = prefs.getString(MegaFireCaptureService.KEY_LIVE_HISTORY, "").orEmpty()
            liveCandidateNumbers = if (liveAt > 0L && System.currentTimeMillis() - liveAt <= 5_000L) {
                liveCsv.split(",").mapNotNull { it.toIntOrNull() }.filter { it in 0..36 }.take(12)
            } else emptyList()
            liveOcrStatus = prefs.getString(MegaFireCaptureService.KEY_LIVE_OCR_STATUS, "Esperando lectura OCR de la pantalla").orEmpty()
            val detectedAt = prefs.getLong(MegaFireCaptureService.KEY_TIMESTAMP, 0L)
            if (detectedAt > ocrTimestamp) {
                ocrTimestamp = detectedAt
                ocrNumber = prefs.getInt(MegaFireCaptureService.KEY_NUMBER, -1).takeIf { it in 0..36 }
                ocrConfidence = prefs.getFloat(MegaFireCaptureService.KEY_CONFIDENCE, 0f)
                ocrSource = prefs.getString(MegaFireCaptureService.KEY_SOURCE_TEXT, "").orEmpty()
                ocrFireNumbers = prefs.getString(MegaFireCaptureService.KEY_FIRE_NUMBERS, "").orEmpty().split(",").mapNotNull { it.toIntOrNull() }.filter { it in 0..36 }.distinct()
                ocrFireText = ocrFireNumbers.joinToString(", ")
            }
            delay(1000)
        }
    }

    fun analyze() {
        try {
            val sessionId = store.latestSessionId()
            candidateNumbers = store.topNumbers(5)
            candidateSampleSize = store.latestSessionCount()
            report = JSONObject(RustEngine.analyzeRoulette(store.exportJson(sessionId)))
            status = if (sessionId == null) "Sin tiradas confirmadas" else "Análisis de sesión $sessionId · datos confirmados · sin mezclar sesiones"
        } catch (e: Exception) { status = "Error de análisis: ${e.message}" }
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("MEGA FIRE", style = androidx.compose.material3.MaterialTheme.typography.headlineSmall)
            Text("Blaze Roulette · análisis de Fire y captura en vivo", style = androidx.compose.material3.MaterialTheme.typography.bodyMedium)
        }
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Ranking Fire", style = androidx.compose.material3.MaterialTheme.typography.titleMedium)
                    Text("$candidateSampleSize rondas", style = androidx.compose.material3.MaterialTheme.typography.labelMedium)
                }
                if (candidateNumbers.isEmpty()) {
                    Text("Aún no hay Fire confirmados en esta sesión.", style = androidx.compose.material3.MaterialTheme.typography.bodyMedium)
                    Text("Confirma una lectura OCR o registra una ronda manual para iniciar la muestra.", style = androidx.compose.material3.MaterialTheme.typography.bodySmall)
                } else {
                    candidateNumbers.forEachIndexed { index, item ->
                        val rate = if (candidateSampleSize > 0) item.second * 100.0 / candidateSampleSize else 0.0
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("${index + 1}. Fire ${item.first}", style = androidx.compose.material3.MaterialTheme.typography.bodyLarge)
                            Text("${item.second} · ${"%.1f".format(rate)}%", style = androidx.compose.material3.MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
                Text("Frecuencia histórica descriptiva; no predice el siguiente giro.", style = androidx.compose.material3.MaterialTheme.typography.bodySmall)
            }
        }
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Lectura en vivo · Chrome / Bwin", style = androidx.compose.material3.MaterialTheme.typography.titleMedium)
                if (liveCandidateNumbers.isEmpty()) {
                    Text("Sin fila de historial reconocida en los últimos 5 s. Comprueba que el historial de resultados esté visible en pantalla.")
                } else {
                    val liveCounts = liveCandidateNumbers.groupingBy { it }.eachCount().entries
                        .sortedWith(compareByDescending<Map.Entry<Int, Int>> { it.value }.thenBy { it.key })
                        .take(5)
                    Text("Candidatos observados en la lectura OCR actual (hasta 12 casillas):")
                    Text(liveCounts.joinToString("  ·  ") { "${it.key}: ${it.value}" })
                    Text("Lecturas capturadas: ${liveCandidateNumbers.size} · no es una predicción.")
                }
                Text(liveOcrStatus, style = androidx.compose.material3.MaterialTheme.typography.bodySmall)
            }
        }
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Captura de pantalla", style = androidx.compose.material3.MaterialTheme.typography.titleMedium)
                Text("La grabación MP4 se guarda en el almacenamiento privado de SportsPilot. Android solicitará permiso en cada sesión. En Android 14 o superior se solicita pantalla completa para que la captura continúe al alternar entre Chrome y SportsPilot.")
                Button(onClick = {
                    if (!Settings.canDrawOverlays(context)) {
                        val intent = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}"))
                        context.startActivity(intent)
                        status = "Concede permiso para mostrar la superposición y vuelve aquí."
                    } else {
                        val manager = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                        // Android 14+ defaults to app-window sharing unless the full display is requested.
                        // A full-display projection survives switching between Chrome and SportsPilot.
                        val captureIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                            manager.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
                        } else {
                            manager.createScreenCaptureIntent()
                        }
                        try {
                            captureLauncher.launch(captureIntent)
                        } catch (failure: Exception) {
                            Log.e("MegaFireScreen", "Unable to request screen capture permission", failure)
                            status = "No se pudo abrir el permiso de captura: ${failure.javaClass.simpleName}: ${failure.message}"
                        }
                    }
                }, modifier = Modifier.fillMaxWidth()) { Text("Iniciar grabación + superposición") }
                Button(onClick = {
                    context.startService(Intent(context, MegaFireCaptureService::class.java).setAction(MegaFireCaptureService.ACTION_STOP))
                    status = "Solicitud de parada enviada"
                }, modifier = Modifier.fillMaxWidth()) { Text("Detener grabación") }
                Text(status)
                ocrNumber?.let { detected ->
                    Text("OCR detectado: $detected · ${(ocrConfidence * 100).toInt()}% · $ocrSource")
                    OutlinedTextField(
                        value = ocrFireText,
                        onValueChange = { ocrFireText = it.filter { ch -> ch.isDigit() || ch == ',' || ch == ' ' }.take(100) },
                        label = { Text("Fire detectados (puedes corregirlos; vacío = desconocido)") },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text("Revisa los números Fire antes de confirmar. Un campo vacío se conserva como dato desconocido, no como ausencia de Fire.")
                    Button(
                        enabled = ocrTimestamp > lastConfirmedOcrTimestamp,
                        onClick = {
                            try {
                                val confirmedFireNumbers = ocrFireText.split(',', ' ')
                                    .filter { it.isNotBlank() }.map { it.toIntOrNull() ?: -1 }.distinct()
                                if (confirmedFireNumbers.any { it !in 0..36 }) {
                                    status = "Número Fire inválido: usa valores de 0 a 36."
                                    return@Button
                                }
                                val sessionId = context.getSharedPreferences(MegaFireCaptureService.PREFS, Context.MODE_PRIVATE).getString(MegaFireCaptureService.KEY_SESSION_ID, "unknown") ?: "unknown"
                                val inserted = store.insert(MegaFireSpin(
                                    detected, confirmedFireNumbers, ocrTimestamp, ocrConfidence.toDouble(),
                                    true, "ocr_confirmed", sessionId, confirmedFireNumbers.isNotEmpty()
                                ))
                                lastConfirmedOcrTimestamp = ocrTimestamp
                                context.getSharedPreferences(MegaFireCaptureService.PREFS, Context.MODE_PRIVATE).edit().putLong("confirmed_timestamp", ocrTimestamp).apply()
                                spinCount = store.count()
                                if (inserted) {
                                    analyze()
                                    status = "Resultado OCR $detected confirmado y añadido al histórico"
                                } else status = "Resultado duplicado ignorado: no se altera el histórico"
                            } catch (e: Exception) { status = "No se pudo confirmar OCR: " + e.message }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Confirmar resultado $detected") }
                }
            }
        }
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Registro de tiradas", style = androidx.compose.material3.MaterialTheme.typography.titleMedium)
                Text("Tirada observada (0–36)")
                OutlinedTextField(value = pocket, onValueChange = { pocket = it.filter(Char::isDigit).take(2) },
                    label = { Text("Número ganador") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = fire, onValueChange = { fire = it.filter { ch -> ch.isDigit() || ch == ',' || ch == ' ' }.take(100) },
                    label = { Text("Números Fire (separados por coma)") }, modifier = Modifier.fillMaxWidth())
                Text("Sesión manual: $manualSessionId")
                Button(onClick = {
                    manualSessionId = "manual-${System.currentTimeMillis()}"
                    status = "Nueva sesión manual iniciada; los análisis no mezclarán sesiones."
                }, modifier = Modifier.fillMaxWidth()) { Text("Iniciar nueva sesión manual") }
                Button(onClick = {
                    val p = pocket.toIntOrNull()
                    val fires = fire.split(',', ' ').filter { it.isNotBlank() }.mapNotNull { it.toIntOrNull() }
                    if (p == null || p !in 0..36 || fires.any { it !in 0..36 }) {
                        status = "Entrada inválida: usa valores de 0 a 36."
                    } else {
                        try {
                            val inserted = store.insert(MegaFireSpin(
                                    p, fires.distinct(), System.currentTimeMillis(), 1.0, true,
                                    "manual", manualSessionId, true
                                ))
                            if (inserted) {
                                pocket = ""; fire = ""; spinCount = store.count(); analyze()
                                status = "Tirada guardada"
                            } else status = "Tirada duplicada ignorada"
                        } catch (e: Exception) { status = "No se pudo guardar: ${e.message}" }
                    }
                }, modifier = Modifier.fillMaxWidth()) { Text("Guardar tirada confirmada") }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Tiradas guardadas: $spinCount")
                    Button(onClick = { analyze() }) { Text("Analizar") }
                }
            }
        }
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Simulación controlada · 1.000 tiradas", style = androidx.compose.material3.MaterialTheme.typography.titleMedium)
                Text("Genera resultados uniformes 0–36 y entre 2 y 3 números Fire aleatorios por tirada. El motor selecciona los 5 números más frecuentes usando exclusivamente el histórico anterior.")
                Button(onClick = {
                    try {
                        val config = JSONObject().apply {
                            put("spins", 1000); put("warmup", 100); put("picks", 5)
                            put("fire_min", 2); put("fire_max", 3); put("seed", 20270101L); put("window_size", 100)
                        }
                        val result = JSONObject(RustEngine.simulateRoulette(config.toString()))
                        if (result.has("error")) throw IllegalStateException(result.optString("error"))
                        simulation = result
                        simulationStatus = "Simulación completada · semilla reproducible 20270101"
                    } catch (e: Exception) {
                        simulationStatus = "Error de simulación: ${e.message}"
                    }
                }, modifier = Modifier.fillMaxWidth()) { Text("Ejecutar 1.000 tiradas") }
                Button(onClick = {
                    try {
                        val rows = mutableListOf<JSONObject>()
                        val holdoutRows = mutableListOf<JSONObject>()
                        val devSeeds = listOf(20270101L, 20270102L, 20270103L)
                        val holdoutSeeds = listOf(20270201L, 20270202L, 20270203L)
                        for (window in listOf(25, 50, 100, 250, 500)) {
                            for (picks in listOf(1, 3, 5, 7, 10)) {
                                fun evaluate(seeds: List<Long>): JSONObject {
                                    var totalHits = 0
                                    var totalFireHits = 0
                                    var winnerBaseline = 0.0
                                    var fireBaseline = 0.0
                                    for (seed in seeds) {
                                        val config = JSONObject().apply {
                                            put("spins", 1000); put("warmup", 100); put("picks", picks)
                                            put("fire_min", 2); put("fire_max", 3)
                                            put("seed", seed); put("window_size", window)
                                        }
                                        val result = JSONObject(RustEngine.simulateRoulette(config.toString()))
                                        if (result.has("error")) throw IllegalStateException(result.optString("error"))
                                        totalHits += result.optInt("winner_hits")
                                        totalFireHits += result.optInt("fire_hits")
                                        winnerBaseline = result.optDouble("random_winner_baseline")
                                        fireBaseline = result.optDouble("random_fire_baseline")
                                    }
                                    return JSONObject().apply {
                                        put("window_size", window); put("picks_per_spin", picks)
                                        put("winner_hit_rate", totalHits / (seeds.size * 1000.0))
                                        put("fire_hit_rate", totalFireHits / (seeds.size * 1000.0))
                                        put("random_winner_baseline", winnerBaseline)
                                        put("random_fire_baseline", fireBaseline)
                                        put("winner_hits", totalHits); put("fire_hits", totalFireHits)
                                    }
                                }
                                rows.add(evaluate(devSeeds))
                                holdoutRows.add(evaluate(holdoutSeeds))
                            }
                        }
                        simulationMatrix = rows
                        holdoutMatrix = holdoutRows
                        simulationStatus = "Comparativa completada · desarrollo + holdout independiente · 150.000 tiradas evaluadas"
                    } catch (e: Exception) {
                        simulationStatus = "Error en comparativa: " + e.message
                    }
                }, modifier = Modifier.fillMaxWidth()) { Text("Comparar 25 configuraciones") }
                Text(simulationStatus)
                if (simulationMatrix.isNotEmpty()) {
                    Text("Desarrollo: 3 semillas · 3.000 tiradas/configuración. Holdout: otras 3 semillas nunca usadas para ajustar.")
                    Text("Ventana · Selección · Acierto ganador · Referencia aleatoria · Acierto Fire")
                    simulationMatrix.forEach { row ->
                        Text(row.optInt("window_size").toString() + " · " + row.optInt("picks_per_spin") + " · " + "%.1f".format(row.optDouble("winner_hit_rate") * 100) + "% · " + "%.1f".format(row.optDouble("random_winner_baseline") * 100) + "% · " + "%.1f".format(row.optDouble("fire_hit_rate") * 100) + "%")
                    }
                    Text("HOLDOUT INDEPENDIENTE · NO USAR PARA AJUSTAR")
                    holdoutMatrix.forEach { row ->
                        val lift = (row.optDouble("winner_hit_rate") - row.optDouble("random_winner_baseline")) * 100
                        Text(row.optInt("window_size").toString() + " · " + row.optInt("picks_per_spin") + " · " + "%.1f".format(row.optDouble("winner_hit_rate") * 100) + "% · lift " + "%+.2f".format(lift) + " pp · Fire " + "%.1f".format(row.optDouble("fire_hit_rate") * 100) + "%")
                    }
                }
                simulation?.let { result ->
                    Text("Acierto del ganador: ${result.optInt("winner_hits")}/1.000 (${ "%.2f".format(result.optDouble("winner_hit_rate") * 100) }%)")
                    Text("Referencia aleatoria teórica con 5 números: ${"%.2f".format(result.optDouble("random_winner_baseline") * 100)}%")
                    Text("IC 95% Wilson: ${"%.2f".format(result.optDouble("winner_hit_wilson_low") * 100)}%–${"%.2f".format(result.optDouble("winner_hit_wilson_high") * 100)}%")
                    Text("Acierto Fire: ${result.optInt("fire_hits")}/1.000 (${ "%.2f".format(result.optDouble("fire_hit_rate") * 100) }%)")
                    Text("Referencia Fire aleatoria estimada: ${"%.2f".format(result.optDouble("random_fire_baseline") * 100)}%")
                    Text("Configuración: ${result.optInt("picks_per_spin")} números · Fire ${result.optInt("fire_count_min")}–${result.optInt("fire_count_max")} · calentamiento ${result.optInt("warmup_spins")} tiradas")
                    Text(result.optString("note"), style = androidx.compose.material3.MaterialTheme.typography.bodySmall)
                }
            }
        }
        report?.let { result ->
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Informe estadístico", style = androidx.compose.material3.MaterialTheme.typography.titleMedium)
                    Text("Muestra válida: ${result.optInt("spins")} · excluidas: ${result.optInt("excluded_unconfirmed")}")
                    Text("Rondas con datos Fire verificados: ${result.optInt("fire_observations")}")
                    val fireStats = result.optJSONArray("fire_number_stats")
                    val fireBaseline = result.optDouble("fire_baseline_probability")
                    Text("Incidencia Fire media observada: ${"%.2f".format(fireBaseline * 100)}% por número y ronda")
                    val fireLeaders = (0 until (fireStats?.length() ?: 0)).mapNotNull { i ->
                        val item = fireStats?.optJSONObject(i) ?: return@mapNotNull null
                        item
                    }.sortedWith(
                        compareByDescending<JSONObject> { it.optDouble("posterior_rate") }
                            .thenByDescending { it.optInt("fire_hits") }
                            .thenBy { it.optInt("number") }
                    ).take(5)
                    if (result.optInt("fire_observations") == 0) {
                        Text("Sin muestra Fire verificada: todavía no se pueden evaluar números Fire.")
                    } else {
                        Text("Números con mayor tasa Fire ajustada por muestra (solo exploración):")
                        fireLeaders.forEach { item ->
                            Text(
                                "${item.optInt("number")} · ${item.optInt("fire_hits")} apariciones · " +
                                    "${"%.2f".format(item.optDouble("observed_rate") * 100)}% observado · " +
                                    "IC95% individual ${"%.2f".format(item.optDouble("wilson_low") * 100)}–" +
                                    "${"%.2f".format(item.optDouble("wilson_high") * 100)}% · " +
                                    "IC95% simultáneo 37 números ${"%.2f".format(item.optDouble("familywise_wilson_low") * 100)}–" +
                                    "${"%.2f".format(item.optDouble("familywise_wilson_high") * 100)}%"
                            )
                        }
                        Text("El ajuste bayesiano reduce rankings extremos con pocas rondas; no predice qué número será Fire en la próxima ronda.")
                    }
                    Text("Probabilidad teórica por número ganador: ${"%.3f".format(result.optDouble("theoretical_probability") * 100)}%")
                    val pValue = if (result.isNull("chi_square_p_value")) "no disponible (muestra insuficiente)" else "%.4f".format(result.optDouble("chi_square_p_value"))
                    Text("Chi-cuadrado: ${"%.3f".format(result.optDouble("chi_square"))} · p exploratorio: $pValue")
                    Text("EV base del pleno a 29:1: ${"%.2f".format(result.optDouble("base_straight_up_net_ev") * 100)}% (sin bonificaciones Fire)")
                    val stats = result.optJSONArray("number_stats")
                    val top = (0 until (stats?.length() ?: 0)).mapNotNull { i ->
                        val item = stats?.optJSONObject(i) ?: return@mapNotNull null
                        Triple(item.optInt("number"), item.optInt("count"), item.optDouble("observed_rate"))
                    }.sortedWith(compareByDescending<Triple<Int,Int,Double>> { it.second }.thenBy { it.first }).take(5)
                    Text("Candidatos por frecuencia histórica (no predicción): " + top.joinToString(" · ") { "${it.first}: ${it.second}" })
                    val edge = result.optJSONObject("edge_screen")
                    if (edge != null) {
                        val candidate = if (edge.isNull("candidate_number")) "ninguno" else edge.optInt("candidate_number").toString()
                        Text("Filtro de ventaja estadística: " + edge.optString("status"))
                        Text("Candidato congelado en descubrimiento: $candidate · muestra descubrimiento: ${edge.optInt("discovery_spins")} · holdout cronológico: ${edge.optInt("holdout_spins")}")
                        Text("Holdout: ${edge.optInt("holdout_hits")} aciertos · tasa ${"%.2f".format(edge.optDouble("holdout_rate") * 100)}% · límite inferior Wilson 95% ${"%.2f".format(edge.optDouble("holdout_wilson_low") * 100)}%")
                        Text("EV conservador del pleno 29:1: ${"%+.2f".format(edge.optDouble("conservative_straight_up_net_ev") * 100)}% · recomendación autorizada: no")
                        Text(edge.optString("reason"), style = androidx.compose.material3.MaterialTheme.typography.bodySmall)
                    }
                    Text("Selección predictiva validada: ninguna. No hay evidencia suficiente para apostar; el holdout histórico solo sirve para filtrar candidatos.")
                    Text(result.optString("note"), style = androidx.compose.material3.MaterialTheme.typography.bodySmall)
                }
            }
        }

    }
}
