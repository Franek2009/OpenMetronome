package org.openmetronome.sync.experiment

import android.app.Application
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

class SyncExperimentActivity : ComponentActivity() {
    private val model: SyncExperimentModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val state by model.state.collectAsStateWithLifecycle()
            MaterialTheme {
                Surface {
                    Column(Modifier.fillMaxSize().systemBarsPadding().verticalScroll(rememberScrollState()).padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("Próba replikacji", style = MaterialTheme.typography.headlineSmall)
                        Button(onClick = { startActivity(android.content.Intent(this@SyncExperimentActivity, s1a.NetworkScreen::class.java)) }) { Text("Synchronizacja LAN") }
                        listOf(25, 100, 250).forEach { size ->
                            Button(enabled = !state.running, onClick = { model.start(size) }) { Text("$size presetów syntetycznych") }
                        }
                        Text(state.message)
                        state.result?.let { result ->
                            val labels = mapOf("seed" to "Przygotowanie", "snapshot" to "Migawka", "staging" to "Staging",
                                "apply" to "Zatwierdzenie", "commitAck" to "Pokwitowanie", "verify" to "Porównanie",
                                "validation" to "Walidacja", "receiverTransaction" to "Transakcja odbiorcy")
                            Text("${result.records} presetów · ${result.pages} stron")
                            result.phases.forEach { (phase, ms) -> Text("${labels.getValue(phase)} · $ms ms") }
                        }
                    }
                }
            }
        }
    }
}

internal data class ExperimentStatus(val running: Boolean = false, val message: String = "", val result: TransferResult? = null)

internal class SyncExperimentModel(application: Application) : AndroidViewModel(application) {
    val state = MutableStateFlow(ExperimentStatus())
    private val transfer = SyntheticPresetTransfer(application)

    fun start(count: Int) {
        if (state.value.running) return
        state.value = ExperimentStatus(true, "Transfer w toku…")
        viewModelScope.launch {
            try {
                state.value = ExperimentStatus(message = "Transfer zatwierdzony", result = transfer.run(count))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failed: Exception) {
                state.value = ExperimentStatus(message = "Transfer nieudany · ${failed.javaClass.simpleName}")
            }
        }
    }
}
