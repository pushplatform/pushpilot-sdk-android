# PushPilot Android SDK

[![API](https://img.shields.io/badge/API-21%2B-brightgreen.svg?style=flat)](https://android-arsenal.com/api?level=21)
[![License](https://img.shields.io/badge/License-MIT-blue.svg)](LICENSE)

Native Android SDK for PushPlatform - a modern, production-ready push notification platform.

## Формы инициализации

Выполните один из вариантов один раз при запуске приложения.
`debugMode: true` включает диагностику; для обычной работы используйте `false`.

```kotlin
PushPlatform.getInstance().initialize(
    this,
    PushPlatform.InitializeOptions(
        applicationId = "YOUR_APPLICATION_UUID",
        debugMode = true
    )
)

PushPlatform.getInstance().initialize(this, "YOUR_APPLICATION_UUID")
```

## Features

- **FCM Integration**: Seamless Firebase Cloud Messaging support
- **Installation Management**: Automatic installation ID generation and persistence
- **User Authentication**: Associate installations with external user IDs
- **Notification Handling**: Foreground, background, and terminated state support
- **Permission Management**: Android 13+ runtime notification permissions
- **Deduplication**: Event-based notification deduplication (24h TTL)
- **Offline Support**: Automatic retry with exponential backoff
- **Debug Logging**: Token-masked debug output (no leaks)
- **ProGuard/R8**: Full obfuscation support with consumer rules

## Requirements

- **Android API 21+** (Android 5.0 Lollipop)
- **Target SDK 34** (Android 14)
- **Kotlin 1.9+**
- **Firebase Cloud Messaging** (via Firebase BOM 32.7.0+)

## Quick Start

### 1. Add Dependencies

In `settings.gradle.kts`, add the public Maven repository:

```kotlin
dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
        maven {
            url = uri("https://raw.githubusercontent.com/pushplatform/pushpilot-sdk-android/maven/")
            content { includeModule("ru.pushplatform", "sdk-android") }
        }
    }
}
```

The release script publishes to both the public GitHub Maven repository and Maven Central. The GitHub repository also serves releases while Central processes them.
No GitHub credentials, local SDK checkout, or Maven Local setup are required.
Maven coordinate: `ru.pushplatform:sdk-android`. Kotlin/Java packages remain `com.pushplatform.sdk`; the API remains `PushPlatform`.


```kotlin
dependencies {
    implementation("ru.pushplatform:sdk-android:[2.0.5,3.0)")

    // Firebase (if not already included)
    implementation(platform("com.google.firebase:firebase-bom:32.7.0"))
    implementation("com.google.firebase:firebase-messaging")
}
```

### 2. Initialize SDK

```kotlin
class MyApplication : Application() {
    override fun onCreate() {
        super.onCreate()

        PushPlatform.getInstance().initialize(
            this,
            PushPlatform.InitializeOptions(
                applicationId = "YOUR_APPLICATION_UUID",
                debugMode = false
            )
        )

        PushPlatform.getInstance().delegate = object : PushPlatformDelegate {
            override fun didInitialize(installationId: String) {
                Log.d("Push", "Initialized: $installationId")
            }

            override fun didReceiveNotification(
                notification: ParsedNotification,
                isInForeground: Boolean
            ) {
                Log.d("Push", "Notification: ${notification.title}")
            }
        }
    }
}
```

### 3. Request Permissions (Android 13+)

```kotlin
if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
    PushPlatform.getInstance().requestNotificationPermission(this)
}
```

### 4. Associate User

```kotlin
PushPlatform.getInstance().login("user_123") { result ->
    when (result) {
        is UserManager.Result.Success -> Log.d("Push", "Logged in")
        is UserManager.Result.Failure -> Log.e("Push", "Login failed: ${result.error}")
    }
}
```

### 5. Notification opens

При клике по уведомлению SDK сам отправляет `PUT /notifications/{id}`, в том числе когда приложение было закрыто и уведомление нарисовала система. Если `initialize` еще не вызван, открытие ждет в очереди. Приложению ничего вызывать не нужно. `notification.notificationId` в `didOpenNotification` и `didReceiveNotification` — id из ответа `POST /notifications`; поле `notification_id` не попадает в `customData`. `getSubscriptionId()` возвращает id FCM-подписки после регистрации токена.

## Documentation

- [Release instructions and status](docs/RELEASING.md)
- [Quick Start Guide](docs/QUICK_START.md) - Step-by-step integration
- [API Reference](docs/API_REFERENCE.md) - Complete API documentation
- [Troubleshooting](docs/TROUBLESHOOTING.md) - Common issues and solutions
- [Compatibility Matrix](docs/COMPATIBILITY_MATRIX.md) - Supported versions

## Architecture

```
sdk-android/
├── core/                  # Installation, API client, storage
├── notifications/         # FCM service, parsing, deduplication
├── models/                # Data models and errors
└── utils/                 # Logging, permissions, lifecycle
```

**Key Components**:
- `PushPlatform`: Singleton SDK façade
- `InstallationManager`: UUID-based installation identity
- `ApiClient`: REST API v1 client (OkHttp)
- `PushPlatformFcmService`: Firebase message handler
- `NotificationHandler`: System notification display
- `UserManager`: External user ID management

## Testing

- **150+ Unit Tests**: Comprehensive test coverage
- **Integration Tests**: End-to-end SDK flows
- **Example App**: Complete reference implementation

```bash
./gradlew :sdk:testDebugUnitTest
./gradlew :sdk:build
```

## ProGuard/R8

Consumer rules are automatically applied. No manual configuration needed.

```proguard
-keep class com.pushplatform.sdk.PushPlatform { *; }
-keep interface com.pushplatform.sdk.PushPlatformDelegate { *; }
```

## Security

- **Encrypted Storage**: EncryptedSharedPreferences for Installation ID (API 23+)
- **Token Masking**: Only first 8 characters logged in debug mode
- **No Plaintext Secrets**: API keys transmitted via HTTPS only

## Support

- **Issues**: [GitHub Issues](https://github.com/pushplatform/pushpilot-sdk-android/issues)
- **Email**: support@pushplatform.ru
- **Docs**: https://docs.pushplatform.ru

## License

MIT License. See [LICENSE](LICENSE) for details.

## Changelog

See [CHANGELOG.md](CHANGELOG.md) for release history.

---

**Current Version**: 2.0.5
**Last Updated**: 2026-11-01

### FCM registration

`configure()` automatically retrieves the current Firebase token, waits for the backend installation and registers the token using the configured environment and the host application package. Early `onNewToken` callbacks are queued; token rotations are serialized. `didInitialize` reports installation creation; `didUpdateFcmToken` reports successful backend token registration. Failures use `didFailToRegisterFcmToken`. No manual token-registration API call is needed. Firebase configuration and Android notification permission remain host application setup requirements.

See [patch verification](docs/FCM_TOKEN_FIX.md).


### Unified application contract

Use the same application ID in SDKs on every platform. Device registration does not require a secret key. Keep the permanent application key in server code for sending notifications; rotate or revoke it in the console.
No project or environment selection is required. Existing explicit environment arguments remain supported for compatibility.
The SDK reports actual model, OS/SDK/app versions, language, time zone, notification permission and device kind. Unknown values remain unknown; emulator/simulator detection is not device attestation. A test subscription is a separate console flag.
Metadata refreshes on foreground entry and after a permission change.

## Диагностика

Откройте «Разработка → Диагностика → SDK» в кабинете PushPilot. Отчет включает ID приложения, платформу, код ошибки и версии SDK, приложения и ОС при наличии. В отчет не включаются токены, содержимое уведомлений, текст исключения и ID устройства. Одинаковый код отправляется не чаще раза в 15 минут в рамках одного процесса. Повторы при сбое сети хранятся в памяти.
