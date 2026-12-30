package com.sal7one.hearth.bench

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    private val model by viewModels<BenchViewModel>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val dark = isSystemInDarkTheme()
            val state by model.state.collectAsStateWithLifecycle()
            LaunchedEffect(dark) { enableEdgeToEdge() }
            LaunchedEffect(state.busy) {
                if (state.busy) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
            BenchTheme { BenchApp(state, model) }
        }
        if (savedInstanceState == null) handle(intent)
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); handle(intent) }
    override fun onStart() { super.onStart(); model.refresh(); model.setVisible(true) }
    override fun onStop() { model.setVisible(false); super.onStop() }

    private fun handle(intent: Intent) {
        val run = intent.getStringExtra("run") ?: return
        val mode = intent.getStringExtra("mode")?.let { value ->
            RunMode.entries.find { it.name.equals(value, ignoreCase = true) } ?: return
        } ?: RunMode.FULL
        model.refresh()
        val ids = if (run == "all") Models.all.map(BenchModel::id) else run.split(',').map { it.trim() }
        model.start(ids, intent.getIntExtra("passes", 2), intent.getBooleanExtra("download", false), mode)
    }
}

private enum class Page(val title: String, val icon: IconId) {
    HOME("Home", IconId.Grid), MODELS("Models", IconId.Layers), RESULTS("Results", IconId.Bars)
}

private enum class Overlay { DEVICE, GUIDE, CONFIRM, SHARE, STOP }

internal val RunMode.title get() = when (this) {
    RunMode.QUICK -> "Quick"
    RunMode.CPU -> "CPU"
    RunMode.FULL -> "Full"
}

@Composable
private fun BenchApp(state: UiState, model: BenchViewModel) {
    var page by rememberSaveable { mutableStateOf(Page.HOME) }
    var overlay by rememberSaveable { mutableStateOf<Overlay?>(null) }
    var detail by rememberSaveable { mutableStateOf<String?>(null) }
    var mode by rememberSaveable { mutableStateOf(RunMode.QUICK) }
    val screens = rememberSaveableStateHolder()
    val scores = remember(state.runs, state.lastCompletedAt, state.lastMode) {
        Models.all.mapNotNull { item ->
            state.runs[item.id]?.takeIf { it.isNotEmpty() }?.let {
                Score(item, insightFor(item, it, model.references), state.lastMode[item.id], state.lastCompletedAt[item.id])
            }
        }.sortedByDescending { it.date ?: 0L }
    }
    val score = scores.find { it.model.id == detail }
    val selected = Models.all.filter { it.id in state.selected }
    val downloads = selected.filter { it.id !in state.present }
    val bytes = downloads.sumOf { it.bytes }
    fun start() {
        overlay = null
        model.start(state.selected, download = downloads.isNotEmpty(), mode = mode)
    }
    fun back() {
        when {
            state.busy -> overlay = Overlay.STOP
            detail != null -> detail = null
            else -> page = Page.HOME
        }
    }
    BackHandler(enabled = state.busy || page != Page.HOME || detail != null) { back() }
    LaunchedEffect(state.busy, state.sessionFinished) {
        if (state.busy || state.sessionFinished) {
            detail = null
            overlay = null
            page = if (state.sessionFinished) Page.RESULTS else Page.HOME
        } else if (overlay == Overlay.STOP) overlay = null
        if (state.sessionFinished) {
            screens.removeState(Page.RESULTS.name)
            model.acknowledgeFinish()
        }
    }

    Surface(Modifier.fillMaxSize(), color = colors.background) {
        Column(Modifier.windowInsetsPadding(WindowInsets.safeDrawing)) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                Box(Modifier.widthIn(max = 640.dp).fillMaxSize()) {
                    when {
                        state.busy -> RunScreen(state, ::back)
                        score != null -> Details(score, state.runs.getValue(score.model.id), ::back)
                        else -> screens.SaveableStateProvider(page.name) {
                            when (page) {
                                Page.HOME -> Home(state, scores, selected, bytes, mode, { mode = it },
                                    onDevice = { overlay = Overlay.DEVICE },
                                    onGuide = { overlay = Overlay.GUIDE },
                                    onModels = { page = Page.MODELS },
                                    onResults = { page = Page.RESULTS },
                                    onDetails = { detail = it },
                                    onRun = {
                                        when {
                                            selected.isEmpty() -> page = Page.MODELS
                                            bytes > 0 || mode == RunMode.FULL -> overlay = Overlay.CONFIRM
                                            else -> start()
                                        }
                                    })
                                Page.MODELS -> ModelPicker(state, model::toggle, model::select) { page = Page.HOME }
                                Page.RESULTS -> Results(scores, { detail = it }, { overlay = Overlay.SHARE }) {
                                    page = Page.HOME
                                }
                            }
                        }
                    }
                }
            }
            if (!state.busy && score == null) {
                HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.65f))
                Row(Modifier.widthIn(max = 640.dp).align(Alignment.CenterHorizontally)
                    .fillMaxWidth().selectableGroup().padding(vertical = 3.dp)) {
                    Page.entries.forEach { target ->
                        val active = target == page
                        val tint = if (active) colors.primary else mute
                        Column(Modifier.weight(1f).clip(Soft).selectable(active, role = Role.Tab, onClick = { page = target })
                            .padding(vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Glyph(target.icon, tint, 23.dp)
                            Text(target.title, color = tint, fontSize = 12.sp, lineHeight = 18.sp,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium)
                        }
                    }
                }
            }
        }
    }

    when (overlay) {
        Overlay.DEVICE -> Sheet("This device", { overlay = null }) {
            LineTitle(Device.name.replaceFirstChar { it.uppercase() }, "Android ${Build.VERSION.RELEASE}  ·  ${Device.chip}")
            Fact("CPU cores", "${Device.cores.size}")
            Fact("Dot product", support(Variant.DOTPROD))
            Fact("Matrix multiply", support(Variant.I8MM))
            Fact("Models on device", "${state.present.size} of ${Models.all.size}")
            Body("Bench uses bundled English speech clips and English/Arabic translation sentences. All measurements run on this device.")
            if (Device.emulator) Body("Emulated times do not reflect phone performance.")
        }
        Overlay.GUIDE -> Sheet("Choose a test", { overlay = null }) {
            for (item in RunMode.entries) {
                ActionLine(item.title, item.description(), if (item == mode) IconId.Check else IconId.Next) {
                    mode = item
                    overlay = null
                }
            }
            Body("Each setup runs twice, in reverse order on the second pass. Engines that select CPU instructions automatically compare thread counts. Vosk has one setting. Each completed model replaces its previous result.")
        }
        Overlay.CONFIRM -> AlertDialog(onDismissRequest = { overlay = null },
            title = { Headline(if (bytes > 0) "Download and run?" else "Include GPU tests?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (bytes > 0) {
                        val hosts = downloads.flatMap { it.files }.map { java.net.URI(it.url).host }.distinct()
                        Text("Up to ${ModelStore.size(bytes)} from ${hosts.joinToString()} for " +
                            downloads.joinToString { it.shortLabel } + ". Use Wi-Fi for large models.")
                    }
                    if (mode == RunMode.FULL) Text("Full tests include supported GPU options. Some GPU drivers can crash or return empty text.")
                    Text("Each completed model replaces its last saved result.")
                }
            }, confirmButton = { TextButton(onClick = ::start) { Text(if (bytes > 0) "Download and run" else "Run full test") } },
            dismissButton = { TextButton(onClick = { overlay = null }) { Text("Cancel") } })
        Overlay.STOP -> if (state.busy) AlertDialog(onDismissRequest = { overlay = null },
            title = { Headline("Stop this test?") },
            text = { Text("Completed models are saved. The unfinished model keeps its previous result.") },
            confirmButton = { TextButton(onClick = { overlay = null; model.stop() }) { Text("Stop test", color = colors.error) } },
            dismissButton = { TextButton(onClick = { overlay = null }) { Text("Keep running") } })
        Overlay.SHARE, null -> Unit
    }
    ExportResults(overlay == Overlay.SHARE, scores, model) { overlay = null }
    state.message?.let { problem ->
        AlertDialog(onDismissRequest = model::dismiss, title = { Headline("Couldn’t finish") },
            text = { Text(problem) }, confirmButton = { TextButton(onClick = model::dismiss) { Text("OK") } })
    }
}

private fun support(v: Variant) = if (Device.features.containsAll(v.features)) "Supported" else "Not detected"

@Composable
private fun ExportResults(open: Boolean, scores: List<Score>, model: BenchViewModel, dismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) scope.launch {
            val report = model.export()
            val message = try {
                withContext(Dispatchers.IO) {
                    checkNotNull(context.contentResolver.openOutputStream(uri)).bufferedWriter().use { it.write(report) }
                }
                "Report saved"
            } catch (e: Exception) {
                "Couldn’t save report. ${e.message.orEmpty()}"
            }
            Toast.makeText(context, message, Toast.LENGTH_LONG).show()
        }
    }
    if (open) Sheet("Export results", dismiss) {
        ActionLine("Share a summary", "Device, timings and output quality", IconId.Share) {
            dismiss()
            val share = Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_SUBJECT, "Hearth Bench, ${Device.name}")
                .putExtra(Intent.EXTRA_TEXT, summary(scores))
            context.startActivity(Intent.createChooser(share, null))
        }
        ActionLine("Save full report", "JSON with all passes, outputs and errors", IconId.Download) {
            dismiss()
            save.launch("hearth-bench.json")
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Sheet(title: String, dismiss: () -> Unit, body: @Composable ColumnScope.() -> Unit) {
    ModalBottomSheet(onDismissRequest = dismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = colors.surfaceContainerLow) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 22.dp, end = 22.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Headline(title)
            body()
        }
    }
}

@Composable
internal fun Body(text: String, modifier: Modifier = Modifier, color: Color = mute) {
    Text(text, modifier, color, fontSize = 14.sp, lineHeight = 20.sp)
}

@Composable
internal fun Fact(title: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Body(title, Modifier.weight(1f))
        Text(value, fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
internal fun ActionLine(title: String, sub: String, icon: IconId, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(Soft).background(tile).clickable(onClick = onClick).padding(16.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        LineTitle(title, sub, Modifier.weight(1f))
        Glyph(icon, colors.primary)
    }
}
