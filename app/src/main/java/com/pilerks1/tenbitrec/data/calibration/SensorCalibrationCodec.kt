package com.pilerks1.tenbitrec.data.calibration

import android.graphics.Point
import com.pilerks1.tenbitrec.camera.model.RawFormat
import com.pilerks1.tenbitrec.camera.model.fromStorageId
import com.pilerks1.tenbitrec.data.storage.nullable
import com.pilerks1.tenbitrec.data.storage.objects
import com.pilerks1.tenbitrec.data.storage.putNullable
import org.json.JSONArray
import org.json.JSONObject

/** One saved calibration, with the phone and camera setup it belongs to. */
internal object SensorCalibrationCodec {
    private const val SCHEMA_VERSION = 1

    fun encode(environment: String, value: SensorCalibration): String = JSONObject().apply {
        put("schemaVersion", SCHEMA_VERSION)
        put("environment", environment)
        put("format", value.format.storageId)
        put("takenAt", value.takenAtMillis)
        put("steps", JSONArray(value.steps.map { step -> JSONObject().apply {
            put("iso", step.iso); put("rawIso", step.rawIso)
            put("blackOffset", JSONArray(step.blackOffset.map { it.toDouble() }))
            putNullable("noiseScale", step.noise?.let { noise -> JSONArray(noise.map { it.scale }) })
            putNullable("noiseOffset", step.noise?.let { noise -> JSONArray(noise.map { it.offset }) })
            put("darkNoise", JSONArray(step.darkNoise))
            put("rowBanding", JSONArray(step.rowBanding)); put("columnBanding", JSONArray(step.columnBanding))
        } }))
        putNullable("whiteLevel", value.whiteLevel?.toDouble())
        put("darkExposures", JSONArray(value.darkExposures.map {
            JSONObject().put("shutter", it.shutterNanos).put("level", it.level).put("noise", it.noise)
        }))
        put("hotPixels", JSONArray(value.hotPixels.flatMap { listOf(it.x, it.y) }))
        put("isLinear", value.isLinear)
        put("isRangeApproximate", value.isRangeApproximate)
    }.toString()

    /** Null when it was taken in another [environment]. */
    fun decode(json: String, environment: String): SensorCalibration? {
        val root = JSONObject(json)
        if (root.getInt("schemaVersion") != SCHEMA_VERSION || root.getString("environment") != environment) return null
        return SensorCalibration(
            format = checkNotNull(fromStorageId<RawFormat>(root.getString("format"))),
            takenAtMillis = root.getLong("takenAt"),
            steps = root.getJSONArray("steps").objects().map(::readStep).also { require(it.isNotEmpty()) },
            whiteLevel = root.nullable("whiteLevel", JSONObject::getDouble)?.toFloat(),
            darkExposures = root.getJSONArray("darkExposures").objects().map {
                DarkExposure(it.getLong("shutter"), it.getDouble("level"), it.getDouble("noise"))
            },
            hotPixels = root.getJSONArray("hotPixels").let { list -> List(list.length() / 2) { Point(list.getInt(2 * it), list.getInt(2 * it + 1)) } },
            isLinear = root.getBoolean("isLinear"),
            isRangeApproximate = root.getBoolean("isRangeApproximate")
        )
    }

    private fun readStep(step: JSONObject): IsoStep {
        val scales = step.nullable("noiseScale", JSONObject::getJSONArray)?.quad()
        val offsets = step.nullable("noiseOffset", JSONObject::getJSONArray)?.quad()
        return IsoStep(
            iso = step.getInt("iso"),
            rawIso = step.getDouble("rawIso").also { require(it > 0.0) },
            blackOffset = step.getJSONArray("blackOffset").quad().map { it.toFloat() },
            noise = if (scales == null || offsets == null) null else scales.zip(offsets, ::NoiseModel),
            darkNoise = step.getJSONArray("darkNoise").quad(),
            rowBanding = step.getJSONArray("rowBanding").quad(),
            columnBanding = step.getJSONArray("columnBanding").quad()
        )
    }

    private fun JSONArray.quad(): List<Double> = List(length()) { getDouble(it) }.also { require(it.size == 4) }
}
