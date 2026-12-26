package com.sal7one.hearth.bench

import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

class MainActivity : ComponentActivity() {
    private val model by viewModels<BenchViewModel>()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContent {
            val dark = isSystemInDarkTheme()
            val context = LocalContext.current
            MaterialTheme(when {
                Build.VERSION.SDK_INT >= 31 -> if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
                dark -> darkColorScheme()
                else -> lightColorScheme()
            }) {
                val state by model.state.collectAsStateWithLifecycle()
                BenchScreen(state, model.references, model::toggle, { model.start(state.selected) }, model::stop, model::dismiss, ::share)
            }
        }
        if (savedInstanceState == null) handle(intent)
    }
    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); handle(intent) }
    override fun onStart() { super.onStart(); model.refresh(); model.setVisible(true) }
    override fun onStop() { model.setVisible(false); super.onStop() }

    /** adb: am start -n com.sal7one.hearth.bench/.MainActivity --es run all --ei passes 2 --ez download false */
    private fun handle(intent: Intent) {
        val run = intent.getStringExtra("run") ?: return
        model.refresh()
        val ids = if (run == "all") Models.all.map(BenchModel::id) else run.split(',')
        model.start(ids, intent.getIntExtra("passes", 2).coerceIn(1, 5), intent.getBooleanExtra("download", false))
    }
    private fun share() = startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain")
        .putExtra(Intent.EXTRA_SUBJECT, "Hearth Bench, ${Device.name}").putExtra(Intent.EXTRA_TEXT, model.export()), null))
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BenchScreen(state: UiState, references: List<String>, toggle: (String) -> Unit, start: () -> Unit, stop: () -> Unit, dismiss: () -> Unit, share: () -> Unit) {
    val busy = state.activity != null
    Scaffold(topBar = { TopAppBar({ Text("Hearth Bench") }, actions = { if (state.runs.isNotEmpty()) TextButton(share) { Text("Share results") } }) }) { inset ->
        LazyColumn(Modifier.padding(inset), contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            item { DeviceSummary() }
            state.message?.let { message -> item { Card { Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(message, Modifier.weight(1f)); TextButton(dismiss) { Text("Dismiss") }
            } } } }
            if (busy) item { Progress(state, stop) }
            state.runs.forEach { (id, runs) ->
                Models.all.find { it.id == id }?.let { model -> item(key = "result-$id") { Results(model, runs, if (model.kind == Kind.TRANSLATION) emptyList() else references) } }
            }
            item { Column {
                Text("Models", style = MaterialTheme.typography.titleMedium)
                Models.all.forEach { model -> ModelRow(model, state, !busy) { toggle(model.id) } }
                val missing = Models.all.filter { it.id in state.selected && it.id !in state.present }.sumOf { it.bytes }
                Button(start, Modifier.fillMaxWidth().padding(top = 12.dp), enabled = !busy && state.selected.isNotEmpty()) {
                    Text(if (missing > 0) "Download ${ModelStore.size(missing)} and measure" else "Measure")
                }
                Text("Keep this screen open. Each build runs alone in its own process, twice, in opposite order.",
                    Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } }
        }
    }
}

@Composable
private fun DeviceSummary() = Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
    Text(Device.name, style = MaterialTheme.typography.headlineSmall)
    val cores = remember { Device.cores.filter { it > 0 }.groupingBy { it }.eachCount().toSortedMap(reverseOrder()).map { (mhz, n) -> "$n × %.1f GHz".format(mhz / 1000.0) } }
    Text((listOf(Device.chip) + cores).joinToString(" · "), color = MaterialTheme.colorScheme.onSurfaceVariant)
    val dot = Device.features.containsAll(Variant.DOTPROD.features)
    val matrix = Device.features.containsAll(Variant.I8MM.features)
    Text("Dot product: ${if (dot) "yes" else "no"} · Matrix multiply: ${if (matrix) "yes" else "no"}", color = MaterialTheme.colorScheme.onSurfaceVariant)
    if (Device.emulator) Text("This is an emulator. Its speeds say nothing about a phone.", color = MaterialTheme.colorScheme.error)
}

@Composable
private fun Progress(state: UiState, stop: () -> Unit) = Card {
    Column(Modifier.padding(16.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(state.activity.orEmpty(), style = MaterialTheme.typography.titleSmall)
        val download = state.downloading.values.firstOrNull()
        if (download != null) LinearProgressIndicator({ download }, Modifier.fillMaxWidth())
        else if (state.steps > 0) {
            LinearProgressIndicator({ state.step.toFloat() / state.steps }, Modifier.fillMaxWidth())
            Text("${state.step} of ${state.steps} runs", style = MaterialTheme.typography.bodySmall)
        } else LinearProgressIndicator(Modifier.fillMaxWidth())
        OutlinedButton(stop) { Text("Stop") }
    }
}

@Composable
private fun ModelRow(model: BenchModel, state: UiState, enabled: Boolean, toggle: () -> Unit) {
    val checked = model.id in state.selected
    Row(Modifier.fillMaxWidth().toggleable(checked, enabled, Role.Checkbox) { toggle() }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked, null, enabled = enabled)
        Column(Modifier.padding(start = 12.dp)) {
            Text(model.label)
            Text(when {
                model.id in state.downloading -> "Downloading, ${(state.downloading.getValue(model.id) * 100).toInt()}%"
                model.id in state.present -> "On this phone"
                else -> ModelStore.size(model.bytes)
            }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun Results(model: BenchModel, runs: List<Run>, references: List<String>) {
    val rows = remember(runs) { Report.rows(model.plan(Device.features), runs, references) }
    val slowest = rows.mapNotNull { it.totalMs }.maxOrNull() ?: 1.0
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(model.label, style = MaterialTheme.typography.titleMedium)
        rows.forEachIndexed { index, row -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(row.config.label, Modifier.weight(1f))
                row.totalMs?.let { Text("%.1f s".format(it / 1000), color = MaterialTheme.colorScheme.onSurfaceVariant) }
                Text(when { row.error != null -> "Failed"; index == 0 -> "Today"; row.speedUp != null -> "%.2f×".format(row.speedUp); else -> "" }, fontWeight = FontWeight.SemiBold,
                    color = if (row.error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
            }
            row.totalMs?.let { Bar((it / slowest).toFloat(), index == 0) }
            Text(row.error ?: details(row, index == 0), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } }
    }
}
private fun details(row: Row, today: Boolean) = listOfNotNull(
    if (today) null else "same text ${row.sameTexts} of ${row.items}",
    row.wordErrors?.let { "%.1f%% word errors".format(it * 100) },
    if (today || row.slowest == null || row.fastest == null) null else "%.2f–%.2f× per pass".format(row.slowest, row.fastest),
    "%.1f GB peak memory".format(row.peakMemoryKb / 1e6),
    if (row.steady) null else "text changed between passes",
).joinToString(" · ")

@Composable
private fun Bar(fraction: Float, today: Boolean) = Box(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)).background(MaterialTheme.colorScheme.surfaceContainerHighest)) {
    Box(Modifier.fillMaxWidth(fraction.coerceIn(0.01f, 1f)).height(6.dp).background(if (today) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.primary))
}
