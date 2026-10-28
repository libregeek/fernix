// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.libregeek.fernix.playback

import android.content.Context
import android.media.MediaFormat
import android.os.Handler
import androidx.media3.common.AudioAttributes
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.audio.AudioRendererEventListener
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.MediaCodecAudioRenderer
import androidx.media3.exoplayer.mediacodec.MediaCodecAdapter
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector

/**
 * The one place the player is built (spec/architecture.md §8), so the service and the audio-path test use
 * the same configuration. **Sound quality is never traded for anything**: no custom audio processors, no
 * playback speed or pitch change, no silence skipping, no volume normalisation, no resampling or
 * downmixing; the decoders and the audio sink run with ExoPlayer's defaults, with **one approved
 * exception**: float output is on (2026-10-24). With the default, ExoPlayer converts 24-bit (and wider)
 * PCM to 16-bit before the audio track; with float output it becomes 32-bit float, which holds 24-bit
 * values exactly. 16-bit sources are left as they are: [HighResFloatRenderer] asks the decoder for float
 * only when the source itself is wider than 16 bits (2026-10-28; without it Media3 asked every decoder for
 * float, and the MediaTek MP3 decoder of a Redmi logged "BAD CODEC" at each track and played float). Add nothing else here that changes the signal
 * without the maintainer's approval, and re-run `AudioPathTest` after any change.
 */
object PlayerFactory {

    @OptIn(UnstableApi::class)
    fun create(context: Context): ExoPlayer = ExoPlayer.Builder(context, HighResFloatRenderersFactory(context).setEnableAudioFloatOutput(true))
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                .build(),
            /* handleAudioFocus = */ true,
        )
        .setHandleAudioBecomingNoisy(true)
        // CPU wake lock only; no Wi-Fi lock since nothing is streamed.
        .setWakeMode(C.WAKE_MODE_LOCAL)
        .build()
}

/** [DefaultRenderersFactory] whose audio renderer is a [HighResFloatRenderer]. */
@OptIn(UnstableApi::class)
private class HighResFloatRenderersFactory(context: Context) : DefaultRenderersFactory(context) {
    override fun buildAudioRenderers(
        context: Context,
        extensionRendererMode: Int,
        mediaCodecSelector: MediaCodecSelector,
        enableDecoderFallback: Boolean,
        audioSink: AudioSink,
        eventHandler: Handler,
        eventListener: AudioRendererEventListener,
        out: ArrayList<Renderer>,
    ) {
        out.add(
            HighResFloatRenderer(
                context, MediaCodecAdapter.Factory.getDefault(context), mediaCodecSelector,
                enableDecoderFallback, eventHandler, eventListener, audioSink,
            ),
        )
    }
}

/**
 * Media3 asks the decoder for float output whenever the audio sink can take float, whatever the source.
 * This keeps that request only for a source that carries more than 16 bits (a 24-bit FLAC, whose [Format]
 * names its bit depth); MP3, AAC, Vorbis and Opus, which carry none, are decoded as the platform decodes them
 * by default.
 */
@OptIn(UnstableApi::class)
private class HighResFloatRenderer(
    context: Context,
    codecAdapterFactory: MediaCodecAdapter.Factory,
    selector: MediaCodecSelector,
    enableDecoderFallback: Boolean,
    eventHandler: Handler,
    eventListener: AudioRendererEventListener,
    audioSink: AudioSink,
) : MediaCodecAudioRenderer(context, codecAdapterFactory, selector, enableDecoderFallback, eventHandler, eventListener, audioSink) {

    override fun getMediaFormat(format: Format, codecMimeType: String, codecMaxInputSize: Int, codecOperatingRate: Float): MediaFormat {
        val mediaFormat = super.getMediaFormat(format, codecMimeType, codecMaxInputSize, codecOperatingRate)
        if (!isHighResolution(format.pcmEncoding)) mediaFormat.removeKey(MediaFormat.KEY_PCM_ENCODING)
        return mediaFormat
    }

    private fun isHighResolution(pcmEncoding: Int) = when (pcmEncoding) {
        C.ENCODING_PCM_24BIT, C.ENCODING_PCM_32BIT, C.ENCODING_PCM_FLOAT -> true
        else -> false
    }
}
