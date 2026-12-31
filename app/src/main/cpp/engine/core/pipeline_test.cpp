#include "core/pipeline_test.h"

#include <chrono>

#include "core/graph/photo_graph.h"
#include "core/vulkan/buffer.h"
#include "core/vulkan/device.h"
#include "core/vulkan/instance.h"

namespace tenbitrec::engine {

Result<PipelineTest> testPipelines() {
    const auto instance = Instance::create();
    if (!instance) {
        return std::unexpected(instance.error());
    }
    const auto device = Device::create(instance->get());
    if (!device) {
        return std::unexpected(device.error());
    }
    const auto start = std::chrono::steady_clock::now();
    const auto graph = PhotoGraph::create(*device, VK_NULL_HANDLE, {});
    const auto elapsed = std::chrono::steady_clock::now() - start;
    if (!graph) {
        return std::unexpected(graph.error());
    }
    const auto pixels = storageBufferMemory(*device, BufferAccess::CpuReads);
    if (!pixels) {
        return std::unexpected(pixels.error());
    }
    return PipelineTest{
        .buildMilliseconds = static_cast<std::uint32_t>(
            std::chrono::duration_cast<std::chrono::milliseconds>(elapsed).count()),
        .pixelMemoryType = pixels->type,
        .pixelMemoryProperties = pixels->properties,
    };
}

} // namespace tenbitrec::engine
