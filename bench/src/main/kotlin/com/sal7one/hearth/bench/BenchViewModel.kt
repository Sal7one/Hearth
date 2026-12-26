package com.sal7one.hearth.bench

import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class UiState(
    val selected: Set<String> = emptySet(), val present: Set<String> = emptySet(), val downloading: Map<String, Float> = emptyMap(),
    val runs: Map<String, List<Run>> = emptyMap(), val activity: String? = null, val step: Int = 0, val steps: Int = 0, val message: String? = null,
)

class BenchViewModel(private val app: Application) : AndroidViewModel(app) {
    private val external = checkNotNull(app.getExternalFilesDir(null)) { "The phone's shared storage is not available" }
    private val store = ModelStore(File(external, "models").apply { mkdirs() })
    private val results = File(external, "results.json")
    private val mutable = MutableStateFlow(UiState(runs = load()))
    val state = mutable.asStateFlow()
    /** A measurement taken while another app is in front runs on fewer cores, so it is repeated. */
    private val visible = MutableStateFlow(false)
    private var timesHidden = 0
    fun setVisible(value: Boolean) { visible.value = value; if (!value) timesHidden++ }
    private var job: Job? = null
    val references = Material.references(app)
    init { refresh(); mutable.update { it.copy(selected = it.present) } }

    fun refresh() = mutable.update { it.copy(present = Models.all.filter(store::present).map(BenchModel::id).toSet()) }
    fun toggle(id: String) = mutable.update { it.copy(selected = if (id in it.selected) it.selected - id else it.selected + id) }
    fun stop() { job?.cancel() }
    fun dismiss() = mutable.update { it.copy(message = null) }

    /** Downloads what is missing, then measures. [ids] come from the screen or from adb. */
    fun start(ids: Collection<String>, passes: Int = 2, download: Boolean = true) {
        if (job?.isActive == true) return
        val models = Models.all.filter { it.id in ids }
        job = viewModelScope.launch {
            var outcome = "Finished"
            try {
                if (download) for (model in models.filterNot(store::present)) {
                    mutable.update { it.copy(activity = "Downloading ${model.label}") }
                    store.download(model) { done -> mutable.update { it.copy(downloading = it.downloading + (model.id to done.toFloat() / model.bytes)) } }
                    mutable.update { it.copy(downloading = it.downloading - model.id) }
                    refresh()
                }
                val material = withContext(Dispatchers.IO) { Material(app) }
                val runner = Runner(app, store, material)
                val ready = models.filter(store::present)
                check(ready.isNotEmpty()) { "Choose at least one downloaded model" }
                val steps = ready.sumOf { it.plan(Device.features).size } * passes
                mutable.update { it.copy(steps = steps, step = 0) }
                for (model in ready) {
                    mutable.update { it.copy(activity = "Checking ${model.label}", runs = it.runs - model.id) }
                    model.files.forEach { store.verify(it) }
                    measure(model, runner, passes)
                }
            } catch (e: CancellationException) { outcome = "Stopped"; throw e
            } catch (e: Exception) { outcome = e.message ?: e.toString(); mutable.update { it.copy(message = outcome) }
            } finally {
                mutable.update { it.copy(activity = null, downloading = emptyMap()) }
                Log.i("HearthBench", "DONE $outcome") // The computer-side script waits for this line.
            }
        }
    }

    private suspend fun measure(model: BenchModel, runner: Runner, passes: Int) {
        val plan = model.plan(Device.features)
        val failed = mutableSetOf<Config>()
        repeat(passes) { pass ->
            // Reversing the order gives every build the cool and the warm end once.
            for (config in if (pass % 2 == 0) plan else plan.asReversed()) {
                if (config !in failed) {
                    var run: Run
                    var hidden: Int
                    do {
                        visible.first { it }
                        cool(model, runner)
                        hidden = timesHidden
                        mutable.update { it.copy(activity = "${model.label}: ${config.label}") }
                        run = runner.run(model, config, ROUNDS)
                    } while (!visible.value || hidden != timesHidden)
                    if (run.error != null) failed += config
                    Log.i("HearthBench", "${model.id} ${config.id} ${run.error ?: run.milliseconds}")
                    mutable.update { it.copy(runs = it.runs + (model.id to it.runs[model.id].orEmpty() + run)) }
                    save()
                }
                mutable.update { it.copy(step = it.step + 1) }
            }
        }
    }
    private suspend fun cool(model: BenchModel, runner: Runner) {
        repeat(36) {
            if (runner.thermal() < 2) return // Android's "moderate": the phone has begun to slow itself down.
            mutable.update { it.copy(activity = "${model.label}: waiting for the phone to cool") }
            delay(5_000)
        }
    }

    fun export(): String = JSONObject().put("schema", 1).put("device", Device.json()).put("models", JSONObject().apply {
        state.value.runs.forEach { (id, runs) -> put(id, JSONArray(runs.map(Run::json))) }
    }).toString(1)
    private suspend fun save() = withContext(Dispatchers.IO) { results.writeText(export()) }
    private fun load(): Map<String, List<Run>> = runCatching {
        val models = JSONObject(results.readText()).getJSONObject("models")
        models.keys().asSequence().associateWith { id -> models.getJSONArray(id).let { a -> List(a.length()) { Run.parse(a.getJSONObject(it)) } } }
    }.getOrDefault(emptyMap())
    private companion object { const val ROUNDS = 1 }
}
