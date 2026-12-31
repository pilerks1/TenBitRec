#include "core/photo_memory.h"

#include <algorithm>

namespace tenbitrec::engine {

PhotoBuffer::PhotoBuffer(std::shared_ptr<PhotoMemory> memory, std::unique_ptr<Buffer> buffer)
    : memory_(std::move(memory)), buffer_(std::move(buffer)), bytes_(buffer_->mapped()) {}

PhotoBuffer::PhotoBuffer(PhotoBuffer&& other) noexcept = default;

PhotoBuffer& PhotoBuffer::operator=(PhotoBuffer&& other) noexcept {
    std::swap(memory_, other.memory_);
    std::swap(buffer_, other.buffer_);
    std::swap(bytes_, other.bytes_);
    return *this;
}

PhotoBuffer::~PhotoBuffer() {
    if (buffer_ == nullptr) {
        return;
    }
    try {
        memory_->giveBack(std::move(buffer_));
    } catch (...) { // no memory to keep it in the list, so it is simply freed
        buffer_.reset();
    }
}

bool PhotoBuffer::isOn(const Gpu& gpu) const {
    return memory_->gpu_.get() == &gpu;
}

Result<PhotoBuffer> PhotoMemory::take(std::size_t bytes) {
    std::unique_ptr<Buffer> buffer;
    {
        const std::scoped_lock lock(mutex_);
        const auto fitting =
            std::ranges::find_if(kept_, [bytes](const auto& kept) { return kept->size() == bytes; });
        if (fitting != kept_.end()) {
            buffer = std::move(*fitting);
            kept_.erase(fitting);
        }
    }
    if (buffer == nullptr) {
        auto created = Buffer::create(gpu_->device(), bytes, VK_BUFFER_USAGE_STORAGE_BUFFER_BIT,
                                      BufferAccess::CpuReads, "photo pixels");
        if (!created) {
            return std::unexpected(created.error());
        }
        buffer = std::make_unique<Buffer>(std::move(*created));
    }
    return PhotoBuffer(shared_from_this(), std::move(buffer));
}

void PhotoMemory::giveBack(std::unique_ptr<Buffer> buffer) {
    std::unique_ptr<Buffer> surplus; // freed after the lock
    const std::scoped_lock lock(mutex_);
    kept_.push_back(std::move(buffer));
    if (kept_.size() > kMaxKept) {
        surplus = std::move(kept_.front());
        kept_.pop_front();
    }
}

} // namespace tenbitrec::engine
