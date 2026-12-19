package com.aura.music.playback

import androidx.media3.common.PlaybackException
import com.aura.music.data.network.BlockReason
import com.aura.music.data.network.DynamicDataBlocked
import kotlinx.coroutines.TimeoutCancellationException
import org.schabi.newpipe.extractor.exceptions.ContentNotAvailableException
import org.schabi.newpipe.extractor.exceptions.ParsingException
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

internal enum class Recovery { REFRESH, OTHER_CODEC }

internal data class PlaybackFailure(val message: String, val recovery: Recovery? = null)

// Media3 1.5.1 serializes only the cause's class and message across the session.
// Match HttpDataSource.InvalidResponseCodeException's exact format, never a URL.
private val responseCode = Regex("Response code: ([1-5][0-9]{2})")

internal fun playbackFailure(code: Int, cause: Throwable?, blocked: BlockReason?): PlaybackFailure {
    val status = cause?.message?.let { responseCode.matchEntire(it)?.groupValues?.get(1)?.toIntOrNull() }
    if (blocked != null && code in PlaybackException.ERROR_CODE_IO_UNSPECIFIED..PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS) {
        return PlaybackFailure(blocked.message())
    }
    return when (code) {
        PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS -> when (status) {
            403, 404, 410 -> PlaybackFailure("Stream unavailable (HTTP $status). Tap Play to retry.", Recovery.REFRESH)
            429 -> PlaybackFailure("Too many requests (HTTP 429). Try again later.")
            null -> PlaybackFailure("The audio server rejected the request. Try again later.")
            else -> PlaybackFailure("Audio server error (HTTP $status). Try again later.")
        }
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED -> PlaybackFailure("Check your connection and tap Play.")
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
        PlaybackException.ERROR_CODE_TIMEOUT -> PlaybackFailure("Connection timed out. Tap Play to retry.")
        PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND -> PlaybackFailure("Audio file not found. Download it again.")
        PlaybackException.ERROR_CODE_IO_NO_PERMISSION -> PlaybackFailure("No permission to read this audio file.")
        PlaybackException.ERROR_CODE_IO_INVALID_HTTP_CONTENT_TYPE,
        PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
        PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
        PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
        PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
        PlaybackException.ERROR_CODE_DECODING_FAILED -> PlaybackFailure("Can't read this audio format.", Recovery.OTHER_CODEC)
        else -> PlaybackFailure("Audio failed to load (code $code). Tap Play to retry.")
    }
}

internal fun playRequestError(error: Throwable): String {
    for (cause in generateSequence(error) { it.cause }.take(12)) {
        when (cause) {
            is DynamicDataBlocked -> return "Streaming is disabled on this connection. Check your data settings."
            is UnknownHostException -> return "Can't reach the audio server. Check your connection."
            is SocketTimeoutException, is TimeoutCancellationException -> return "The audio request timed out. Try again."
            is ReCaptchaException -> return "Too many requests. Try again later."
            is ContentNotAvailableException -> return "This track isn't available right now."
            is ParsingException -> return "Couldn't read the audio source. Try again later."
        }
    }
    return "Couldn't play this right now. Try again."
}