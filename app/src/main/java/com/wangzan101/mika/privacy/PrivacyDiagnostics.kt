package com.wangzan101.mika.privacy

import androidx.datastore.core.CorruptionException
import com.wangzan101.mika.diag.MikaLog
import kotlinx.coroutines.CancellationException

// Only fixed operation codes and exception types. Messages and stack traces may include SQL or JSON.
internal fun privacyFailure(operation: String, error: Throwable) {
    if (error is CancellationException) throw error
    val causes = generateSequence(error) { it.cause }.take(8).joinToString(" <- ") { it.javaClass.name }
    MikaLog.e("MikaPrivacy", "$operation $causes")
}

internal class PrivacyStateReadException(cause: Exception) : Exception(cause)

internal fun failureReason(error: Throwable, fallback: String): String {
    val causes = generateSequence(error) { it.cause }.take(8)
    return when {
        causes.any { it is CorruptionException } -> "data_corrupt"
        causes.any { it is PrivacyKeyUnavailableException } -> "key_unavailable"
        error is PrivacyStateReadException -> "state_read_failed"
        error is PrivacyDbException -> error.code
        else -> fallback
    }
}
