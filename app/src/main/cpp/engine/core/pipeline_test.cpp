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
    const auto graph = PhotoGraph::create(*device, VK_NULL_HANDLE);
    const auto elapsed = std::chrono::steady_clock::now() - start;
    if (!graph) {
        return std::unexpected(graph.error());
    }
    const auto input = storageBufferMemory(*device, BufferAccess::CpuWrites);
    if (!input) {
        return std::unexpected(input.error());
    }
    const auto output = storageBufferMemory(*device, BufferAccess::CpuReads);
    if (!output) {
        return std::unexpected(output.error());
    }
    return PipelineTest{
        .buildMilliseconds = static_cast<std::uint32_t>(
            std::chrono::duration_cast<std::chrono::milliseconds>(elapsed).count()),
        .inputMemoryType = input->type,
        .inputMemoryProperties = input->properties,
        .outputMemoryType = output->type,
        .outputMemoryProperties = output->properties,
    };
}

} // namespace tenbitrec::engine
