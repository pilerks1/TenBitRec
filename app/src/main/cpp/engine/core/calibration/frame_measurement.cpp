#include "core/calibration/frame_measurement.h"

#include <algorithm>
#include <cmath>
#include <cstddef>
#include <utility>

namespace tenbitrec::engine {
namespace {

constexpr std::uint32_t kBlockSide = 32; // in photosites of one color
constexpr std::uint32_t kMinSize = kBlockSide * 2 * 2 * 2;
constexpr double kOutlierSigmas = 6.0;
constexpr double kTopShare = 0.001;

// The middle half of the frame's width and height, in quads. Whole blocks only.
struct Region {
    std::uint32_t left;
    std::uint32_t top;
    std::uint32_t width;
    std::uint32_t height;
};

Region middle(const FramePair& pair) {
    const std::uint32_t width = pair.width / 4 / kBlockSide * kBlockSide;
    const std::uint32_t height = pair.height / 4 / kBlockSide * kBlockSide;
    return {.left = (pair.width / 2 - width) / 2,
            .top = (pair.height / 2 - height) / 2,
            .width = width,
            .height = height};
}

Result<void> validate(const FramePair& pair) {
    const std::size_t pixels = std::size_t{pair.width} * pair.height;
    if (pair.width < kMinSize || pair.height < kMinSize || pair.width % 2 != 0 || pair.height % 2 != 0 ||
        pair.first.size() < pixels || pair.second.size() < pixels) {
        return fail(ErrorCode::InvalidInput, "The frames to measure are damaged");
    }
    return {};
}

struct Moments {
    double mean = 0.0;
    double variance = 0.0;
};

Moments moments(double count, double sum, double squareSum) {
    const double mean = sum / count;
    return {.mean = mean, .variance = std::max(0.0, squareSum / count - mean * mean)};
}

// How often each RAW value occurs.
using Histogram = std::vector<std::uint32_t>;

Moments momentsOf(const Histogram& histogram, double low, double high) {
    double count = 0.0;
    double sum = 0.0;
    double squareSum = 0.0;
    for (std::size_t value = 0; value < histogram.size(); ++value) {
        const auto level = static_cast<double>(value);
        if (histogram[value] == 0 || level < low || level > high) {
            continue;
        }
        count += histogram[value];
        sum += histogram[value] * level;
        squareSum += histogram[value] * level * level;
    }
    return count > 0.0 ? moments(count, sum, squareSum) : Moments{};
}

Moments withoutOutliers(const Histogram& histogram) {
    const Moments all = momentsOf(histogram, 0.0, static_cast<double>(histogram.size()));
    const double reach = kOutlierSigmas * std::sqrt(all.variance) + 1.0;
    return momentsOf(histogram, all.mean - reach, all.mean + reach);
}

void measureTop(const Histogram& histogram, double count, ChannelMeasurement& result) {
    double above = 0.0;
    std::size_t value = histogram.size();
    while (value > 0 && above < count * kTopShare) {
        --value;
        above += histogram[value];
    }
    // Clipped photosites can still differ by one.
    const double below = value > 0 ? histogram[value - 1] : 0.0;
    result.top = static_cast<double>(value);
    result.atTop = (above + below) / count;
}

// The variance of the means of lines, less what random noise alone gives them.
double banding(const std::vector<double>& lineSums, double lineLength, double noise) {
    double sum = 0.0;
    double squareSum = 0.0;
    for (const double lineSum : lineSums) {
        const double mean = lineSum / lineLength;
        sum += mean;
        squareSum += mean * mean;
    }
    const double variance = moments(static_cast<double>(lineSums.size()), sum, squareSum).variance;
    return std::max(0.0, variance - noise / lineLength);
}

struct BlockSums {
    double sum = 0.0;
    double difference = 0.0;
    double differenceSquare = 0.0;
};

class ChannelMeter {
public:
    ChannelMeter(const FramePair& pair, const Region& region, std::uint32_t site, double black, double range)
        : pair_(pair), region_(region), site_(site), black_(black), range_(range), histogram_(65536),
          rowSums_(region.height), columnSums_(region.width) {}

    ChannelMeasurement measure() {
        for (std::uint32_t y = 0; y < region_.height; y += kBlockSide) {
            for (std::uint32_t x = 0; x < region_.width; x += kBlockSide) {
                addBlock(readBlock(x, y));
            }
        }
        const auto count = static_cast<double>(std::size_t{region_.width} * region_.height);
        const Moments difference = moments(count, differenceSum_, differenceSquareSum_);
        const Moments pattern = withoutOutliers(histogram_);
        const double scale = range_ * range_;
        result_.firstMean = ((sum_ + differenceSum_) / 2.0 / count - black_) / range_;
        result_.secondMean = ((sum_ - differenceSum_) / 2.0 / count - black_) / range_;
        result_.noise = difference.variance / 2.0 / scale;
        result_.patternNoise = pattern.variance / scale;
        result_.rowBanding = banding(rowSums_, region_.width, pattern.variance) / scale;
        result_.columnBanding = banding(columnSums_, region_.height, pattern.variance) / scale;
        measureTop(histogram_, count, result_);
        return result_;
    }

private:
    BlockSums readBlock(std::uint32_t left, std::uint32_t top) {
        BlockSums block;
        for (std::uint32_t y = top; y < top + kBlockSide; ++y) {
            const std::size_t row = std::size_t{(region_.top + y) * 2 + site_ / 2} * pair_.width;
            for (std::uint32_t x = left; x < left + kBlockSide; ++x) {
                const std::size_t index = row + std::size_t{region_.left + x} * 2 + site_ % 2;
                const std::uint16_t first = pair_.first[index];
                const double second = pair_.second[index];
                const double difference = first - second;
                block.sum += first + second;
                block.difference += difference;
                block.differenceSquare += difference * difference;
                ++histogram_[first];
                rowSums_[y] += first;
                columnSums_[x] += first;
            }
        }
        return block;
    }

    void addBlock(const BlockSums& block) {
        constexpr double kCount = double{kBlockSide} * kBlockSide;
        sum_ += block.sum;
        differenceSum_ += block.difference;
        differenceSquareSum_ += block.differenceSquare;
        const double signal = (block.sum / 2.0 / kCount - black_) / range_;
        const double noise =
            moments(kCount, block.difference, block.differenceSquare).variance / 2.0 / (range_ * range_);
        const bool isFirst = result_.blocks == 0.0;
        result_.darkestBlock = isFirst ? signal : std::min(result_.darkestBlock, signal);
        result_.brightestBlock = isFirst ? signal : std::max(result_.brightestBlock, signal);
        result_.blocks += 1.0;
        result_.signalSum += signal;
        result_.signalSquareSum += signal * signal;
        result_.noiseSum += noise;
        result_.signalNoiseSum += signal * noise;
    }

    const FramePair& pair_;
    const Region& region_;
    std::uint32_t site_;
    double black_;
    double range_;
    Histogram histogram_; // of the first frame, like the row and column sums
    std::vector<double> rowSums_;
    std::vector<double> columnSums_;
    double sum_ = 0.0; // of both frames
    double differenceSum_ = 0.0;
    double differenceSquareSum_ = 0.0;
    ChannelMeasurement result_;
};

bool standsOut(std::span<const std::uint16_t> frame, std::size_t index, std::size_t width, double threshold) {
    const double limit = frame[index] - threshold;
    // Most photosites fail on the first neighbor.
    return frame[index - 2] < limit && frame[index + 2] < limit && frame[index - 2 * width] < limit &&
           frame[index + 2 * width] < limit && frame[index - 2 * width - 2] < limit &&
           frame[index - 2 * width + 2] < limit && frame[index + 2 * width - 2] < limit &&
           frame[index + 2 * width + 2] < limit;
}

} // namespace

Result<FrameMeasurement> measureFrames(const FramePair& pair, const SensorLevels& levels) {
    if (const auto valid = validate(pair); !valid) {
        return std::unexpected(valid.error());
    }
    const Region region = middle(pair);
    FrameMeasurement result;
    for (std::uint32_t site = 0; site < result.size(); ++site) {
        const double black = levels.black[site];
        const double range = double{levels.white} - black;
        if (!(range >= 1.0)) {
            return fail(ErrorCode::InvalidInput, "The black and white levels are invalid");
        }
        result[site] = ChannelMeter(pair, region, site, black, range).measure();
    }
    return result;
}

Result<std::vector<PixelPosition>> findHotPixels(const FramePair& pair, double threshold) {
    if (const auto valid = validate(pair); !valid) {
        return std::unexpected(valid.error());
    }
    std::vector<PixelPosition> found;
    for (std::uint32_t y = 2; y < pair.height - 2; ++y) {
        for (std::uint32_t x = 2; x < pair.width - 2; ++x) {
            const std::size_t index = std::size_t{y} * pair.width + x;
            if (standsOut(pair.first, index, pair.width, threshold) &&
                standsOut(pair.second, index, pair.width, threshold)) {
                found.push_back({.x = x, .y = y});
                if (found.size() == kMaxHotPixels) {
                    return found;
                }
            }
        }
    }
    return found;
}

} // namespace tenbitrec::engine
