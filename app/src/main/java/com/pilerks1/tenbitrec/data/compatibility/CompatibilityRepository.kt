package com.pilerks1.tenbitrec.data.compatibility

import com.pilerks1.tenbitrec.data.diagnostics.ErrorReporter
import com.pilerks1.tenbitrec.data.diagnostics.IssueCode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

data class CompatibilityState(
    val loading: Boolean = true,
    val scanning: Boolean = false,
    val report: CompatibilityReport? = null,
    val failed: Boolean = false,
    val isRefresh: Boolean = false
) {
    val ready: Boolean get() = !loading && !scanning && !failed && report?.completedAt != null

    /** A scan this phone, Android build, or app version needs before the camera is used; a user's refresh isn't one. */
    val isRequiredScan: Boolean get() = scanning && !isRefresh
}

/** The GPU tables; null until they are first loaded. Not saved: reading them again is quick and never outdated. */
data class EngineReportState(val loading: Boolean = false, val tables: List<CompatibilityTable>? = null)

/**
 * The one compatibility report shared by the camera and compatibility screens. Work runs in the
 * caller's scope, one scan at a time; a caller that arrives during a scan gets its result.
 */
class CompatibilityRepository(
    private val scanner: CompatibilityScanner,
    private val engineCollector: EngineReportCollector,
    private val reporter: ErrorReporter
) {
    private val mutex = Mutex()
    private val _state = MutableStateFlow(CompatibilityState())
    val state = _state.asStateFlow()
    private val engineMutex = Mutex()
    private val _engineState = MutableStateFlow(EngineReportState())
    val engineState = _engineState.asStateFlow()

    /** Loads the saved report, scanning when it is missing or outdated, or when [refresh] is set. */
    suspend fun load(refresh: Boolean = false) = mutex.withLock {
        if (!refresh && _state.value.ready) return@withLock
        _state.value = CompatibilityState(isRefresh = refresh)
        try {
            val saved = if (refresh) null else withContext(Dispatchers.Default) { scanner.read() }
                ?.takeIf { it.completedAt != null && it.environment == scanner.environment }
            val report = saved ?: run {
                val scanning = CompatibilityState(loading = false, scanning = true, isRefresh = refresh)
                _state.value = scanning
                scanner.scan { _state.value = scanning.copy(report = it) }
            }
            _state.value = CompatibilityState(loading = false, report = report)
        } catch (error: Exception) {
            if (error is CancellationException) {
                _state.value = CompatibilityState()
                throw error
            }
            reporter.report(IssueCode.COMPATIBILITY_SCAN, "compatibilityScan", error)
            _state.value = CompatibilityState(loading = false, failed = true)
        }
    }

    /** Loads the GPU tables once per process, or again when [refresh] is set. Independent of the scan. */
    suspend fun loadEngine(refresh: Boolean = false) = engineMutex.withLock {
        if (!refresh && _engineState.value.tables != null) return@withLock
        _engineState.value = EngineReportState(loading = true)
        try {
            val tables = withContext(Dispatchers.Default) { engineCollector.collect() }
            _engineState.value = EngineReportState(tables = tables)
        } catch (error: CancellationException) {
            _engineState.value = EngineReportState()
            throw error
        }
    }
}
