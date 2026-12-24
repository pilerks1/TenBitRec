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
    private var initialized = false
    private var job: Job? = null

    fun initialize() {
        if (initialized) return
        initialized = true
        start(refresh = false)
    }

    fun retry() = start(refresh = false)
    fun refresh() = start(refresh = true)

    private fun start(refresh: Boolean) {
        if (job?.isActive == true) return
        job = viewModelScope.launch { repository.load(refresh) }
    }
}
