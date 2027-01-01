# Аудит перехода AI Web на GeckoView

Дата: 2027-01-01  
Исходная база: AI Web 1.3, commit `bb1c9b797c24f7a12569b371374ceacc0b84abe4`

## Цель

Подготовить отдельную сборку AI Web GV 1.0 со встроенным движком Mozilla GeckoView. Стабильная ветка и релиз AI Web 1.3 не изменяются. Ветка эксперимента не должна сливаться с другими ветками без отдельного разрешения.

## Состояние исходного проекта

- Kotlin Android application, один основной экран/Activity.
- `compileSdk = 35`, `targetSdk = 35`, `minSdk = 23`.
- Java/Kotlin target 17; Gradle wrapper/tooling в CI использует Gradle 8.9.
- Основная логика браузерной поверхности сосредоточена в `MainActivity.kt` (около 2 283 строк).
- Зависимость от Android System WebView не изолирована в одном классе: тип `android.webkit.WebView` и его API используются напрямую в Activity.
- Есть асинхронный запуск WebView через AndroidX WebKit, восстановление состояния, управление cookies, загрузки, выбор файлов, popup-окна, контекстное меню ссылок/изображений, диагностика Chromium, обработка падения renderer, управление памятью и жизненным циклом.

## Точки миграции

| Подсистема | Текущее решение | Что потребуется в GeckoView |
| --- | --- | --- |
| Инициализация | `WebViewCompat.startUpWebView` | Однократный `GeckoRuntime`, отдельный `GeckoSession`, открытие сессии и подключение к `GeckoView` |
| Навигация | `WebViewClient` | `GeckoSession.NavigationDelegate` |
| Прогресс/заголовок/окна | `WebChromeClient` | `ProgressDelegate`, `ContentDelegate`, обработчики popup |
| Cookies | Android `CookieManager` | Gecko cookie storage / GeckoRuntime storage API; проверить сохранение сессий четырёх сервисов |
| Загрузка | `DownloadListener` | `ContentDelegate.onExternalResponse` / API загрузок GeckoView и собственный DownloadManager-адаптер |
| Выбор файла | `WebChromeClient.onShowFileChooser` | Проверить file upload API GeckoView и реализовать Android picker |
| Контекстное меню | `WebView.HitTestResult` | GeckoView context menu delegate с типизированными элементами hit-test |
| История и состояние | `WebView.saveState/restoreState` | Собственное сохранение URL/истории и сессии; не считать форматы совместимыми |
| Renderer crash | `onRenderProcessGone` | GeckoSession content/process crash callbacks и безопасное пересоздание сессии |
| Память | WebView cache trim и renderer priority | GeckoRuntime memory-pressure API; не переносить WebView-специфичные настройки механически |
| Диагностика | Chromium/WebView version и Navigation Timing | Gecko build/version, доступные Gecko metrics и универсальные web timing metrics |
| GPU | WebView hardware layer toggle | Отдельно исследовать Gecko compositor; не имитировать старую настройку слоя |

## Важные ограничения и риски

1. GeckoView — самостоятельный встроенный движок, поэтому версия веб-платформы будет поставляться вместе с APK, а не зависеть от системного WebView. Это повышает предсказуемость, но увеличивает размер приложения и расход памяти.
2. GeckoView API не является drop-in заменой Android WebView. Простая замена класса не сохранит все функции.
3. Текущий `minSdk 23` нельзя считать подтверждённым для выбранного GeckoView release без проверки POM/AAR и официальной матрицы поддержки. Не снижать minSdk и не обещать поддержку старых Android до проверки.
4. Необходимо проверить compileSdk требования актуального GeckoView. В changelog GeckoView указано повышение compile SDK до Android 16/API 36; поэтому текущий compileSdk 35 может оказаться недостаточным.
5. Нужна проверка ABI: ARM64 для реальных устройств и x86_64 для CI-эмулятора. Не включать неподдерживаемые ABI.
6. Состояние и cookies WebView не переносятся автоматически в GeckoView. Требуется отдельный тест авторизации и повторного запуска.
7. Popup, загрузки, file upload, permissions, fullscreen, media playback, downloads и long-press menu должны быть реализованы через GeckoView delegates.
8. Лицензия GeckoView — MPL 2.0; проверить и включить обязательные лицензионные notices в дистрибутив.

## Предлагаемая последовательность

1. Зафиксировать исходное поведение AI Web 1.3 и тестовые сценарии.
2. Проверить Maven-артефакты GeckoView Stable, compileSdk/minSdk/ABI и размер отдельных ABI-артефактов.
3. Выделить интерфейс движка и перенести текущие вызовы Activity на адаптер, не меняя UI и пользовательские функции.
4. Реализовать GeckoView-адаптер: runtime/session lifecycle, navigation, progress, cookies, downloads, file chooser, popup, permissions и crash recovery.
5. Перевести диагностические и memory/GPU-настройки на поддерживаемые Gecko API; удалить только действительно неприменимые WebView-параметры.
6. Настроить независимую CI-сборку с отдельным applicationId и маркировкой AI Web GV 1.0 test, чтобы тестовая сборка устанавливалась рядом со стабильной 1.3.
7. Сравнить размер APK/установки, RAM, холодный/тёплый старт, плавность и нагрев на одинаковых сценариях.
8. Выполнить функциональные тесты ChatGPT, DeepSeek, Google AI и Grok, включая вход, cookies, загрузки, выбор файлов, popup и воспроизведение медиа.

## Текущий вывод

Миграция технически выполнима, но это полноценная замена браузерного backend, а не смена одной зависимости. Самый рискованный участок — не отображение страниц, а совместимость browser delegates и сохранение пользовательских функций. До проверки конкретного артефакта GeckoView и ABI нельзя честно назвать итоговый размер APK, минимальную версию Android или расход RAM.
