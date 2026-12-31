package com.pilerks1.tenbitrec.ui.compatibility

import android.net.Uri
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import com.pilerks1.tenbitrec.R
import com.pilerks1.tenbitrec.camera.model.RawFormat
import com.pilerks1.tenbitrec.camera.model.RecordingAspectRatio
import com.pilerks1.tenbitrec.camera.model.Resolution
import com.pilerks1.tenbitrec.camera.model.StabilizationMode
import com.pilerks1.tenbitrec.data.compatibility.CompatibilityConfiguration
import com.pilerks1.tenbitrec.data.compatibility.CompatibilityReport
import com.pilerks1.tenbitrec.data.compatibility.CompatibilityState
import com.pilerks1.tenbitrec.data.compatibility.CompatibilityStatus
import com.pilerks1.tenbitrec.data.compatibility.CompatibilityTable
import com.pilerks1.tenbitrec.ui.ChoiceRow
import com.pilerks1.tenbitrec.ui.HeadingIconButton
import com.pilerks1.tenbitrec.ui.TabbedPages
import com.pilerks1.tenbitrec.ui.TitledScreen
import com.pilerks1.tenbitrec.ui.camera.SystemUiManagement
import com.pilerks1.tenbitrec.ui.style.AppColors
import com.pilerks1.tenbitrec.ui.style.CompatibilityDimensions
import java.text.DateFormat
import java.time.LocalDate
import java.util.Date

@Composable
fun CompatibilityScreen(
    state: CompatibilityState,
    onNavigateBack: () -> Unit,
    onNavigateUp: () -> Unit,
    onRetry: () -> Unit,
    onRefresh: () -> Unit,
    onShowDiagnostics: () -> Unit,
    calibrationTimes: Map<RawFormat, Long>,
    onCalibrate: () -> Unit,
    onExport: (Uri) -> Unit,
    hardwareEnabled: Boolean = true
) {
    SystemUiManagement()
    BackHandler { onNavigateBack() }
    val pagerState = rememberPagerState { TAB_COUNT }
    // Set by the refresh button, so a scan the app starts itself never asks.
    var offersCalibration by rememberSaveable { mutableStateOf(false) }
    val saveDump = rememberLauncherForActivityResult(CreateDumpDocument()) { uri -> uri?.let(onExport) }
    TitledScreen(
        title = stringResource(R.string.ui_device_compatibility),
        onNavigateUp = onNavigateUp,
        actions = {
            if (hardwareEnabled && state.ready) {
                HeadingIconButton(ImageVector.vectorResource(R.drawable.ic_content_paste), stringResource(R.string.ui_export_camera_dump)) {
                    saveDump.launch("TenBitRec Camera Dump ${Build.MODEL} ${LocalDate.now()}.txt")
                }
                HeadingIconButton(Icons.Default.Refresh, stringResource(R.string.ui_refresh)) {
                    offersCalibration = true
                    onRefresh()
                }
            }
        }
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            when {
                !hardwareEnabled -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text(stringResource(R.string.ui_not_reported)) }
                state.failed -> Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center) {
                    TextButton(onClick = onShowDiagnostics) { Text(stringResource(R.string.diagnostics_open)) }
                    Button(onClick = onRetry) { Text(stringResource(R.string.ui_retry)) }
                }
                state.loading || state.scanning -> Column(Modifier.fillMaxSize().padding(CompatibilityDimensions.loadingPadding),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    CompatibilityScanProgress(state)
                }
                state.report != null -> {
                    val report = state.report
                    val tabs = listOf(stringResource(R.string.ui_camerax), stringResource(R.string.ui_camera2), stringResource(R.string.ui_raw),
                        stringResource(R.string.ui_gpu))
                    TabbedPages(pagerState, tabs) { page ->
                        when (page) {
                            0 -> CameraXReport(report)
                            1 -> ReportTables(report.camera2)
                            2 -> ReportTables(listOf(calibrationTable(calibrationTimes)) + report.raw)
                            else -> ReportTables(report.gpu, fillColumns = 2..3)
                        }
                    }
                }
            }
        }
    }
    if (offersCalibration && state.failed) offersCalibration = false
    if (offersCalibration && state.ready) {
        // Without RAW mode there is nothing to calibrate.
        if (state.report?.isRawSupported == true) RecalibrateDialog(
            onCalibrate = { offersCalibration = false; onCalibrate() },
            onDismiss = { offersCalibration = false }
        ) else offersCalibration = false
    }
}

/** Not part of the report, because a calibration can be newer. */
@Composable
private fun calibrationTable(times: Map<RawFormat, Long>) = CompatibilityTable(stringResource(R.string.calibration_title),
    listOf("RAW Format", "Taken"),
    times.map { (format, time) -> listOf(format.displayName, DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(time))) }
        .ifEmpty { listOf(listOf("—", stringResource(R.string.calibration_never))) })

@Composable
private fun RecalibrateDialog(onCalibrate: () -> Unit, onDismiss: () -> Unit) = AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(stringResource(R.string.calibration_title)) },
    text = { Text(stringResource(R.string.calibration_offer)) },
    dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.calibration_not_now)) } },
    confirmButton = { TextButton(onClick = onCalibrate) { Text(stringResource(R.string.calibration_calibrate)) } }
)

/** Tables with [fillColumns] columns fit the screen width; the others scroll sideways. */
@Composable
private fun ReportTables(tables: List<CompatibilityTable>, fillColumns: IntRange = 2..2) = LazyColumn(
    modifier = Modifier.fillMaxSize(),
    contentPadding = PaddingValues(CompatibilityDimensions.screenPadding), verticalArrangement = Arrangement.spacedBy(CompatibilityDimensions.sectionGap)
) { items(tables) { ReportTable(it, fillWidth = it.columns.size in fillColumns) } }

@Composable
private fun CameraXReport(report: CompatibilityReport) {
    var ratio by rememberSaveable { mutableStateOf(RecordingAspectRatio.FOUR_THREE.storageId) }
    var codec by rememberSaveable { mutableStateOf<String?>(null) }
    var stabilization by rememberSaveable {
        mutableStateOf(report.combinations.any { it.configuration.stabilization && it.status != CompatibilityStatus.UNSUPPORTED })
    }
    var boost by rememberSaveable { mutableStateOf(false) }
    val index = remember(report) { report.combinations.associateBy { it.configuration } }
    val scanFps = CompatibilityConfiguration.SCAN_FPS
    val headers = listOf("Color") + scanFps.map { "$it FPS" }
    val widths = columnWidths(headers, report.colors.map { listOf(it.label) + scanFps.map { "✓ $PREVIEW_VIDEO_LABEL" } })
    val scroll = rememberScrollState()
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(CompatibilityDimensions.screenPadding), verticalArrangement = Arrangement.spacedBy(CompatibilityDimensions.reportGap)) {
        item { CompatibilityKey(showStabilization = stabilization, showBoost = boost) }
        item {
            Choice(stringResource(R.string.ui_aspect_ratio), ratio, RecordingAspectRatio.entries.map { it.storageId to it.displayLabel }) { ratio = it }
            Choice(stringResource(R.string.ui_video_codec), codec, listOf(null to "Auto") + report.videoCodecs.map { it to it }) { codec = it }
            Choice(stringResource(R.string.ui_stabilization), stabilization, listOf(false to "Off", true to "On")) { stabilization = it }
            Choice(stringResource(R.string.ui_ae_boost), boost, listOf(false to "Off", true to "On")) { boost = it }
            Text(stringResource(R.string.ui_preview_fps_auto), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(stringResource(R.string.ui_preview_dynamic_range_auto), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        item {
            Row(Modifier.horizontalScroll(scroll).background(MaterialTheme.colorScheme.surfaceVariant)) {
                headers.forEachIndexed { column, label -> Cell(label, Modifier.width(widths[column])) }
            }
        }
        items(Resolution.entries, key = { it.storageId }) { resolution ->
            TableSection(resolution.qualityName, scroll) {
                report.colors.forEach { color -> Row(Modifier.height(IntrinsicSize.Min)) {
                    Cell(color.label, Modifier.width(widths[0]))
                    for ((column, fps) in scanFps.withIndex()) {
                        val key = CompatibilityConfiguration(ratio, codec, stabilization, resolution.storageId,
                            color.encoding, color.depth, fps)
                        val combination = index[key]
                        val status = combination?.let { if (boost) it.boostStatus else it.status } ?: CompatibilityStatus.UNKNOWN
                        val mode = combination?.stabilizationMode?.takeIf {
                            status == CompatibilityStatus.SUPPORTED || status == CompatibilityStatus.CAMERA2_FPS
                        }
                        val modeLabel = when (mode) {
                            StabilizationMode.PREVIEW_AND_VIDEO -> PREVIEW_VIDEO_LABEL
                            StabilizationMode.VIDEO -> VIDEO_LABEL
                            StabilizationMode.OFF, null -> null
                        }
                        val modeDescription = when (mode) {
                            StabilizationMode.PREVIEW_AND_VIDEO -> " · " + stringResource(R.string.ui_key_stabilization_preview_video)
                            StabilizationMode.VIDEO -> " · " + stringResource(R.string.ui_key_stabilization_video)
                            StabilizationMode.OFF, null -> ""
                        }
                        Box(Modifier.semantics { contentDescription = "$fps FPS · ${status.label}$modeDescription" }.width(widths[column + 1]).cell(MaterialTheme.colorScheme.outlineVariant),
                            contentAlignment = Alignment.Center) {
                            Text(if (modeLabel == null) status.symbol else "${status.symbol} $modeLabel", color = statusColor(status), softWrap = false,
                                style = if (modeLabel == null) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodySmall)
                        }
                    }
                } }
            }
        }
        items(report.cameraX) { ReportTable(it) }
    }
}

/** Explains the grid's symbols, listing only those the current pickers can show. */
@Composable
private fun CompatibilityKey(showStabilization: Boolean, showBoost: Boolean) {
    Column {
        Text(stringResource(R.string.ui_key), style = MaterialTheme.typography.titleMedium)
        if (showBoost) KeyRow(CompatibilityStatus.CONDITIONAL, stringResource(R.string.ui_key_conditional)) else {
            KeyRow(CompatibilityStatus.SUPPORTED, stringResource(R.string.ui_key_supported))
            KeyRow(CompatibilityStatus.CAMERA2_FPS, stringResource(R.string.ui_key_camera2_fps))
        }
        KeyRow(CompatibilityStatus.UNSUPPORTED, stringResource(R.string.ui_key_unsupported))
        KeyRow(CompatibilityStatus.UNKNOWN, stringResource(R.string.ui_key_unknown))
        if (showStabilization && !showBoost) {
            KeyRow(PREVIEW_VIDEO_LABEL, Color.Unspecified, stringResource(R.string.ui_key_stabilization_preview_video))
            KeyRow(VIDEO_LABEL, Color.Unspecified, stringResource(R.string.ui_key_stabilization_video))
        }
    }
}

@Composable
private fun KeyRow(status: CompatibilityStatus, meaning: String) = KeyRow(status.symbol, statusColor(status), meaning)

@Composable
private fun KeyRow(symbol: String, color: Color, meaning: String) = Row {
    Text(symbol, Modifier.width(CompatibilityDimensions.keySymbolWidth), color = color, style = MaterialTheme.typography.bodySmall)
    Text(meaning, style = MaterialTheme.typography.bodySmall)
}

private const val TAB_COUNT = 4
private const val PREVIEW_VIDEO_LABEL = "P+V"
private const val VIDEO_LABEL = "V"

@Composable
private fun <T> Choice(label: String, value: T, choices: List<Pair<T, String>>, onSelect: (T) -> Unit) =
    ChoiceRow(label, choices.firstOrNull { it.first == value }?.second ?: "Auto", choices, onSelect)

/** With [fillWidth], the last column ends at the screen padding and wraps its text instead of scrolling. */
@Composable
private fun ReportTable(table: CompatibilityTable, fillWidth: Boolean = false) {
    val widths = columnWidths(table.columns, table.rows)
    @Composable
    fun TableRow(values: List<String>, modifier: Modifier = Modifier) = Row(modifier.height(IntrinsicSize.Min)) {
        values.forEachIndexed { index, value ->
            Cell(value, if (fillWidth && index == values.lastIndex) Modifier.weight(1f) else Modifier.width(widths[index]))
        }
    }
    TableSection(table.title, if (fillWidth) null else rememberScrollState()) {
        TableRow(table.columns, Modifier.background(MaterialTheme.colorScheme.surfaceVariant))
        table.rows.forEach { TableRow(it) }
    }
}

@Composable
private fun TableSection(title: String, scroll: ScrollState?, content: @Composable ColumnScope.() -> Unit) {
    Column {
        Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(vertical = CompatibilityDimensions.tableTitleVerticalPadding))
        Column(if (scroll == null) Modifier else Modifier.horizontalScroll(scroll), content = content)
    }
}

@Composable
private fun Cell(value: String, modifier: Modifier) {
    val status = statusByLabel[value]
    Box(modifier.cell(MaterialTheme.colorScheme.outlineVariant)) {
        Text(cellText(value),
            color = status?.let { statusColor(it) } ?: Color.Unspecified, style = MaterialTheme.typography.bodySmall)
    }
}

private fun Modifier.cell(borderColor: Color): Modifier = fillMaxHeight()
    .heightIn(min = CompatibilityDimensions.cellMinHeight).border(CompatibilityDimensions.cellBorderWidth, borderColor)
    .padding(CompatibilityDimensions.cellPadding)

private val statusByLabel = CompatibilityStatus.entries.associateBy { it.label }

private fun cellText(value: String): String = statusByLabel[value]
    ?.let { "${it.symbol} ${it.label}" } ?: value

@Composable
private fun columnWidths(columns: List<String>, rows: List<List<String>>): List<Dp> {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val style = MaterialTheme.typography.bodySmall
    return remember(columns, rows, measurer, density, style) {
        columns.indices.map { column ->
            val values = listOf(columns[column]) + rows.map { it[column] }
            val pixels = values.maxOf { value ->
                measurer.measure(AnnotatedString(cellText(value)), style = style, softWrap = false).size.width
            }
            (with(density) { pixels.toDp() } + CompatibilityDimensions.columnTextPadding).coerceAtMost(CompatibilityDimensions.columnMaxWidth)
        }
    }
}

@Composable
private fun statusColor(status: CompatibilityStatus): Color = when (status) {
    CompatibilityStatus.SUPPORTED -> AppColors.Status.good
    CompatibilityStatus.CAMERA2_FPS -> AppColors.Status.warning
    CompatibilityStatus.UNSUPPORTED -> AppColors.Status.critical
    CompatibilityStatus.CONDITIONAL, CompatibilityStatus.LIKELY, CompatibilityStatus.POSSIBLE -> AppColors.Status.elevated
    CompatibilityStatus.UNKNOWN, CompatibilityStatus.NOT_REPORTED -> MaterialTheme.colorScheme.onSurfaceVariant
}
