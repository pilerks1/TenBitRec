#pragma once

#include <jni.h>

namespace tenbitrec::engine {

// Registers NativeEngineLibrary's functions for the compatibility report's tests.
bool registerCompatibility(JNIEnv* env, jclass library);

} // namespace tenbitrec::engine
