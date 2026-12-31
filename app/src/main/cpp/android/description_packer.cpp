#include "description_packer.h"

#include <array>
#include <cstdint>
#include <cstring>
#include <optional>
#include <string>
#include <type_traits>
#include <vector>

namespace tenbitrec::engine {
namespace {

constexpr std::uint32_t kDescriptionVersion = 3;

class Writer {
public:
    explicit Writer(std::span<std::byte> buffer) : left_(buffer) { put(kDescriptionVersion); }

    bool fits() const { return fits_; }

    template <typename... Values>
    void putAll(const Values&... values) {
        (put(values), ...);
    }

    template <typename Value>
        requires std::is_arithmetic_v<Value>
    void put(Value value) {
        putBytes(std::as_bytes(std::span(&value, 1)));
    }

    void put(bool value) { put(static_cast<std::uint8_t>(value ? 1 : 0)); }

    void put(std::string_view text) {
        put(static_cast<std::uint32_t>(text.size()));
        putBytes(std::as_bytes(std::span(text)));
    }

    void put(const std::string& text) { put(std::string_view(text)); }

    template <typename Value>
    void put(const std::optional<Value>& value) {
        put(value.has_value());
        if (value) {
            put(*value);
        }
    }

    template <typename Value, std::size_t kSize>
    void put(const std::array<Value, kSize>& values) {
        for (const Value& value : values) {
            put(value);
        }
    }

    template <typename Value>
    void put(const std::vector<Value>& values) {
        put(static_cast<std::uint32_t>(values.size()));
        for (const Value& value : values) {
            put(value);
        }
    }

    void put(const CooperativeMatrixType& type) { putAll(type.size, type.components); }
    void put(const QueueFamily& family) { putAll(family.flags, family.count, family.timestampBits); }
    void put(const FormatSupport& format) { putAll(format.name, format.features); }
    void put(const MemoryHeap& heap) { putAll(heap.bytes, heap.flags, heap.budgetBytes, heap.usedBytes); }
    void put(const MemoryType& type) { putAll(type.heap, type.properties); }
    void put(const ImportResult& result) { putAll(result.isUsable, result.detail); }
    void put(const PixelPosition& position) { putAll(position.x, position.y); }
    void put(const ChannelMeasurement& channel) {
        putAll(channel.firstMean, channel.secondMean, channel.noise, channel.patternNoise, channel.rowBanding,
               channel.columnBanding, channel.top, channel.atTop, channel.darkestBlock,
               channel.brightestBlock, channel.blocks, channel.signalSum, channel.signalSquareSum,
               channel.noiseSum, channel.signalNoiseSum);
    }
    void put(const DeviceExtension& extension) { putAll(extension.name, extension.version); }

private:
    void putBytes(std::span<const std::byte> bytes) {
        if (!fits_ || bytes.size() > left_.size()) {
            fits_ = false;
            return;
        }
        std::memcpy(left_.data(), bytes.data(), bytes.size());
        left_ = left_.subspan(bytes.size());
    }

    std::span<std::byte> left_;
    bool fits_ = true;
};

void putIdentity(Writer& writer, const GpuIdentity& gpu) {
    writer.putAll(gpu.name, gpu.vendorId, gpu.deviceId, gpu.deviceType, gpu.loaderVersion, gpu.apiVersion,
                  gpu.driverVersion, gpu.driverName, gpu.driverInfo, gpu.conformanceVersion);
}

void putLimits(Writer& writer, const ComputeLimits& limits) {
    writer.putAll(limits.sharedMemoryBytes, limits.workGroupInvocations, limits.workGroupSize,
                  limits.workGroupCount, limits.subgroupSize, limits.subgroupStages,
                  limits.subgroupOperations, limits.minSubgroupSize, limits.maxSubgroupSize,
                  limits.pushConstantBytes, limits.storageBufferRange, limits.storageBufferAlignment,
                  limits.storageBuffersPerStage, limits.storageImagesPerStage, limits.sampledImagesPerStage,
                  limits.imageDimension2D, limits.maxBufferBytes, limits.maxAllocationBytes,
                  limits.allocationCount, limits.timestamps, limits.timestampPeriodNanos);
}

void putFeatures(Writer& writer, const GpuFeatures& features) {
    writer.putAll(features.storageBuffer16Bit, features.float16, features.timelineSemaphore,
                  features.storageBuffer8Bit, features.int16, features.int8, features.subgroupSizeControl,
                  features.integerDotProduct, features.fastDotProduct8BitSigned,
                  features.fastDotProduct8BitUnsigned, features.fastDotProduct8BitMixed,
                  features.fastDotProduct4x8BitPackedSigned, features.fastDotProduct4x8BitPackedUnsigned,
                  features.fastDotProduct4x8BitPackedMixed, features.cooperativeMatrix,
                  features.cooperativeMatrixTypes, features.samplerYcbcrConversion);
}

} // namespace

bool pack(const DeviceDescription& description, std::span<std::byte> buffer) {
    Writer writer(buffer);
    writer.put(description.missingBaseline);
    putIdentity(writer, description.identity);
    putLimits(writer, description.limits);
    putFeatures(writer, description.features);
    writer.putAll(description.queueFamilies, description.formats, description.heaps, description.memoryTypes,
                  description.extensions);
    return writer.fits();
}

bool pack(const PipelineTest& test, std::span<std::byte> buffer) {
    Writer writer(buffer);
    writer.putAll(test.buildMilliseconds, test.pixelMemoryType, test.pixelMemoryProperties);
    return writer.fits();
}

bool pack(const FrameMeasurement& measurement, std::span<std::byte> buffer) {
    Writer writer(buffer);
    writer.put(measurement);
    return writer.fits();
}

bool pack(const std::vector<PixelPosition>& positions, std::span<std::byte> buffer) {
    Writer writer(buffer);
    writer.put(positions);
    return writer.fits();
}

bool pack(const std::vector<std::string>& names, std::span<std::byte> buffer) {
    Writer writer(buffer);
    writer.put(names);
    return writer.fits();
}

bool pack(const ImportResult& result, std::span<std::byte> buffer) {
    Writer writer(buffer);
    writer.put(result);
    return writer.fits();
}

bool pack(const RawImportResult& result, std::span<std::byte> buffer) {
    Writer writer(buffer);
    writer.putAll(result.hardwareBuffer, result.hostPointer);
    return writer.fits();
}

bool pack(std::int64_t handle, std::span<std::byte> buffer) {
    Writer writer(buffer);
    writer.put(handle);
    return writer.fits();
}

bool packMessage(std::string_view message, std::span<std::byte> buffer) {
    Writer writer(buffer);
    writer.put(message);
    return writer.fits();
}

} // namespace tenbitrec::engine
