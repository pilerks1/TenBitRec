#include "android_engine.h"

#include <utility>

namespace tenbitrec::engine {

Result<std::unique_ptr<AndroidEngine>> AndroidEngine::create(EngineConfig config) {
    return Engine::create(std::move(config)).transform([](std::unique_ptr<Engine> engine) {
        return std::make_unique<AndroidEngine>(std::move(engine));
    });
}

LentPixels AndroidEngine::lend(std::shared_ptr<const PhotoBuffer> buffer) {
    const std::span<std::byte> bytes = buffer->bytes();
    const std::scoped_lock lock(mutex_);
    const std::int64_t token = nextToken_++;
    lent_.emplace(token, std::move(buffer));
    return {.token = token, .bytes = bytes};
}

void AndroidEngine::giveBack(std::int64_t token) {
    std::shared_ptr<const PhotoBuffer> returned; // goes back to its pool after the lock
    const std::scoped_lock lock(mutex_);
    if (const auto lent = lent_.find(token); lent != lent_.end()) {
        returned = std::move(lent->second);
        lent_.erase(lent);
    }
}

} // namespace tenbitrec::engine
