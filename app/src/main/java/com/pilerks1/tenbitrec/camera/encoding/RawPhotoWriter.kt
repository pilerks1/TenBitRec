package com.pilerks1.tenbitrec.camera.encoding

import com.pilerks1.tenbitrec.camera.model.PhotoEncoding
import com.pilerks1.tenbitrec.camera.processing.DevelopedPhoto
import com.pilerks1.tenbitrec.camera.processing.RawFrame
import com.pilerks1.tenbitrec.data.storage.MediaDestination
import com.pilerks1.tenbitrec.data.storage.MediaStorageManager
import java.io.BufferedOutputStream
import java.io.FileDescriptor
import java.io.FileOutputStream

/** Writes a photo's files. A file that fails is deleted. Call from an IO dispatcher. */
internal class RawPhotoWriter(private val storage: MediaStorageManager) {
    private val heicEncoder by lazy { checkNotNull(RawEncoderCapabilities.heicEncoder()) { "No HEIC encoder" } }

    /** Call at the press. The caller closes it. */
    fun startEncoder(job: RawPhotoJob) = StillHeifEncoder(heicEncoder, job.size, PhotoEncoding.SDR_8, job.quality)

    /**
     * Gives [image] back as soon as the encoder has its copy. If the camera cropped the frame to another size
     * than expected, [started] can't take it and a new encoder is started.
     */
    fun writeHeic(frame: RawFrame, image: DevelopedPhoto, started: StillHeifEncoder, job: RawPhotoJob, name: String) {
        if (image.size == started.size) return encodeHeic(frame, image, started, job.destination, name)
        StillHeifEncoder(heicEncoder, image.size, PhotoEncoding.SDR_8, job.quality).use { encodeHeic(frame, image, it, job.destination, name) }
    }

    private fun encodeHeic(frame: RawFrame, image: DevelopedPhoto, encoder: StillHeifEncoder, destination: MediaDestination, name: String) =
        write(destination, "$name.heic", "image/heic") { file ->
            val exif = StillExifBuilder.build(PhotoExifTags.heicMain(frame), PhotoExifTags.heicExif(frame, image.size))
            encoder.encode(YuvImage(image.pixels, image.size, image.rowStride, PhotoEncoding.SDR_8),
                frame.orientationDegrees, exif, file, onInputCopied = image::close)
        }

    fun writeDng(frame: RawFrame, destination: MediaDestination, name: String) =
        write(destination, "$name.${StillDngWriter.EXTENSION}", StillDngWriter.MIME_TYPE) { file ->
            BufferedOutputStream(FileOutputStream(file), WRITE_BUFFER_BYTES).run {
                StillDngWriter.write(frame, this)
                flush()
            }
            DngExifSection.add(file, listOfNotNull(PhotoExifTags.baselineExposure(frame), PhotoExifTags.noiseProfile(frame)), PhotoExifTags.exif(frame, frame.size))
        }

    private fun write(destination: MediaDestination, fileName: String, mimeType: String, content: (FileDescriptor) -> Unit) {
        val output = storage.createPhoto(destination, fileName, mimeType)
        try {
            content(output.fileDescriptor)
            output.complete()
        } finally {
            output.abort() // Does nothing once the file is complete.
        }
    }

    private companion object {
        const val WRITE_BUFFER_BYTES = 256 * 1024
    }
}
