package com.sportspilot.app

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

object FootballDataCredentialStore {
    private const val PREFS = "sportspilot_football_data_secure"
    private const val KEY_ALIAS = "sportspilot_football_data_key_v1"
    private const val IV = "token_iv"
    private const val DATA = "token_ciphertext"
    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private fun secretKey(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true).build())
        return generator.generateKey()
    }
    fun save(context: Context, token: String) {
        require(token.isNotBlank()) { "El token no puede estar vacío." }
        try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, secretKey())
            val encrypted = cipher.doFinal(token.trim().toByteArray(Charsets.UTF_8))
            check(prefs(context).edit().putString(IV, Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
                .putString(DATA, Base64.encodeToString(encrypted, Base64.NO_WRAP)).commit()) { "No se pudo guardar el token cifrado." }
        } catch (error: Exception) { throw IllegalStateException("No se pudo almacenar de forma segura el token de football-data.org.", error) }
    }
    fun load(context: Context): String? {
        val iv = prefs(context).getString(IV, null) ?: return null
        val data = prefs(context).getString(DATA, null) ?: return null
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP)))
            String(cipher.doFinal(Base64.decode(data, Base64.NO_WRAP)), Charsets.UTF_8)
        } catch (error: Exception) { throw IllegalStateException("No se pudo descifrar el token de football-data.org.", error) }
    }
    fun clear(context: Context) {
        check(prefs(context).edit().remove(IV).remove(DATA).commit()) { "No se pudo eliminar el token almacenado." }
    }
}

data class FootballDataSnapshot(
    val season: Int,
    val standings: List<String>,
    val fixtures: List<FixtureRecord>,
    val matches: Int,
    val finishedMatches: Int,
    val upcomingMatches: Int,
    val competitionCode: String = "PD",
    val competitionName: String = "LaLiga"
)

class FootballDataAndroidClient(private val token: String) {
    init { require(token.isNotBlank()) { "Introduce el token de football-data.org." } }
    private fun get(path: String): JSONObject {
        val connection = URL("https://api.football-data.org/v4$path").openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "GET"; connection.connectTimeout = 10_000; connection.readTimeout = 12_000
            connection.setRequestProperty("X-Auth-Token", token); connection.setRequestProperty("Accept", "application/json")
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                val detail = runCatching { JSONObject(body).optString("message") }.getOrNull().orEmpty()
                throw IllegalStateException(when (code) {
                    403 -> "El plan/token no tiene acceso a este recurso (403)."
                    429 -> "Límite gratuito alcanzado (429). Espera antes de volver a consultar."
                    else -> "football-data.org HTTP $code" + if (detail.isNotBlank()) ": $detail" else ""
                })
            }
            return JSONObject(body)
        } finally { connection.disconnect() }
    }
    fun loadLaLiga(seasonStartYear: Int): FootballDataSnapshot =
        loadCompetition("PD", seasonStartYear)

    fun loadCompetition(competitionCode: String, seasonStartYear: Int): FootballDataSnapshot {
        require(seasonStartYear in 2000..2100) { "Temporada no válida." }
        val competition = FootballCompetitionRegistry.get(competitionCode)
        val code = competition.footballDataCode
        val standingsPayload = get("/competitions/$code/standings?season=$seasonStartYear")
        val blocks = standingsPayload.optJSONArray("standings")
            ?: throw IllegalStateException("La respuesta no contiene clasificación para ${competition.name}.")
        var total = JSONObject()
        for (i in 0 until blocks.length()) {
            val block = blocks.optJSONObject(i) ?: continue
            if (block.optString("type") == "TOTAL") { total = block; break }
        }
        val table = total.optJSONArray("table")
            ?: throw IllegalStateException("No se recibió la tabla TOTAL de ${competition.name}.")
        val rows = (0 until table.length()).mapNotNull { index ->
            val row = table.optJSONObject(index) ?: return@mapNotNull null
            val team = row.optJSONObject("team") ?: return@mapNotNull null
            val name = team.optString("shortName", team.optString("name", "Equipo"))
            "${row.optInt("position")}. $name · ${row.optInt("points")} pts · PJ ${row.optInt("playedGames")} · G ${row.optInt("won")}-E ${row.optInt("draw")}-P ${row.optInt("lost")}"
        }
        val matchesPayload = get("/competitions/$code/matches?season=$seasonStartYear")
        val matches = matchesPayload.optJSONArray("matches")
            ?: throw IllegalStateException("La respuesta no contiene partidos para ${competition.name}.")
        var finished = 0
        var upcoming = 0
        val observedAt = System.currentTimeMillis()
        val fixtures = (0 until matches.length()).mapNotNull { index ->
            val match = matches.optJSONObject(index) ?: return@mapNotNull null
            val matchId = match.optLong("id", -1L)
            if (matchId <= 0L) return@mapNotNull null
            val home = match.optJSONObject("homeTeam") ?: JSONObject()
            val away = match.optJSONObject("awayTeam") ?: JSONObject()
            val score = match.optJSONObject("score")?.optJSONObject("fullTime") ?: JSONObject()
            val status = match.optString("status", "UNKNOWN")
            if (status == "FINISHED") finished++
            if (status in setOf("SCHEDULED", "TIMED", "IN_PLAY", "PAUSED")) upcoming++
            val raw = JSONObject()
                .put("provider", "football-data.org")
                .put("competition", code)
                .put("competitionName", competition.name)
                .put("season", seasonStartYear)
                .put("matchId", matchId)
                .put("utcDate", match.optString("utcDate"))
                .put("status", status)
                .put("matchday", match.optInt("matchday"))
                .put("homeTeamId", home.optLong("id", -1L))
                .put("homeTeam", home.optString("name"))
                .put("awayTeamId", away.optLong("id", -1L))
                .put("awayTeam", away.optString("name"))
                .put("homeGoals", if (score.isNull("home")) JSONObject.NULL else score.optInt("home"))
                .put("awayGoals", if (score.isNull("away")) JSONObject.NULL else score.optInt("away"))
            val fixtureId = if (code == "PD") "football-data:$matchId" else "football-data:$code:$matchId"
            FixtureRecord(fixtureId, competition.sportId, raw.toString(), observedAt)
        }
        return FootballDataSnapshot(
            seasonStartYear, rows, fixtures, matches.length(), finished, upcoming, code, competition.name
        )
    }
}