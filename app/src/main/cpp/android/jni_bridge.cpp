#include <jni.h>

#include <array>
#include <string>
#include <vector>

#include <asm/hwcap.h>
#include <sys/auxv.h>

#include "calibration_bridge.h"
#include "compatibility_bridge.h"
#include "core/pipeline_test.h"
#include "core/vulkan/device_description.h"
#include "engine_bridge.h"
#include "frame_loop_bridge.h"
#include "jni_result.h"
#include "photo_events.h"

namespace tenbitrec::engine {
namespace {

jint describeDeviceNative(JNIEnv* env, jobject /*library*/, jobject output) {
    return packResult(env, output, describeDevice);
}

jint testPipelinesNative(JNIEnv* env, jobject /*library*/, jobject output) {
    return packResult(env, output, testPipelines);
}

// What the processor's optional math instructions are called, for the compatibility report.
Result<std::vector<std::string>> processorFeatures() {
    struct Feature {
        const char* name;
        unsigned long type;
        unsigned long bit;
    };
    constexpr std::array kFeatures{
        Feature{"FP16", AT_HWCAP, HWCAP_ASIMDHP}, Feature{"Dot Product", AT_HWCAP, HWCAP_ASIMDDP},
        Feature{"I8MM", AT_HWCAP2, HWCAP2_I8MM},  Feature{"BF16", AT_HWCAP2, HWCAP2_BF16},
        Feature{"SVE", AT_HWCAP, HWCAP_SVE},      Feature{"SVE2", AT_HWCAP2, HWCAP2_SVE2},
    };
    std::vector<std::string> names;
    for (const Feature& feature : kFeatures) {
        if ((getauxval(feature.type) & feature.bit) != 0) {
            names.emplace_back(feature.name);
        }
    }
    return names;
}

jint processorFeaturesNative(JNIEnv* env, jobject /*library*/, jobject output) {
    return packResult(env, output, processorFeatures);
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
        JNINativeMethod{"processorFeatures", "(Ljava/nio/ByteBuffer;)I",
                        reinterpret_cast<void*>(processorFeaturesNative)},
    };
    const bool registered =
        env->RegisterNatives(library, methods.data(), static_cast<jint>(methods.size())) == JNI_OK &&
        registerEngine(env, library) && registerFrameLoop(env, library) &&
        registerPhotoEvents(vm, env, library) && registerCalibration(env, library) &&
        registerCompatibility(env, library);
    env->DeleteLocalRef(library);
    return registered ? JNI_VERSION_1_6 : JNI_ERR;
}
