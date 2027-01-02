package com.darmix.darmixmp3.engine

import androidx.annotation.StringRes
import com.darmix.darmixmp3.R

enum class DownloadError(@StringRes val message: Int, val retryWithUpdate: Boolean = false, val temporary: Boolean = retryWithUpdate) {
    NETWORK(R.string.error_network, temporary = true),
    BOT_CHECK(R.string.error_bot, true),
    PRIVATE(R.string.error_private),
    AGE(R.string.error_age),
    REGION(R.string.error_region),
    LIVE(R.string.error_live),
    UNAVAILABLE(R.string.error_unavailable),
    STORAGE(R.string.error_storage, temporary = true),
    DEVICE(R.string.error_device),
    ENGINE(R.string.error_engine, true);

    companion object {
        fun classify(output: String): DownloadError {
            val start = output.indexOf("ERROR:")
            val text = (if (start >= 0) output.substring(start) else output).lowercase()
            fun has(vararg terms: String) = terms.any { it in text }
            return when {
                has("no space left", "errno 28", "disk quota") -> STORAGE
                has("not a bot", "try again later", "rate-limited", "rate limited", "http error 429", "too many requests") -> BOT_CHECK
                has("confirm your age", "age-restricted", "inappropriate for some users") -> AGE
                has("private video", "members-only", "members only", "join this channel", "requires payment") -> PRIVATE
                has("your country", "geo restrict", "geo-restrict") -> REGION
                has("premieres in", "live event will begin", "is_live", "does not pass filter") -> LIVE
                has(
                    "unable to resolve host", "failed to resolve", "name resolution", "no address associated",
                    "network is unreachable", "timed out", "connection reset", "connection refused",
                    "connection aborted", "remote end closed", "incompleteread", "no route to host",
                    "more expected", "urlopen error", "connection broken", "broken pipe", "unexpected_eof",
                    "eof occurred", "software caused connection abort"
                ) -> NETWORK
                has("http error 403", "requested format is not available", "signature", "nsig") -> ENGINE
                has("video unavailable", "has been removed", "no longer available", "account associated", "is not available") -> UNAVAILABLE
                has("can't open file", "cannot link executable", "permission denied") -> DEVICE
                else -> ENGINE
            }
        }
    }
}

class DownloadException(val reason: DownloadError, cause: Throwable? = null) : Exception(cause)
