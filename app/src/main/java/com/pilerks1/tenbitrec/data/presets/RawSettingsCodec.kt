package com.pilerks1.tenbitrec.data.presets

import com.pilerks1.tenbitrec.camera.model.BUILT_RAW_CURVES
import com.pilerks1.tenbitrec.camera.model.Camera2ModeOverride
import com.pilerks1.tenbitrec.camera.model.GammaCurve
import com.pilerks1.tenbitrec.camera.model.GammaSettings
import com.pilerks1.tenbitrec.camera.model.PreviewDynamicRange
import com.pilerks1.tenbitrec.camera.model.RawAlgorithm
import com.pilerks1.tenbitrec.camera.model.RawCameraSettings
import com.pilerks1.tenbitrec.camera.model.RawFormat
import com.pilerks1.tenbitrec.camera.model.RawPhotoOutput
import com.pilerks1.tenbitrec.camera.model.RawPipeline
import com.pilerks1.tenbitrec.camera.model.RawSettings
import com.pilerks1.tenbitrec.camera.model.RawStep
import com.pilerks1.tenbitrec.camera.model.RawStepChoice
import com.pilerks1.tenbitrec.data.storage.nullable
import com.pilerks1.tenbitrec.data.storage.putNullable
import org.json.JSONObject

/**
 * The `raw` section of a preset, under [PresetCodec]'s rules. A step without a built algorithm and
 * the video output settings can't be changed yet, so they aren't stored.
 */
internal object RawSettingsCodec {
    private val storedSteps = RawStep.entries.filter { it.isAvailable }

    fun encode(value: RawSettings) = JSONObject().apply {
        put("camera", JSONObject().apply {
            // "format" held a value nobody could choose, so it is no longer read.
            putNullable("rawFormat", value.camera.format?.storageId)
            put("isOpticalStabilizationEnabled", value.camera.isOpticalStabilizationEnabled)
            put("autofocus", encodeModeOverride(value.camera.autofocus))
            put("isWaitToLockAeEnabled", value.camera.isWaitToLockAeEnabled)
            putRange("previewFrameRate", value.camera.previewFrameRate)
            putNullable("previewDynamicRange", value.camera.previewDynamicRange?.storageId)
        })
        put("photo", encodePipeline(value.photo))
        put("photoOutput", JSONObject().apply {
            // "quality" held a default nobody had chosen, so it is no longer read.
            putNullable("heicQuality", value.photoOutput.quality)
            put("saveDng", value.photoOutput.saveDng)
        })
        put("video", encodePipeline(value.video))
    }

    fun decode(fields: PresetFields, defaults: RawSettings): RawSettings {
        val camera = fields.section("camera")
        val photoOutput = fields.section("photoOutput")
        return defaults.copy(
            camera = RawCameraSettings(
                format = camera.field("rawFormat", defaults.camera.format) { key -> nullable(key) { storageId<RawFormat>(it) } },
                isOpticalStabilizationEnabled = camera.field("isOpticalStabilizationEnabled",
                    defaults.camera.isOpticalStabilizationEnabled, JSONObject::getBoolean),
                autofocus = camera.field("autofocus", defaults.camera.autofocus, JSONObject::modeOverride),
                isWaitToLockAeEnabled = camera.field("isWaitToLockAeEnabled",
                    defaults.camera.isWaitToLockAeEnabled, JSONObject::getBoolean),
                previewFrameRate = camera.field("previewFrameRate", defaults.camera.previewFrameRate) { range(it) },
                previewDynamicRange = camera.field("previewDynamicRange", defaults.camera.previewDynamicRange) { key ->
                    nullable(key) { storageId<PreviewDynamicRange>(it) }
                }
            ),
            photo = decodePipeline(fields.section("photo"), defaults.photo),
            video = decodePipeline(fields.section("video"), defaults.video),
            photoOutput = defaults.photoOutput.copy(
                quality = photoOutput.field("heicQuality", defaults.photoOutput.quality) { key ->
                    nullable(key) { getInt(it).also { value -> require(value in RawPhotoOutput.QUALITY_RANGE) } }
                },
                saveDng = photoOutput.field("saveDng", defaults.photoOutput.saveDng, JSONObject::getBoolean)
            )
        )
    }

    private fun encodePipeline(value: RawPipeline) = JSONObject().apply {
        put("steps", JSONObject().apply {
            storedSteps.forEach { step ->
                put(step.storageId, JSONObject().put("enabled", value[step].enabled)
                    .put("algorithm", value[step].algorithm.storageId))
            }
        })
        put("curve", value.gamma.curve.storageId)
        put("aeGreyPoint", value.gamma.aeGreyPoint.toDouble())
        put("maxBrightnessNits", value.gamma.maxBrightnessNits)
    }

    private fun decodePipeline(fields: PresetFields, defaults: RawPipeline): RawPipeline {
        val steps = fields.section("steps")
        val curve = fields.field("curve", defaults.gamma.curve) {
            storageId<GammaCurve>(it).also { value -> require(value in BUILT_RAW_CURVES) }
        }
        return RawPipeline(
            steps = storedSteps.associateWith { step ->
                steps.field(step.storageId, defaults[step]) { key ->
                    val entry = getJSONObject(key)
                    RawStepChoice(entry.getBoolean("enabled"), entry.storageId<RawAlgorithm>("algorithm")).also {
                        require(it.algorithm in step.algorithms && it.algorithm.isBuilt)
                        require(it.enabled || !step.isRequired)
                    }
                }
            },
            gamma = defaults.gamma.copy(
                curve = curve,
                aeGreyPoint = fields.field("aeGreyPoint", curve.defaultAeGreyPoint) {
                    getDouble(it).toFloat().also { value -> require(value in GammaSettings.AE_GREY_RANGE) }
                },
                maxBrightnessNits = fields.field("maxBrightnessNits", defaults.gamma.maxBrightnessNits) {
                    getInt(it).also { value -> require(value in GammaSettings.MAX_BRIGHTNESS_RANGE) }
                }
            )
        )
    }
}

internal fun encodeModeOverride(value: Camera2ModeOverride): JSONObject =
    JSONObject().put("enabled", value.enabled).apply { putNullable("mode", value.mode) }

/** An enabled override must have a mode. */
internal fun JSONObject.modeOverride(key: String): Camera2ModeOverride {
    val entry = getJSONObject(key)
    return Camera2ModeOverride(entry.getBoolean("enabled"), entry.nullable("mode", JSONObject::getInt))
        .also { require(!it.enabled || it.mode != null) }
}
