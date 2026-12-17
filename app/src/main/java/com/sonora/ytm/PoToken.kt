package com.sonora.ytm

import android.util.Log
import com.metrolist.innertubex.extraction.TokenProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout

/** A failure while minting a PoToken; transient unless it is a [BadWebViewException]. */
class PoTokenException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** The platform WebView turned out to be unusable; PoTokens stay disabled for the session. */
class BadWebViewException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * One loaded BotGuard: a browser page that has run the challenge, holds an
 * integrity token, and mints PoTokens from it until it expires or dies.
 */
interface PoTokenMinter {
    /** Past the integrity token's lifetime, less a margin. */
    val isExpired: Boolean

    /** The page crashed, threw after start-up, or a mint timed out. */
    val isDead: Boolean

    /** A PoToken bound to [identifier] — a visitor data or a video id. */
    suspend fun generatePoToken(identifier: String): String

    /** Tears the page down, on whatever thread the browser needs. */
    fun close()
}

/**
 * BotGuard PoTokens for YouTube's web clients, minted in a hidden WebView.
 *
 * Keeps one loaded page per session (visitor data): the session's streaming
 * token is minted once when the page is made, and each track's player token
 * is minted from the same page. A page that has expired, died or belongs to
 * another session is replaced; a mint that fails on an old page gets one
 * retry on a fresh one.
 */
class PoTokenGenerator(
    private val createMinter: suspend () -> PoTokenMinter,
    private val available: () -> Boolean = { true },
) {
    @Volatile private var webViewBadImpl = false

    private val lock = Mutex()
    private var sessionId: String? = null
    private var streamingPot: String? = null
    private var minter: PoTokenMinter? = null

    suspend fun getWebClientPoToken(videoId: String, sessionId: String): PoTokenResult? {
        if (!available() || webViewBadImpl) {
            Log.d(TAG, "WebView not available (supported=${available()}, badImpl=$webViewBadImpl)")
            return null
        }
        return try {
            withTimeout(POTOKEN_TIMEOUT_MS) {
                getWebClientPoToken(videoId, sessionId, forceRecreate = false)
            }
        } catch (e: TimeoutCancellationException) {
            Log.w(TAG, "poToken generation timed out after ${POTOKEN_TIMEOUT_MS}ms; proceeding without PoToken")
            clearGenerator()
            null
        } catch (e: CancellationException) {
            throw e
        } catch (e: BadWebViewException) {
            Log.e(TAG, "Could not obtain PO token because WebView is unavailable")
            webViewBadImpl = true
            null
        } catch (e: Exception) {
            Log.e(TAG, "PO token generation failed type=${e::class.simpleName ?: "unknown"}")
            throw e
        }
    }

    suspend fun close() = clearGenerator()

    private suspend fun clearGenerator() {
        lock.withLock {
            runCatching { minter?.close() }
                .onFailure { Log.w(TAG, "PO token WebView cleanup failed type=${it::class.simpleName ?: "unknown"}") }
            minter = null
            streamingPot = null
            sessionId = null
        }
    }

    private suspend fun getWebClientPoToken(videoId: String, sessionId: String, forceRecreate: Boolean): PoTokenResult {
        val (currentMinter, currentStreaming, recreated) = lock.withLock {
            val shouldRecreate = forceRecreate || minter == null || minter!!.isExpired ||
                minter!!.isDead || this.sessionId != sessionId
            if (shouldRecreate) {
                runCatching { minter?.close() }
                minter = null
                streamingPot = null
                this.sessionId = null
                val fresh = createMinter()
                val freshStreaming = try {
                    fresh.generatePoToken(sessionId)
                } catch (t: Throwable) {
                    runCatching { fresh.close() }
                    throw t
                }
                minter = fresh
                streamingPot = freshStreaming
                this.sessionId = sessionId
            }
            Triple(minter!!, streamingPot!!, shouldRecreate)
        }
        val playerPot = try {
            currentMinter.generatePoToken(videoId)
        } catch (throwable: Throwable) {
            if (recreated) throw throwable
            Log.e(TAG, "PO-token generation failed; recreating WebView")
            return getWebClientPoToken(videoId, sessionId, forceRecreate = true)
        }
        return PoTokenResult(
            playerRequestPoToken = currentStreaming,
            streamingDataPoToken = playerPot,
        )
    }

    /** Result in SONORA's own terms (not InnerTubeX's). */
    data class PoTokenResult(
        val playerRequestPoToken: String,
        val streamingDataPoToken: String,
    )

    /** This generator as InnerTubeX's token provider, for WEB_REMIX and the other BotGuard clients. */
    fun asTokenProvider(): TokenProvider = object : TokenProvider {
        override val capabilities = com.metrolist.innertubex.extraction.TokenProviderCapabilities(
            providers = setOf(com.metrolist.innertubex.extraction.strategy.PoTokenProviderKind.WEB_BOTGUARD),
            usesWebView = true,
        )

        override suspend fun getPoToken(
            videoId: String,
            visitorData: String,
            cookie: String?,
        ): com.metrolist.innertubex.extraction.PoTokenResult? =
            getWebClientPoToken(videoId, visitorData)?.let { token ->
                com.metrolist.innertubex.extraction.PoTokenResult(
                    playerRequestToken = token.playerRequestPoToken,
                    streamingDataToken = token.streamingDataPoToken,
                    visitorData = visitorData,
                )
            }

        override suspend fun close() {
            this@PoTokenGenerator.close()
        }
    }

    private companion object {
        const val TAG = "SonoraPoToken"
        const val POTOKEN_TIMEOUT_MS = 30_000L
    }
}
