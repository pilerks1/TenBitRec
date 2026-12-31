#include "engine_bridge.h"

#include <array>
#include <cstdint>
#include <memory>

#include "android_engine.h"
#include "frame_contract_reader.h"
#include "jni_result.h"

namespace tenbitrec::engine {
namespace {

jint createEngine(JNIEnv* env, jobject /*library*/, jobject configBuffer, jint configSize, jobject output) {
    return packResult(env, output, [&]() -> Result<std::int64_t> {
        const auto bytes = bytesOf(env, configBuffer, configSize);
        if (!bytes) {
            return fail(ErrorCode::InvalidInput, "The engine's settings aren't in a direct buffer");
        }
        auto config = readEngineConfig(*bytes);
        if (!config) {
            return std::unexpected(config.error());
        }
        auto engine = AndroidEngine::create(std::move(*config));
        if (!engine) {
            return std::unexpected(engine.error());
        }
        return static_cast<std::int64_t>(reinterpret_cast<std::intptr_t>(engine->release()));
    });
}

void destroyEngine(JNIEnv* /*env*/, jobject /*library*/, jlong handle) {
    const std::unique_ptr<AndroidEngine> engine(reinterpret_cast<AndroidEngine*>(handle));
}

void releaseBuffer(JNIEnv* /*env*/, jobject /*library*/, jlong handle, jlong token) {
    reinterpret_cast<AndroidEngine*>(handle)->giveBack(token);
}

} // namespace

bool registerEngine(JNIEnv* env, jclass library) {
    const std::array methods{
        JNINativeMethod{"createEngine", "(Ljava/nio/ByteBuffer;ILjava/nio/ByteBuffer;)I",
                        reinterpret_cast<void*>(createEngine)},
        JNINativeMethod{"destroyEngine", "(J)V", reinterpret_cast<void*>(destroyEngine)},
        JNINativeMethod{"releaseBuffer", "(JJ)V", reinterpret_cast<void*>(releaseBuffer)},
    };
    return env->RegisterNatives(library, methods.data(), static_cast<jint>(methods.size())) == JNI_OK;
}

} // namespace tenbitrec::engine
