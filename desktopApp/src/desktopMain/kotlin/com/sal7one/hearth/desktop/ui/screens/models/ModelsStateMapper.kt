package com.sal7one.hearth.desktop.ui.screens.models

import com.sal7one.hearth.core.PipelineConfig
import com.sal7one.hearth.core.EngineDescriptor
import com.sal7one.hearth.core.EngineSelection
import com.sal7one.hearth.core.PipelineStage
import com.sal7one.hearth.core.models.ModelPerformanceCatalog
import com.sal7one.hearth.core.models.ModelMeasurement
import com.sal7one.hearth.core.models.PerformancePlatform
import com.sal7one.hearth.desktop.ModelTransfer
import com.sal7one.hearth.desktop.data.DesktopModelCard
import com.sal7one.hearth.desktop.data.DesktopModelStatus
import com.sal7one.hearth.desktop.selection
import com.sal7one.hearth.desktop.ui.language.languageLabel as sourceLabel
import java.util.Locale

/** Keep reference results available across hosts. Each row names its actual test machine. */
private val measurementPlatforms = if (System.getProperty("os.name").startsWith("Windows", ignoreCase = true))
    listOf(PerformancePlatform.WINDOWS, PerformancePlatform.MACOS)
else listOf(PerformancePlatform.MACOS, PerformancePlatform.WINDOWS)

internal fun desktopMeasurements(modelId: String): List<ModelMeasurement> =
    measurementPlatforms.flatMap { ModelPerformanceCatalog.forModel(modelId, it) }

/**
 * Builds the library view from the real catalog and installation map. Nothing is
 * assumed: a card is "installed" only when the library verification says so, and a
 * card is "in use" only when the saved configuration points at it.
 */
internal fun modelsState(
    catalog: List<DesktopModelCard>,
    installations: Map<String, DesktopModelStatus>,
    config: PipelineConfig,
    transfers: Collection<ModelTransfer>,
    filter: ModelsFilter,
    freeBytes: Long,
    verifiedImports: Map<String, EngineSelection> = emptyMap(),
    issues: Map<String, String> = emptyMap(),
    engines: List<EngineDescriptor> = emptyList(),
): ModelsState {
    val verified = installations.toMutableMap()
    verifiedImports.forEach { (id, route) ->
        if (catalog.any { it.id == id && it.engineId == route.engineId } && route.modelPath.isNotBlank()) {
            verified[id] = DesktopModelStatus(true, java.nio.file.Path.of(route.modelPath))
        }
    }
    issues.forEach { (id, issue) -> verified[id] = (verified[id] ?: DesktopModelStatus(false, null)).copy(issue = issue) }
    val rows = catalog.map { card -> modelRow(card, verified[card.id], config).copy(
        activity = transfers.firstOrNull { it.id == card.id }?.label,
        gpuLabel = modelGpuLabel(desktopModelGpuPaths(card), availableModelGpuPaths(card, engines))) }
    val cardsById = catalog.associateBy { it.id }

    val filtered = rows.filter { row ->
        val card = cardsById.getValue(row.id)
        val matchesQuery = filter.query.isBlank() || listOf(card.name, card.family, card.stage?.name ?: "OCR reading manga", row.gpuLabel.orEmpty(), "CPU", modelGpuLabel(desktopModelGpuPaths(card), emptySet()).orEmpty())
            .any { it.contains(filter.query, ignoreCase = true) } ||
            card.languages.any { it.contains(filter.query, ignoreCase = true) }
        val matchesStage = if(filter.readingOnly) card.stage==null else filter.stage == null || card.stage == filter.stage
        val matchesInstalled = !filter.onlyInstalled || row.status != ModelStatus.AVAILABLE
        val matchesMeasurement = !filter.measuredOnly || row.measurements.isNotEmpty()
        matchesQuery && matchesStage && matchesInstalled && matchesMeasurement &&
            filter.hardware.matches(desktopModelGpuPaths(card), availableModelGpuPaths(card, engines))
    }

    val groups = listOf(PipelineStage.STT, PipelineStage.TRANSLATION, PipelineStage.TTS,null).map { stage ->
        val stageRows = filtered.filter { it.stage == stage }
        ModelGroup(
            stage = stage,
            title = ModelsCopy.groupTitle(stage),
            detail = ModelsCopy.groupDetail(stage),
            rows = if (filter.measuredOnly) {
                stageRows.groupBy { it.measurements.first().cohort }.values.flatMap { cohort ->
                    cohort.sortedBy { it.measurements.first().elapsedMs }
                }
            } else stageRows,
        )
    }

    val installedCards = catalog.filter { verified[it.id]?.ready == true }
    val installedBytes = installedCards.sumOf { it.installedBytes }
    val catalogBytes = catalog.sumOf { it.installedBytes }
    val activeTransfers = transfers.map { current ->
        val card = catalog.firstOrNull { it.id == current.id }
        TransferView(
            modelName = card?.name ?: current.id,
            fraction = if (current.total > 0) (current.downloaded.toFloat() / current.total).coerceIn(0f, 1f) else 0f,
            detail = "${current.label} · " + when {
                current.queued -> "Waiting for a slot"
                current.total > 0 -> "${formatBytes(current.downloaded)} of ${formatBytes(current.total)}" + current.component.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty()
                else -> "Starting…"
            },
            checking = current.checking,
        )
    }

    return ModelsState(
        groups = groups,
        filter = filter,
        installedCount = installedCards.size,
        totalCount = catalog.size,
        storageLabel = formatBytes(installedBytes),
        catalogLabel = formatBytes(catalogBytes),
        storageFraction = if (catalogBytes > 0) installedBytes.toFloat() / catalogBytes else 0f,
        freeDiskLabel = if (freeBytes > 0) formatBytes(freeBytes) else "—",
        transfers = activeTransfers,
        refreshing = false,
        issues = verified.values.mapNotNull { it.issue }.distinct(),
    )
}

private fun modelRow(card: DesktopModelCard, status: DesktopModelStatus?, config: PipelineConfig): ModelRow {
    val chosen = card.stage?.let(config::selection)
    val inUse = status?.ready == true && chosen?.modelId == card.id && chosen.engineId == card.engineId &&
        chosen.modelPath == status.path?.toString()
    val modelStatus = when {
        status?.ready == true -> ModelStatus.INSTALLED
        status != null && status.issue != null -> ModelStatus.BROKEN
        else -> ModelStatus.AVAILABLE
    }
    return ModelRow(
        id = card.id,
        name = card.name,
        stage = card.stage,
        sizeLabel = formatBytes(card.installedBytes),
        metaLabel = languageLabel(card.languages),
        status = modelStatus,
        inUse = inUse,
        issue = status?.issue,
        downloadSizeLabel = card.bytes.takeIf { it != card.installedBytes }?.let(::formatBytes),
        measurements = desktopMeasurements(card.id),
    )
}

/** 1_674_000_000 → "1.55 GB"; whole megabytes below a gigabyte. */
internal fun formatBytes(bytes: Long): String {
    if (bytes <= 0) return "0 MB"
    if (bytes < 1000) return "$bytes B"
    if (bytes < 1_000_000) return String.format(Locale.ENGLISH, "%.0f KB", bytes / 1000.0)
    val gb = bytes / 1_000_000_000.0
    if (gb >= 1) return String.format(Locale.ENGLISH, "%.2f GB", gb)
    val mb = bytes / 1_000_000.0
    if (mb < 10) return String.format(Locale.ENGLISH, "%.1f MB", mb)
    return String.format(Locale.ENGLISH, "%.0f MB", mb)
}

/** "99 languages" / "Multiple languages" / "Arabic, English". */
internal fun languageLabel(languages: Set<String>): String {
    if (languages.isEmpty()) return "Languages not listed"
    if ("multilingual" in languages) return "Multiple languages"
    val names = languages.take(3).map(::sourceLabel)
    val suffix = if (languages.size > 3) " +${languages.size - 3}" else ""
    return names.joinToString(", ") + suffix
}

/** "1 installed" vs "2 installed" — used in the group header chip. */
internal fun installedLabel(count: Int): String = if (count == 1) "1 installed" else "$count installed"
