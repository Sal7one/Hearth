package com.sal7one.transiber.translation

import okhttp3.HttpUrl
import okio.ByteString
import okio.ByteString.Companion.encodeUtf8

/** A process-wide cooldown for each configured translation connection. */
internal class TranslationRateLimitCooldown(
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    data class Scope(
        val provider: TextTranslationProvider,
        private val endpointDigest: ByteString,
        val connectionGeneration: String?,
    ) {
        // Keep even custom endpoint paths out of the shared map.
        constructor(provider: TextTranslationProvider, endpoint: HttpUrl, connectionGeneration: String?) :
            this(provider, endpoint.toString().encodeUtf8().sha256(), connectionGeneration)
    }

    private class Episode(val startedMs: Long = 0, val delayMs: Long = 0)
    private class State {
        var episode = Episode()
        var inFlight = 0
    }

    private val lock = Any()
    private val entries = mutableMapOf<Scope, State>()

    suspend fun execute(scope: Scope, translate: suspend () -> List<String>): List<String> {
        val (state, episode) = synchronized(lock) {
            val state = entries.getOrPut(scope) { State() }
            val episode = state.episode
            if (episode.delayMs > 0 && clock() - episode.startedMs < episode.delayMs) {
                throw TranslationHttpTransport.HttpFailure(429)
            }
            state.inFlight++
            state to episode
        }
        var translated = false
        var rateLimited = false
        try {
            return translate().also { translated = it.all(String::isNotBlank) }
        } catch (e: TranslationHttpTransport.HttpFailure) {
            // No supported provider documents a quota-specific 302 signal.
            rateLimited = e.status == 429
            throw e
        } finally {
            synchronized(lock) {
                // Only a request admitted against the current episode may update it.
                // Keep an identity even for the idle episode while requests are in flight.
                if (state.episode === episode) {
                    if (rateLimited) {
                        val delay = if (episode.delayMs == 0L) INITIAL_MS else (episode.delayMs * 2).coerceAtMost(MAX_MS)
                        state.episode = Episode(clock(), delay)
                    } else if (translated && episode.delayMs > 0) {
                        state.episode = Episode()
                    }
                }
                state.inFlight--
                if (state.inFlight == 0 && state.episode.delayMs == 0L) entries.remove(scope)
            }
        }
    }

    private companion object {
        const val INITIAL_MS = 60_000L
        const val MAX_MS = 300_000L
    }
}

internal val SharedTranslationRateLimitCooldown = TranslationRateLimitCooldown()
