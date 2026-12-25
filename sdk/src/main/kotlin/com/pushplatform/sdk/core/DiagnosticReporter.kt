package com.pushplatform.sdk.core

import android.os.Build
import com.pushplatform.sdk.BuildConfig
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** No device identifiers, exception messages or credentials. One pending report per code. */
internal class DiagnosticReporter(
    private val app: String,
    base: String,
    private val appVersion: String?,
    private val clientInfo: () -> Pair<String, String>?
) {
    private val endpoint = base.trimEnd('/') + "/v1/sdk/diagnostics"
    private val seen = mutableMapOf<String, Long>()
    @Volatile private var closed = false

    @Synchronized fun report(code: String) {
        val now = System.nanoTime()
        if (closed || seen[code]?.let { now - it < TimeUnit.MINUTES.toNanos(15) } == true) return
        seen[code] = now
        schedule(code, 0)
    }

    fun close() { closed = true }

    private fun schedule(code: String, attempt: Int) {
        executor.schedule(task@{
            if (closed) return@task
            val retry = runCatching {
                val sdk = clientInfo() ?: ("android" to BuildConfig.SDK_VERSION)
                val data = JSONObject().put("application_id", app).put("platform", sdk.first)
                    .put("sdk_version", sdk.second).put("code", code)
                Build.VERSION.RELEASE?.takeIf { version.matches(it) }?.let { data.put("os_version", it) }
                appVersion?.takeIf { version.matches(it) }?.let { data.put("app_version", it) }
                val request = Request.Builder().url(endpoint)
                    .post(data.toString().toRequestBody("application/json".toMediaType())).build()
                http.newCall(request).execute().use { it.code == 429 || it.code >= 500 }
            }.getOrDefault(true)
            if (retry && attempt < 3 && !closed) schedule(code, attempt + 1)
        }, delays[attempt], TimeUnit.SECONDS)
    }

    companion object {
        private val delays = longArrayOf(0, 15, 60, 300)
        private val version = Regex("""[0-9]{1,5}(\.[0-9]{1,5}){0,3}""")
        private val executor = ScheduledThreadPoolExecutor(1) { task ->
            Thread(task, "PushPilot-Diagnostics").apply { isDaemon = true }
        }
        private val http by lazy {
            OkHttpClient.Builder().callTimeout(6, TimeUnit.SECONDS).followRedirects(false)
                .retryOnConnectionFailure(false).build()
        }
    }
}
