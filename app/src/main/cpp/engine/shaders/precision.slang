// Storage and arithmetic types that the build option ENGINE_PRECISION switches:
//   fp32          32-bit mosaic, 32-bit demosaic (the reference)
//   fp16-storage  16-bit mosaic, 32-bit demosaic (the default)
//   fp16          16-bit mosaic, 16-bit demosaic
module precision;

#if defined(ENGINE_PRECISION_FP32)
public typealias MosaicPair = float2;
#else
public typealias MosaicPair = half2;
#endif

#if defined(ENGINE_PRECISION_FP16)
public typealias DemosaicScalar = half;
#else
public typealias DemosaicScalar = float;
#endif
