package com.sal7one.transiber.translation

/** Providers answer a spent quota with a redirect to a sorry page, or a bare 429. */
internal val RATE_LIMITED_STATUS = setOf(302, 429)

/**
 * Per-provider cooldown after the provider answers a request with its rate-limit family
 * (HTTP 302/429). Retrying on every caption only burns more quota and floods the overlay;
 * the cooldown makes the next captions fail immediately with one fixed short message until
 * the block can plausibly have lifted.
 *
 * The first block is 60 s and each consecutive episode doubles it up to 5 min. A single
 * successful translation clears the provider's state. Instances are cheap; the production
 * translator shares [SharedTranslationRateLimitCooldown] so the state follows the provider,
 * not one connection object.
 */
internal class TranslationRateLimitCooldown(
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    private data class Entry(val untilMs: Long, val streak: Int, val code: Int)

    private val lock = Any()
    private val entries = mutableMapOf<TextTranslationProvider, Entry>()

    fun remainingMs(provider: TextTranslationProvider): Long = synchronized(lock) {
        val entry = entries[provider] ?: return 0
        (entry.untilMs - clock()).coerceAtLeast(0)
    }

    /** Status code of the episode that opened the current block, for the surfaced message. */
    fun lastCode(provider: TextTranslationProvider): Int = synchronized(lock) {
        entries[provider]?.code ?: 429
    }

    /** Records one exhausted rate-limit episode and returns how long the provider is blocked. */
    fun rateLimited(provider: TextTranslationProvider, code: Int): Long = synchronized(lock) {
        val streak = (entries[provider]?.streak ?: 0) + 1
        val delay = backoffMs(streak)
        entries[provider] = Entry(clock() + delay, streak, code)
        delay
    }

    fun success(provider: TextTranslationProvider) { synchronized(lock) { entries.remove(provider) } }

    /** Test/teardown seam: forget every provider's block. */
    fun clear() { synchronized(lock) { entries.clear() } }

    companion object {
        internal const val INITIAL_MS = 60_000L
        internal const val MAX_MS = 300_000L

        internal fun backoffMs(streak: Int): Long {
            var delay = INITIAL_MS
            repeat((streak - 1).coerceAtLeast(0)) { delay = (delay * 2).coerceAtMost(MAX_MS) }
            return delay
        }
    }
}

/** Shared by every [CloudTextTranslator]: the quota belongs to the provider, not a connection. */
internal val SharedTranslationRateLimitCooldown = TranslationRateLimitCooldown()
