# 2.0.6 — 2026-12-28

- Отдельные Android-модули RuStore Push и Huawei Push Kit, регистрация токенов, получение уведомлений и подтверждения подписки.

# 2.0.5 — 2026-12-24

- Добавлена отправка кодов ошибок регистрации, FCM и API. Учитываются ошибки подтверждения доставки и открытия уведомлений.

# 2.0.4 — 2026-11-09

- Первый явный вызов `initialize` заменяет автоматически восстановленные настройки.
- Совпадающая конфигурация использует текущую регистрацию, повторные конфликтующие явные вызовы остаются ошибкой.
- Ответы прежней регистрации и подписки не изменяют новую конфигурацию; lifecycle callbacks не дублируются.
- Maven-координата изменена на `ru.pushplatform:sdk-android`; Kotlin/Java-пакеты не изменены. Поставка доступна через публичный Maven-репозиторий GitHub, публикация Maven Central выполняется отдельно.

# 2.0.3 — 2026-11-08

- Повышена patch-версия Android SDK; актуальные метаданные и описания согласованы с 2.0.3.
- CI устанавливает Gradle из версии wrapper через официальный setup-gradle с кешем, чтобы повторно не загружать дистрибутив через Java bootstrap в каждом запуске.
- Функциональное поведение push-уведомлений и звонков не менялось.

# 2.0.2 — 2026-11-08

- Примеры initialize показывают UUID и InitializeOptions с applicationId/debugMode.
- Обновлены инструкции Maven, quick start, API и миграции; установочные примеры используют совместимый диапазон 2.x.
- Тайм-аут скачивания Gradle увеличен с 10 до 60 секунд после повторных сетевых сбоев CI до компиляции.
- Версия Maven и runtime metadata формируется из VERSION=2.0.2; функциональное поведение не менялось.

# 1.2.6 — 2026-11-05

## 2.0.1

Use one VERSION for Maven artifacts, runtime metadata, User-Agent and publication tooling; align current integration documentation.

- Publish `firebase-messaging` with an explicit version instead of versionless `firebase-messaging-ktx`, so apps on Firebase BoM 34+ (React Native Firebase) can resolve the transitive dependency.

# 1.2.5 — 2026-11-03

- Alert приходит data-only. При закрытом приложении сервис сам показывает баннер, ставит бейдж из `badge` и отправляет `received`.
- При входе бейдж иконки становится 0 и серверный счетчик сбрасывается через `PUT /badge`. `ios_badgeType` действует и на Android.
- При входе SDK сообщает сессию для метрики `influenced`.

# 1.2.4 — 2026-11-02

- При клике по уведомлению SDK отправляет `PUT /notifications/{id}`, включая клик по уведомлению, которое нарисовала система, пока приложение было закрыто. До `initialize` и до регистрации токена открытие ждет в очереди.
- `ParsedNotification.notificationId` содержит id уведомления от сервера. Поле `notification_id` больше не попадает в `customData`.
- `getSubscriptionId()` возвращает id FCM-подписки из ответа регистрации токена.

# 1.2.3 — 2026-11-02

- `foregroundBannerFallback` задает секунды запасного системного баннера, если `finish()` не вызван. Ноль и отсутствие оставляют ожидание обработчика.

# 1.2.2 — 2026-11-02

- Показ foreground-уведомления ждет `finish()` без таймера. Если обработчик не вернулся, баннер не показывается.

# 1.2.1 — 2026-11-02

- `login(userId, metadata)` отправляет metadata в тело login. Сервер сохраняет ее в тегах пользователя.
- Показ foreground-уведомления можно удержать, пока обработчик не вернется. `getDeviceToken()` отдает последний FCM-токен.

# 1.2.0 — 2026-11-01

- `initialize(context, applicationId)` or `initialize(context, InitializeOptions)` registers the device without a secret key.
- Published as `com.pushplatform:sdk-android:1.2.0` from commit `46c76cf` to the public Maven repository on the `maven` branch. Git tag `v1.2.0` points at that commit.
- The SDK exposes the FCM token and can suppress a foreground notification.

# 1.1.0 — 2026-11-01

- Unified application ID and permanent shared application key for SDK and server; no project/environment setup step.
- Actual device kind, language, time zone, OS/SDK/app version and notification permission metadata. Unknown facts stay unknown.
- Optional legacy environment remains for compatibility. FCM registration uses the Android application, not an APNs entitlement.
- Test subscription remains a separate console marker.

# Changelog

All notable changes to PushPlatform Android SDK will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.0.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## Distribution release 1.0.0 - 2026-10-12

- Published `com.pushplatform:sdk-android:1.0.0` in the public Maven repository on the `maven` branch of `pushplatform/pushpilot-sdk-android`.
- Installation uses a standard Maven dependency and repository URL without credentials, SDK checkout, or Maven Local.
- Reused the existing release AAR without changes; added publication metadata, documentation archive, and the approved MIT license notice.
- Verified one fresh consumer APK build against the public Maven endpoint. See [release instructions](docs/RELEASING.md).

## [1.0.0] - 2026-09-17

### Added

#### Core SDK
- **Installation Management**: UUID-based installation ID with EncryptedSharedPreferences (API 23+)
- **Configuration**: Single `configure()` call with API key, environment, and debug mode
- **Singleton Pattern**: Thread-safe `PushPlatform.getInstance()` access
- **Secure Storage**: EncryptedSharedPreferences with plain SharedPreferences fallback (API 21-22)
- **Debug Logging**: Token-masked logging (first 8 characters only)

#### FCM Integration
- **Token Registration**: Automatic FCM token registration with backend
- **Token Lifecycle**: `onNewToken()` handling with change detection
- **Retry Logic**: Exponential backoff (2^attempt, max 60s, 5 retries)
- **Error Handling**: Retryable (5xx, 429, network) vs permanent (4xx, 401) failures
- **FirebaseMessagingService**: Custom `PushPlatformFcmService` implementation

#### Notification Handling
- **Notification Parser**: Parses FCM `notification` object and `data` payload
- **Deduplication Cache**: LRU cache with 24h TTL (max 100 entries, thread-safe)
- **Foreground Detection**: `AppLifecycleTracker` with ActivityLifecycleCallbacks
- **Notification Display**: NotificationCompat with image download (5s timeout)
- **Deep Links**: Intent.ACTION_VIEW support via notification tap
- **Channel Management**: Default and high-priority channels (Android 8+)

#### Permission Management
- **Runtime Permissions**: Android 13+ POST_NOTIFICATIONS support
- **Permission Checker**: `hasNotificationPermission()` and `requestNotificationPermission()`
- **Activity Integration**: `onRequestPermissionsResult()` forwarding
- **Backward Compatibility**: Automatic grant on Android < 13

#### User Management
- **Login**: Associate installation with external user ID
- **Logout**: Clear user association (installation remains active)
- **API Integration**: `PATCH /v1/installations/{id}` with retry logic
- **Async Callbacks**: `UserManager.Result<Unit>` with Success/Failure

#### REST API Client
- **HTTP Client**: OkHttp 4.12.0 with 30s timeout
- **Endpoints**: POST /v1/installations, PATCH /v1/installations/{id}, POST /v1/installations/{id}/subscriptions
- **Authorization**: Bearer token authentication
- **Error Mapping**: HTTP status codes → SdkError types

#### Delegate Pattern
- **PushPlatformDelegate**: Protocol-based callback interface
- **Callbacks**: didInitialize, didUpdateFcmToken, didFailToRegisterFcmToken, didReceiveNotification, onNotificationPermissionResult
- **Thread-Safe**: All callbacks on main thread

#### Models
- **ParsedNotification**: title, body, imageUrl, deepLink, eventId, callId, channelId, tag, customData
- **SdkError**: NotConfigured, NetworkError, ApiError, InvalidToken, MaxRetriesExceeded, StorageError
- **Environment**: DEVELOPMENT, PRODUCTION

#### ProGuard/R8
- **Consumer Rules**: Auto-applied via consumerProguardFiles
- **Public API Preservation**: PushPlatform, PushPlatformDelegate, models
- **Full R8 Compatibility**: Tested with R8 full mode

### Testing
- **150 Unit Tests**: Comprehensive coverage (1.63:1 test/prod ratio)
- **Integration Tests**: 8 end-to-end SDK flow tests
- **Robolectric**: Android API mocking for unit tests
- **MockWebServer**: HTTP client testing
- **Example App**: Complete reference implementation

### Documentation
- **README.md**: Overview, quick start, features (150+ lines)
- **QUICK_START.md**: 15-minute integration guide (430+ lines)
- **API_REFERENCE.md**: Complete API documentation (750+ lines)
- **TROUBLESHOOTING.md**: 15+ common issues with solutions (450+ lines)
- **COMPATIBILITY_MATRIX.md**: Supported versions and 35+ tested devices (500+ lines)
- **Example App README**: Setup guide with 10 test scenarios (80+ lines)

### Infrastructure
- **Build System**: Gradle 8.2 with Kotlin DSL
- **Kotlin**: 1.9.20
- **Android Gradle Plugin**: 8.2.0
- **Target SDK**: 34 (Android 14)
- **Min SDK**: 21 (Android 5.0)
- **Firebase BOM**: 32.7.0
- **OkHttp**: 4.12.0

### Architecture
- **Package Structure**: core/, notifications/, models/, utils/
- **Dependency Injection**: Constructor-based, testable
- **Thread Safety**: Synchronized singletons, AtomicInteger, ConcurrentHashMap
- **Error Handling**: Sealed class hierarchy, exhaustive when expressions
- **Async Operations**: Callback-based with CountDownLatch for tests

### Security
- **EncryptedSharedPreferences**: AES256-GCM encryption (API 23+)
- **Token Masking**: Only first 8 characters logged
- **No Plaintext Storage**: No tokens or secrets in plain SharedPreferences
- **HTTPS Only**: All API calls over TLS

### Performance
- **Initialization**: < 100ms on modern devices
- **Memory Footprint**: < 5MB
- **Binary Size**: < 500KB AAR
- **Network**: 30s timeout, exponential backoff
- **Cache**: LRU with 24h TTL, max 100 entries

### Compatibility
- **Android API 21-34**: Full support
- **Firebase BOM 32.0.0+**: Tested
- **Kotlin 1.8.0+**: Compatible
- **AGP 8.0.0+**: Compatible
- **ProGuard/R8**: Full compatibility

### Known Limitations
- **FCM Only**: Google Play Services required (no HMS support)
- **Foreground Service**: Not implemented (future enhancement)
- **Custom Sounds**: Not supported in v1.0.0
- **Notification Actions**: Not supported in v1.0.0
- **Message History**: Not persisted locally

### Migration Notes
- **From OneSignal**: Dual registration supported, deduplication by event_id
- **Clean Install**: Installation ID generated on first launch
- **Reinstall**: New installation ID unless EncryptedSharedPreferences intact

---

## [Unreleased]

### Planned for v1.1.0
- Notification action buttons
- Custom notification sounds
- Foreground service for background reliability
- Message history persistence
- Rich media support (audio, video)

### Planned for v2.0.0
- HMS (Huawei Mobile Services) support
- WebSocket real-time connection
- Offline message queue
- Analytics integration
- A/B testing support

---

## Version Support

- **v1.0.x**: Full support (current)
- **v0.x.x**: Not released

---

**Release Date**: 2026-09-17  
**Git Tag**: v1.0.0  
**Build**: 1000
