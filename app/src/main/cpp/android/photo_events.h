#pragma once

#include <jni.h>

#include <cstdint>

#include "android_engine.h"
#include "core/contract/developed_image.h"
#include "core/error.h"

namespace tenbitrec::engine {

// How a photo's frame ended. RawFrameStatus in Kotlin has the same values.
enum class FrameStatus : std::int32_t {
    Ready = 0,
    CaptureFailed = 1, // reported by Kotlin
    TimedOut = 2,
    SessionEnded = 3,
    ImageInvalid = 4,
};

// Calls NativeEngineLibrary's callbacks, from any native thread. Kotlin only hands them on, so they are
// quick.
//
// The frame of every reserved photo is reported once, with its sensor pixels when they were asked for.
void reportFrame(std::int64_t photoId, FrameStatus status, const LentPixels& sensorPixels);
// Reported once for each ready frame that is developed. May come before the frame's own report.
void reportDeveloped(AndroidEngine& engine, std::int64_t photoId, Result<DevelopedImage> image);

// Finds the callbacks. Called once, from JNI_OnLoad.
bool registerPhotoEvents(JavaVM* vm, JNIEnv* env, jclass library);

} // namespace tenbitrec::engine
