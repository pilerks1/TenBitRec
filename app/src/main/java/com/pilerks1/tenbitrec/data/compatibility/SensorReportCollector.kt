package com.pilerks1.tenbitrec.data.compatibility

import android.graphics.Rect
import android.hardware.camera2.CameraCharacteristics.Key
import android.hardware.camera2.params.ColorSpaceTransform
import android.os.Build
import com.pilerks1.tenbitrec.camera.camera2.CameraMetadata
import com.pilerks1.tenbitrec.data.diagnostics.ErrorReporter
import android.hardware.camera2.CameraCharacteristics as C

/** Everything the camera says about its sensor, color, noise and lens. */
internal class SensorReportCollector(private val metadata: CameraMetadata, private val reporter: ErrorReporter) {
    private fun <T> read(key: Key<T>): T? = reporter.query(key.name) { metadata[key] }

    fun collect(): List<CompatibilityTable> = listOf(sensor(), color(), noiseAndLens())

    private fun sensor() = fields("Sensor", buildList {
        val pixels = read(C.SENSOR_INFO_PIXEL_ARRAY_SIZE)
        val physical = read(C.SENSOR_INFO_PHYSICAL_SIZE)
        add("Color Filter" to read(C.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT)?.let { COLOR_FILTERS.getOrElse(it) { _ -> it.toString() } })
        add("Active Array Before Correction" to read(C.SENSOR_INFO_PRE_CORRECTION_ACTIVE_ARRAY_SIZE)?.let(::rect))
        if (Build.VERSION.SDK_INT >= 31) {
            add("Pixel Array, Unbinned" to read(C.SENSOR_INFO_PIXEL_ARRAY_SIZE_MAXIMUM_RESOLUTION)?.label())
            add("Active Array Before Correction, Unbinned" to read(C.SENSOR_INFO_PRE_CORRECTION_ACTIVE_ARRAY_SIZE_MAXIMUM_RESOLUTION)?.let(::rect))
            add("Active Array, Unbinned" to read(C.SENSOR_INFO_ACTIVE_ARRAY_SIZE_MAXIMUM_RESOLUTION)?.let(::rect))
        }
        add("Pixel Size" to if (pixels != null && physical != null) "${decimals(physical.width * 1000 / pixels.width, 2)} µm" else null)
        add("White Level" to read(C.SENSOR_INFO_WHITE_LEVEL))
        add("Black Levels" to read(C.SENSOR_BLACK_LEVEL_PATTERN)?.let { pattern -> (0..3).joinToString { "${pattern.getOffsetForIndex(it % 2, it / 2)}" } })
        add("Optical Black Areas" to read(C.SENSOR_OPTICAL_BLACK_REGIONS)?.joinToString("\n", transform = ::rect))
        add("Lens Shading Already Applied" to yesNo(read(C.SENSOR_INFO_LENS_SHADING_APPLIED)))
        val iso = read(C.SENSOR_INFO_SENSITIVITY_RANGE)
        val analog = read(C.SENSOR_MAX_ANALOG_SENSITIVITY)
        add("Gain Above the Analog ISO" to if (iso != null && analog != null) "${decimals(iso.upper.toDouble() / analog)}×" else null)
        add("Test Patterns" to read(C.SENSOR_AVAILABLE_TEST_PATTERN_MODES)?.joinToString { TEST_PATTERNS[it] ?: it.toString() })
    })

    private fun color() = fields("Color Calibration", buildList {
        add("Light Source 1" to read(C.SENSOR_REFERENCE_ILLUMINANT1)?.let(::lightSource))
        add("Light Source 2" to read(C.SENSOR_REFERENCE_ILLUMINANT2)?.let { lightSource(it.toInt() and 0xFF) })
        add("Color Matrix 1" to read(C.SENSOR_COLOR_TRANSFORM1)?.let(::matrix))
        add("Color Matrix 2" to read(C.SENSOR_COLOR_TRANSFORM2)?.let(::matrix))
        add("Forward Matrix 1" to read(C.SENSOR_FORWARD_MATRIX1)?.let(::matrix))
        add("Forward Matrix 2" to read(C.SENSOR_FORWARD_MATRIX2)?.let(::matrix))
        add("Calibration Matrix 1" to read(C.SENSOR_CALIBRATION_TRANSFORM1)?.let(::matrix))
        add("Calibration Matrix 2" to read(C.SENSOR_CALIBRATION_TRANSFORM2)?.let(::matrix))
        if (Build.VERSION.SDK_INT >= 36) {
            add("Color Correction Modes" to read(C.COLOR_CORRECTION_AVAILABLE_MODES)?.let { modes(it, listOf("Matrix", "Fast", "High Quality", "Color Temperature")) })
        }
    })

    private fun noiseAndLens() = fields("Noise, Defects and Lens", buildList {
        add("Hot Pixel Map" to read(C.STATISTICS_INFO_AVAILABLE_HOT_PIXEL_MAP_MODES)?.let { support(true in it) })
        add("Lens Shading Map Modes" to read(C.STATISTICS_INFO_AVAILABLE_LENS_SHADING_MAP_MODES)?.let { modes(it, OFF_ON) })
        add("Hyperfocal Distance" to read(C.LENS_INFO_HYPERFOCAL_DISTANCE)?.let { if (it > 0f) "${decimals(1 / it)} m" else null })
        add("Focus Distances" to read(C.LENS_INFO_FOCUS_DISTANCE_CALIBRATION)?.let { listOf("Uncalibrated", "Approximate", "Calibrated").getOrNull(it) ?: it })
        add("Lens Intrinsics" to read(C.LENS_INTRINSIC_CALIBRATION)?.let(::numbers))
        add("Lens Distortion" to read(C.LENS_DISTORTION)?.let(::numbers))
        if (Build.VERSION.SDK_INT >= 31) {
            add("Lens Intrinsics, Unbinned" to read(C.LENS_INTRINSIC_CALIBRATION_MAXIMUM_RESOLUTION)?.let(::numbers))
            add("Lens Distortion, Unbinned" to read(C.LENS_DISTORTION_MAXIMUM_RESOLUTION)?.let(::numbers))
        }
        add("Lens Rotation" to read(C.LENS_POSE_ROTATION)?.let(::numbers))
        add("Lens Position" to read(C.LENS_POSE_TRANSLATION)?.let(::numbers))
        add("Lens Position Measured From" to read(C.LENS_POSE_REFERENCE)?.let { listOf("Main Camera", "Gyroscope", "Undefined", "Car").getOrNull(it) ?: it })
        add("Stabilization Movement Reported" to read(C.STATISTICS_INFO_AVAILABLE_OIS_DATA_MODES)?.let { support(1 in it) })
    })

    private fun rect(value: Rect) = "${value.width()} × ${value.height()} at ${value.left}, ${value.top}"
    private fun numbers(values: FloatArray) = values.joinToString { decimals(it, 4) }
    private fun modes(values: IntArray, names: List<String>) = values.joinToString { names.getOrNull(it) ?: it.toString() }
    private fun matrix(value: ColorSpaceTransform) = (0..2).joinToString("\n") { row -> (0..2).joinToString { decimals(value.getElement(it, row).toDouble(), 4) } }
    private fun lightSource(code: Int) = LIGHT_SOURCES[code]?.let { "$it ($code)" } ?: code.toString()

    private companion object {
        val COLOR_FILTERS = listOf("RGGB", "GRBG", "GBRG", "BGGR", "RGB", "Monochrome", "Near Infrared")
        val TEST_PATTERNS = mapOf(0 to "Off", 1 to "Solid Color", 2 to "Color Bars", 3 to "Color Bars Fading to Grey", 4 to "PN9", 5 to "Black", 256 to "Custom")
        val LIGHT_SOURCES = mapOf(1 to "Daylight", 2 to "Fluorescent", 3 to "Tungsten", 4 to "Flash", 9 to "Fine Weather", 10 to "Cloudy", 11 to "Shade",
            12 to "Daylight Fluorescent", 13 to "Day White Fluorescent", 14 to "Cool White Fluorescent", 15 to "White Fluorescent",
            17 to "Standard A", 18 to "Standard B", 19 to "Standard C", 20 to "D55", 21 to "D65", 22 to "D75", 23 to "D50", 24 to "Studio Tungsten")
        val OFF_ON = listOf("Off", "On")
    }
}
