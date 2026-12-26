package com.sal7one.hearth.bench

import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.coroutineContext

/** A single large decode can heat the device before the next between-run check. */
internal suspend fun <T> monitorTemperature(
    thermal: () -> Int,
    intervalMs: Long = 5_000,
    measure: suspend () -> T,
): T = coroutineScope {
    val monitor = launch {
        while (true) {
            delay(intervalMs)
            check(thermal() < 3) { "Stopped because the phone is too warm. Let it cool before retrying." }
        }
    }
    try {
        measure()
    } finally {
        monitor.cancel()
    }
}

data class UiState(
    val selected: Set<String> = emptySet(), val present: Set<String> = emptySet(), val downloading: Map<String, Float> = emptyMap(),
    val runs: Map<String, List<Run>> = emptyMap(), val activity: String? = null, val step: Int = 0, val steps: Int = 0, val message: String? = null,
    val busy: Boolean = false, val activeModelId: String? = null, val activeConfig: Config? = null,
    val pass: Int = 0, val passes: Int = 2, val cooling: Boolean = false, val paused: Boolean = false,
    val lastCompletedAt: Map<String, Long> = emptyMap(), val lastMode: Map<String, RunMode> = emptyMap(),
    val sessionRuns: Map<String, List<Run>> = emptyMap(), val sessionFinished: Boolean = false,
)

class BenchViewModel(private val app: Application) : AndroidViewModel(app) {
    private val external = app.getExternalFilesDir(null) ?: app.filesDir
    private val store = ModelStore(File(external, "models").apply { mkdirs() }, File(app.filesDir, "expanded"))
    private val results = File(external, "results.json")
    private var readError: String? = null
    private var saved = try {
        if (results.exists()) SavedBenchmarks.parse(results.readText()) else SavedBenchmarks()
    } catch (e: Exception) {
        readError = "Could not read results.json. Your saved file is unchanged. ${e.message.orEmpty()}"
        SavedBenchmarks()
    }
    private val mutable = MutableStateFlow(UiState(
        runs = saved.runs, lastCompletedAt = saved.completedAt, lastMode = saved.modes, message = readError,
    ))
    val state = mutable.asStateFlow()
    private val visible = MutableStateFlow(false)
    private var timesHidden = 0
    private var job: Job? = null
    val references = Material.references(app)

    init {
        refresh()
        // Keep a fresh launch short even on a lab phone holding the whole catalog.
        val preferred = Models.all.firstOrNull { it.id in state.value.present } ?: Models.all.first()
        select(setOf(preferred.id))
        // The USB helper reads the same catalog as the app, including generated filenames.
        viewModelScope.launch(Dispatchers.IO) {
            try {
                File(external, "catalog.json").replaceReport(benchmarkCatalog())
            } catch (e: java.io.IOException) {
                Log.w("HearthBench", "Could not write the USB model catalog", e)
            }
        }
    }

    /** Repeat an interrupted measurement, since an app in the background may have fewer cores. */
    fun setVisible(value: Boolean) {
        visible.value = value
        if (!value) timesHidden++
        mutable.update { it.copy(paused = it.busy && !value) }
    }

    fun refresh() = mutable.update { it.copy(present = Models.all.filter(store::present).map(BenchModel::id).toSet()) }
    fun select(ids: Set<String>) {
        if (!state.value.busy) mutable.update { it.copy(selected = ids.intersect(Models.all.map(BenchModel::id))) }
    }
    fun toggle(id: String) {
        val current = state.value.selected
        select(if (id in current) current - id else current + id)
    }
    fun stop() {
        val running = job?.takeIf { it.isActive } ?: return
        mutable.update { it.copy(activity = "Stopping") }
        running.cancel()
    }
    fun dismiss() = mutable.update { it.copy(message = null) }
    fun acknowledgeFinish() = mutable.update { it.copy(sessionFinished = false) }
    fun export(): String = saved.json(Device.json())

    /** The UI chooses a mode explicitly. Old automation keeps the complete plan. */
    fun start(ids: Collection<String>, passes: Int = 2, download: Boolean = true, mode: RunMode = RunMode.FULL) {
        if (state.value.busy || job?.isCompleted == false) return
        val count = passes.coerceIn(1, 5)
        val models = Models.all.filter { it.id in ids && (download || store.present(it)) }
        val plans = models.associate { it.id to it.planFor(mode, Device.features) }
        mutable.update { it.copy(
            busy = true, activity = "Preparing", message = null, paused = !visible.value, sessionFinished = false,
            sessionRuns = emptyMap(), step = 0, steps = plans.values.sumOf { plan -> plan.size } * count, passes = count,
        ) }
        job = viewModelScope.launch {
            var outcome = "Finished"
            var finished = false
            try {
                readError?.let { error(it) } // Never overwrite a file we could not read.
                check(models.isNotEmpty()) { "Choose at least one available model." }
                val material = withContext(Dispatchers.IO) { Material(app) }
                val runner = Runner(app, store, material)
                for (model in models) {
                    coroutineContext.ensureActive()
                    val plan = plans.getValue(model.id)
                    prepare(model, download)
                    measure(model, runner, plan, count)
                    commitModel(model, mode, plan, count)
                }
                finished = true
            } catch (e: CancellationException) {
                outcome = "Stopped"
                throw e
            } catch (e: Exception) {
                outcome = e.message ?: e.toString()
                mutable.update { it.copy(message = outcome) }
            } finally {
                refresh()
                mutable.update { it.copy(
                    busy = false, activity = null, activeModelId = null, activeConfig = null, pass = 0,
                    cooling = false, paused = false, downloading = emptyMap(), sessionFinished = finished,
                    sessionRuns = emptyMap(),
                ) }
                Log.i("HearthBench", "DONE $outcome")
            }
        }
    }

    private suspend fun prepare(model: BenchModel, download: Boolean) {
        val missing = !store.present(model)
        mutable.update { it.copy(
            activeModelId = model.id, activeConfig = null, pass = 0,
            activity = if (missing) "Downloading ${model.label}" else "Checking ${model.label}",
        ) }
        if (missing) {
            check(download) { "${model.label} is not on this phone." }
            mutable.update { it.copy(downloading = mapOf(model.id to 0f)) }
            store.download(model) { done ->
                mutable.update { it.copy(downloading = mapOf(model.id to (done.toFloat() / model.bytes).coerceIn(0f, 1f))) }
            }
            mutable.update { it.copy(downloading = emptyMap(), activity = "Checking ${model.label}") }
            refresh()
        }
        store.prepare(model)
    }

    private suspend fun measure(model: BenchModel, runner: Runner, plan: List<Config>, passes: Int) {
        val failed = mutableSetOf<Config>()
        repeat(passes) { pass ->
            for (config in if (pass % 2 == 0) plan else plan.asReversed()) {
                coroutineContext.ensureActive()
                if (config !in failed) {
                    mutable.update { it.copy(activeConfig = config, pass = pass + 1) }
                    val run = foregroundRun(model, runner, config)
                    if (run.error != null) failed += config
                    Log.i("HearthBench", "${model.id} ${config.id} ${run.error ?: run.milliseconds}")
                    // The rest of this plan cannot yield a comparison without its reference.
                    if (config == plan.first() && run.error != null) error("${model.label} · ${run.error}")
                    mutable.update { state ->
                        val runs = state.sessionRuns[model.id].orEmpty() + run
                        state.copy(sessionRuns = state.sessionRuns + (model.id to runs))
                    }
                }
                // A failed configuration is skipped on the reverse pass, but still consumes its planned slot.
                mutable.update { it.copy(step = it.step + 1) }
            }
        }
    }

    private suspend fun foregroundRun(model: BenchModel, runner: Runner, config: Config): Run {
        while (true) {
            visible.first { it }
            var waits = 0
            while (runner.thermal() >= 2) {
                check(waits++ < 36) { "The phone is still too warm. Let it cool before trying again." }
                mutable.update { it.copy(cooling = true, activity = "Waiting for the phone to cool") }
                delay(5_000)
                visible.first { it }
            }
            val hidden = timesHidden
            mutable.update { it.copy(cooling = false, activity = "${model.label} · ${config.label}") }
            val measured = monitorTemperature(runner::thermal) { runner.run(model, config, 1) }
            if (visible.value && hidden == timesHidden) return measured
        }
    }

    private suspend fun commitModel(model: BenchModel, mode: RunMode, plan: List<Config>, passes: Int) {
        coroutineContext.ensureActive()
        val updated = saved.completed(model.id, mode, plan, passes, state.value.sessionRuns.getValue(model.id), System.currentTimeMillis())
        // Publish only whole models. If Stop arrives during this brief file replacement, finish the save.
        withContext(NonCancellable) {
            withContext(Dispatchers.IO) { results.replaceReport(updated.json(Device.json())) }
            saved = updated
            mutable.update { it.copy(runs = updated.runs, lastCompletedAt = updated.completedAt, lastMode = updated.modes) }
        }
        coroutineContext.ensureActive()
    }
}
