package com.pilerks1.tenbitrec.ui.compatibility

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.pilerks1.tenbitrec.calibrationRepository
import com.pilerks1.tenbitrec.compatibilityRepository
import com.pilerks1.tenbitrec.data.compatibility.CameraDump
import com.pilerks1.tenbitrec.data.diagnostics.IssueCode
import com.pilerks1.tenbitrec.errorReporter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Starts report loads for the compatibility screen; the shared repository owns the state. */
class CompatibilityViewModel(application: Application) : AndroidViewModel(application) {
    private val repository = application.compatibilityRepository
    val state = repository.state
    val calibrations = application.calibrationRepository.state
    private var initialized = false
    private var job: Job? = null

    fun initialize() {
        if (initialized) return
        initialized = true
        start(refresh = false)
    }

    fun retry() = start(refresh = false)
    fun refresh() = start(refresh = true)

    /** Writes everything Android says about the cameras to the file the user chose. */
    fun export(uri: Uri) {
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val application = getApplication<Application>()
                    checkNotNull(application.contentResolver.openOutputStream(uri, "wt")).bufferedWriter().use { CameraDump(application).writeTo(it) }
                }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                getApplication<Application>().errorReporter.report(IssueCode.CAMERA_DUMP, "exportCameraDump", error)
            }
        }
    }

    private fun start(refresh: Boolean) {
        if (job?.isActive == true) return
        job = viewModelScope.launch { repository.load(refresh) }
    }
}
