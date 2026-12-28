package com.pushplatform.sdk.core

import com.pushplatform.sdk.utils.Logger

class FcmTokenManager @JvmOverloads constructor(
    private val storage: SecureStorage,
    private val tokenRegistry: TokenRegistry,
    private val environment: String = "production"
) {
    private var channel = "fcm"
    private val storageKey get() = channel + SUFFIX

    internal constructor(storage: SecureStorage, tokenRegistry: TokenRegistry,
                         environment: String, channel: String) : this(storage, tokenRegistry, environment) {
        this.channel = channel
    }

    fun saveToken(token: String) {
        val previousToken = storage.getString(storageKey)

        if (token != previousToken) {
            Logger.debug("$channel token changed")
            storage.putString(storageKey, token)
        } else {
            Logger.debug("$channel token unchanged")
        }
    }

    fun getToken(): String? {
        return storage.getString(storageKey)
    }

    fun registerToken(
        installationId: String,
        token: String,
        bundleId: String,
        callback: (TokenRegistry.Result<Unit>) -> Unit
    ) {
        tokenRegistry.registerToken(
            installationId = installationId,
            provider = channel,
            token = token,
            bundleId = bundleId,
            environment = environment,
            callback = callback
        )
    }

    fun clearToken() {
        storage.remove(storageKey)
    }

    companion object {
        private const val SUFFIX = "_token"
    }
}
