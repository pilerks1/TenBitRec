#include <jni.h>

#include <array>

#include "core/pipeline_test.h"
#include "core/vulkan/device_description.h"
#include "frame_loop_bridge.h"
#include "jni_result.h"

namespace tenbitrec::engine {
namespace {

jint describeDeviceNative(JNIEnv* env, jobject /*library*/, jobject output) {
    return packResult(env, output, describeDevice);
}

jint testPipelinesNative(JNIEnv* env, jobject /*library*/, jobject output) {
    return packResult(env, output, testPipelines);
}

} // namespace
} // namespace tenbitrec::engine

extern "C" JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM* vm, void* /*reserved*/) {
    using namespace tenbitrec::engine;
    JNIEnv* env = nullptr;
    if (vm->GetEnv(reinterpret_cast<void**>(&env), JNI_VERSION_1_6) != JNI_OK) {
        return JNI_ERR;
    }
    jclass library = env->FindClass("com/pilerks1/tenbitrec/camera/processing/NativeEngineLibrary");
    if (library == nullptr) {
        return JNI_ERR;
    }
    const std::array methods{
        JNINativeMethod{"describeDevice", "(Ljava/nio/ByteBuffer;)I",
                        reinterpret_cast<void*>(describeDeviceNative)},
        JNINativeMethod{"testPipelines", "(Ljava/nio/ByteBuffer;)I",
                        reinterpret_cast<void*>(testPipelinesNative)},
    };
    const bool registered =
        env->RegisterNatives(library, methods.data(), static_cast<jint>(methods.size())) == JNI_OK &&
        registerFrameLoop(vm, env, library);
    env->DeleteLocalRef(library);
    return registered ? JNI_VERSION_1_6 : JNI_ERR;
}
