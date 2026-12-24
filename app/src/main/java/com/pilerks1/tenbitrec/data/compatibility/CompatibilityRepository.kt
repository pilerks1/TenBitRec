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
    val failed: Boolean = false
) {
    val ready: Boolean get() = !loading && !scanning && !failed && report?.completedAt != null
}

/**
 * The one compatibility report shared by the camera and compatibility screens. Work runs in the
 * caller's scope, one scan at a time; a caller that arrives during a scan gets its result.
 */
class CompatibilityRepository(
    private val scanner: CompatibilityScanner,
    private val reporter: ErrorReporter
) {
    private val mutex = Mutex()
    private val _state = MutableStateFlow(CompatibilityState())
    val state = _state.asStateFlow()

    /** Loads the saved report, scanning when it is missing or outdated, or when [refresh] is set. */
    suspend fun load(refresh: Boolean = false, notifyFailure: Boolean = true) = mutex.withLock {
        if (!refresh && _state.value.ready) return@withLock
        _state.value = CompatibilityState()
        try {
            val saved = if (refresh) null else withContext(Dispatchers.Default) { scanner.read() }
                ?.takeIf { it.completedAt != null && it.environment == scanner.environment }
            val report = saved ?: run {
                _state.value = CompatibilityState(loading = false, scanning = true)
                scanner.scan { _state.value = CompatibilityState(loading = false, scanning = true, report = it) }
            }
            _state.value = CompatibilityState(loading = false, report = report)
        } catch (error: Exception) {
            if (error is CancellationException) {
                _state.value = CompatibilityState()
                throw error
            }
            reporter.report(IssueCode.COMPATIBILITY_SCAN, "compatibilityScan", error, notify = notifyFailure)
            _state.value = CompatibilityState(loading = false, failed = true)
        }
    }
}
