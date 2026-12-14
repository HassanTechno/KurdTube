package com.techno.kurdtube.backend.download

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.Build
import android.os.ParcelFileDescriptor
import com.naman14.androidlame.AndroidLame
import com.naman14.androidlame.LameBuilder
import com.techno.kurdtube.backend.utils.LOG
import java.io.BufferedOutputStream
import java.io.IOException
import java.io.OutputStream
import java.nio.ByteOrder

/**
 * Turns a downloaded YouTube audio stream (AAC in MP4 or Opus in WebM) into an MP3 file.
 *
 * YouTube does not serve MP3, so the stream is decoded to PCM with [MediaCodec] and encoded
 * again with LAME. The decoder runs on the caller's thread, the download manager calls this
 * from its background download thread.
 */
object Mp3Converter {
    private const val TIMEOUT_US = 10_000L
    private const val OUTPUT_BUFFER_SIZE = 64 * 1024

    /** Highest MP3 bitrate; normal YouTube audio is 44.1/48 kHz and supports it. */
    private const val OUTPUT_BITRATE_KBPS = 320

    /**
     * @return true when [output] now contains a complete MP3 file.
     * @throws IOException when the stream cannot be decoded or encoded.
     */
    fun convert(
        source: ParcelFileDescriptor,
        output: OutputStream,
        shouldCancel: () -> Boolean = { false },
        onProgress: (percent: Float) -> Unit = {},
    ): Boolean =
        transcode(
            source = source,
            output = output,
            startUs = 0L,
            endUs = 0L,
            shouldCancel = shouldCancel,
            onProgress = onProgress,
        )

    /**
     * Re-encodes only [startMs]..[endMs] of the source as an MP3. The decoder starts at the
     * previous sync frame and the PCM frames outside the range are dropped, so the cut is
     * accurate to a few milliseconds and works for MP3, M4A and WebM sources alike.
     */
    fun trim(
        source: ParcelFileDescriptor,
        output: OutputStream,
        startMs: Long,
        endMs: Long,
        shouldCancel: () -> Boolean = { false },
        onProgress: (percent: Float) -> Unit = {},
    ): Boolean {
        val startUs = startMs.coerceAtLeast(0L) * 1000L
        val endUs = endMs.coerceAtLeast(0L) * 1000L
        if (endUs <= startUs) throw IOException("the cut range is empty")

        return transcode(
            source = source,
            output = output,
            startUs = startUs,
            endUs = endUs,
            shouldCancel = shouldCancel,
            onProgress = onProgress,
        )
    }

    private fun transcode(
        source: ParcelFileDescriptor,
        output: OutputStream,
        startUs: Long,
        endUs: Long,
        shouldCancel: () -> Boolean,
        onProgress: (percent: Float) -> Unit,
    ): Boolean {
        val extractor = MediaExtractor()
        var decoder: MediaCodec? = null
        var encoder: AndroidLame? = null
        val sink = BufferedOutputStream(output, OUTPUT_BUFFER_SIZE)
        val rangeStartUs = startUs.coerceAtLeast(0L)
        val rangeEndUs = if (endUs > rangeStartUs) endUs else 0L

        try {
            extractor.setDataSource(source.fileDescriptor)

            val trackIndex =
                (0 until extractor.trackCount).firstOrNull { index ->
                    val mime = extractor.getTrackFormat(index).getString(MediaFormat.KEY_MIME)
                    mime?.startsWith("audio/") == true
                } ?: throw IOException("the file has no audio track")

            extractor.selectTrack(trackIndex)

            val inputFormat = extractor.getTrackFormat(trackIndex)
            val inputMime =
                inputFormat.getString(MediaFormat.KEY_MIME)
                    ?: throw IOException("the audio track has no mime type")

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                // the encoder needs signed 16 bit samples, not float
                inputFormat.setInteger(
                    MediaFormat.KEY_PCM_ENCODING,
                    AudioFormat.ENCODING_PCM_16BIT,
                )
            }

            val durationUs =
                if (inputFormat.containsKey(MediaFormat.KEY_DURATION)) {
                    inputFormat.getLong(MediaFormat.KEY_DURATION)
                } else {
                    0L
                }

            var channels =
                intOr(inputFormat, MediaFormat.KEY_CHANNEL_COUNT, 2)
                    .coerceIn(1, 2)
            var sampleRate = intOr(inputFormat, MediaFormat.KEY_SAMPLE_RATE, 44100)

            if (rangeStartUs > 0L) {
                extractor.seekTo(rangeStartUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            }

            decoder = MediaCodec.createDecoderByType(inputMime)
            decoder.configure(inputFormat, null, null, 0)
            decoder.start()

            val bufferInfo = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false

            while (!outputDone) {
                if (shouldCancel()) throw IOException("the conversion was cancelled")

                if (!inputDone) {
                    val inputIndex = decoder.dequeueInputBuffer(TIMEOUT_US)

                    if (inputIndex >= 0) {
                        val inputBuffer = decoder.getInputBuffer(inputIndex)
                        val size =
                            if (inputBuffer != null) {
                                extractor.readSampleData(inputBuffer, 0)
                            } else {
                                -1
                            }

                        val sampleTime = extractor.sampleTime
                        val reachedEnd =
                            rangeEndUs > 0L && sampleTime >= 0L && sampleTime >= rangeEndUs

                        if (size < 0 || reachedEnd) {
                            decoder.queueInputBuffer(
                                inputIndex,
                                0,
                                0,
                                0,
                                MediaCodec.BUFFER_FLAG_END_OF_STREAM,
                            )
                            inputDone = true
                        } else {
                            decoder.queueInputBuffer(
                                inputIndex,
                                0,
                                size,
                                sampleTime,
                                0,
                            )
                            extractor.advance()
                        }
                    }
                }

                when (val outputIndex = decoder.dequeueOutputBuffer(bufferInfo, TIMEOUT_US)) {
                    MediaCodec.INFO_TRY_AGAIN_LATER -> {
                        Unit
                    }

                    MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val outputFormat = decoder.outputFormat
                        sampleRate =
                            intOr(
                                outputFormat,
                                MediaFormat.KEY_SAMPLE_RATE,
                                sampleRate,
                            )
                        channels =
                            intOr(
                                outputFormat,
                                MediaFormat.KEY_CHANNEL_COUNT,
                                channels,
                            ).coerceIn(1, 2)

                        encoder?.close()
                        encoder = createEncoder(sampleRate, channels)
                    }

                    else -> {
                        if (outputIndex < 0) continue

                        if (bufferInfo.size > 0) {
                            if (encoder == null) {
                                encoder = createEncoder(sampleRate, channels)
                            }

                            val outputBuffer = decoder.getOutputBuffer(outputIndex)
                            if (outputBuffer != null) {
                                outputBuffer.position(bufferInfo.offset)
                                outputBuffer.limit(bufferInfo.offset + bufferInfo.size)

                                // Android media buffers are little endian 16 bit PCM
                                val pcm = ShortArray(bufferInfo.size / 2)
                                outputBuffer
                                    .order(ByteOrder.LITTLE_ENDIAN)
                                    .asShortBuffer()
                                    .get(pcm)

                                val frames = pcm.size / channels
                                val frameDurationUs =
                                    if (sampleRate > 0) 1_000_000.0 / sampleRate else 0.0
                                val bufferStartUs = bufferInfo.presentationTimeUs
                                val bufferEndUs =
                                    bufferStartUs +
                                        (frames * frameDurationUs).toLong()

                                var firstFrame = 0
                                var lastFrame = frames

                                if (rangeStartUs > 0L && bufferStartUs < rangeStartUs) {
                                    firstFrame =
                                        Math
                                            .ceil(
                                                (rangeStartUs - bufferStartUs) / frameDurationUs,
                                            ).toInt()
                                            .coerceIn(0, frames)
                                }

                                if (rangeEndUs > 0L && bufferEndUs > rangeEndUs) {
                                    lastFrame =
                                        Math
                                            .floor(
                                                (rangeEndUs - bufferStartUs) / frameDurationUs,
                                            ).toInt()
                                            .coerceIn(0, frames)
                                }

                                val outputFrames = lastFrame - firstFrame
                                if (outputFrames > 0) {
                                    val startSample = firstFrame * channels
                                    val endSample = lastFrame * channels
                                    val outputPcm =
                                        if (firstFrame == 0 && lastFrame == frames) {
                                            pcm
                                        } else {
                                            pcm.copyOfRange(startSample, endSample)
                                        }

                                    val mp3Buffer =
                                        ByteArray(MP3_BUFFER_HEADROOM + outputFrames * 5 / 4)
                                    val encoded =
                                        encoder!!.encodeBufferInterLeaved(
                                            outputPcm,
                                            outputFrames,
                                            mp3Buffer,
                                        )

                                    if (encoded < 0) {
                                        throw IOException("LAME could not encode ($encoded)")
                                    }

                                    if (encoded > 0) sink.write(mp3Buffer, 0, encoded)
                                }

                                when {
                                    rangeEndUs > rangeStartUs -> {
                                        val percent =
                                            (bufferEndUs - rangeStartUs).toFloat() /
                                                (rangeEndUs - rangeStartUs)
                                        onProgress(percent.coerceIn(0f, 1f))
                                    }

                                    durationUs > 0L -> {
                                        val percent =
                                            bufferInfo.presentationTimeUs.toFloat() /
                                                durationUs
                                        onProgress(percent.coerceIn(0f, 1f))
                                    }
                                }
                            }

                            decoder.releaseOutputBuffer(outputIndex, false)
                        } else {
                            decoder.releaseOutputBuffer(outputIndex, false)
                        }

                        val endOfStream =
                            bufferInfo.flags and
                                MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                        if (endOfStream) outputDone = true
                    }
                }
            }

            val lame = encoder ?: throw IOException("no audio was decoded")

            val finalBuffer = ByteArray(MP3_BUFFER_HEADROOM + 2 * 1024)
            val flushed = lame.flush(finalBuffer)
            if (flushed > 0) sink.write(finalBuffer, 0, flushed)

            sink.flush()
            onProgress(1f)

            LOG("MP3 conversion finished (${channels}ch, ${sampleRate}Hz)")
            return true
        } finally {
            runCatching { encoder?.close() }
            runCatching { sink.close() }
            runCatching { decoder?.stop() }
            runCatching { decoder?.release() }
            runCatching { extractor.release() }
        }
    }

    private fun intOr(
        format: MediaFormat,
        key: String,
        fallback: Int,
    ): Int =
        try {
            if (format.containsKey(key)) format.getInteger(key) else fallback
        } catch (error: Exception) {
            fallback
        }

    private fun createEncoder(
        sampleRate: Int,
        channels: Int,
    ): AndroidLame =
        LameBuilder()
            .setInSampleRate(sampleRate)
            .setOutSampleRate(sampleRate)
            .setOutChannels(channels)
            .setOutBitrate(outputBitrate(sampleRate))
            .setMode(
                if (channels > 1) LameBuilder.Mode.JSTEREO else LameBuilder.Mode.MONO,
            )
            // LAME quality 0 is the slowest (best) psychoacoustic search, 9 the
            // fastest. 5 keeps the MP3 preparation from dominating the download
            // time; at 320 kbps the encoder is not the quality bottleneck.
            .setQuality(5)
            .setVbrMode(LameBuilder.VbrMode.VBR_OFF)
            .build()

    /**
     * 320 kbps is only valid for 32/44.1/48 kHz. Older MPEG-2/2.5 modes cap the
     * bitrate, so a rare low-sample-rate source gets the highest valid rate.
     */
    private fun outputBitrate(sampleRate: Int): Int =
        when {
            sampleRate >= 32_000 -> OUTPUT_BITRATE_KBPS
            sampleRate >= 16_000 -> 160
            else -> 64
        }

    /** LAME asks for 1.25 * samples + 7200 bytes of room for one encode call. */
    private const val MP3_BUFFER_HEADROOM = 7200 + 16
}
