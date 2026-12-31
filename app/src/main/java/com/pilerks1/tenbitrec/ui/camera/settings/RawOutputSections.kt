package com.pilerks1.tenbitrec.ui.camera.settings

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.pilerks1.tenbitrec.R
import com.pilerks1.tenbitrec.camera.model.RawPhotoOutput
import com.pilerks1.tenbitrec.camera.model.RawVideoOutput
import com.pilerks1.tenbitrec.ui.ChoiceRow

/** Grayed until the photo encoder exists. */
@Composable
internal fun RawPhotoOutputSection(output: RawPhotoOutput) {
    SectionTitle(stringResource(R.string.ui_output))
    FixedChoiceRow(stringResource(R.string.ui_format), output.format)
    FixedChoiceRow(stringResource(R.string.ui_bit_depth), "${output.bitDepth}-bit")
    HdrSettingsSliderRow(
        label = stringResource(R.string.ui_quality),
        valueText = output.quality.toString(),
        progress = output.quality / 100f,
        onProgressChange = {},
        enabled = false
    )
    HdrSettingsSwitchRow(
        label = stringResource(R.string.ui_save_dng),
        checked = output.saveDng,
        onCheckedChange = {},
        enabled = false
    )
}

/** Grayed until the video encoder exists. */
@Composable
internal fun RawVideoOutputSections(output: RawVideoOutput) {
    SectionTitle(stringResource(R.string.ui_output))
    FixedChoiceRow(stringResource(R.string.ui_video_codec), output.codec)
    FixedChoiceRow(stringResource(R.string.ui_bit_depth), "${output.bitDepth}-bit")
    RecordingBitrateRow(stringResource(R.string.ui_bitrate_mbps), output.bitrate, onChange = {}, enabled = false)
    SectionDivider()
    SectionTitle(stringResource(R.string.ui_audio))
    FixedChoiceRow(stringResource(R.string.ui_audio_codec), output.audioCodec ?: stringResource(R.string.ui_auto))
    RecordingBitrateRow(stringResource(R.string.ui_bitrate_kbps), output.audioBitrate, onChange = {}, audio = true, enabled = false)
}

/** A dropdown that shows its value but can't be opened yet. */
@Composable
internal fun FixedChoiceRow(label: String, value: String) =
    ChoiceRow(label, value, choices = emptyList<Pair<Unit, String>>(), onSelect = {}, enabled = false)
