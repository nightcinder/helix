package com.onyxlens.helix.stream

import android.media.MediaCodecList
import android.util.Log

internal data class VideoDecoder(val name: String, val mime: String, val hardware: Boolean, val softwareOnly: Boolean)

internal fun orderedVideoDecoders(mime: String, codecs: List<VideoDecoder>): List<VideoDecoder> = codecs
    .filter { it.mime.equals(mime, ignoreCase = true) }
    .sortedWith(compareByDescending<VideoDecoder> { it.hardware && !it.softwareOnly }.thenBy { it.softwareOnly })

internal class VideoDecoderCatalog {
    private val codecs by lazy {
        try {
            MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
                .filterNot { it.isEncoder || it.isAlias }
                .flatMap { info ->
                    info.supportedTypes.map { mime ->
                        VideoDecoder(info.name, mime, info.isHardwareAccelerated, info.isSoftwareOnly)
                    }
                }
        } catch (failure: IllegalStateException) {
            Log.w(TAG, "Decoder list unavailable. Using native codec selection.", failure)
            emptyList()
        }
    }

    fun candidates(mime: String): Array<String> =
        orderedVideoDecoders(mime, codecs).map { it.name }.toTypedArray()

    private companion object {
        const val TAG = "HelixMoonlight"
    }
}
