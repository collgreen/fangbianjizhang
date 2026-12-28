package com.example.fangbianjizhang.ui.privacy

internal data class Protection(val lock: Boolean = false, val privacy: Boolean = false)

internal enum class AuthAction { ENABLE, DISABLE, UNLOCK }
internal enum class AccessPage { UNAVAILABLE, LOCKED, PRIVATE, LEDGER }

/** 只持久化两个开关；授权和正在验证的请求从不跨 Activity 实例复用。 */
internal data class AccessState(
    val protection: Protection?,
    val authenticated: Boolean = false,
    val pending: AuthAction? = null
) {
    val page: AccessPage get() = when {
        protection == null -> AccessPage.UNAVAILABLE
        protection.lock && !authenticated -> AccessPage.LOCKED
        protection.privacy -> AccessPage.PRIVATE
        else -> AccessPage.LEDGER
    }

    fun background() = copy(authenticated = false)

    fun begin(action: AuthAction): AccessState {
        if (pending != null || protection == null) return this
        val allowed = when (action) {
            AuthAction.ENABLE -> page == AccessPage.LEDGER && !protection.lock
            AuthAction.DISABLE -> page == AccessPage.LEDGER && protection.lock
            AuthAction.UNLOCK -> page == AccessPage.LOCKED
        }
        return if (allowed) copy(pending = action) else this
    }

    fun complete(success: Boolean, deviceSecure: Boolean): AccessState {
        if (pending == null || protection == null) return this
        if (!success || !deviceSecure) return copy(pending = null, authenticated = false)
        return when (pending) {
            AuthAction.ENABLE -> AccessState(protection.copy(lock = true), authenticated = true)
            AuthAction.DISABLE -> AccessState(protection.copy(lock = false))
            AuthAction.UNLOCK -> AccessState(protection, authenticated = true)
        }
    }

    fun togglePrivacy(): AccessState {
        if (protection == null || pending != null || page == AccessPage.LOCKED) return this
        return copy(protection = protection.copy(privacy = !protection.privacy))
    }
}
