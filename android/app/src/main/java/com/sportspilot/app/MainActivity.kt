package com.sportspilot.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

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
            Column(Modifier.fillMaxSize().padding(padding).padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text("SportsPilot", style = MaterialTheme.typography.headlineLarge)
                Text("Quantitative Value Betting", style = MaterialTheme.typography.titleMedium)
                ElevatedCard {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Runtime status", style = MaterialTheme.typography.titleMedium)
                        Text("PAPER: STOPPED")
                        Text("LIVE: DISABLED")
                        Text("No bookmaker feed connected")
                    }
                }
                Text("Research dashboard", style = MaterialTheme.typography.titleMedium)
                Text("Bankroll, opportunities and performance will appear after a validated data source and model are configured.")
                Text("No real-money execution is available in this build.", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
