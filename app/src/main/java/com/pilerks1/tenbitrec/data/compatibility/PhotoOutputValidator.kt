package com.pilerks1.tenbitrec.data.compatibility

import android.annotation.SuppressLint
import android.content.Context
import android.media.ExifInterface
import android.media.MediaFormat
import android.util.Size
import com.pilerks1.tenbitrec.camera.encoding.DeclaredColor
import com.pilerks1.tenbitrec.camera.encoding.HeicEncoder
import com.pilerks1.tenbitrec.camera.encoding.HeifEncodeResult
import com.pilerks1.tenbitrec.camera.encoding.HeifOutput
import com.pilerks1.tenbitrec.camera.encoding.HeifOutputInspector
import com.pilerks1.tenbitrec.camera.encoding.PhotoExifTags
import com.pilerks1.tenbitrec.camera.encoding.StillExifBuilder
import com.pilerks1.tenbitrec.camera.encoding.StillHeifEncoder
import com.pilerks1.tenbitrec.camera.encoding.TiffTag
import com.pilerks1.tenbitrec.camera.encoding.YuvImage
import com.pilerks1.tenbitrec.camera.model.ChromaLocation
import com.pilerks1.tenbitrec.camera.model.PhotoEncoding
import com.pilerks1.tenbitrec.data.diagnostics.ErrorReporter
import com.pilerks1.tenbitrec.data.diagnostics.IssueCode
import java.io.File
import java.io.RandomAccessFile
import java.util.Locale
import kotlinx.coroutines.CancellationException
import com.pilerks1.tenbitrec.data.compatibility.CompatibilityStatus as S

/**
 * Finds out which kinds of photo the phone's encoder really writes, because it can accept a setting and still
 * write something else. Encodes a synthetic photo at the real size through the app's own encoder, then reads
 * the file back. Uses no camera and no GPU.
 */
internal class PhotoOutputValidator(private val context: Context, private val reporter: ErrorReporter) {
    class Result(val check: PhotoOutputCheck, val details: List<String>)

    /** [image] shows [PhotoTestPattern], wherever it comes from. */
    fun validate(encoder: HeicEncoder, size: Size, encoding: PhotoEncoding, image: YuvImage = PhotoTestPattern.create(size, encoding)): Result {
        val file = File(context.cacheDir, "photo-output-check.heic")
        return try {
            val encoded = RandomAccessFile(file, "rw").use { output ->
                StillHeifEncoder(encoder, size, encoding, QUALITY).use {
                    it.encode(image, PhotoTestPattern.ROTATION_DEGREES, exif(), output.fd)
                }
            }
            val heif = HeifOutputInspector.read(file)
            val decoded = PhotoTestPattern.decode(file, size)
            // HEVC's default is the left side, for a stream that doesn't say.
            val chroma = ChromaLocation.entries.firstOrNull { it.code == (heif.sequence.chromaLocation ?: 0) }
            val failure = failure(encoding, heif, decoded, chroma, readsExif(file))
            Result(PhotoOutputCheck(encoding, chroma, failure), details(encoded, heif, decoded, chroma, file.length()))
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            reporter.report(IssueCode.CAPABILITY_QUERY, "photoOutputCheck", error, mapOf("encoding" to encoding.storageId), notify = false)
            Result(PhotoOutputCheck(encoding, null, error.message ?: error.javaClass.simpleName), FIELDS.map { S.UNKNOWN.label })
        } finally {
            file.delete()
        }
    }

    private fun failure(
        encoding: PhotoEncoding,
        heif: HeifOutput,
        decoded: PhotoTestPattern.Decoded,
        chroma: ChromaLocation?,
        hasReadableExif: Boolean
    ): String? = when {
        heif.sequence.bitDepth != encoding.bitDepth -> "The file is ${heif.sequence.bitDepth}-bit"
        // Without a curve that has a name, missing tags are as good as unspecified ones.
        heif.color == null && encoding.transfer != null -> "The file has no color tags"
        heif.color?.let { matches(it, encoding) } == false -> "The file's color tags are wrong"
        heif.sequence.color?.let { contradicts(it, encoding) } == true -> "The image data has other color tags"
        chroma == null -> "The color sample location isn't supported"
        decoded.greySteps < MIN_GREY_STEPS.getValue(encoding.bitDepth) -> "The file has only ${decoded.greySteps} steps of grey"
        // Android may convert the others for its screen, so only SDR can be compared.
        encoding.transfer == MediaFormat.COLOR_TRANSFER_SDR_VIDEO && decoded.colorError > MAX_COLOR_ERROR -> "The colors changed"
        heif.rotationDegrees != PhotoTestPattern.ROTATION_DEGREES -> "The rotation is wrong"
        !heif.hasExif || !hasReadableExif -> "The camera details are missing"
        else -> null
    }

    private fun matches(color: DeclaredColor, encoding: PhotoEncoding) = color.primaries == encoding.isoPrimaries &&
        color.transfer in encoding.isoTransfers && color.matrix == encoding.isoMatrix && color.isFullRange

    /** Unspecified values contradict nothing. */
    private fun contradicts(color: DeclaredColor, encoding: PhotoEncoding): Boolean {
        fun differs(value: Int, allowed: Set<Int>) = value != UNSPECIFIED && value !in allowed
        return differs(color.primaries, setOf(encoding.isoPrimaries)) || differs(color.transfer, encoding.isoTransfers) ||
            differs(color.matrix, setOf(encoding.isoMatrix)) || !color.isFullRange
    }

    private fun details(encoded: HeifEncodeResult, heif: HeifOutput, decoded: PhotoTestPattern.Decoded, chroma: ChromaLocation?, bytes: Long) =
        listOf(
            "${heif.sequence.bitDepth}",
            describe(heif.color) + if (encoded.isColorTagAdded) " (Added by the App)" else "",
            describe(heif.sequence.color),
            chroma?.let { it.displayName + if (heif.sequence.chromaLocation == null) " (Default)" else "" } ?: "${heif.sequence.chromaLocation}",
            "${decoded.greySteps}",
            String.format(Locale.US, "%.1f%%", decoded.colorError * 100),
            encoded.outputFormat.run { "${heif.tiles} of ${number(MediaFormat.KEY_TILE_WIDTH)} × ${number(MediaFormat.KEY_TILE_HEIGHT)}" },
            encoded.inputFormat.run { "${number(MediaFormat.KEY_STRIDE)} × ${number(MediaFormat.KEY_SLICE_HEIGHT)}" },
            "${encoded.millis} ms",
            "${bytes / 1024} KB"
        )

    private fun MediaFormat.number(key: String): String = if (containsKey(key)) "${getInteger(key)}" else "?"

    /** Primaries, transfer and matrix by their ISO numbers. */
    private fun describe(color: DeclaredColor?): String = color?.run {
        "$primaries, $transfer, $matrix, ${if (isFullRange) "Full" else "Limited"}"
    } ?: S.NOT_REPORTED.label

    private fun exif() = StillExifBuilder.build(listOf(TiffTag(TAG_ORIENTATION, TiffTag.Type.SHORT, listOf(PhotoExifTags.orientation(PhotoTestPattern.ROTATION_DEGREES)))),
        listOf(TiffTag(TAG_ISO, TiffTag.Type.SHORT, listOf(TEST_ISO))))

    /** The platform's reader on purpose: it is the one galleries and the media scanner rely on. */
    @SuppressLint("ExifInterface")
    private fun readsExif(file: File) =
        ExifInterface(file).getAttributeInt(ExifInterface.TAG_ISO_SPEED_RATINGS, 0) == TEST_ISO

    companion object {
        /** The rows of [Result.details]. Color tags are primaries, transfer, matrix, and range. */
        val FIELDS = listOf("Bit Depth", "Color Tags", "Color Tags in Image Data", "Color Sample Location", "Grey Steps",
            "Largest Color Error", "Tiles", "Input Stride × Rows", "Time", "File Size")

        private const val QUALITY = 100
        private const val UNSPECIFIED = 2
        private const val TAG_ORIENTATION = 274
        private const val TAG_ISO = 34855
        private const val TEST_ISO = 1234
        private const val MAX_COLOR_ERROR = 0.04
        /** 8-bit data can't have more than 256, whatever the file claims. */
        private val MIN_GREY_STEPS = mapOf(8 to 200, 10 to 600)
    }
}
