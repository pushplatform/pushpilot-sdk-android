package com.pushplatform.sdk.core

import com.pushplatform.sdk.BuildConfig

import android.os.Build
import com.pushplatform.sdk.models.*
import com.pushplatform.sdk.utils.Logger
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

class ApiClient(private val apiKey: String = "", private val baseUrl: String = "https://api.pushpilot.ru") {

    internal var diagnostics: DiagnosticReporter? = null

    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    private val mediaTypeJson = "application/json; charset=utf-8".toMediaType()

    fun createInstallation(
        installation: Installation,
        callback: (Result<Unit>) -> Unit
    ) {
        val json = JSONObject().apply {
            put("installation_id", installation.installationId)
            put("platform", installation.platform)
            put("os_version", installation.osVersion)
            put("app_version", installation.appVersion)
            put("sdk_version", installation.sdkVersion)
            put("locale", installation.locale)
            put("timezone", installation.timezone)
            put("manufacturer", installation.manufacturer)
            put("model", installation.model)
        }

        val request = buildRequest("/v1/installations", json.toString())

        executeRequest(request) { result ->
            callback(result.map { Unit })
        }
    }

    @JvmOverloads
    fun registerInstallation(
        applicationId: String,
        deviceId: String,
        environment: String?,
        osVersion: String,
        appVersion: String,
        deviceModel: String,
        metadata: Map<String, String> = emptyMap(),
        callback: (Result<String>) -> Unit
    ) {
        val json = JSONObject().apply {
            put("application_id", applicationId)
            put("device_id", deviceId)
            put("platform", "android")
            if (!environment.isNullOrEmpty()) put("environment", environment)
            put("os_version", osVersion)
            put("app_version", appVersion)
            put("sdk_version", BuildConfig.SDK_VERSION)
            put("device_model", deviceModel)
            listOf("device_kind", "locale", "timezone", "notification_permission").forEach { key -> metadata[key]?.let { put(key, it) } }
        }
        executeRequest(buildRequest("/v1/installations", json.toString()), reportFailure = false) { result ->
            when (result) {
                is Result.Success -> {
                    val installationId = runCatching { JSONObject(result.value).getString("id") }
                    installationId.onSuccess { callback(Result.Success(it)) }
                        .onFailure { callback(Result.Failure(SdkError.ApiError(201, "Invalid installation response"))) }
                }
                is Result.Failure -> callback(result)
            }
        }
    }

    fun loginUser(installationId: String, userId: String, metadata: Map<String, Any?>? = null, callback: (Result<Unit>) -> Unit) {
        val json = JSONObject().put("external_user_id", userId)
        if (metadata != null) json.put("metadata", JSONObject(metadata))
        executeRequest(buildRequest("/v1/installations/$installationId/login", json.toString())) { result ->
            callback(result.map { Unit })
        }
    }

    fun logoutUser(installationId: String, callback: (Result<Unit>) -> Unit) {
        executeRequest(buildRequest("/v1/installations/$installationId/logout", "")) { result ->
            callback(result.map { Unit })
        }
    }

    fun updateInstallation(
        installationId: String,
        userUpdate: UserUpdate,
        callback: (Result<Unit>) -> Unit
    ) {
        val json = JSONObject().apply {
            put("external_user_id", userUpdate.externalUserId)
        }

        val request = buildRequest("/v1/installations/$installationId", json.toString(), method = "PATCH")

        executeRequest(request) { result ->
            callback(result.map { Unit })
        }
    }

    fun createSubscription(
        installationId: String,
        subscription: Subscription,
        callback: (Result<Unit>) -> Unit
    ) {
        registerSubscription(installationId, subscription) { result -> callback(result.map { Unit }) }
    }

    /** Registers a token and returns the server subscription id, if the response has one. */
    fun registerSubscription(
        installationId: String,
        subscription: Subscription,
        callback: (Result<String?>) -> Unit
    ) {
        val json = JSONObject().apply {
            put("provider", subscription.provider)
            if (subscription.environment.isNotEmpty()) put("environment", subscription.environment)
            put("token", subscription.token)
            put("bundle_id", subscription.bundleId)
        }

        val request = buildRequest("/v1/installations/$installationId/tokens", json.toString())

        executeRequest(request, reportFailure = false) { result ->
            callback(result.map { body ->
                runCatching { JSONObject(body).optString("subscription_id") }.getOrNull()?.takeIf { it.isNotEmpty() }
            })
        }
    }

    /** PUT /notifications/{id}. No key: the application id and subscription id identify the open. */
    fun reportOpen(
        notificationId: String,
        applicationId: String,
        subscriptionId: String,
        callback: (Result<Unit>) -> Unit
    ) {
        val json = JSONObject()
            .put("app_id", applicationId)
            .put("subscription_id", subscriptionId)
            .put("opened", true)
        val path = "/notifications/" + java.net.URLEncoder.encode(notificationId, "UTF-8")
        executeRequest(buildRequest(path, json.toString(), method = "PUT"), reportFailure = false) { result ->
            callback(result.map { Unit })
        }
    }

    fun reportReceived(notificationId: String, applicationId: String, subscriptionId: String, callback: (Result<Unit>) -> Unit) {
        val json = JSONObject().put("app_id", applicationId).put("subscription_id", subscriptionId).put("received", true)
        val path = "/notifications/" + java.net.URLEncoder.encode(notificationId, "UTF-8")
        executeRequest(buildRequest(path, json.toString(), method = "PUT"), reportFailure = false) { callback(it.map { Unit }) }
    }

    fun resetBadge(applicationId: String, subscriptionId: String, revision: Int?, callback: (Result<Unit>) -> Unit) {
        val json = JSONObject().put("app_id", applicationId).put("subscription_id", subscriptionId)
        if (revision != null) json.put("revision", revision)
        executeRequest(buildRequest("/badge", json.toString(), method = "PUT")) { callback(it.map { Unit }) }
    }

    fun reportSession(applicationId: String, subscriptionId: String, callback: (Result<Unit>) -> Unit) {
        val json = JSONObject().put("app_id", applicationId).put("subscription_id", subscriptionId)
        executeRequest(buildRequest("/session", json.toString(), method = "PUT")) { callback(it.map { Unit }) }
    }

    private fun buildRequest(path: String, body: String, method: String = "POST"): Request {
        val requestBody = body.toRequestBody(mediaTypeJson)

        val builder = Request.Builder()
            .url("$baseUrl$path")
            .addHeader("Content-Type", "application/json")
        if (apiKey.isNotEmpty()) builder.addHeader("Authorization", "Bearer $apiKey")
        return builder
            .addHeader("User-Agent", "PushPlatform-Android-SDK/${BuildConfig.SDK_VERSION}")
            .method(method, if (method == "POST" || method == "PATCH" || method == "PUT") requestBody else null)
            .build()
    }

    private fun executeRequest(
        request: Request,
        // Registration and notification callbacks report the final operation once.
        reportFailure: Boolean = true,
        callback: (Result<String>) -> Unit
    ) {
        client.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (reportFailure) diagnostics?.report("network")
                Logger.error("API request failed", e)
                callback(Result.Failure(SdkError.NetworkError(e)))
            }

            override fun onResponse(call: Call, response: Response) {
                response.use {
                    if (reportFailure && !response.isSuccessful) diagnostics?.report("api_request")
                    when (response.code) {
                        in 200..299 -> {
                            val body = response.body?.string() ?: ""
                            Logger.debug("API response: ${response.code}")
                            callback(Result.Success(body))
                        }
                        in 400..499 -> {
                            val errorBody = response.body?.string() ?: "Client error"
                            Logger.error("API client error: ${response.code} - $errorBody")
                            callback(Result.Failure(SdkError.ApiError(response.code, errorBody)))
                        }
                        in 500..599 -> {
                            val errorBody = response.body?.string() ?: "Server error"
                            Logger.error("API server error: ${response.code} - $errorBody")
                            callback(Result.Failure(SdkError.ApiError(response.code, errorBody)))
                        }
                        else -> {
                            Logger.error("API unexpected status: ${response.code}")
                            callback(Result.Failure(SdkError.ApiError(response.code, "Unexpected status code")))
                        }
                    }
                }
            }
        })
    }

    sealed class Result<out T> {
        data class Success<T>(val value: T) : Result<T>()
        data class Failure(val error: SdkError) : Result<Nothing>()

        fun <R> map(transform: (T) -> R): Result<R> {
            return when (this) {
                is Success -> Success(transform(value))
                is Failure -> this
            }
        }

        fun isSuccess(): Boolean = this is Success
        fun isFailure(): Boolean = this is Failure
    }
}
