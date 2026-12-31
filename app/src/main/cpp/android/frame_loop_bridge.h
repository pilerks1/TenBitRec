#pragma once

#include <jni.h>

namespace tenbitrec::engine {

// Registers the frame loop's native functions and finds the callback they report through. Called from
// JNI_OnLoad, because the loop's own thread can't find app classes.
bool registerFrameLoop(JavaVM* vm, JNIEnv* env, jclass library);

} // namespace tenbitrec::engine
