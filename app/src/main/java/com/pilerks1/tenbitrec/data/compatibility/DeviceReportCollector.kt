package com.pilerks1.tenbitrec.data.compatibility

import android.annotation.SuppressLint
import android.content.Context
import android.hardware.display.DisplayManager
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.MediaCodecList
import android.os.Build
import android.os.PowerManager
import android.os.storage.StorageManager
import android.system.Os
import android.system.OsConstants
import android.view.Display
import com.pilerks1.tenbitrec.BuildConfig
import com.pilerks1.tenbitrec.camera.processing.EngineResult
import com.pilerks1.tenbitrec.camera.processing.RawProcessingEngine
import com.pilerks1.tenbitrec.data.diagnostics.ErrorReporter

/** The phone around the camera: processor, display and microphones. */
internal class DeviceReportCollector(
    private val context: Context,
    private val engine: RawProcessingEngine,
    private val reporter: ErrorReporter
) {
    suspend fun collect(): List<CompatibilityTable> {
        val processor = (engine.processorFeatures() as? EngineResult.Success)?.value
        return listOf(device(processor), display(), microphones(), audioEncoders())
    }

    private fun device(processorFeatures: List<String>?) = fields("Device", buildList {
        val power = context.getSystemService(PowerManager::class.java)
        add("Model" to "${Build.MANUFACTURER} ${Build.MODEL}")
        add("Android" to "${Build.VERSION.RELEASE} · API ${Build.VERSION.SDK_INT}")
        add("Build" to Build.FINGERPRINT)
        add("Security Patch" to Build.VERSION.SECURITY_PATCH)
        if (Build.VERSION.SDK_INT >= 31) {
            add("Chip" to "${Build.SOC_MANUFACTURER} ${Build.SOC_MODEL}")
            add("Media Performance Class" to Build.VERSION.MEDIA_PERFORMANCE_CLASS.let { if (it == 0) "None" else it })
        }
        add("Processor Types" to Build.SUPPORTED_ABIS.joinToString())
        add("Processor Cores" to Runtime.getRuntime().availableProcessors())
        add("Processor Math" to processorFeatures?.joinToString())
        add("Memory Page Size" to "${Os.sysconf(OsConstants._SC_PAGESIZE) / 1024} KB")
        add("Free Storage at the Check" to reporter.query("allocatableBytes") {
            context.getSystemService(StorageManager::class.java).run { bytes(getAllocatableBytes(getUuidForPath(context.filesDir))) }
        })
        add("Thermal Status at the Check" to THERMAL.getOrNull(power.currentThermalStatus))
        add("Thermal Headroom at the Check" to power.getThermalHeadroom(10).takeUnless { it.isNaN() }?.let { decimals(it, 2) })
        if (Build.VERSION.SDK_INT >= 35) add("Thermal Thresholds" to reporter.query("thermalHeadroomThresholds") {
            power.thermalHeadroomThresholds.toSortedMap().map { (status, headroom) -> "${THERMAL.getOrNull(status) ?: status} ${decimals(headroom, 2)}" }.joinToString()
        })
        add("App" to BuildConfig.VERSION_NAME)
        add("CameraX" to BuildConfig.CAMERAX_VERSION)
    })

    /** The phone's own display; a scan has no screen of its own. */
    @Suppress("DEPRECATION") // The only source of HDR types before Android 14.
    private fun display(): CompatibilityTable {
        val display = context.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
        return fields("Display", buildList {
            val hdr = display.hdrCapabilities
            val types = if (Build.VERSION.SDK_INT >= 34) display.mode.supportedHdrTypes else hdr?.supportedHdrTypes
            add("HDR Types" to types?.joinToString { HDR_TYPES[it] ?: it.toString() })
            add("Brightest" to hdr?.desiredMaxLuminance?.let { "${decimals(it, 0)} nits" })
            add("Brightest, Whole Screen" to hdr?.desiredMaxAverageLuminance?.let { "${decimals(it, 0)} nits" })
            add("Darkest" to hdr?.desiredMinLuminance?.let { "${decimals(it, 4)} nits" })
            if (Build.VERSION.SDK_INT >= 34) {
                add("HDR to SDR Ratio" to support(display.isHdrSdrRatioAvailable))
                if (display.isHdrSdrRatioAvailable) add("HDR to SDR Ratio at the Check" to decimals(display.hdrSdrRatio, 2))
            }
            if (Build.VERSION.SDK_INT >= 36) add("Highest HDR to SDR Ratio" to decimals(display.highestHdrSdrRatio, 2))
            add("Wide Color" to support(display.isWideColorGamut))
            add("Wide Color Space" to display.preferredWideGamutColorSpace?.name)
            add("Modes" to display.supportedModes.joinToString("\n") { "${it.physicalWidth} × ${it.physicalHeight}, ${decimals(it.refreshRate, 0)} Hz" })
        })
    }

    private fun microphones(): CompatibilityTable {
        val audio = context.getSystemService(AudioManager::class.java)
        val rows = audio.getDevices(AudioManager.GET_DEVICES_INPUTS).map { device ->
            listOf(INPUTS[device.type] ?: "Type ${device.type}", device.sampleRates.joinToString().ifEmpty { "Any" },
                device.channelCounts.joinToString().ifEmpty { "Any" }, device.encodings.joinToString(transform = ::encoding).ifEmpty { "Any" })
        }
        val isUnprocessed = audio.getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED)?.toBoolean() == true
        return CompatibilityTable("Audio Inputs", listOf("Input", "Sample Rates", "Channels", "Formats"),
            rows + listOf(listOf("Unprocessed Source", support(isUnprocessed).orNotReported(), "—", "—")))
    }

    private fun audioEncoders() = CompatibilityTable("Audio Encoders", listOf("Type", "Name", "Sample Rates", "Channels", "Bitrate"),
        MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { it.isEncoder && !it.isAlias }.flatMap { info ->
            info.supportedTypes.mapNotNull { type -> info.getCapabilitiesForType(type).audioCapabilities?.let { audio ->
                listOf(type.removePrefix("audio/"), info.name, audio.supportedSampleRateRanges.joinToString { if (it.lower == it.upper) "${it.lower}" else "${it.lower}–${it.upper}" },
                    "Up to ${audio.maxInputChannelCount}", audio.bitrateRange.run { "${lower / 1000} to ${upper / 1000} kbps" })
            } }
        })

    private fun encoding(value: Int) = when (value) {
        AudioFormat.ENCODING_PCM_16BIT -> "16-bit"
        AudioFormat.ENCODING_PCM_FLOAT -> "Float"
        AudioFormat.ENCODING_PCM_8BIT -> "8-bit"
        21 -> "24-bit" // ENCODING_PCM_24BIT_PACKED, from Android 12
        22 -> "32-bit" // ENCODING_PCM_32BIT, from Android 12
        else -> value.toString()
    }

    @SuppressLint("InlinedApi") // An older phone never reports the newer types.
    private companion object {
        val THERMAL = listOf("None", "Light", "Moderate", "Severe", "Critical", "Emergency", "Shutdown")
        val HDR_TYPES = mapOf(Display.HdrCapabilities.HDR_TYPE_DOLBY_VISION to "Dolby Vision", Display.HdrCapabilities.HDR_TYPE_HDR10 to "HDR10",
            Display.HdrCapabilities.HDR_TYPE_HLG to "HLG", Display.HdrCapabilities.HDR_TYPE_HDR10_PLUS to "HDR10+")
        val INPUTS = mapOf(AudioDeviceInfo.TYPE_BUILTIN_MIC to "Built-in Microphone", AudioDeviceInfo.TYPE_WIRED_HEADSET to "Wired Headset",
            AudioDeviceInfo.TYPE_USB_DEVICE to "USB", AudioDeviceInfo.TYPE_USB_HEADSET to "USB Headset", AudioDeviceInfo.TYPE_BLUETOOTH_SCO to "Bluetooth",
            AudioDeviceInfo.TYPE_TELEPHONY to "Phone Call", AudioDeviceInfo.TYPE_FM_TUNER to "FM Radio", AudioDeviceInfo.TYPE_REMOTE_SUBMIX to "App Audio")
    }
}
