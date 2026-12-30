#include "core/log.h"

#include <android/log.h>

namespace tenbitrec::engine {

void logMessage(std::string_view message) {
    __android_log_print(ANDROID_LOG_WARN, "TenBitRecEngine", "%.*s", static_cast<int>(message.size()),
                        message.data());
}

} // namespace tenbitrec::engine
