package com.sportspilot.app

import android.os.Bundle
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import kotlin.math.pow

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
    val navy = androidx.compose.ui.graphics.Color(0xFF07150D)
    val panel = androidx.compose.ui.graphics.Color(0xFF12251A)
    val cyan = androidx.compose.ui.graphics.Color(0xFF8BD450)
    val muted = androidx.compose.ui.graphics.Color(0xFFA8B8A4)
    var page by remember { mutableStateOf("Inicio") }
    MaterialTheme(colorScheme = androidx.compose.material3.darkColorScheme(
        primary = cyan, onPrimary = navy, secondary = androidx.compose.ui.graphics.Color(0xFF35B86B),
        background = navy, surface = panel, onSurface = androidx.compose.ui.graphics.Color(0xFFF2F7F0),
        onBackground = androidx.compose.ui.graphics.Color(0xFFF2F7F0)
    )) {
        androidx.compose.material3.Scaffold(
            containerColor = navy,
            bottomBar = {
                if (page != "Ajustes") Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    listOf("Inicio" to "⌂", "Oportunidades" to "◎", "Mis apuestas" to "▤", "Riesgo" to "◇", "Lab" to "⌘", "Mega Fire" to "◉").forEach { item ->
                        val selected = page == item.first
                        Column(
                            modifier = Modifier.weight(1f).clickable { page = item.first }.padding(vertical = 5.dp),
                            horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(item.second, color = if (selected) cyan else muted, style = MaterialTheme.typography.titleLarge)
                            Text(item.first, color = if (selected) cyan else muted, style = MaterialTheme.typography.labelSmall, maxLines = 1)
                        }
                    }
                }
            }
        ) { insets ->
            Column(
                Modifier.fillMaxSize().padding(insets).verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    SportsPilotLogoMark(Modifier.size(54.dp))
                    Column(Modifier.weight(1f).padding(start = 10.dp)) {
                        Row { Text("Sports", style = MaterialTheme.typography.headlineSmall, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold); Text("Pilot", color = cyan, style = MaterialTheme.typography.headlineSmall, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold) }
                        Text("ANALIZA · DETECTA VALOR · GESTIONA", color = muted, style = MaterialTheme.typography.labelSmall)
                    }
                    androidx.compose.material3.IconButton(onClick = { page = if (page == "Ajustes") "Inicio" else "Ajustes" }) {
                        Text("⚙", color = cyan, style = MaterialTheme.typography.headlineSmall)
                    }
                }
                when (page) {
                    "Inicio" -> SportsPilotHome()
                    "Oportunidades" -> { PageHeading("Oportunidades", "Análisis de partidos, precio y riesgo."); FootballResearchScanCard(); TrackedBetEntryCard(); ManualExecutionCard() }
                    "Mis apuestas" -> { PageHeading("Mis apuestas", "Seguimiento y liquidación manual."); ManualExecutionLifecycleCard(); TrackedBetHistoryCard() }
                    "Riesgo" -> { PageHeading("Bankroll & Risk", "Saldo completo y exposición abierta."); BankrollCard() }
                    "Lab" -> SportsPilotLab()
                    "Mega Fire" -> MegaFireScreen()\n                    "Mega Fire" -> MegaFireScreen()
                    "Ajustes" -> { PageHeading("Conexiones", "Fuentes y credenciales seguras."); BwinConnectionCard(); OddsApiConnectionCard(); FootballDataConnectionCard() }
                }
                Text("SPORTSPILOT · LIVE MANUAL · SIN APUESTAS AUTOMÁTICAS", color = muted, style = MaterialTheme.typography.labelSmall, modifier = Modifier.fillMaxWidth(), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            }
        }
    }
}

@Composable
private fun SportsPilotLogoMark(modifier: Modifier = Modifier) {
    val cyan = androidx.compose.ui.graphics.Color(0xFF8BD450)
    val white = androidx.compose.ui.graphics.Color(0xFFF2F7F0)
    androidx.compose.foundation.Canvas(modifier) {
        val w = size.width; val h = size.height
        val swoosh = androidx.compose.ui.graphics.Path().apply {
            moveTo(w * .05f, h * .78f); cubicTo(w * .10f, h * 1.02f, w * .67f, h * .98f, w * .90f, h * .70f)
        }
        drawPath(swoosh, cyan, style = androidx.compose.ui.graphics.drawscope.Stroke(w * .075f, cap = androidx.compose.ui.graphics.StrokeCap.Round))
        drawCircle(white, w * .07f, androidx.compose.ui.geometry.Offset(w * .44f, h * .13f))
        val player = androidx.compose.ui.graphics.Path().apply {
            moveTo(w*.42f,h*.24f); lineTo(w*.34f,h*.46f); lineTo(w*.18f,h*.53f)
            moveTo(w*.34f,h*.46f); lineTo(w*.53f,h*.48f); lineTo(w*.63f,h*.37f)
            moveTo(w*.34f,h*.46f); lineTo(w*.43f,h*.64f); lineTo(w*.29f,h*.83f)
            moveTo(w*.43f,h*.64f); lineTo(w*.58f,h*.70f); lineTo(w*.70f,h*.78f)
        }
        drawPath(player, white, style = androidx.compose.ui.graphics.drawscope.Stroke(w*.10f, cap=androidx.compose.ui.graphics.StrokeCap.Round, join=androidx.compose.ui.graphics.StrokeJoin.Round))
        drawCircle(white, w*.075f, androidx.compose.ui.geometry.Offset(w*.75f,h*.79f))
    }
}

@Composable
private fun SportsPilotHome() {
    val context = LocalContext.current
    val paperDb = remember { SportsPilotDatabase.get(context) }
    val manualDb = remember { ManualExecutionDatabase.get(context) }
    val repository = remember { ManualExecutionRepository(paperDb.dao(), manualDb.dao()) }
    var bankroll by remember { mutableStateOf(BankrollSnapshot(0.0,0.0,0.0,false)) }
    var analytics by remember { mutableStateOf<ManualExecutionAnalytics?>(null) }
    var opportunities by remember { mutableStateOf(emptyList<PaperDecisionRecord>()) }
    LaunchedEffect(Unit) {
        while (true) {
            val result = withContext(Dispatchers.IO) {
                Triple(repository.bankrollSnapshot(), repository.analytics(),
                    paperDb.dao().allPaperDecisions().filter { it.status == "open" && it.settledAtMs == null }.take(3))
            }
            bankroll=result.first; analytics=result.second; opportunities=result.third
            delay(5000)
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        androidx.compose.material3.Card(colors=androidx.compose.material3.CardDefaults.cardColors(containerColor=androidx.compose.ui.graphics.Color(0xFF193624)), shape=androidx.compose.foundation.shape.RoundedCornerShape(18.dp)) {
            Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) {
                Text("Ⅱ", color=androidx.compose.ui.graphics.Color(0xFFA8B8A4), style=MaterialTheme.typography.headlineMedium)
                Column(Modifier.weight(1f).padding(start=12.dp)) {
                    Text("Modo manual", style=MaterialTheme.typography.titleMedium, fontWeight=androidx.compose.ui.text.font.FontWeight.SemiBold)
                    Text("Tú confirmas cada apuesta en la casa.", color=androidx.compose.ui.graphics.Color(0xFFA8B8A4), style=MaterialTheme.typography.bodySmall)
                }
                androidx.compose.material3.Surface(color=androidx.compose.ui.graphics.Color(0xFF244A2C), shape=androidx.compose.foundation.shape.RoundedCornerShape(30.dp)) {
                    Text("LIVE", color=androidx.compose.ui.graphics.Color(0xFF8BE36B), modifier=Modifier.padding(horizontal=12.dp, vertical=7.dp), style=MaterialTheme.typography.labelMedium)
                }
            }
        }
        androidx.compose.material3.Card(colors=androidx.compose.material3.CardDefaults.cardColors(containerColor=androidx.compose.ui.graphics.Color(0xFF12251A)), shape=androidx.compose.foundation.shape.RoundedCornerShape(18.dp)) {
            Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement=Arrangement.spacedBy(8.dp)) {
                Text("BANKROLL BWIN", color=androidx.compose.ui.graphics.Color(0xFFA8B8A4), style=MaterialTheme.typography.labelMedium)
                Text(if (bankroll.initialized) "€ " + "%.2f".format(java.util.Locale.US,bankroll.balance) else "Sin configurar", style=MaterialTheme.typography.headlineMedium, fontWeight=androidx.compose.ui.text.font.FontWeight.Bold)
                androidx.compose.material3.HorizontalDivider(color=androidx.compose.ui.graphics.Color(0xFF304B36))
                Row(Modifier.fillMaxWidth(), horizontalArrangement=Arrangement.SpaceBetween) {
                    MetricValue("Stake abierto","€ " + "%.2f".format(java.util.Locale.US,bankroll.openStake))
                    MetricValue("Equity estimada","€ " + "%.2f".format(java.util.Locale.US,bankroll.equity))
                }
                if (!bankroll.initialized) Text("Configura el saldo total de Bwin en Riesgo para empezar.", color=androidx.compose.ui.graphics.Color(0xFFF3B94F), style=MaterialTheme.typography.bodySmall)
            }
        }
        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            SmallMetricCard("Abiertas","" + (analytics?.open ?: 0),Modifier.weight(1f))
            SmallMetricCard("Liquidadas","" + (analytics?.settled ?: 0),Modifier.weight(1f))
            SmallMetricCard("P/L neto",analytics?.let { "%.2f €".format(java.util.Locale.US,it.netProfit) } ?: "—",Modifier.weight(1f),(analytics?.netProfit ?: 0.0)>=0.0)
        }
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween,verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) {
            Text("Oportunidades",style=MaterialTheme.typography.titleLarge,fontWeight=androidx.compose.ui.text.font.FontWeight.Bold)
            Text("Últimas verificadas",color=androidx.compose.ui.graphics.Color(0xFFA8B8A4),style=MaterialTheme.typography.labelSmall)
        }
        if (opportunities.isEmpty()) {
            androidx.compose.material3.Card(colors=androidx.compose.material3.CardDefaults.cardColors(containerColor=androidx.compose.ui.graphics.Color(0xFF12251A)),shape=androidx.compose.foundation.shape.RoundedCornerShape(18.dp)) {
                Column(Modifier.fillMaxWidth().padding(18.dp),verticalArrangement=Arrangement.spacedBy(6.dp)) {
                    Text("Sin oportunidades verificadas",style=MaterialTheme.typography.titleMedium)
                    Text("No mostraremos señales hasta tener cuotas autorizadas, referencias válidas y un modelo aprobado.",color=androidx.compose.ui.graphics.Color(0xFFA8B8A4),style=MaterialTheme.typography.bodySmall)
                }
            }
        } else opportunities.forEach { decision ->
            androidx.compose.material3.Card(colors=androidx.compose.material3.CardDefaults.cardColors(containerColor=androidx.compose.ui.graphics.Color(0xFF12251A)),shape=androidx.compose.foundation.shape.RoundedCornerShape(16.dp)) {
                Column(Modifier.fillMaxWidth().padding(14.dp),verticalArrangement=Arrangement.spacedBy(5.dp)) {
                    Text(decision.eventId,style=MaterialTheme.typography.titleMedium)
                    Text(decision.marketId + " · " + decision.selectionId + " · " + decision.bookmakerId,color=androidx.compose.ui.graphics.Color(0xFFA8B8A4),style=MaterialTheme.typography.bodySmall)
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
                        MetricValue("Cuota","%.2f".format(java.util.Locale.US,decision.executableOdds))
                        MetricValue("EV neto","%.2f %%".format(java.util.Locale.US,decision.netEv*100))
                        MetricValue("Stake","%.2f €".format(java.util.Locale.US,decision.stake))
                    }
                }
            }
        }
        FootballResearchScanCard()
        androidx.compose.material3.Card(colors=androidx.compose.material3.CardDefaults.cardColors(containerColor=androidx.compose.ui.graphics.Color(0xFF1A3825)),shape=androidx.compose.foundation.shape.RoundedCornerShape(16.dp)) {
            Row(Modifier.fillMaxWidth().padding(16.dp),verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) {
                Text("↗",color=androidx.compose.ui.graphics.Color(0xFF8BD450),style=MaterialTheme.typography.headlineMedium)
                Column(Modifier.padding(start=12.dp)) {
                    Text("Valor antes que volumen",style=MaterialTheme.typography.titleSmall)
                    Text("Probabilidad calibrada, edge neto, riesgo y evidencia auditable.",color=androidx.compose.ui.graphics.Color(0xFFA8B8A4),style=MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}


private data class ResearchFixtureRow(
    val fixtureId: String,
    val home: String,
    val away: String,
    val kickoffAtMs: Long,
    val estimate: FootballDataMatchEstimate?,
    val evaluation: ReferenceConsensusEvaluation? = null
)

@Composable
private fun FootballResearchScanCard() {
    val context = LocalContext.current
    val database = remember { SportsPilotDatabase.get(context) }
    val scope = rememberCoroutineScope()
    var selectedCompetition by remember { mutableStateOf(FootballCompetitionRegistry.priority.first()) }
    var rows by remember { mutableStateOf(emptyList<ResearchFixtureRow>()) }
    var scannedAt by remember { mutableStateOf(0L) }
    var fixtureCount by remember { mutableStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var referenceStatus by remember { mutableStateOf("Selecciona una liga y consulta manualmente sus cuotas de referencia.") }
    var quotaStatus by remember { mutableStateOf("") }

    suspend fun loadFixtures(now: Long, competition: FootballCompetition): Pair<List<ResearchFixtureRow>, Int> =
        withContext(Dispatchers.IO) {
            val fixtures = database.dao().fixturesForSport(competition.sportId)
            val upcoming = fixtures.mapNotNull { fixture ->
                val json = runCatching { org.json.JSONObject(fixture.rawJson) }.getOrNull()
                    ?: return@mapNotNull null
                if (json.optString("competition") != competition.code) return@mapNotNull null
                val status = json.optString("status").uppercase()
                if (status !in setOf("SCHEDULED", "TIMED")) return@mapNotNull null
                val kickoff = runCatching {
                    java.time.Instant.parse(json.optString("utcDate")).toEpochMilli()
                }.getOrNull() ?: return@mapNotNull null
                if (kickoff <= now) return@mapNotNull null
                ResearchFixtureRow(
                    fixture.fixtureId,
                    json.optString("homeTeam").ifBlank { "Local" },
                    json.optString("awayTeam").ifBlank { "Visitante" },
                    kickoff,
                    FootballDataFeatureEngine.estimateFromRecords(
                        fixtures, fixture.fixtureId, now, competitionCode = competition.code
                    )
                )
            }.sortedBy { it.kickoffAtMs }.take(12)
            upcoming to fixtures.size
        }

    LaunchedEffect(selectedCompetition.code) {
        while (true) {
            val now = System.currentTimeMillis()
            val loaded = loadFixtures(now, selectedCompetition)
            rows = loaded.first
            fixtureCount = loaded.second
            scannedAt = now
            delay(30_000)
        }
    }

    Card {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Text("Escáner multi-liga · probabilidades y cuotas de referencia", style = MaterialTheme.typography.titleMedium)
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                FootballCompetitionRegistry.priority.forEach { competition ->
                    androidx.compose.material3.FilterChip(
                        selected = selectedCompetition.code == competition.code,
                        onClick = { selectedCompetition = competition },
                        label = { Text(competition.code) }
                    )
                }
            }
            Text(
                "${selectedCompetition.name} · football-data.org + The Odds API EU. Se comparan probabilidades Poisson de investigación con consenso sin margen de bookmakers. No es una cuota Bwin ejecutable ni una recomendación aprobada.",
                style = MaterialTheme.typography.bodySmall
            )
            Text("Fixtures ${selectedCompetition.name}: $fixtureCount · próximos partidos: ${rows.size}")
            Button(
                enabled = !busy && rows.isNotEmpty() &&
                    !runCatching { OddsApiCredentialStore.load(context) }.getOrNull().isNullOrBlank(),
                onClick = {
                    scope.launch {
                        busy = true
                        referenceStatus = "Consultando cuotas europeas de ${selectedCompetition.name}…"
                        try {
                            val key = OddsApiCredentialStore.load(context)
                                ?: error("Guarda primero la API key de The Odds API en Ajustes → Conexiones.")
                            val client = TheOddsApiClient(key)
                            client.getSports()
                            val events = client.fetchEuropeanReferenceMarkets(selectedCompetition.oddsSportKey)
                            val now = System.currentTimeMillis()
                            val evaluated = rows.map { row ->
                                val result = ReferenceConsensusEngine.evaluate(
                                    row.estimate, events, row.kickoffAtMs, now
                                )
                                row.copy(evaluation = result)
                            }
                            rows = evaluated
                            val matched = evaluated.count { it.evaluation?.matched == true }
                            val sources = evaluated.flatMap { it.evaluation?.sourceNames.orEmpty() }.distinct().size
                            val candidates = evaluated.sumOf { row ->
                                row.evaluation?.opportunities?.count { it.status == "research_candidate" } ?: 0
                            }
                            referenceStatus = "${selectedCompetition.name}: ${events.size} mercados por bookmaker · $matched partidos con consenso válido · $sources bookmakers distintos · $candidates discrepancias preliminares."
                            quotaStatus = "Coste estimado: 1 crédito por liga/mercado/región. Sin sondeo automático; conserva la reserva de créditos configurada."
                        } catch (error: Exception) {
                            referenceStatus = error.message ?: "No se pudo completar el análisis de referencias."
                        } finally {
                            busy = false
                        }
                    }
                }
            ) {
                if (busy) CircularProgressIndicator() else Text("Analizar cuotas EU · 1 crédito")
            }
            Text(referenceStatus, style = MaterialTheme.typography.bodySmall)
            if (quotaStatus.isNotBlank()) Text(quotaStatus, style = MaterialTheme.typography.labelSmall)
            if (rows.isEmpty()) {
                Text(
                    "Sin partidos futuros almacenados para ${selectedCompetition.name}. Abre Ajustes → Conexiones y actualiza las competiciones.",
                    style = MaterialTheme.typography.bodySmall
                )
            } else {
                rows.forEach { row ->
                    androidx.compose.material3.HorizontalDivider()
                    Text("${row.home} – ${row.away}", style = MaterialTheme.typography.titleSmall)
                    Text(java.time.Instant.ofEpochMilli(row.kickoffAtMs).toString(), style = MaterialTheme.typography.labelSmall)
                    val estimate = row.estimate
                    if (estimate == null) {
                        Text(
                            "No evaluable: historial previo insuficiente o no pertenece a esta competición.",
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall
                        )
                    } else {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            MetricValue("1 · Local", "%.1f%%".format(java.util.Locale.US, estimate.homeProbability * 100.0))
                            MetricValue("X · Empate", "%.1f%%".format(java.util.Locale.US, estimate.drawProbability * 100.0))
                            MetricValue("2 · Visitante", "%.1f%%".format(java.util.Locale.US, estimate.awayProbability * 100.0))
                        }
                        Text(
                            "Modelo ${estimate.modelId} · muestra ${estimate.trainingMatches} partidos",
                            style = MaterialTheme.typography.labelSmall
                        )
                        Text(
                            "Estadísticas: xG ${"%.2f".format(java.util.Locale.US, estimate.expectedHomeGoals)}–${"%.2f".format(java.util.Locale.US, estimate.expectedAwayGoals)} · " +
                                "forma (pts/partido) ${"%.2f".format(java.util.Locale.US, estimate.homeRecentPointsPerMatch)}–${"%.2f".format(java.util.Locale.US, estimate.awayRecentPointsPerMatch)} · " +
                                "dif. gol/partido ${"%.2f".format(java.util.Locale.US, estimate.homeRecentGoalDifferencePerMatch)}–${"%.2f".format(java.util.Locale.US, estimate.awayRecentGoalDifferencePerMatch)} · " +
                                "descanso ${"%.1f".format(java.util.Locale.US, estimate.homeRestDays)}–${"%.1f".format(java.util.Locale.US, estimate.awayRestDays)} días",
                            style = MaterialTheme.typography.bodySmall
                        )
                        val evaluation = row.evaluation
                        if (evaluation == null) {
                            Text("Pendiente de consulta de mercado.", style = MaterialTheme.typography.bodySmall)
                        } else if (!evaluation.matched) {
                            Text("Referencia no válida: ${evaluation.reason}", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                        } else {
                            Text(
                                "Consenso: ${evaluation.sourceCount} bookmakers (${evaluation.sourceNames.joinToString()})",
                                style = MaterialTheme.typography.labelSmall
                            )
                            val bestCandidate = evaluation.opportunities
                                .filter { it.status == "research_candidate" }
                                .maxByOrNull { it.referenceEv }
                            if (bestCandidate != null) {
                                Text(
                                    "Recomendación preliminar: estudiar ${bestCandidate.selection} · cuota de referencia ${"%.2f".format(java.util.Locale.US, bestCandidate.referenceOdds)} · edge ${"%+.2f".format(java.util.Locale.US, bestCandidate.edge * 100.0)} pp · EV indicativo ${"%+.2f".format(java.util.Locale.US, bestCandidate.referenceEv * 100.0)}%.",
                                    color = MaterialTheme.colorScheme.primary,
                                    style = MaterialTheme.typography.bodyMedium
                                )
                                Text(
                                    "No es una apuesta validada ni una orden de ejecución: el modelo sigue en fase de investigación y la cuota no es Bwin.",
                                    color = MaterialTheme.colorScheme.error,
                                    style = MaterialTheme.typography.labelSmall
                                )
                            } else {
                                Text(
                                    "Recomendación: NO APOSTAR · ninguna selección supera simultáneamente los umbrales de edge y EV de referencia.",
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    style = MaterialTheme.typography.bodyMedium
                                )
                            }
                            evaluation.opportunities.forEach { opportunity ->
                                val candidate = opportunity.status == "research_candidate"
                                Text(
                                    "${opportunity.selection}: modelo ${"%.1f".format(java.util.Locale.US, opportunity.modelProbability * 100.0)}% · mercado justo ${"%.1f".format(java.util.Locale.US, opportunity.marketFairProbability * 100.0)}% · mejor cuota referencia ${"%.2f".format(java.util.Locale.US, opportunity.referenceOdds)}",
                                    style = MaterialTheme.typography.bodySmall
                                )
                                Text(
                                    "Diferencia ${"%+.2f".format(java.util.Locale.US, opportunity.edge * 100.0)} pp · EV indicativo a mejor referencia ${"%+.2f".format(java.util.Locale.US, opportunity.referenceEv * 100.0)}% · ${if (candidate) "discrepancia de investigación" else "sin discrepancia suficiente"}",
                                    color = if (candidate) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    style = MaterialTheme.typography.labelSmall
                                )
                            }
                        }
                    }
                }
            }
            if (scannedAt > 0L) Text("Último análisis local: ${java.time.Instant.ofEpochMilli(scannedAt)}", style = MaterialTheme.typography.labelSmall)
            Text(
                "El consenso procede de varias casas dentro de un único agregador; no equivale a dos proveedores de datos independientes. El EV usa la mejor cuota de referencia, no Bwin. Sin cuota Bwin autorizada, timestamp fiable y modelo aprobado no se emiten recomendaciones LIVE.",
                color = MaterialTheme.colorScheme.secondary,
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}

@Composable
private fun MetricValue(label:String,value:String) {
    Column(verticalArrangement=Arrangement.spacedBy(3.dp)) {
        Text(label,color=androidx.compose.ui.graphics.Color(0xFFA8B8A4),style=MaterialTheme.typography.labelSmall)
        Text(value,style=MaterialTheme.typography.titleSmall,fontWeight=androidx.compose.ui.text.font.FontWeight.SemiBold)
    }
}

@Composable
private fun SmallMetricCard(label:String,value:String,modifier:Modifier=Modifier,positive:Boolean=false) {
    androidx.compose.material3.Card(modifier=modifier,colors=androidx.compose.material3.CardDefaults.cardColors(containerColor=androidx.compose.ui.graphics.Color(0xFF12251A)),shape=androidx.compose.foundation.shape.RoundedCornerShape(14.dp)) {
        Column(Modifier.fillMaxWidth().padding(10.dp),verticalArrangement=Arrangement.spacedBy(5.dp)) {
            Text(label,color=androidx.compose.ui.graphics.Color(0xFFA8B8A4),style=MaterialTheme.typography.labelSmall)
            Text(value,color=if(positive) androidx.compose.ui.graphics.Color(0xFF8BE36B) else MaterialTheme.colorScheme.onSurface,style=MaterialTheme.typography.titleMedium,fontWeight=androidx.compose.ui.text.font.FontWeight.Bold)
        }
    }
}

@Composable
private fun PageHeading(title:String,subtitle:String) {
    Column(verticalArrangement=Arrangement.spacedBy(3.dp)) {
        Text(title,style=MaterialTheme.typography.headlineSmall,fontWeight=androidx.compose.ui.text.font.FontWeight.Bold)
        Text(subtitle,color=androidx.compose.ui.graphics.Color(0xFFA8B8A4),style=MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun SportsPilotLab() {
    val context=LocalContext.current
    val database=remember { SportsPilotDatabase.get(context) }
    var counts by remember { mutableStateOf(listOf(0,0,0,0)) }
    var errors by remember { mutableStateOf(0) }
    LaunchedEffect(Unit) {
        while(true) {
            val dao=database.dao()
            counts=withContext(Dispatchers.IO) { listOf(dao.fixtureCount(),dao.quoteCount(),dao.snapshotCount(),dao.syncedSportCount()) }
            errors=withContext(Dispatchers.IO) { dao.unresolvedRuntimeErrorCount() }
            delay(5000)
        }
    }
    Column(verticalArrangement=Arrangement.spacedBy(12.dp)) {
        PageHeading("Lab","Estado interno, trazabilidad y diagnóstico.")
        androidx.compose.material3.Card(colors=androidx.compose.material3.CardDefaults.cardColors(containerColor=androidx.compose.ui.graphics.Color(0xFF12251A)),shape=androidx.compose.foundation.shape.RoundedCornerShape(18.dp)) {
            Column(Modifier.fillMaxWidth().padding(16.dp),verticalArrangement=Arrangement.spacedBy(10.dp)) {
                Text("Ingesta y persistencia",style=MaterialTheme.typography.titleMedium)
                MetricValue("Eventos", ""+counts[0]); MetricValue("Cuotas actuales",""+counts[1])
                MetricValue("Snapshots",""+counts[2]); MetricValue("Deportes sincronizados",""+counts[3])
                androidx.compose.material3.HorizontalDivider(color=androidx.compose.ui.graphics.Color(0xFF304B36))
                Text("Errores abiertos: "+errors,color=if(errors==0) androidx.compose.ui.graphics.Color(0xFF8BE36B) else androidx.compose.ui.graphics.Color(0xFFF3B94F))
            }
        }
        androidx.compose.material3.Card(colors=androidx.compose.material3.CardDefaults.cardColors(containerColor=androidx.compose.ui.graphics.Color(0xFF12251A)),shape=androidx.compose.foundation.shape.RoundedCornerShape(18.dp)) {
            Column(Modifier.fillMaxWidth().padding(16.dp),verticalArrangement=Arrangement.spacedBy(6.dp)) {
                Text("Validación operativa",style=MaterialTheme.typography.titleMedium)
                Text("Las recomendaciones requieren fuentes autorizadas, cobertura suficiente y modelos aprobados. PAPER es infraestructura interna; la operativa visible es LIVE con ejecución manual.",color=androidx.compose.ui.graphics.Color(0xFFA8B8A4),style=MaterialTheme.typography.bodySmall)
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
    var leagueKey by remember { mutableStateOf(FootballCompetitionRegistry.priority.first().oddsSportKey) }
    var client by remember { mutableStateOf<TheOddsApiClient?>(null) }
    var sports by remember { mutableStateOf(emptyList<OddsApiSport>()) }
    var status by remember { mutableStateOf("Clave pendiente. La consulta del catálogo /sports es gratuita.") }
    var quota by remember { mutableStateOf("Cuota no consultada.") }
    var eventSummary by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }

    Card {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("The Odds API · consenso de bookmakers europeos", style = MaterialTheme.typography.titleMedium)
            Text(
                "Solo lectura. La clave se cifra con Android Keystore. Sin polling automático. Una consulta EU + h2h cuesta 1 crédito por liga; se recogen las casas disponibles en una sola respuesta.",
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
                        withContext(Dispatchers.IO) { OddsApiCredentialStore.save(context, apiKey.trim()) }
                        client = TheOddsApiClient(apiKey.trim())
                        status = "Clave guardada cifrada. Consulta el catálogo para comprobar acceso."
                    } catch (error: Exception) {
                        status = error.message ?: "No se pudo guardar la clave."
                    } finally { busy = false }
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
                    } finally { busy = false }
                }
            }) { Text("Comprobar catálogo gratuito") }
            val soccerSports = sports.filter { it.key.startsWith("soccer_") }
            if (soccerSports.isNotEmpty()) {
                Text("Claves de fútbol detectadas: " + soccerSports.take(12).joinToString { it.key }, style = MaterialTheme.typography.bodySmall)
            }
            Text("Competición para consultar:", style = MaterialTheme.typography.labelLarge)
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                FootballCompetitionRegistry.priority.forEach { competition ->
                    androidx.compose.material3.FilterChip(
                        selected = leagueKey == competition.oddsSportKey,
                        onClick = { leagueKey = competition.oddsSportKey },
                        label = { Text(competition.code) }
                    )
                }
            }
            OutlinedTextField(
                value = leagueKey,
                onValueChange = { leagueKey = it.trim() },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("The Odds API sport key") },
                singleLine = true
            )
            Button(enabled = !busy && client != null && leagueKey.startsWith("soccer_"), onClick = {
                scope.launch {
                    busy = true
                    try {
                        val activeClient = client ?: error("Comprueba primero el catálogo y guarda la clave.")
                        val events = withContext(Dispatchers.IO) { activeClient.fetchEuropeanReferenceMarkets(leagueKey) }
                        val bookmakerCount = events.map { it.bookmakerKey }.distinct().size
                        val completeMarkets = events.count { it.outcomes.size == 3 }
                        val eventCount = events.map { it.providerEventId }.distinct().size
                        eventSummary = "Partidos: $eventCount · mercados bookmaker: ${events.size} · casas distintas: $bookmakerCount · mercados 1X2 completos: $completeMarkets"
                        quota = "Créditos restantes tras consulta: ${activeClient.quotaRemaining() ?: "no informado"} · coste previsto: 1 crédito."
                        status = if (bookmakerCount >= 2 && completeMarkets > 0)
                            "Respuesta recibida. Hay varias casas para construir consenso; aún falta emparejamiento, frescura y validación del modelo."
                        else "Cobertura insuficiente en esta respuesta: se necesitan al menos dos casas con mercado completo."
                    } catch (error: Exception) {
                        status = error.message ?: "Fallo consultando cuotas."
                    } finally { busy = false }
                }
            }) { Text("Consultar cuotas EU · 1 crédito") }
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
private fun FootballDataConnectionCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val database = remember { SportsPilotDatabase.get(context) }
    var token by remember { mutableStateOf(runCatching { FootballDataCredentialStore.load(context) }.getOrNull().orEmpty()) }
    var snapshots by remember { mutableStateOf(emptyList<FootballDataSnapshot>()) }
    var estimates by remember { mutableStateOf(emptyList<FootballDataMatchEstimate>()) }
    var status by remember { mutableStateOf(if (token.isBlank()) "Token pendiente. La consulta se inicia manualmente y no hay sondeo en segundo plano." else "Token cifrado disponible. Pulsa para validar y actualizar las seis ligas.") }
    var busy by remember { mutableStateOf(false) }
    val season = remember { val today = java.time.LocalDate.now(); if (today.monthValue >= 7) today.year else today.year - 1 }

    Card {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("football-data.org · seis ligas prioritarias", style = MaterialTheme.typography.titleMedium)
            Text(
                "Datos oficiales de competición, clasificación y partidos. El token se cifra con Android Keystore. " +
                    "Actualización manual de seis competiciones: 12 peticiones, espaciadas para respetar el límite de 10/minuto del plan gratuito. No hay sondeo en segundo plano.",
                style = MaterialTheme.typography.bodySmall
            )
            OutlinedTextField(
                value = token, onValueChange = { token = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("API token (football-data.org)") },
                visualTransformation = PasswordVisualTransformation(),
                singleLine = true
            )
            Button(enabled = !busy && token.isNotBlank(), onClick = {
                scope.launch {
                    busy = true
                    snapshots = emptyList()
                    estimates = emptyList()
                    status = "Validando token y sincronizando seis competiciones (12 llamadas)…"
                    try {
                        FootballDataCredentialStore.save(context, token.trim())
                        val api = FootballDataAndroidClient(token.trim())
                        val loaded = mutableListOf<FootballDataSnapshot>()
                        val failures = mutableListOf<String>()
                        FootballCompetitionRegistry.priority.forEachIndexed { index, competition ->
                            try {
                                val leagueSnapshot = withContext(Dispatchers.IO) {
                                    val data = api.loadCompetition(competition.code, season)
                                    val now = System.currentTimeMillis()
                                    database.dao().upsertSport(SportRecord(
                                        sportId = competition.sportId,
                                        name = "${competition.name} · football-data.org",
                                        updatedAtMs = now
                                    ))
                                    data.fixtures.forEach { database.dao().upsertFixture(it) }
                                    data
                                }
                                loaded += leagueSnapshot
                                status = "Sincronizadas ${loaded.size}/6: ${competition.name}."
                            } catch (error: Exception) {
                                failures += "${competition.code}: ${error.message ?: error.javaClass.simpleName}"
                            }
                            if (index < FootballCompetitionRegistry.priority.lastIndex) delay(15_500L)
                        }
                        val now = System.currentTimeMillis()
                        val researchEstimates = withContext(Dispatchers.IO) {
                            loaded.flatMap { data ->
                                val competition = FootballCompetitionRegistry.get(data.competitionCode)
                                data.fixtures.mapNotNull { fixture ->
                                    FootballDataFeatureEngine.estimateFromRecords(
                                        data.fixtures, fixture.fixtureId, now,
                                        competitionCode = competition.code
                                    )
                                }
                            }
                        }
                        snapshots = loaded
                        estimates = researchEstimates
                        status = "Sincronización terminada: ${loaded.size}/6 ligas · ${loaded.sumOf { it.fixtures.size }} partidos · " +
                            "${researchEstimates.size} estimaciones de investigación." +
                            if (failures.isEmpty()) "" else " Fallos: ${failures.joinToString(" | ")}"
                    } catch (error: Exception) {
                        status = error.message ?: "No se pudo consultar football-data.org."
                    } finally { busy = false }
                }
            }) { if (busy) CircularProgressIndicator() else Text("Guardar token y actualizar seis ligas · 12 llamadas") }
            if (snapshots.isNotEmpty()) {
                snapshots.forEach { data ->
                    Text("Clasificación · ${data.competitionName} · temporada ${data.season}/${data.season + 1}", style = MaterialTheme.typography.titleSmall)
                    data.standings.take(10).forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
                    Text(
                        "Partidos: ${data.matches} · Finalizados: ${data.finishedMatches} · Pendientes/en juego: ${data.upcomingMatches}",
                        style = MaterialTheme.typography.labelSmall
                    )
                }
                Text("Estimaciones de investigación multi-liga · Poisson por rendimiento local/visitante", style = MaterialTheme.typography.titleSmall)
                if (estimates.isEmpty()) {
                    Text("Sin estimaciones: faltan partidos finalizados previos o historial local/visitante suficiente.", style = MaterialTheme.typography.bodySmall)
                } else {
                    estimates.take(30).forEach { estimate ->
                        Text(
                            "${estimate.competitionCode} · ${estimate.homeTeamName} – ${estimate.awayTeamName}: " +
                                "1 ${"%.1f".format(java.util.Locale.US, estimate.homeProbability * 100)} % · " +
                                "X ${"%.1f".format(java.util.Locale.US, estimate.drawProbability * 100)} % · " +
                                "2 ${"%.1f".format(java.util.Locale.US, estimate.awayProbability * 100)} %",
                            style = MaterialTheme.typography.bodySmall
                        )
                        Text(
                            "Forma (pts/partido): " +
                                "%.2f".format(java.util.Locale.US, estimate.homeRecentPointsPerMatch) + " – " +
                                "%.2f".format(java.util.Locale.US, estimate.awayRecentPointsPerMatch) +
                                " · Dif. goles: " +
                                "%.2f".format(java.util.Locale.US, estimate.homeRecentGoalDifferencePerMatch) + " – " +
                                "%.2f".format(java.util.Locale.US, estimate.awayRecentGoalDifferencePerMatch) +
                                " · Descanso: " +
                                "%.1f".format(java.util.Locale.US, estimate.homeRestDays) + " – " +
                                "%.1f".format(java.util.Locale.US, estimate.awayRestDays) + " días" +
                                " · Muestra: " + estimate.trainingMatches + " partidos",
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                }
                Text("Estas probabilidades se mantienen separadas por competición y son baseline de investigación; no generan apuestas ni sustituyen un modelo aprobado.", style = MaterialTheme.typography.bodySmall)
            }
            Text(status, style = MaterialTheme.typography.bodySmall)
            Button(enabled = !busy, onClick = {
                try {
                    FootballDataCredentialStore.clear(context)
                    token = ""; snapshots = emptyList(); estimates = emptyList()
                    status = "Token eliminado del almacenamiento seguro."
                } catch (error: Exception) {
                    status = error.message ?: "No se pudo eliminar el token."
                }
            }) { Text("Eliminar token") }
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
private fun TrackedBetEntryCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val db = remember { SportsPilotDatabase.get(context) }
    val betsDb = remember { ManualExecutionDatabase.get(context).dao() }
    val legacyBetsDb = remember { TrackedBetDatabase.get(context).dao() }
    var fixtures by remember { mutableStateOf(emptyList<Triple<String, String, String>>()) }
    var selected by remember { mutableStateOf(setOf<String>()) }
    var odds by remember { mutableStateOf("") }
    var legOddsText by remember { mutableStateOf("") }
    var stake by remember { mutableStateOf("") }
    var bookmaker by remember { mutableStateOf("") }
    var selection by remember { mutableStateOf("Local gana") }
    var message by remember { mutableStateOf("Marca uno o varios partidos y registra la cuota total realmente aceptada.") }
    var saving by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            legacyBetsDb.allBets().forEach { legacy ->
                betsDb.importLegacyTrackedBet(legacy, legacyBetsDb.legs(legacy.betId))
            }
        }
        fixtures = withContext(Dispatchers.IO) {
            db.dao().fixturesForSport("soccer_spain_la_liga").mapNotNull { row ->
                val json = runCatching { org.json.JSONObject(row.rawJson) }.getOrNull() ?: return@mapNotNull null
                if (json.optString("status").uppercase() !in setOf("SCHEDULED", "TIMED")) return@mapNotNull null
                Triple(row.fixtureId, json.optString("homeTeam", "Local"), json.optString("awayTeam", "Visitante"))
            }.distinctBy { it.first }.take(30)
        }
    }
    Card {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Text("Mis apuestas · registro manual", style = MaterialTheme.typography.titleMedium)
            Text("Una selección crea una apuesta simple; varias crean una combinada con un único stake. Registra el precio total que aceptó la casa.", style = MaterialTheme.typography.bodySmall)
            OutlinedTextField(bookmaker, { bookmaker = it }, label = { Text("Casa de apuestas") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            OutlinedTextField(stake, { stake = it }, label = { Text("Stake total aceptado (€)") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            OutlinedTextField(odds, { odds = it }, label = { Text("Cuota total aceptada por Bwin") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            OutlinedTextField(legOddsText, { legOddsText = it }, label = { Text("Cuotas aceptadas por partido, separadas por coma") }, supportingText = { Text("Una cuota real por cada partido seleccionado, en el mismo orden. No se estiman cuotas individuales.") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            OutlinedTextField(selection, { selection = it }, label = { Text("Selección / mercado") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            Text("Partidos incluidos", style = MaterialTheme.typography.titleSmall)
            fixtures.forEach { fixture ->
                Row(Modifier.fillMaxWidth().clickable {
                    selected = if (fixture.first in selected) selected - fixture.first else selected + fixture.first
                }.padding(vertical = 3.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Checkbox(checked = fixture.first in selected, onCheckedChange = { checked ->
                        selected = if (checked) selected + fixture.first else selected - fixture.first
                    })
                    Text("${fixture.second} – ${fixture.third}", style = MaterialTheme.typography.bodySmall)
                }
            }
            Button(enabled = !saving && selected.isNotEmpty(), onClick = {
                scope.launch {
                    saving = true
                    try {
                        val stakeValue = stake.replace(',', '.').toDoubleOrNull()
                        val oddsValue = odds.replace(',', '.').toDoubleOrNull()
                        require(bookmaker.isNotBlank() && stakeValue != null && stakeValue > 0.0 && oddsValue != null && oddsValue > 1.0)
                        val selectedFixtures = fixtures.filter { it.first in selected }
                        val individualOdds = legOddsText.split(",").map {
                            it.trim().toDoubleOrNull() ?: error("Introduce una cuota válida por cada partido.")
                        }
                        require(individualOdds.size == selectedFixtures.size) {
                            "El número de cuotas individuales debe coincidir con los partidos seleccionados."
                        }
                        require(individualOdds.all { it.isFinite() && it > 1.0 }) {
                            "Cada cuota individual debe ser mayor que 1,00."
                        }
                        val productOdds = individualOdds.fold(1.0) { acc, value -> acc * value }
                        require(productOdds.isFinite() &&
                            kotlin.math.abs(productOdds - oddsValue) / oddsValue <= 0.02) {
                            "El producto de las cuotas individuales no coincide con la cuota total aceptada (tolerancia 2 %)."
                        }
                        val betId = java.util.UUID.randomUUID().toString()
                        val now = System.currentTimeMillis()
                        val legs = selectedFixtures.zip(individualOdds).map { (fixture, acceptedLegOdds) ->
                            TrackedBetLegRecord(
                                legId = java.util.UUID.randomUUID().toString(), betId = betId,
                                fixtureId = fixture.first, homeTeam = fixture.second, awayTeam = fixture.third,
                                market = "1X2", selection = selection, acceptedOdds = acceptedLegOdds,
                                modelProbability = null
                            )
                        }
                        withContext(Dispatchers.IO) {
                            val created = betsDb.createTrackedBetAtomically(
                                TrackedBetRecord(betId, bookmaker.trim(), stakeValue, oddsValue, "open", now),
                                legs
                            )
                            require(created) {
                                "Apuesta rechazada por bankroll no inicializado, saldo insuficiente, límite de riesgo del 2 % o datos inconsistentes."
                            }
                        }
                        message = "Apuesta registrada: ${legs.size} selección(es), stake único €${"%.2f".format(stakeValue)}."
                        selected = emptySet(); stake = ""; odds = ""; legOddsText = ""
                    } catch (error: Exception) {
                        message = error.message ?: "No se pudo registrar la apuesta."
                    } finally { saving = false }
                }
            }) { Text(if (saving) "Guardando…" else if (selected.size > 1) "He apostado · combinada (${selected.size})" else "He apostado") }
            Text(message, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun TrackedBetHistoryCard() {
    val context = LocalContext.current
    val db = remember { ManualExecutionDatabase.get(context).dao() }
    val legacyDb = remember { TrackedBetDatabase.get(context).dao() }
    var bets by remember { mutableStateOf(emptyList<TrackedBetRecord>()) }
    var legsByBet by remember { mutableStateOf(emptyMap<String, List<TrackedBetLegRecord>>()) }

    suspend fun refresh() {
        val loaded = withContext(Dispatchers.IO) {
            legacyDb.allBets().forEach { legacy ->
                db.importLegacyTrackedBet(legacy, legacyDb.legs(legacy.betId))
            }
            db.allTrackedBets()
        }
        bets = loaded
        legsByBet = withContext(Dispatchers.IO) { loaded.associate { it.betId to db.trackedLegs(it.betId) } }
    }

    LaunchedEffect(Unit) { refresh() }
    Card {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Apuestas registradas", style = MaterialTheme.typography.titleMedium)
            if (bets.isEmpty()) Text("Todavía no hay apuestas registradas.")
            bets.forEach { bet ->
                val legs = legsByBet[bet.betId].orEmpty()
                Text("${legs.size} selección(es) · ${bet.bookmaker} · stake €${"%.2f".format(bet.stake)} · cuota ${"%.2f".format(bet.acceptedCombinedOdds)} · ${bet.status}", style = MaterialTheme.typography.bodySmall)
                legs.forEach { leg ->
                    Text("• ${leg.homeTeam} – ${leg.awayTeam}: ${leg.selection} · ${leg.status}", style = MaterialTheme.typography.labelSmall)
                }
                if (bet.status == "open" && legs.isNotEmpty()) {
                    TrackedBetSettlementCard(bet, legs) { refresh() }
                } else if (bet.status != "open") {
                    Text("Retorno bruto real: €${bet.grossReturn?.let { "%.2f".format(it) } ?: "—"} · P/L: €${bet.netProfit?.let { "%.2f".format(it) } ?: "—"}", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

@Composable
private fun TrackedBetSettlementCard(
    bet: TrackedBetRecord,
    legs: List<TrackedBetLegRecord>,
    onSettled: suspend () -> Unit
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val db = remember { ManualExecutionDatabase.get(context).dao() }
    var outcomes by remember(bet.betId) { mutableStateOf(List(legs.size) { "" }) }
    var gross by remember(bet.betId) { mutableStateOf("") }
    var source by remember(bet.betId) { mutableStateOf("") }
    var status by remember(bet.betId) { mutableStateOf("") }
    var saving by remember(bet.betId) { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Liquidar con resultado real de la casa", style = MaterialTheme.typography.titleSmall)
        Text("Indica el resultado de cada selección. Para anulaciones, pushes o reglas especiales, introduce el retorno bruto exacto abonado por Bwin; no se calcula multiplicando cuotas.", style = MaterialTheme.typography.bodySmall)
        legs.forEachIndexed { index, leg ->
            Text("Selección ${index + 1}: ${leg.homeTeam} – ${leg.awayTeam}", style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("won", "lost", "void", "push").forEach { value ->
                    androidx.compose.material3.FilterChip(
                        selected = outcomes[index] == value,
                        onClick = { outcomes = outcomes.toMutableList().also { it[index] = value } },
                        label = { Text(value) }
                    )
                }
            }
        }
        OutlinedTextField(gross, { gross = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Retorno bruto realmente abonado (€)") }, singleLine = true)
        OutlinedTextField(source, { source = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Referencia de resultado / liquidación") }, singleLine = true)
        Button(
            enabled = !saving && outcomes.all { it in setOf("won", "lost", "void", "push") } && gross.replace(',', '.').toDoubleOrNull()?.let { it.isFinite() && it >= 0.0 } == true && source.isNotBlank(),
            onClick = {
                scope.launch {
                    saving = true
                    try {
                        val actualGross = gross.replace(',', '.').toDoubleOrNull() ?: error("Retorno bruto inválido.")
                        val ok = withContext(Dispatchers.IO) {
                            db.settleTrackedBetAtomically(bet.betId, outcomes, actualGross, System.currentTimeMillis(), source)
                        }
                        status = if (ok) "Liquidación guardada con retorno bruto real." else "No se pudo liquidar: la apuesta o alguna selección ya cambió de estado."
                        if (ok) onSettled()
                    } catch (error: Exception) {
                        status = error.message ?: "Error al liquidar la apuesta."
                    } finally { saving = false }
                }
            }
        ) { Text(if (saving) "Guardando…" else "Confirmar liquidación") }
        if (status.isNotBlank()) Text(status, style = MaterialTheme.typography.bodySmall)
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
