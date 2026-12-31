package com.pilerks1.tenbitrec.camera.processing

/** [nativeValue] matches `Status` in jni_result.h; statuses without one come from Kotlin. */
enum class EngineStatus(val nativeValue: Int? = null) {
    OK(0),
    BUFFER_TOO_SMALL(1),
    INVALID_INPUT(2),
    UNSUPPORTED(3),
    GPU_UNAVAILABLE(4),
    OUT_OF_MEMORY(5),
    DEVICE_LOST(6),
    INTERNAL(7),
    BUSY,
    UNSUPPORTED_ABI,
    LOAD_FAILED;

    companion object {
        fun of(value: Int): EngineStatus = entries.firstOrNull { it.nativeValue == value } ?: INTERNAL
    }
}

sealed interface EngineResult<out T> {
    data class Success<T>(val value: T) : EngineResult<T>
    data class Failure(val status: EngineStatus, val message: String) : EngineResult<Nothing> {
        /** The phone can't run the engine, which is an answer rather than an error. */
        val isUnsupportedDevice: Boolean
            get() = status == EngineStatus.GPU_UNAVAILABLE || status == EngineStatus.UNSUPPORTED_ABI
    }
}
