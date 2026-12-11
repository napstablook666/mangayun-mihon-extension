package eu.kanade.tachiyomi.extension.zh.noymanga

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class NoyMangaCredentials(val username: String, val password: String) {
    override fun toString() = "NoyMangaCredentials(<redacted>)"
}

class NoyMangaSession(
    private val api: NoyMangaApi,
    private val credentials: () -> NoyMangaCredentials,
    private val autoCheckIn: () -> Boolean = { true },
    private val clockMillis: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    private val mutex = Mutex()
    private var activeCredentials: NoyMangaCredentials? = null
    private var lastCheckInAttempt: Long? = null

    suspend fun <T> withSession(operation: suspend NoyMangaApi.() -> T): T = mutex.withLock {
        val account = credentials()
        if (account != activeCredentials) {
            api.clearSession()
            lastCheckInAttempt = null
            activeCredentials = account
        }
        if (account.username.isBlank() || account.password.isBlank()) {
            api.clearSession()
            throw NoyMangaAuthenticationException("请先在来源设置中填写账号和密码")
        }
        ensureLoggedIn(account)
        checkInIfDue(account)
        authenticatedRead(account, operation)
    }

    private suspend fun ensureLoggedIn(account: NoyMangaCredentials) {
        if (!api.hasSession) api.login(account)
    }

    private suspend fun <T> authenticatedRead(account: NoyMangaCredentials, operation: suspend NoyMangaApi.() -> T): T {
        ensureLoggedIn(account)
        try {
            return api.operation()
        } catch (_: NoyMangaAuthenticationException) {
            api.clearSession()
            api.login(account)
        }
        try {
            return api.operation()
        } catch (e: NoyMangaAuthenticationException) {
            api.clearSession()
            throw e
        }
    }

    private suspend fun checkInIfDue(account: NoyMangaCredentials) {
        if (!autoCheckIn()) return
        val now = clockMillis()
        val previous = lastCheckInAttempt
        if (previous != null && now - previous < CHECK_IN_INTERVAL_MILLIS) return
        lastCheckInAttempt = now
        try {
            val record = authenticatedRead(account) { checkInRecord() }
            // Sign is never retried: an uncertain outcome is resolved by the next window's record.
            if (!record.today) api.signIn()
        } catch (e: CancellationException) {
            throw e
        } catch (_: NoyMangaAuthenticationException) {
            api.clearSession()
        } catch (_: Exception) {
            // Check-in is opportunistic. Its failure must leave browsing and reading available.
        }
    }

    companion object {
        const val CHECK_IN_INTERVAL_MILLIS = 15 * 60 * 1_000L
    }
}
