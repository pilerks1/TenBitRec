#pragma once

#include <cstddef>
#include <memory>
#include <span>

namespace tenbitrec::engine {

class Buffer;
class Gpu;
class PhotoMemory;

// One photo's pixels, in memory that the GPU and the CPU both read fast. Goes back to its pool when
// destroyed, on any thread, also after the engine is gone.
class PhotoBuffer {
public:
    PhotoBuffer(std::shared_ptr<PhotoMemory> memory, std::unique_ptr<Buffer> buffer); // for PhotoMemory
    PhotoBuffer(PhotoBuffer&& other) noexcept;
    PhotoBuffer& operator=(PhotoBuffer&& other) noexcept;
    PhotoBuffer(const PhotoBuffer&) = delete;
    PhotoBuffer& operator=(const PhotoBuffer&) = delete;
    ~PhotoBuffer();

    std::span<std::byte> bytes() const { return bytes_; }
    const Buffer& buffer() const { return *buffer_; }
    bool isOn(const Gpu& gpu) const;

private:
    std::shared_ptr<PhotoMemory> memory_;
    std::unique_ptr<Buffer> buffer_; // empty once moved from
    std::span<std::byte> bytes_;
};

} // namespace tenbitrec::engine
