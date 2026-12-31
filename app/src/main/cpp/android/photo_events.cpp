#include "photo_events.h"

#include <memory>
#include <utility>

#include "core/log.h"
#include "jni_result.h"

namespace tenbitrec::engine {
namespace {

// Set once in JNI_OnLoad and never changed.
struct Callbacks {
    JavaVM* vm = nullptr;
    jclass library = nullptr;
    jmethodID onFrame = nullptr;
    jmethodID onDeveloped = nullptr;
};
Callbacks callbacks;

// Attaches the current native thread to the VM while it calls into Kotlin. Detaching frees local references.
class AttachedThread {
public:
    AttachedThread() {
        if (callbacks.vm->AttachCurrentThread(&env_, nullptr) != JNI_OK) {
            env_ = nullptr;
            logMessage("A native thread can't reach Kotlin");
        }
    }
    ~AttachedThread() {
        if (env_ != nullptr) {
            callbacks.vm->DetachCurrentThread();
        }
    }
    AttachedThread(const AttachedThread&) = delete;
    AttachedThread& operator=(const AttachedThread&) = delete;

    JNIEnv* env() const { return env_; }

private:
    JNIEnv* env_ = nullptr;
};

jobject toByteBuffer(JNIEnv* env, const LentPixels& pixels) {
    return pixels.token == 0
               ? nullptr
               : env->NewDirectByteBuffer(pixels.bytes.data(), static_cast<jlong>(pixels.bytes.size()));
}

void clearException(JNIEnv* env) {
    if (env->ExceptionCheck() == JNI_TRUE) {
        env->ExceptionDescribe();
        env->ExceptionClear();
    }
}

} // namespace

void reportFrame(std::int64_t photoId, FrameStatus status, const LentPixels& sensorPixels) {
    const AttachedThread thread;
    if (JNIEnv* const env = thread.env(); env != nullptr) {
        env->CallStaticVoidMethod(callbacks.library, callbacks.onFrame, static_cast<jlong>(photoId),
                                  static_cast<jint>(status), static_cast<jlong>(sensorPixels.token),
                                  toByteBuffer(env, sensorPixels));
        clearException(env);
    }
}

void reportDeveloped(AndroidEngine& engine, std::int64_t photoId, Result<DevelopedImage> image) {
    const AttachedThread thread;
    JNIEnv* const env = thread.env();
    if (env == nullptr) {
        return;
    }
    Status status = Status::Ok;
    LentPixels pixels;
    jint width = 0;
    jint height = 0;
    jint rowStride = 0;
    jstring message = nullptr;
    if (image) {
        width = static_cast<jint>(image->width);
        height = static_cast<jint>(image->height);
        rowStride = static_cast<jint>(image->rowStride);
        pixels = engine.lend(std::make_shared<const PhotoBuffer>(std::move(image->pixels)));
    } else {
        status = statusOf(image.error().code);
        message = env->NewStringUTF(image.error().message.c_str());
    }
    env->CallStaticVoidMethod(callbacks.library, callbacks.onDeveloped, static_cast<jlong>(photoId),
                              static_cast<jint>(status), static_cast<jlong>(pixels.token),
                              toByteBuffer(env, pixels), width, height, rowStride, message);
    clearException(env);
}

bool registerPhotoEvents(JavaVM* vm, JNIEnv* env, jclass library) {
    jmethodID onFrame = env->GetStaticMethodID(library, "onPhotoFrame", "(JIJLjava/nio/ByteBuffer;)V");
    jmethodID onDeveloped = env->GetStaticMethodID(library, "onPhotoDeveloped",
                                                   "(JIJLjava/nio/ByteBuffer;IIILjava/lang/String;)V");
    if (onFrame == nullptr || onDeveloped == nullptr) {
        return false;
    }
    callbacks = {.vm = vm,
                 .library = static_cast<jclass>(env->NewGlobalRef(library)),
                 .onFrame = onFrame,
                 .onDeveloped = onDeveloped};
    return callbacks.library != nullptr;
}

} // namespace tenbitrec::engine
