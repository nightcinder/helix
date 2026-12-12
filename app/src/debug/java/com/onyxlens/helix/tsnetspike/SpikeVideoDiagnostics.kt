package com.onyxlens.helix.tsnetspike

import android.media.MediaCodecList
import android.util.Log

internal data class SpikeDecoder(val name: String, val mime: String, val hardware: Boolean, val softwareOnly: Boolean)

internal fun orderedVideoDecoders(mime: String, codecs: List<SpikeDecoder>): List<SpikeDecoder> = codecs
    .filter { it.mime.equals(mime, ignoreCase = true) }
    .sortedWith(compareByDescending<SpikeDecoder> { it.hardware && !it.softwareOnly }.thenBy { it.softwareOnly })

internal data class SpikeVideoStats(
    val decoderName: String?,
    val renderedFrames: Long,
    val droppedFrames: Long,
    val outputDrops: Long,
    val networkMissingFrames: Long,
)

internal class SpikeVideoDiagnostics {
    private val codecs by lazy {
        try {
            MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
                .filterNot { it.isEncoder || it.isAlias }
                .flatMap { info ->
                    info.supportedTypes.map { mime ->
                        SpikeDecoder(info.name, mime, info.isHardwareAccelerated, info.isSoftwareOnly)
                    }
                }
        } catch (failure: IllegalStateException) {
            Log.w(TAG, "Decoder list unavailable. Using native codec selection.", failure)
            emptyList()
        }
    }

    fun decoderCandidates(mime: String): Array<String> =
        orderedVideoDecoders(mime, codecs).map { it.name }.toTypedArray()

    fun decoderHardware(name: String): Boolean? = codecs.firstOrNull { it.name == name }?.let {
        it.hardware && !it.softwareOnly
    }

    external fun readNative(): SpikeVideoStats?

    private companion object {
        const val TAG = "HelixTsnetSpike"
    }
}
