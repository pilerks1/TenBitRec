#pragma once

#include <cstddef>
#include <cstdint>
#include <memory>
#include <mutex>
#include <span>
#include <unordered_map>

#include "core/engine.h"
#include "core/error.h"

namespace tenbitrec::engine {

// Pixels that Kotlin may read until it gives the token back.
struct LentPixels {
    std::int64_t token = 0; // 0 is none
    std::span<std::byte> bytes;
};

// The engine, and the photo buffers that Kotlin holds. Used from any thread.
class AndroidEngine {
public:
    static Result<std::unique_ptr<AndroidEngine>> create(EngineConfig config);
    explicit AndroidEngine(std::unique_ptr<Engine> engine) : engine_(std::move(engine)) {} // for create()

    Engine& engine() { return *engine_; }

    LentPixels lend(std::shared_ptr<const PhotoBuffer> buffer);
    void giveBack(std::int64_t token);

private:
    std::mutex mutex_;
    std::int64_t nextToken_ = 1;                                                // guarded by mutex_
    std::unordered_map<std::int64_t, std::shared_ptr<const PhotoBuffer>> lent_; // guarded by mutex_
    std::unique_ptr<Engine> engine_; // goes first, because its last photo may still be lent out
};

} // namespace tenbitrec::engine
