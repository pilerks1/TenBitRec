#pragma once

#include <jni.h>

namespace tenbitrec::engine {

// Registers the calls that create and end the engine and give its buffers back.
bool registerEngine(JNIEnv* env, jclass library);

} // namespace tenbitrec::engine
