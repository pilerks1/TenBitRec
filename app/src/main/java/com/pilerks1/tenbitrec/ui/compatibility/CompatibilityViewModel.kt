package com.pilerks1.tenbitrec.ui.compatibility

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.pilerks1.tenbitrec.compatibilityRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Starts report loads for the compatibility screen; the shared repository owns the state. */
class CompatibilityViewModel(application: Application) : AndroidViewModel(application) {
    private val repository = application.compatibilityRepository
    val state = repository.state
    val engineState = repository.engineState
    private var initialized = false
    private var job: Job? = null
    private var engineJob: Job? = null

    fun initialize() {
        if (initialized) return
        initialized = true
        start(refresh = false)
    }

    fun retry() = start(refresh = false)
    fun refresh() = start(refresh = true)

    /** Called when the RAW tab opens, so a GPU driver problem can't affect the other tabs. */
    fun loadEngine() = startEngine(refresh = false)
    fun refreshEngine() = startEngine(refresh = true)

    private fun startEngine(refresh: Boolean) {
        if (engineJob?.isActive == true) return
        engineJob = viewModelScope.launch { repository.loadEngine(refresh) }
    }

    private fun start(refresh: Boolean) {
        if (job?.isActive == true) return
        job = viewModelScope.launch { repository.load(refresh) }
    }
}
