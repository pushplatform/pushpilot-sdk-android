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
- **Firebase Cloud Messaging** (для FCM) или дополнительные модули RuStore Push и Huawei Push Kit (Android API 23+).

## Ключи и сертификаты

В кабинете PushPilot выберите приложение и откройте «Интеграция» → «Push-провайдеры». Настройте только нужные каналы. Если в команде уже есть действующие ключи, используйте их с разрешения владельца.

> Закрытые ключи, пароли и сервисные токены храните в защищенном месте. Не добавляйте их в приложение, примеры кода или Git.

### Google · FCM

1. Войдите в [Firebase Console](https://console.firebase.google.com/) с аккаунтом Google. Создайте проект или откройте существующий. Выберите Android и [зарегистрируйте приложение](https://firebase.google.com/docs/android/setup) с точным `applicationId` из Gradle.
2. Скачайте `google-services.json` и положите его в модуль приложения рядом с `build.gradle` или `build.gradle.kts`. В нативном проекте это обычно `app/`, во Flutter и React Native — `android/app/`.
3. В Project settings → Cloud Messaging проверьте, что включен Firebase Cloud Messaging API (V1). Если он отключен, откройте управление API в Google Cloud и включите его для этого проекта.
4. В Project settings → Service accounts выберите [Generate new private key](https://firebase.google.com/docs/admin/setup) → Generate key. Загрузите полученный **Service Account JSON** в PushPilot → FCM. Этот файл содержит закрытый ключ и остается на сервере.

> Оба JSON-файла должны относиться к одному проекту Firebase. В приложение попадает только `google-services.json`.

### RuStore Push

**Подпись для RuStore и Huawei.** В каталоге Android-проекта выполните `./gradlew :app:signingReport` и найдите SHA-256 нужной сборки. Если магазин переподписывает приложение, возьмите отпечаток из его консоли. Нужен [сертификат установленной версии](https://developer.android.com/studio/publish/app-signing).

1. [Зарегистрируйтесь в RuStore Консоли](https://www.rustore.ru/help/developers/developer-account/registration-developer) как физическое лицо или от имени компании. Пройдите подтверждение для выбранного типа аккаунта.
2. В [RuStore Консоли](https://console.rustore.ru/) откройте Инструменты → Push-уведомления → Проекты → [Создать проект](https://www.rustore.ru/help/sdk/push-notifications/test-push-notifications). Укажите название, имя пакета и отпечаток SHA-256 сертификата подписи приложения.
3. Сохраните проект и скопируйте [ID проекта и сервисный токен](https://www.rustore.ru/help/sdk/push-notifications/send-push-notifications) в PushPilot → RuStore Push. Для приложения понадобится только ID проекта. Укажите его в `AndroidManifest.xml` в поле `com.pushplatform.rustore.project_id`.

### Huawei Push Kit

1. Создайте HUAWEI ID или войдите с существующим. [Зарегистрируйтесь как разработчик](https://developer.huawei.com/consumer/en/doc/start/registration-and-verification-0000001053628148/) и пройдите проверку личности или организации.
2. В [AppGallery Connect](https://developer.huawei.com/consumer/en/service/josp/agc/index.html) откройте My projects, выберите или создайте проект и добавьте Android-приложение. Укажите имя пакета из Gradle и SHA-256 сертификата подписи.
3. В Project settings → Manage APIs включите Push Kit. В General information найдите App ID и данные OAuth 2.0 для отправки с сервера. В PushPilot → Huawei Push Kit сохраните **App ID**, **Client ID** и **Client Secret**.
4. Скачайте актуальный [agconnect-services.json](https://developer.huawei.com/consumer/en/doc/appgallery-connect-Guides/agc-remoteconfig-obtain-files-0000001332958069/) для Android, по возможности выбрав Do not include key. Поместите файл в модуль приложения и [подключите плагин AppGallery Connect](https://developer.huawei.com/consumer/en/doc/tools-guides/push-integration-0000001070929216/). Не публикуйте файл с секретами в Git.

### Проверка подключения

После подключения SDK разрешите уведомления на своем устройстве. Проверьте активную подписку в «Аудитория» → «Пользователи и устройства» → «Подписки». Отправьте одно уведомление на эту установку и проверьте результат в «Отправках». При сохранении PushPilot проверяет формат данных. Успешная отправка подтверждает доступ к провайдеру.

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

## RuStore Push и Huawei Push Kit

Дополнительные каналы доступны для Android API 23+. Обычная установка с FCM остается прежней.
[Настройка провайдеров и проверка доставки](https://pushpilot.ru/docs/quick-start/android/android-channels).

Добавьте в зависимости приложения нужные модули из GitHub Maven PushPilot.

```kotlin
implementation("ru.pushplatform:sdk-android-rustore:2.0.6")
implementation("ru.pushplatform:sdk-android-huawei:2.0.6")
```

В `dependencyResolutionManagement.repositories` подключите GitHub Maven и репозитории выбранных провайдеров.

```kotlin
maven("https://raw.githubusercontent.com/pushplatform/pushpilot-sdk-android/maven/") {
    content { includeGroup("ru.pushplatform") }
}
maven("https://nexus-external.rustore.ru/repository/maven-rustore-exposed/")
maven("https://developer.huawei.com/repo/")
```

- RuStore — в `<application>` добавьте `<meta-data android:name="com.pushplatform.rustore.project_id" android:value="YOUR_PROJECT_ID" />`. Сверьте package name и подпись с проектом RuStore.
- Huawei — включите Push Kit в AppGallery Connect, настройте SHA-256, подключите плагин `com.huawei.agconnect` и добавьте `agconnect-services.json` в модуль приложения.
- Сервисный токен RuStore и Client Secret Huawei задаются в кабинете PushPilot. Не добавляйте их в приложение.
- По умолчанию для одной установки выбирается один канал в порядке FCM, Huawei, RuStore. Меняйте приоритет в настройках приложения. Android-вызовы VoIP используют FCM.
