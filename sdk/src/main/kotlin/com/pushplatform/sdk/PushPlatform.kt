package com.pushplatform.sdk

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.Build
import com.google.firebase.FirebaseApp
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.RemoteMessage
import com.pushplatform.sdk.core.ApiClient
import com.pushplatform.sdk.core.FcmTokenManager
import com.pushplatform.sdk.core.FcmRegistration
import com.pushplatform.sdk.core.InstallationManager
import com.pushplatform.sdk.core.NotificationOpenReporter
import com.pushplatform.sdk.core.SecureStorage
import com.pushplatform.sdk.core.TokenRegistry
import com.pushplatform.sdk.core.UserManager
import com.pushplatform.sdk.models.SdkError
import com.pushplatform.sdk.notifications.NotificationChannelManager
import com.pushplatform.sdk.notifications.ParsedNotification
import com.pushplatform.sdk.utils.AppLifecycleTracker
import com.pushplatform.sdk.utils.Logger
import com.pushplatform.sdk.utils.PermissionChecker
import com.pushplatform.sdk.utils.DeviceMetadata
import java.util.concurrent.atomic.AtomicLong
import com.pushplatform.sdk.notifications.NotificationParser
import com.pushplatform.sdk.notifications.NotificationHandler
import com.pushplatform.sdk.notifications.DeduplicationCache
import com.pushplatform.sdk.notifications.BadgeCount

class PushPlatform private constructor() {

    @Volatile private var wrapper: Pair<String, String>? = null

    /** Identifies the client library in grouped diagnostics. */
    fun setDiagnosticWrapper(name: String, version: String) {
        if (name == "flutter_android" || name == "rn_android") wrapper = name to version
    }

    @Volatile private var configuration: PushConfiguration? = null
    private var configurationWasRestored = false
    private var applicationContext: Context? = null
    private var secureStorage: SecureStorage? = null
    private var installationManager: InstallationManager? = null
    private var apiClient: ApiClient? = null
    private var tokenRegistry: TokenRegistry? = null
    private var fcmTokenManager: FcmTokenManager? = null
    private var notificationChannelManager: NotificationChannelManager? = null
    private var permissionChecker: PermissionChecker? = null
    private var lifecycleTracker: AppLifecycleTracker? = null
    private var userManager: UserManager? = null

    private val configurationVersion = AtomicLong()
    private val tokenLock = Any()
    private val openReporter = NotificationOpenReporter()
    @Volatile private var fcmRegistration: FcmRegistration? = null
    private var pendingFcmToken: String? = null
    @Volatile private var channelRegistrations = emptyMap<String, FcmRegistration>()
    private val pendingChannelTokens = mutableMapOf<String, String>()

    private val eventLock = Any()
    private val pendingOpens = ArrayDeque<ParsedNotification>()
    private val messageDeduplication = DeduplicationCache()
    private var initializationInProgress = false
    private var initializationCompleted = false
    private val initializationCallbacks = mutableListOf<(Result<String>) -> Unit>()
    var delegate: PushPlatformDelegate? = null
        set(value) {
            field = value
            if (value != null) {
                val events = synchronized(eventLock) { pendingOpens.toList().also { pendingOpens.clear() } }
                events.forEach { value.didOpenNotification(it) }
            }
        }
    private var deviceToken: String? = null

    data class InitializeOptions(
        val applicationId: String,
        val url: String? = null,
        val environment: Environment? = null,
        val debugMode: Boolean = false,
        val foregroundBannerFallback: Double = 0.0
    )

    fun initialize(context: Context, applicationId: String, completion: ((Result<String>) -> Unit)? = null) {
        initialize(context, InitializeOptions(applicationId), completion)
    }

    @Synchronized
    fun initialize(context: Context, options: InitializeOptions, completion: ((Result<String>) -> Unit)? = null) {
        if (!options.foregroundBannerFallback.isFinite() || options.foregroundBannerFallback < 0) {
            completion?.invoke(Result.failure(SdkError.ApiError(400, "foregroundBannerFallback must be a non-negative number of seconds")))
            return
        }
        synchronized(this) {
            val current = configuration
            if (current != null && (current.applicationId != options.applicationId ||
                (current.apiBaseUrl ?: DEFAULT_API_BASE_URL) != (options.url ?: DEFAULT_API_BASE_URL) ||
                current.reportedEnvironment != options.environment?.name?.lowercase())) {
                if (!configurationWasRestored) {
                    completion?.invoke(Result.failure(IllegalStateException("SDK is configured for a different application or server")))
                    return
                }
                // Bootstrap enables native delivery before the host starts. It must not
                // override the host's first explicit configuration, even while registering.
                initializationInProgress = false
                initializationCompleted = false
            } else if (configurationWasRestored && current != null) {
                configuration = current.copy(debugMode = options.debugMode,
                    foregroundBannerFallbackSeconds = options.foregroundBannerFallback)
                Logger.debugMode = options.debugMode
                RuntimeConfigurationStore(context.applicationContext).save(configuration!!)
            }
            configurationWasRestored = false
            if (initializationCompleted) {
                val id = getInstallationId()
                if (id != null) { completion?.invoke(Result.success(id)); return }
            }
            if (initializationInProgress) {
                completion?.let { initializationCallbacks.add(it) }
                return
            }
        }
        val reported = when {
            options.environment != null -> options.environment.name.lowercase()
            else -> null
        }
        configure(
            context,
            apiKey = "",
            environment = options.environment ?: Environment.PRODUCTION,
            debugMode = options.debugMode,
            apiBaseUrl = options.url ?: DEFAULT_API_BASE_URL,
            applicationId = options.applicationId,
            reportedEnvironment = reported,
            foregroundBannerFallbackSeconds = options.foregroundBannerFallback,
            completion = completion
        )
    }

    fun getDeviceToken(): String? = deviceToken ?: fcmTokenManager?.getToken()
        ?: secureStorage?.getString("huawei_token") ?: secureStorage?.getString("rustore_token")
    fun getServerURL(): String = configuration?.apiBaseUrl ?: DEFAULT_API_BASE_URL

    @Synchronized
    fun configure(
        context: Context,
        apiKey: String,
        environment: Environment = Environment.PRODUCTION,
        debugMode: Boolean = false,
        apiBaseUrl: String? = null,
        applicationId: String? = null,
        reportedEnvironment: String? = environment.name.lowercase(),
        foregroundBannerFallbackSeconds: Double = 0.0,
        completion: ((Result<String>) -> Unit)? = null
    ) {
        synchronized(this) {
            initializationInProgress = true
            initializationCompleted = false
            completion?.let { initializationCallbacks.add(it) }
        }
        configurationWasRestored = false
        val version = configurationVersion.incrementAndGet()
        fcmRegistration = null
        channelRegistrations = emptyMap()
        Logger.debugMode = debugMode
        Logger.debug("Configuring PushPlatform SDK")

        configuration = PushConfiguration(
            apiKey = apiKey,
            environment = environment,
            debugMode = debugMode,
            apiBaseUrl = apiBaseUrl,
            applicationId = applicationId,
            reportedEnvironment = reportedEnvironment,
            foregroundBannerFallbackSeconds = foregroundBannerFallbackSeconds
        )

        val baseUrl = apiBaseUrl ?: DEFAULT_API_BASE_URL

        val appContext = context.applicationContext
        applicationContext = appContext
        secureStorage = SecureStorage(appContext)
        val scope = "$baseUrl|$applicationId|${reportedEnvironment ?: "production"}"
        val previousScope = secureStorage!!.getString("registration_scope")
        if (previousScope != null && previousScope != scope) {
            secureStorage!!.remove("backend_installation_id")
            secureStorage!!.remove("subscription_id")
            secureStorage!!.remove("huawei_token")
            secureStorage!!.remove("rustore_token")
            secureStorage!!.remove("subscription_huawei")
            secureStorage!!.remove("subscription_rustore")
            secureStorage!!.remove("channel_routes")
            secureStorage!!.remove(KEY_BADGE_REVISION)
        }
        secureStorage!!.putString("registration_scope", scope)
        installationManager = InstallationManager(secureStorage!!)
        apiClient?.diagnostics?.close()
        apiClient = ApiClient(apiKey, baseUrl)
        if (applicationId != null) {
            val versionName = runCatching { appContext.packageManager.getPackageInfo(appContext.packageName, 0).versionName }.getOrNull()
            apiClient!!.diagnostics = com.pushplatform.sdk.core.DiagnosticReporter(applicationId, baseUrl, versionName) { wrapper }
        }
        val registry = TokenRegistry(apiClient!!, secureStorage!!,
            isCurrent = { configurationVersion.get() == version }, configurationLock = this)
        registry.onSubscriptionId = { openReporter.flush() }
        tokenRegistry = registry
        fcmTokenManager = FcmTokenManager(secureStorage!!, tokenRegistry!!, reportedEnvironment ?: "")
        notificationChannelManager = NotificationChannelManager(appContext)
        permissionChecker = PermissionChecker(appContext)
        userManager = UserManager(apiClient!!, installationManager!!)

        // Initialize lifecycle tracker
        if (appContext is Application && lifecycleTracker == null) {
            lifecycleTracker = AppLifecycleTracker(appContext) {
                refreshMetadata()
                userManager?.retryPending()
                fcmRegistration?.retryPending()
                channelRegistrations.values.forEach { it.retryPending() }
                clearBadgeAndReportSession()
            }
        }

        notificationChannelManager?.createDefaultChannels()
        if (applicationId != null && apiKey.isEmpty()) {
            RuntimeConfigurationStore(appContext).save(configuration!!)
        }

        val deviceId = installationManager!!.getOrCreateInstallationId()
        val configuredApplicationId = applicationId
        if (configuredApplicationId == null) {
            Logger.info("SDK configured with local device ID: $deviceId")
            finishInitialization(Result.failure(IllegalArgumentException("applicationId is required for installation registration")))
            return
        }
        openReporter.route = { id -> channelRoutes().optString(id).takeIf { it.isNotBlank() } }
        openReporter.start(apiClient!!, configuredApplicationId) { registry.getSubscriptionId() }

        val manager = installationManager!!
        val registration = FcmRegistration(
            fcmTokenManager!!, appContext.packageName,
            isCurrent = { configurationVersion.get() == version },
            updated = { deviceToken = fcmTokenManager?.getToken(); delegate?.didUpdateFcmToken() },
            failed = { delegate?.didFailToRegisterFcmToken(it) },
            diagnostics = apiClient?.diagnostics
        )
        synchronized(tokenLock) {
            fcmRegistration = registration
            pendingFcmToken?.let { registration.refreshed(it) }
        }
        startChannels(appContext, version, registry, reportedEnvironment.orEmpty())
        val fetchVersion = registration.fetchVersion()
        if (channelRegistrations.isEmpty() || FirebaseApp.getApps(appContext).any { it.name == FirebaseApp.DEFAULT_APP_NAME }) try {
            FirebaseMessaging.getInstance().token.addOnCompleteListener { task ->
                val result = if (task.isSuccessful) Result.success(task.result)
                    else Result.failure(task.exception ?: IllegalStateException("FCM token unavailable"))
                synchronized(this) { registration.fetched(fetchVersion, result) }
            }
        } catch (error: Exception) {
            registration.fetched(fetchVersion, Result.failure(error))
        }

        apiClient!!.registerInstallation(
            applicationId = configuredApplicationId,
            deviceId = deviceId,
            environment = reportedEnvironment,
            osVersion = Build.VERSION.RELEASE ?: "unknown",
            appVersion = appContext.packageManager.getPackageInfo(appContext.packageName, 0).versionName ?: "unknown",
            deviceModel = "${Build.MANUFACTURER} ${Build.MODEL}",
            metadata = DeviceMetadata.collect(appContext)
        ) { result ->
            synchronized(this) {
                // The version check and storage updates must be atomic with reconfiguration.
                if (configurationVersion.get() != version) return@registerInstallation
                when (result) {
                    is ApiClient.Result.Success -> {
                        manager.saveBackendInstallationId(result.value)
                        registration.installationReady(result.value)
                        channelRegistrations.values.forEach { it.installationReady(result.value) }
                        Logger.info("SDK configured with installation ID: ${result.value}")
                        finishInitialization(Result.success(result.value))
                        if (configurationVersion.get() == version) delegate?.didInitialize(result.value)
                    }
                    is ApiClient.Result.Failure -> {
                        apiClient?.diagnostics?.report("initialization")
                        finishInitialization(Result.failure(result.error))
                    }
                }
            }
        }
    }

    /** Refresh real permission, locale and device metadata without replacing the installation ID. */
    fun refreshMetadata() {
        val config = configuration ?: return
        val context = applicationContext ?: return
        val manager = installationManager ?: return
        if (manager.getBackendInstallationId() == null) return
        val appId = config.applicationId ?: return
        apiClient?.registerInstallation(
            applicationId = appId, deviceId = manager.getOrCreateInstallationId(),
            environment = config.reportedEnvironment, osVersion = Build.VERSION.RELEASE ?: "unknown",
            appVersion = context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "unknown",
            deviceModel = "${Build.MANUFACTURER} ${Build.MODEL}", metadata = DeviceMetadata.collect(context)
        ) { result -> if (result is ApiClient.Result.Failure) Logger.debug("Metadata refresh failed") }
    }

    fun getInstallationId(): String? {
        return installationManager?.getBackendInstallationId()
    }

    /** FCM subscription id issued by the server. Notification opens are reported with it. */
    fun getSubscriptionId(): String? {
        return tokenRegistry?.getSubscriptionId()
    }

    internal fun saveBadgeRevision(revision: Int) {
        secureStorage?.putString(KEY_BADGE_REVISION, revision.toString())
    }

    internal fun reportReceived(notificationId: String) {
        val appId = configuration?.applicationId ?: return
        val subscriptionId = channelRoutes().optString(notificationId).takeIf { it.isNotEmpty() }
            ?: tokenRegistry?.getSubscriptionId() ?: return
        val client = apiClient ?: return
        client.reportReceived(notificationId, appId, subscriptionId) { result ->
            if (result is ApiClient.Result.Failure) {
                client.diagnostics?.report("receipt")
                Logger.debug("Notification receipt was not recorded")
            }
        }
    }

    private fun clearBadgeAndReportSession() {
        val context = applicationContext ?: return
        com.pushplatform.sdk.notifications.BadgeCount.apply(context, 0)
        val appId = configuration?.applicationId ?: return
        val subscriptionId = tokenRegistry?.getSubscriptionId() ?: return
        val revision = secureStorage?.getString(KEY_BADGE_REVISION)?.toIntOrNull()
        apiClient?.resetBadge(appId, subscriptionId, revision) { }
        apiClient?.reportSession(appId, subscriptionId) { }
    }

    fun isConfigured(): Boolean {
        return configuration != null
    }

    fun hasNotificationPermission(): Boolean {
        return permissionChecker?.hasNotificationPermission() ?: false
    }

    fun requestNotificationPermission(activity: Activity) {
        permissionChecker?.requestNotificationPermission(
            activity,
            PermissionChecker.REQUEST_CODE_NOTIFICATION_PERMISSION
        )
    }

    fun login(userId: String, metadata: Map<String, Any?>? = null, callback: (UserManager.Result<Unit>) -> Unit) {
        userManager?.login(userId, metadata, callback) ?: callback(UserManager.Result.Failure(SdkError.NotConfigured))
    }

    fun logout(callback: (UserManager.Result<Unit>) -> Unit) {
        userManager?.logout(callback) ?: callback(UserManager.Result.Failure(SdkError.NotConfigured))
    }

    fun onRequestPermissionsResult(requestCode: Int, grantResults: IntArray) {
        if (requestCode == PermissionChecker.REQUEST_CODE_NOTIFICATION_PERMISSION) {
            val granted = grantResults.isNotEmpty() &&
                          grantResults[0] == android.content.pm.PackageManager.PERMISSION_GRANTED
            Logger.info("Notification permission result: granted=$granted")
            refreshMetadata()
            delegate?.onNotificationPermissionResult(granted)
        }
    }

    internal fun isAppInForeground(): Boolean {
        return lifecycleTracker?.isAppInForeground() ?: false
    }

    internal fun getConfiguration(): PushConfiguration {
        return configuration ?: throw SdkError.NotConfigured
    }

    /** Forward onNewToken when the application owns its FirebaseMessagingService. */
    fun registerFcmToken(token: String) = onFcmTokenRefreshed(token)

    @Synchronized
    internal fun onFcmTokenRefreshed(token: String) {
        deviceToken = token
        delegate?.didUpdateDeviceToken(token)
        val registration = synchronized(tokenLock) {
            pendingFcmToken = token
            fcmRegistration
        }
        registration?.refreshed(token)
    }

    internal fun onFcmMessageReceived(
        message: RemoteMessage,
        parsed: ParsedNotification,
        isInForeground: Boolean
    ): Boolean {
        Logger.debug("Processing FCM message: ${message.messageId}, foreground=$isInForeground")
        return notifyDelegate(parsed, isInForeground)
    }

    private fun notifyDelegate(parsed: ParsedNotification, isInForeground: Boolean): Boolean {
        val display = NotificationDisplay(parsed)
        if (isInForeground) delegate?.notificationWillDisplay(display)
        delegate?.didReceiveNotification(parsed, isInForeground)
        val seconds = configuration?.foregroundBannerFallbackSeconds ?: 0.0
        val timeoutMs = if (seconds > 0) (seconds * 1000).toLong() else 3000L
        return display.awaitDecision(timeoutMs)
    }

    /** Forward Activity.onNewIntent for notification taps while an existing activity is running. */
    fun handleNotificationIntent(intent: Intent?): Boolean = PushPlatformInitProvider.deliver(intent)

    internal fun onNotificationOpened(parsed: ParsedNotification) {
        parsed.notificationId?.let { openReporter.report(it) }
        val receiver = delegate
        if (receiver != null) receiver.didOpenNotification(parsed)
        else synchronized(eventLock) {
            if (pendingOpens.size >= 100) pendingOpens.removeFirst()
            pendingOpens.addLast(parsed)
        }
    }

    private fun finishInitialization(result: Result<String>) {
        val callbacks = synchronized(this) {
            initializationInProgress = false
            initializationCompleted = result.isSuccess
            initializationCallbacks.toList().also { initializationCallbacks.clear() }
        }
        callbacks.forEach { it(result) }
    }

    /** Restore native processing before React Native / Flutter starts. No secret key is persisted. */
    @Synchronized
    fun restore(context: Context): Boolean {
        if (configuration != null) return true
        val config = RuntimeConfigurationStore(context).load() ?: return false
        configure(context, apiKey = "", environment = config.environment, apiBaseUrl = config.apiBaseUrl,
            applicationId = config.applicationId, reportedEnvironment = config.reportedEnvironment,
            foregroundBannerFallbackSeconds = config.foregroundBannerFallbackSeconds)
        configurationWasRestored = true
        return true
    }

    /** Integrate an existing FirebaseMessagingService without replacing it.
     * Return false for messages that do not belong to PushPilot.
     * Set displayNotification=false when the host owns the UI (for example calls).
     */
    fun handleRemoteMessage(context: Context, message: RemoteMessage, displayNotification: Boolean = true): Boolean {
        if (!message.data.containsKey("notification_id")) return false
        restore(context)
        val parsed = NotificationParser().parse(message)
        return handleParsed(context, parsed, displayNotification, message)
    }

    private fun handleParsed(context: Context, parsed: ParsedNotification,
                             displayNotification: Boolean, message: RemoteMessage? = null): Boolean {
        val key = parsed.notificationId ?: parsed.eventId
        if (key != null) {
            synchronized(messageDeduplication) {
                if (messageDeduplication.contains(key)) return true
                messageDeduplication.add(key)
            }
        }
        val foreground = isAppInForeground()
        val prevented = if (message == null) notifyDelegate(parsed, foreground)
            else onFcmMessageReceived(message, parsed, foreground)
        parsed.badge?.let { BadgeCount.apply(context.applicationContext, it) }
        parsed.badgeRevision?.let { saveBadgeRevision(it) }
        parsed.notificationId?.let { reportReceived(it) }
        if (displayNotification && !prevented && (parsed.title != null || parsed.body != null)) {
            NotificationChannelManager(context.applicationContext).createDefaultChannels()
            NotificationHandler(context.applicationContext).displayNotification(parsed)
        }
        return true
    }

    private fun startChannels(context: Context, version: Long, registry: TokenRegistry, environment: String) {
        val app = context as? Application ?: return
        val metadata = runCatching {
            app.packageManager.getApplicationInfo(app.packageName, android.content.pm.PackageManager.GET_META_DATA).metaData
        }.getOrNull() ?: return
        for (name in listOf("rustore", "huawei")) {
            val className = metadata.getString("com.pushplatform.channel.$name") ?: continue
            val manager = FcmTokenManager(secureStorage!!, registry, environment, name)
            val registration = FcmRegistration(manager, app.packageName,
                isCurrent = { configurationVersion.get() == version },
                updated = {}, failed = {}, diagnostics = apiClient?.diagnostics)
            channelRegistrations = channelRegistrations + (name to registration)
            pendingChannelTokens.remove(name)?.let { registration.refreshed(it) }
            val fetch = registration.fetchVersion()
            val callback = object : AndroidChannel.Callback {
                override fun token(value: String) = registration.fetched(fetch, Result.success(value))
                override fun failed() = registration.fetched(fetch, Result.failure(IllegalStateException(name)))
            }
            try {
                (Class.forName(className).getDeclaredConstructor().newInstance() as AndroidChannel).start(app, callback)
            } catch (_: Exception) {
                callback.failed()
            } catch (_: LinkageError) {
                callback.failed()
            }
        }
    }

    @Synchronized
    fun channelToken(channel: String, token: String) {
        if (channel !in listOf("rustore", "huawei") || token.isBlank()) return
        val active = channelRegistrations[channel]
        if (active == null) pendingChannelTokens[channel] = token else active.refreshed(token)
    }

    private fun channelRoutes(): org.json.JSONObject = runCatching {
        org.json.JSONObject(secureStorage?.getString("channel_routes") ?: "{}")
    }.getOrElse { org.json.JSONObject() }

    /** Keep receipts and taps associated with the actual delivery, also after process restart. */
    fun channelMessage(context: Context, channel: String, data: Map<String, String>?): Boolean {
        if (channel != "rustore" && channel != "huawei") return false
        if (data == null || !restore(context)) return false
        val id = data["notification_id"]?.takeIf { it.isNotBlank() } ?: return false
        val subscription = data["pp_subscription"] ?: return false
        if (secureStorage?.getString("subscription_$channel") != subscription) return false
        val parsed = NotificationParser().parseChannel(data) ?: return false
        synchronized(this) {
            val routes = channelRoutes().put(id, subscription)
            while (routes.length() > 100) routes.remove(routes.keys().next())
            secureStorage?.putString("channel_routes", routes.toString())
        }
        return handleParsed(context, parsed, true)
    }

    companion object {
        const val DEFAULT_API_BASE_URL = "https://api.pushpilot.ru"
        private const val KEY_BADGE_REVISION = "badge_revision"
        @Volatile
        private var instance: PushPlatform? = null

        fun getInstance(): PushPlatform {
            return instance ?: synchronized(this) {
                instance ?: PushPlatform().also { instance = it }
            }
        }
    }
}

class NotificationDisplay(val notification: ParsedNotification) {
    private val lock = Any()
    private var prevented = false
    private var deferred = false
    private var finished = false
    private var waiter: java.util.concurrent.CountDownLatch? = null

    fun preventDefault() { synchronized(lock) { prevented = true } }
    val isPrevented: Boolean get() = synchronized(lock) { prevented }

    /** Hold the system banner until finish(). Sync delegates that never call this return immediately. */
    fun deferDecision() {
        synchronized(lock) {
            deferred = true
            if (waiter == null && !finished) waiter = java.util.concurrent.CountDownLatch(1)
        }
    }

    fun finish() {
        val latch = synchronized(lock) {
            if (finished) return
            finished = true
            waiter
        }
        latch?.countDown()
    }

    fun awaitDecision(timeoutMs: Long? = null): Boolean {
        val latch = synchronized(lock) {
            if (!deferred || finished) return prevented
            waiter
        }
        try {
            if (timeoutMs != null && timeoutMs > 0) {
                latch?.await(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS)
            } else {
                latch?.await()
            }
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
        return isPrevented
    }
}

interface PushPlatformDelegate {
    fun didInitialize(installationId: String)
    fun didUpdateFcmToken() {}
    fun didUpdateDeviceToken(token: String) {}
    fun didFailToRegisterFcmToken(error: SdkError) {}
    fun didReceiveNotification(notification: ParsedNotification, isInForeground: Boolean) {}
    fun notificationWillDisplay(event: NotificationDisplay) {}
    fun didOpenNotification(notification: ParsedNotification) {}
    fun onNotificationPermissionResult(granted: Boolean) {}
}
