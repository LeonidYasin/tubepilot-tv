# TubePilot TV

Лёгкий Kotlin Android TV-браузер на системном `WebView` для ТВ-приставок (**Xiaomi Mi Box 4**, **Vontar X3** и др.) и смартфонов:

- **Нетронутый веб-YouTube** (`https://www.youtube.com/`) с адаптивным User-Agent (**Авто**: мобильная версия в портрете на телефоне, ПК-версия на ТВ и в ландшафте; также ручной выбор ПК / Мобильный / Smart TV) и полноэкранным видео.
- **Неперекрывающий интерфейс:** компактная верхняя панель быстрого доступа (`◀`, `🏠`, `↻`, `🔍 Поиск`, `⭐`, `📄`, `✨ ИИ`, `🗂 Вкл.`, `☰`) располагается над WebView и не закрывает кнопки сайта; при просмотре видео на весь экран или в ТВ-режиме её можно скрыть.
- **Произвольные вкладки, Google Поиск и хаб веб-ИИ (`BrowserTabManager`, `SearchUrlResolver`):** открывайте произвольные сайты и поиск Google (`G В Google`) в отдельных браузерных вкладках до `5` шт. рядом с YouTube, и переключайтесь в 1 клик между YouTube, открытыми сайтами и всеми 7 веб-ИИ через кнопку `🗂 Вкл.` или TV-меню.
- **Локальное «⭐ Избранное» и вход в YouTube:** сохранение любимых видео и каналов без аккаунта Google, плюс панель извлечения кода активации (`youtube.com/tv` → `yt.be/activate`) и импорт cookies.
- **Управление с TV-пульта (3 режима):**
  - `D-Pad (по элементам)` — умная подсветка кликабельных элементов (`assets/js/tv_nav.js`) и автопрокрутка.
  - `Виртуальный курсор` — плавный курсор с ускорением, автоскроллом у краёв экрана и тапами (`CursorOverlayView`).
  - `Плеер` — перемотка ±10 сек, пауза/воспроизведение и fullscreen.
  - Открытие TV-меню по кнопке `MENU` или длинному удержанию `OK` (`> 0.55 с`).
- **Транскрипт YouTube и Gemini-подобная панель резюме:** при открытии ролика (`/watch`) в фоне автоматически проверяются субтитры и появляется кнопка «✨ Саммари» (в Настройках можно включить тихую фоновую генерацию сразу при открытии видео). Готовое резюме открывается в компактной док-панели строго под видеоплеером (или сбоку на ТВ), поддерживает быстрые чипсы (`⚡ 3 тезиса`, `🧾 Полное`, `⏱ Главы`, `💬 Спросить` в том же треде), фокусируемую с пульта ленту глав-таймкодов `[MM:SS]` для мгновенной перемотки и постоянный кэш с меню **«📚 История саммари»**.
- **Ленивый пул фоновых вкладок веб-ИИ (`WebAiPoolManager`):** `DeepSeek Web`, `Claude Web`, `ChatGPT Web`, `Qwen Web`, `Gemini Web`, `Grok Web`, произвольный URL и прямой OpenAI-совместимый API. Сохраняет общую авторизацию через `CookieManager` и ограничивает число живых вкладок в памяти (по умолчанию `1` на устройствах с ≤ 2.5 ГБ ОЗУ).
- **Интеграция с TunXBox (`:8766`):** живой статус VPN, просмотр и переключение профилей, перезапуск туннеля с пульта (`TunXboxClient`).
- **Обнаружение ТВ-приставки и Wi-Fi OTA-обновление (`UDP :8779` + `:8778`):** маяк `LanDiscoveryBeacon` (включается по умолчанию на Android TV) отвечает на multicast/broadcast и позволяет найти приставку через `GET /api/v1/health`, снимать телеметрию (`/api/v1/logs`, `/api/v1/screenshot`, `/api/v1/snapshot`, `/api/v1/key`) и накатывать новые APK по Wi-Fi (`POST /api/v1/update/apk` с проверкой SHA-256 и подписи через `scripts/push_to_tv.py`).
- **Обязательное системное меню:** «О программе» (с диагностикой WebView, ABI, LAN IP и ОЗУ), встроенный `README` и «Справка».

## Поиск ТВ-приставки и обновление по Wi-Fi

```bash
# Найти приставку в локальной сети (UDP 8779 + fallback /24 scan :8778):
python3 scripts/push_to_tv.py --discover

# Отправить новый APK и запустить установку (токен из Меню → Настройки → Копировать OTA-токен):
python3 scripts/push_to_tv.py --apk app/build/outputs/apk/debug/tubepilot-tv-v0.8.1-debug.apk --token <TOKEN>
```

## Сборка на устройстве (ARM64 Android / AGY)

```bash
mkdir -p "$PREFIX/tmp"
GRADLE_USER_HOME="$HOME/.gradle" \
JAVA_HOME="$PREFIX/lib/jvm/java-17-openjdk" \
_JAVA_OPTIONS="-Duser.home=$HOME -Djava.io.tmpdir=$PREFIX/tmp -Dorg.sqlite.tmpdir=$PREFIX/tmp" \
bash gradlew --no-daemon testDebugUnitTest assembleDebug \
  "-Dorg.gradle.jvmargs=-Xmx2g -Duser.home=$HOME -Djava.io.tmpdir=$PREFIX/tmp -Dorg.sqlite.tmpdir=$PREFIX/tmp" \
  -Dkotlin.compiler.execution.strategy=in-process \
  -Pandroid.aapt2FromMavenOverride="$PREFIX/bin/aapt2"
```

Готовый APK сохраняется в `app/build/outputs/apk/debug/tubepilot-tv-v0.8.1-debug.apk`.
