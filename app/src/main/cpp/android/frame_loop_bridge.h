#pragma once

#include <jni.h>

namespace tenbitrec::engine {

// Registers the frame loop's native functions. Called from JNI_OnLoad.
bool registerFrameLoop(JNIEnv* env, jclass library);

} // namespace tenbitrec::engine
