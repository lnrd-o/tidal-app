package io.github.lnrdo.mytidal.playback

import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.mediacodec.MediaCodecInfo
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil

/**
 * Chooses the decoders of the audio. On a Galaxy S24 with Android 17 the FLAC decoder of the maker (c2.sec.flac.decoder), when it is asked for floating point
 * samples of a 16-bit song, says that it gives them and hands over the 16-bit samples as they are. Read as floating point they are noise. The decoders of
 * Android itself are right, so they go first, and the one of the maker is used only for what no other can read.
 */
@UnstableApi
object Decoders : MediaCodecSelector {
    override fun getDecoderInfos(mimeType: String, requiresSecureDecoder: Boolean, requiresTunnelingDecoder: Boolean): List<MediaCodecInfo> {
        val found = MediaCodecSelector.DEFAULT.getDecoderInfos(mimeType, requiresSecureDecoder, requiresTunnelingDecoder)
        return if (mimeType.startsWith("audio/")) trusted(found) { it.name } else found
    }

    /** [found] in the same order, with the decoders of the maker last. */
    fun <T> trusted(found: List<T>, name: (T) -> String): List<T> = found.sortedBy { if (name(it).startsWith("c2.sec.", ignoreCase = true)) 1 else 0 }

    /** Whether this phone has the FLAC decoder that gives noise, so that what D'JAI kept about songs may come from it. */
    fun mayHaveGivenNoise(): Boolean = runCatching { MediaCodecUtil.getDecoderInfos("audio/flac", false, false).any { it.name.equals("c2.sec.flac.decoder", ignoreCase = true) } }.getOrDefault(false)
}
