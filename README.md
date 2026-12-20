# TubePilot TV

Лёгкий Kotlin Android TV-браузер на системном `WebView` для ТВ-приставок (**Xiaomi Mi Box 4**, **Vontar X3** и др.) и смартфонов:

- **Нетронутый веб-YouTube** (`https://www.youtube.com/`) с адаптивным User-Agent (**Авто**: мобильная версия в портрете на телефоне, ПК-версия на ТВ и в ландшафте; также ручной выбор ПК / Мобильный / Smart TV) и полноэкранным видео.
- **Неперекрывающий интерфейс:** компактная верхняя панель быстрого доступа (`◀`, `🏠`, `↻`, `🔍`, `⭐`, `📄`, `✨`, `🤖`, `☰`) располагается над WebView и не закрывает кнопки сайта; при просмотре видео на весь экран или в ТВ-режиме её можно скрыть.
- **Локальное «⭐ Избранное» и вход в YouTube:** сохранение любимых видео и каналов без аккаунта Google, плюс панель извлечения кода активации (`youtube.com/tv` → `yt.be/activate`) и импорт cookies.
- **Управление с TV-пульта (3 режима):**
  - `D-Pad (по элементам)` — умная подсветка кликабельных элементов (`assets/js/tv_nav.js`) и автопрокрутка.
  - `Виртуальный курсор` — плавный курсор с ускорением, автоскроллом у краёв экрана и тапами (`CursorOverlayView`).
  - `Плеер` — перемотка ±10 сек, пауза/воспроизведение и fullscreen.
  - Открытие TV-меню по кнопке `MENU` или длинному удержанию `OK` (`> 0.55 с`).
- **Транскрипт YouTube и Map-Reduce резюме:** извлечение субтитров (`captionTracks`, `youtubei/v1/get_transcript`, DOM-панель) без модификации самого YouTube (`assets/js/yt_transcript.js`).
- **Ленивый пул фоновых вкладок веб-ИИ (`WebAiPoolManager`):** `DeepSeek Web`, `Claude Web`, `ChatGPT Web`, `Qwen Web`, `Gemini Web`, `Grok Web`, произвольный URL и прямой OpenAI-совместимый API. Сохраняет общую авторизацию через `CookieManager` и ограничивает число живых вкладок в памяти (по умолчанию `1` на устройствах с ≤ 2.5 ГБ ОЗУ).
- **Интеграция с TunXBox (`:8766`):** живой статус VPN, просмотр и переключение профилей, перезапуск туннеля с пульта (`TunXboxClient`).
- **Встроенная телеметрия и удалённая отладка (`:8778`):** локальный (и опционально LAN) HTTP-сервер с живыми логами WebView/консоли/пульта (`/api/v1/logs`), скриншотом экрана (`/api/v1/screenshot`), снимком DOM (`/api/v1/snapshot`), инъекцией клавиш пульта (`/api/v1/key`) и переключением входа через `youtube.com/tv` (`yt.be/activate`).
- **Обязательное системное меню:** «О программе» (с диагностикой WebView, ABI и ОЗУ), встроенный `README` и «Справка».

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

Готовый APK сохраняется в `app/build/outputs/apk/debug/tubepilot-tv-v0.4.0-debug.apk`.
