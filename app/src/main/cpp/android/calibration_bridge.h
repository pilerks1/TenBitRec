#pragma once

#include <jni.h>

namespace tenbitrec::engine {

// Registers NativeEngineLibrary's calibration functions.
bool registerCalibration(JNIEnv* env, jclass library);

} // namespace tenbitrec::engine
