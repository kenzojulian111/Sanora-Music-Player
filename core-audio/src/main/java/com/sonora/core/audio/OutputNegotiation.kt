package com.sonora.core.audio

import kotlinx.coroutines.CancellationException

enum class RoutePhase { ROUTE_DETECTED, CAPABILITIES_READ, CONFIG_REQUESTED, STREAM_OPENING, STREAM_VERIFIED, ACTIVE, FAILED, CLOSED }
enum class OpenFailure {
    FORMAT_UNSUPPORTED, RATE_UNSUPPORTED, EXCLUSIVE_UNAVAILABLE, DEVICE_DISCONNECTED,
    PERMISSION_DENIED, PLATFORM_REJECTED_REQUEST, UNKNOWN_OPEN_FAILURE,
}

data class MixerRequest(val accepted: Boolean? = null, val readBackMatches: Boolean? = null)

data class OutputAttempt(
    val backend: OutputBackend, val rate: Int, val encoding: String, val sharing: String?,
    val mixer: MixerRequest? = null, val failure: OpenFailure? = null, val detail: String? = null,
)

data class NegotiationTrace(
    val generation: Long, val phase: RoutePhase, val attempts: List<OutputAttempt> = emptyList(),
) {
    val fallbackReason: String? get() = attempts.lastOrNull { it.failure != null }?.let {
        "${it.backend} ${it.rate} Hz ${it.encoding} · ${it.detail ?: it.failure}"
    }
}

internal fun encodingName(value: Int?) = when (value) {
    2 -> "I16"
    4 -> "Float"
    21 -> "I24"
    22 -> "I32"
    else -> value?.toString()
}

internal class OutputRejected(val reason: OpenFailure, message: String) : IllegalStateException(message)

// Result codes are defined by the bundled Oboe Definitions.h.
internal fun checkNativeOpen(code: Int, exclusive: Boolean) {
    if (code == 0) return
    val reason = when (code) {
        -899 -> OpenFailure.DEVICE_DISCONNECTED
        -883 -> OpenFailure.FORMAT_UNSUPPORTED
        -880 -> OpenFailure.RATE_UNSUPPORTED
        -889 -> if (exclusive) OpenFailure.EXCLUSIVE_UNAVAILABLE else OpenFailure.PLATFORM_REJECTED_REQUEST
        else -> OpenFailure.UNKNOWN_OPEN_FAILURE
    }
    throw OutputRejected(reason, "$reason (Oboe $code)")
}

internal fun negotiateOutput(
    plans: List<StreamPlan>, generation: Long, forceShared: Boolean,
    publish: (NegotiationTrace) -> Unit,
    open: (StreamPlan, Boolean, (MixerRequest) -> Unit) -> ClientStreamInfo,
): StreamPlan {
    val attempts = mutableListOf<OutputAttempt>()
    fun emit(phase: RoutePhase) = publish(NegotiationTrace(generation, phase, attempts.toList()))
    for (plan in plans) {
        val oboe = plan.backend == OutputBackend.AAudio
        var exclusive = oboe && !forceShared
        do {
            val sharing = if (!oboe) null else if (exclusive) "Exclusive" else "Shared"
            val request = OutputAttempt(plan.backend, plan.rate, requireNotNull(encodingName(plan.encoding)), sharing)
            attempts.add(request)
            emit(RoutePhase.CONFIG_REQUESTED)
            var mixer: MixerRequest? = null
            try {
                emit(RoutePhase.STREAM_OPENING)
                val result = open(plan, oboe && !exclusive) { mixer = it }
                val downgraded = exclusive && result.sharingMode.equals("Shared", true)
                attempts[attempts.lastIndex] = request.copy(mixer = mixer,
                    failure = if (downgraded) OpenFailure.EXCLUSIVE_UNAVAILABLE else null,
                    detail = if (downgraded) "Android opened Shared instead of Exclusive" else "Opened")
                emit(RoutePhase.STREAM_VERIFIED)
                return plan
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val failure = when (e) {
                    is OutputRejected -> e.reason
                    is SecurityException -> OpenFailure.PERMISSION_DENIED
                    is IllegalArgumentException -> OpenFailure.FORMAT_UNSUPPORTED
                    is UnsupportedOperationException -> OpenFailure.PLATFORM_REJECTED_REQUEST
                    else -> OpenFailure.UNKNOWN_OPEN_FAILURE
                }
                attempts[attempts.lastIndex] = request.copy(mixer = mixer, failure = failure, detail = e.message)
                if (failure == OpenFailure.DEVICE_DISCONNECTED) {
                    emit(RoutePhase.FAILED)
                    throw e
                }
                if (!exclusive) break
                exclusive = false
            }
        } while (true)
    }
    emit(RoutePhase.FAILED)
    error(attempts.lastOrNull()?.detail ?: "No compatible PCM output")
}
