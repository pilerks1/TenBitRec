package com.pilerks1.tenbitrec.camera.encoding

import android.util.Size
import com.pilerks1.tenbitrec.camera.processing.RawDevelopRequest
import com.pilerks1.tenbitrec.camera.processing.RawPhotoMemory
import com.pilerks1.tenbitrec.data.storage.MediaDestination

/** What one press saves: a HEIC developed as [develop] says, and a DNG of the same frame when [savesDng]. */
class RawPhotoJob(
    val destination: MediaDestination,
    val develop: RawDevelopRequest,
    /** The image's expected size, for starting the encoder before the photo is there. */
    val size: Size,
    /** Null is the encoder's own. */
    val quality: Int?,
    val savesDng: Boolean,
    val memory: RawPhotoMemory
)
