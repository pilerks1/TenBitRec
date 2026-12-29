#include "core/vulkan/pipeline_cache.h"

#include <fstream>
#include <iterator>
#include <random>
#include <string>
#include <utility>
#include <vector>

#include "core/log.h"

namespace tenbitrec::engine {

Result<PipelineCache> PipelineCache::load(const Device& device, std::filesystem::path file) {
    std::vector<char> saved;
    if (std::ifstream input(file, std::ios::binary); input) {
        saved.assign(std::istreambuf_iterator<char>(input), std::istreambuf_iterator<char>());
    }
    VkPipelineCacheCreateInfo info{.sType = VK_STRUCTURE_TYPE_PIPELINE_CACHE_CREATE_INFO,
                                   .initialDataSize = saved.size(),
                                   .pInitialData = saved.data()};
    VkPipelineCache handle = VK_NULL_HANDLE;
    VkResult result = vkCreatePipelineCache(device.get(), &info, nullptr, &handle);
    if (result != VK_SUCCESS && !saved.empty()) { // start over without the file
        info.initialDataSize = 0;
        result = vkCreatePipelineCache(device.get(), &info, nullptr, &handle);
    }
    if (result != VK_SUCCESS) {
        return failVulkan(result, "creating the pipeline cache");
    }
    PipelineCache cache;
    cache.device_ = device.get();
    cache.cache_ = PipelineCacheHandle(device.get(), handle);
    cache.file_ = std::move(file);
    return cache;
}

void PipelineCache::save() const {
    std::size_t size = 0;
    if (vkGetPipelineCacheData(device_, cache_.get(), &size, nullptr) != VK_SUCCESS || size == 0) {
        return;
    }
    std::vector<char> data(size);
    if (vkGetPipelineCacheData(device_, cache_.get(), &size, data.data()) != VK_SUCCESS) {
        return;
    }
    // Drivers may crash on a half-written cache, so the file is replaced only by a complete one. The random
    // name keeps two running copies of the program apart.
    std::error_code error;
    std::filesystem::create_directories(file_.parent_path(), error);
    auto complete = file_;
    complete += "." + std::to_string(std::random_device{}()) + ".tmp";
    std::ofstream output(complete, std::ios::binary | std::ios::trunc);
    output.write(data.data(), static_cast<std::streamsize>(size));
    output.close();
    if (output) {
        std::filesystem::rename(complete, file_, error);
    }
    if (!output || error) {
        logMessage("The pipeline cache could not be saved");
        std::filesystem::remove(complete, error);
    }
}

} // namespace tenbitrec::engine
