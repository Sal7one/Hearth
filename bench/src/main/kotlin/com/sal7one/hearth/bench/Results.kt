package com.sal7one.hearth.bench

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import java.text.DateFormat
import java.util.Date

internal data class Score(val model: BenchModel, val insight: Insight, val mode: RunMode?, val date: Long?) {
    val pick = insight.recommended ?: insight.fastest
    val hasGain = (insight.recommended?.speedUp ?: 0.0) > 1.0
    val badge = when {
        hasGain -> speed(checkNotNull(pick?.speedUp))
        insight.recommended != null -> "Standard"
        insight.fastest != null -> "Review"
        insight.baseline?.totalMs != null -> "Timed"
        else -> "Incomplete"
    }
    val metadata get() = listOfNotNull(mode?.title,
        if (insight.passCount == 1) "1 pass" else "${insight.passCount} passes",
        date?.let { DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(it)) }
    ).joinToString("  ·  ")
}

internal fun Config.describe() = title() + (threads?.takeUnless { variant.gpu }?.let { " · $it threads" } ?: "")

private fun languageName(code: String) = when (code) {
    "en" -> "English"
    "ar" -> "Arabic"
    "es" -> "Spanish"
    else -> code
}

private fun quality(candidate: Row, standard: Row?): String {
    val words = candidate.wordErrors?.let { error ->
        if (standard?.wordErrors == null || standard.wordErrors == error) "${percent(error)} word error rate"
        else "Word error rate ${percent(standard.wordErrors)} → ${percent(error)}"
    }
    val matches = when {
        !candidate.steady -> "Output varied across passes"
        standard?.totalMs == null -> "No reference output"
        candidate.sameTexts == candidate.items -> "All ${candidate.items} texts match"
        else -> "${candidate.sameTexts}/${candidate.items} texts match"
    }
    return listOfNotNull(words, matches).joinToString("  ·  ")
}

internal fun summary(scores: List<Score>) = buildString {
    appendLine("Hearth Bench · ${Device.name} · ${Device.chip}")
    scores.forEach { score ->
        appendLine()
        appendLine("${score.model.label} · ${score.metadata}")
        val pick = score.pick
        val base = score.insight.baseline
        if (pick?.totalMs != null && base?.totalMs != null && pick.speedUp != null) {
            appendLine("${if (score.insight.recommended == null) "Fastest, check quality" else "Recommended"} · ${pick.config.describe()}")
            appendLine("${seconds(base.totalMs)} → ${seconds(pick.totalMs)} · ${speed(pick.speedUp)}")
            appendLine(quality(pick, base))
        } else appendLine("No repeatable comparison")
        if (score.insight.failureCount > 0) appendLine("Failed settings · ${score.insight.failureCount}")
    }
}

@Composable
internal fun Results(scores: List<Score>, open: (String) -> Unit, share: () -> Unit, home: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 70.dp), verticalAlignment = Alignment.CenterVertically) {
            Headline("Results", Modifier.weight(1f))
            if (scores.isNotEmpty()) CircleAction(IconId.Share, "Export results", onClick = share)
        }
        if (scores.isEmpty()) {
            Column(Modifier.fillMaxWidth().clip(Panel).background(tile).padding(22.dp),
                verticalArrangement = Arrangement.spacedBy(15.dp)) {
                Symbol(IconId.Bars, mint)
                Headline("No results yet")
                Body("Run a test to compare processing time and check the output for each model.")
                PrimaryAction("Set up a test", IconId.Go, onClick = home)
            }
        } else LazyColumn(verticalArrangement = Arrangement.spacedBy(14.dp), contentPadding = PaddingValues(bottom = 20.dp)) {
            item { Body("Latest test per model. Each speedup compares settings within one engine and model export.") }
            items(scores, key = { it.model.id }) { score ->
                Comparison(score) { open(score.model.id) }
            }
            item { Body("A recommendation needs two comparable passes, stable output and no increase in word errors. For translation, the text must match exactly.") }
        }
    }
}

@Composable
private fun Comparison(score: Score, open: (() -> Unit)? = null) {
    val data = score.insight
    val base = data.baseline
    val pick = score.pick
    val interactive = if (open == null) Modifier else Modifier.clickable(role = Role.Button, onClick = open)
    Column(Modifier.fillMaxWidth().clip(Panel).background(tile).then(interactive).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(11.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            ModelMark(score.model, 38)
            LineTitle(if (open == null) score.model.label else score.model.shortLabel, score.metadata, Modifier.weight(1f))
            if (open != null) Glyph(IconId.Next, mute, 18.dp)
        }
        if (pick?.totalMs != null && base?.totalMs != null) {
            val winner = when {
                data.recommended == null -> "Fastest · check output"
                pick == base -> "Standard is the best match"
                else -> "Recommended"
            }
            val max = maxOf(pick.totalMs, base.totalMs)
            if (pick != base) TimeBar("Standard", base.totalMs, max, colors.secondary)
            TimeBar(winner, pick.totalMs, max, if (data.recommended != null) mint else colors.primary)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (pick != base) {
                    val tint = if (data.recommended != null) mint else colors.primary
                    Text(speed(checkNotNull(pick.speedUp)), Modifier.background(tint.copy(alpha = .13f), CircleShape)
                        .padding(horizontal = 10.dp, vertical = 5.dp), color = tint, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                }
                Text(pick.config.describe(), Modifier.weight(1f), fontSize = 14.sp, lineHeight = 19.sp, fontWeight = FontWeight.Medium)
            }
            Body(quality(pick, base))
            if (data.fastest != null && data.recommended != null && data.fastest != pick) {
                Body("A faster setting changed the output or increased word errors.", color = colors.primary)
            }
        } else {
            if (base?.totalMs != null) {
                TimeBar("Standard", base.totalMs, base.totalMs, colors.secondary)
                base.wordErrors?.let { Body("${percent(it)} word error rate") }
            }
            Body(when {
                data.passCount < 2 -> "One pass recorded. Run two passes for a speed comparison."
                data.rows.size == 1 && base?.totalMs != null -> "This engine has one setting on this device."
                else -> "No comparable pair of settings finished."
            })
        }
        if (data.failureCount > 0) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                Glyph(IconId.Alert, colors.primary, 16.dp)
                Text(if (data.failureCount == 1) "1 setting failed" else "${data.failureCount} settings failed",
                    color = colors.primary, fontSize = 13.sp, lineHeight = 18.sp)
            }
        }
    }
}

@Composable
private fun TimeBar(label: String, ms: Double, max: Double, color: Color) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Fact(label, seconds(ms))
        Box(Modifier.fillMaxWidth().height(8.dp).background(high, CircleShape)) {
            Box(Modifier.fillMaxWidth((ms / max).toFloat().coerceIn(0f, 1f)).fillMaxHeight().background(color, CircleShape))
        }
    }
}

@Composable
internal fun Details(score: Score, runs: List<Run>, back: () -> Unit) {
    val data = score.insight
    val rows = remember(data) { data.rows.sortedBy { it.totalMs ?: Double.POSITIVE_INFINITY } }
    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 68.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            CircleAction(IconId.Back, "Back", onClick = back)
            Headline("Test details")
        }
        LazyColumn(contentPadding = PaddingValues(bottom = 22.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item { Comparison(score) }
            item {
                Headline("All settings", Modifier.padding(top = 10.dp))
                Body("Fastest first. Tap a setting for memory use and repeatability.", Modifier.padding(vertical = 5.dp))
                if (data.maxThermal >= 2) Body("The phone heated up during this test. Timings may vary.", color = colors.primary)
            }
            items(rows, key = { it.config.id }) { row -> Setting(row, data, runs) }
            item {
                Body(if (score.model.speech)
                    "Word error rate counts missed, extra and substituted words against the reference. Lower is better. Exact matches also count punctuation and case."
                    else "Each setting translates four bundled ${languageName(score.model.language)} sentences into ${languageName(score.model.targetLanguage ?: "ar")}. Text agreement with the standard build does not measure translation accuracy.",
                    Modifier.padding(top = 6.dp))
            }
        }
    }
}

@Composable
private fun Setting(row: Row, data: Insight, runs: List<Run>) {
    var expanded by rememberSaveable(row.config.id) { mutableStateOf(false) }
    val status = when {
        row.error != null -> "Failed"
        row == data.baseline -> "Standard"
        row == data.recommended -> "Recommended"
        row == data.fastest -> "Fastest"
        row.speedUp != null -> speed(row.speedUp)
        else -> "Time only"
    }
    val tint = when {
        row.error != null -> colors.error
        row == data.recommended -> mint
        else -> mute
    }
    Column(Modifier.fillMaxWidth().clip(Soft).background(tile).clickable(role = Role.Button) { expanded = !expanded }
        .semantics { stateDescription = if (expanded) "Expanded" else "Collapsed" }.padding(15.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            Column(Modifier.weight(1f)) {
                Text(row.config.describe(), fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold)
                Text(status, color = tint, fontSize = 13.sp, lineHeight = 19.sp)
            }
            row.totalMs?.let { Text(seconds(it), fontWeight = FontWeight.SemiBold, fontSize = 15.sp) }
            Glyph(if (expanded) IconId.Close else IconId.Next, mute, 16.dp)
        }
        if (expanded) {
            HorizontalDivider(color = colors.outlineVariant)
            if (row.error != null) Body(row.error, color = colors.error)
            else {
                Body(quality(row, data.baseline))
                if (row.slowest != null && row.fastest != null && row != data.baseline)
                    Fact("Speed by pass", "${speed(row.slowest)} – ${speed(row.fastest)}")
                Fact("Peak memory", memory(row.peakMemoryKb))
                runs.firstOrNull { it.config == row.config }?.info?.takeIf { it.isNotBlank() }?.let {
                    Text("Engine reported", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    Body(it)
                }
                if (row.sameTexts < row.items && data.baseline?.totalMs != null) {
                    val standard = runs.first { it.config == data.baseline.config }.texts
                    val output = runs.first { it.config == row.config }.texts
                    standard.zip(output).forEachIndexed { index, (original, test) ->
                        if (original != test) {
                            HorizontalDivider(color = colors.outlineVariant)
                            val change = if (Report.words(original) == Report.words(test))
                                "Case, punctuation or spacing" else "Different words"
                            Text("Item ${index + 1}  ·  $change", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                            Body("Standard", color = colors.secondary)
                            Body(original, color = colors.onSurface)
                            Body("This setting", color = mint)
                            Body(test, color = colors.onSurface)
                        }
                    }
                }
            }
            Body(row.config.id)
        }
    }
}
