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
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign

private enum class Filter(val label: String) {
    ALL("All"), LOCAL("On device"), TSTT("tstt"), SPEECH("Speech"), TRANSLATION("Translation")
}

@Composable
internal fun ModelPicker(state: UiState, toggle: (String) -> Unit, select: (Set<String>) -> Unit, done: () -> Unit) {
    var search by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf(Filter.ALL) }
    val focus = LocalFocusManager.current
    val listed = Models.all.filter {
        (it.label.contains(search.trim(), ignoreCase = true) || it.id.contains(search.trim(), ignoreCase = true)) &&
            when (filter) {
                Filter.ALL -> true
                Filter.LOCAL -> it.id in state.present
                Filter.TSTT -> it.tstt
                Filter.SPEECH -> it.speech
                Filter.TRANSLATION -> !it.speech
            }
    }.sortedByDescending { it.id in state.present }
    val list = rememberLazyListState()
    val onlyLocal = state.selected == state.present && state.selected.isNotEmpty()
    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 62.dp), verticalAlignment = Alignment.CenterVertically) {
            Headline("Models", Modifier.weight(1f))
            if (state.present.isNotEmpty() && !onlyLocal) {
                TextButton(onClick = { select(state.present) }) { Text("Use installed") }
            } else if (state.selected.isNotEmpty()) {
                TextButton(onClick = { select(emptySet()) }) { Text("Clear selection") }
            }
        }
        LazyColumn(Modifier.weight(1f), state = list, verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(bottom = 12.dp)) {
            item(key = "search") {
                TextField(value = search, onValueChange = { search = it }, singleLine = true, shape = Soft,
                    modifier = Modifier.fillMaxWidth(), placeholder = { Text("Search ${Models.all.size} models") },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
                    leadingIcon = { Glyph(IconId.Search, mute) },
                    trailingIcon = {
                        if (search.isNotEmpty()) CircleAction(IconId.Close, "Clear search") { search = "" }
                    },
                    colors = TextFieldDefaults.colors(focusedContainerColor = tile, unfocusedContainerColor = tile,
                        focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent))
            }
            item(key = "filters") {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    Filter.entries.forEach { option ->
                        val active = option == filter
                        FilterChip(active, { filter = option; focus.clearFocus() }, { Text(option.label, fontSize = 13.sp) },
                            shape = CircleShape, border = null, colors = FilterChipDefaults.filterChipColors(
                                containerColor = tile, labelColor = mute, selectedContainerColor = colors.primary.copy(alpha = .15f),
                                selectedLabelColor = colors.primary))
                    }
                }
            }
            if (filter == Filter.TSTT) item(key = "tsttHelp") {
                Body("Test CPU thread counts on the same English recordings. Each speedup compares settings for one model file.")
            }
            if (listed.isEmpty()) item {
                Column(Modifier.fillMaxWidth().padding(vertical = 18.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Body(if (filter == Filter.LOCAL && state.present.isEmpty()) "No models installed yet." else "No models match your search.")
                    TextButton(onClick = { filter = Filter.ALL; search = ""; focus.clearFocus() }) { Text("Show all models") }
                }
            }
            items(listed, key = { it.id }) { model ->
                val checked = model.id in state.selected
                val installed = model.id in state.present
                Row(Modifier.fillMaxWidth().clip(Soft).background(if (checked) high else tile)
                    .toggleable(checked, role = Role.Checkbox) { toggle(model.id); focus.clearFocus() }
                    .padding(horizontal = 13.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    ModelMark(model, 38)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(model.label, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, lineHeight = 20.sp)
                        Text(if (installed) "On device  ·  ${ModelStore.size(model.bytes)}" else "Download  ·  ${ModelStore.size(model.bytes)}",
                            color = if (installed) mint else mute, fontSize = 13.sp, lineHeight = 18.sp)
                    }
                    Checkbox(checked, onCheckedChange = null, colors = CheckboxDefaults.colors(
                        checkedColor = Peach, checkmarkColor = Ink, uncheckedColor = mute))
                }
            }
        }
        Spacer(Modifier.height(9.dp))
        val count = state.selected.size
        PrimaryAction(if (count == 0) "Select a model" else "Use ${modelCount(count)}", IconId.Check, count > 0, done)
        Spacer(Modifier.height(11.dp))
    }
}

@Composable
internal fun RunScreen(state: UiState, stop: () -> Unit) {
    val item = Models.all.find { it.id == state.activeModelId }
    val download = state.downloading.values.firstOrNull()
    val stopping = state.activity == "Stopping"
    val fraction = download ?: (state.step.toFloat() / state.steps.coerceAtLeast(1))
    val status = when {
        stopping -> "Stopping"
        state.paused -> "Paused"
        state.cooling -> "Cooling down"
        download != null -> "Downloading"
        state.activeConfig != null -> "Testing"
        else -> "Preparing"
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 26.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(18.dp)) {
        Headline("Benchmark in progress")
        Box(Modifier.size(186.dp), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxSize(), color = mint,
                strokeWidth = 9.dp, trackColor = high)
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Glyph(when {
                    state.cooling -> IconId.Snow
                    download != null -> IconId.Download
                    else -> IconId.Brand
                }, colors.primary, 26.dp)
                Text("${(fraction * 100).toInt()}%", fontSize = 34.sp, lineHeight = 46.sp, fontWeight = FontWeight.Bold)
                Body(status)
            }
        }
        Column(Modifier.fillMaxWidth().clip(Panel).background(tile).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (item != null) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    ModelMark(item)
                    LineTitle(item.shortLabel, state.activeConfig?.describe() ?: status, Modifier.weight(1f))
                }
            }
            if (state.pass > 0) Fact("Pass", "${state.pass} of ${state.passes}")
            Fact("Test steps", "${state.step} of ${state.steps}")
            val failed = state.sessionRuns.values.sumOf { runs -> runs.count { it.error != null } }
            if (failed > 0) Fact("Failed settings", failed.toString())
        }
        Text(when {
            stopping -> "Finishing the current step…"
            state.cooling -> "The phone is warm. Testing resumes automatically when it cools."
            download != null -> "Bench checks each model before testing."
            else -> "Keep Bench open. Leaving the app pauses the test and repeats the interrupted step."
        }, color = mute, textAlign = TextAlign.Center, fontSize = 15.sp, lineHeight = 21.sp)
        OutlinedButton(onClick = stop, enabled = !stopping, modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp),
            shape = Soft) {
            Glyph(IconId.Stop, size = 17.dp)
            Spacer(Modifier.width(10.dp))
            Text("Stop test")
        }
    }
}
