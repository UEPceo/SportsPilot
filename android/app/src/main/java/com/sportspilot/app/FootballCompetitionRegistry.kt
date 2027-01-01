package com.sportspilot.app

data class FootballCompetition(
    val code: String,
    val name: String,
    val country: String,
    val footballDataCode: String,
    val oddsSportKey: String
) {
    val sportId: String get() = oddsSportKey
}

object FootballCompetitionRegistry {
    val priority: List<FootballCompetition> = listOf(
        FootballCompetition("PD", "LaLiga", "España", "PD", "soccer_spain_la_liga"),
        FootballCompetition("PL", "Premier League", "Inglaterra", "PL", "soccer_epl"),
        FootballCompetition("BL1", "Bundesliga", "Alemania", "BL1", "soccer_germany_bundesliga"),
        FootballCompetition("SA", "Serie A", "Italia", "SA", "soccer_italy_serie_a"),
        FootballCompetition("FL1", "Ligue 1", "Francia", "FL1", "soccer_france_ligue_one"),
        FootballCompetition("DED", "Eredivisie", "Países Bajos", "DED", "soccer_netherlands_eredivisie")
    )
    private val byCode = priority.associateBy { it.code }
    fun get(code: String): FootballCompetition =
        byCode[code.uppercase()] ?: throw IllegalArgumentException("Competición no habilitada: $code")
    fun getBySportKey(sportKey: String): FootballCompetition =
        priority.singleOrNull { it.oddsSportKey == sportKey }
            ?: throw IllegalArgumentException("Clave de cuotas no habilitada: $sportKey")
}
