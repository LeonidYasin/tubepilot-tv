[English](README.md) · **Русский**

# TubePilot TV — Android TV и мобильный YouTube-браузер с ИИ-резюме, озвучкой субтитров и MCP

[![Release](https://img.shields.io/github/v/release/LeonidYasin/tubepilot-tv?display_name=tag&style=flat-square)](https://github.com/LeonidYasin/tubepilot-tv/releases)
[![License: GPL v3](https://img.shields.io/badge/License-GPLv3-blue.svg?style=flat-square)](LICENSE)
[![Platform](https://img.shields.io/badge/Platform-Android%20%7C%20Android%20TV-3ddc84?style=flat-square)](#поиск-тв-приставки-и-обновление-по-wi-fi)
[![Website](https://img.shields.io/badge/Website-GitHub%20Pages-0ea5e9?style=flat-square)](https://leonidyasin.github.io/tubepilot-tv/)

**TubePilot TV** — лёгкий Kotlin Android TV- и смартфон-браузер на системном `WebView` + `Media3 / ExoPlayer` для ТВ-приставок (**Xiaomi Mi Box 4**, **Vontar X3** и др.) и телефонов.

- [Сайт проекта и документация](https://leonidyasin.github.io/tubepilot-tv/) · [Скачать актуальный APK (`v0.19.10`)](https://github.com/LeonidYasin/tubepilot-tv/releases/latest) · [English README](README.md)

<p align="center">
  <img src="screenshots/tv-ai-dock-comments.png" alt="Док-панель ИИ-саммари, транскрипта и комментариев в TubePilot TV" width="760">
</p>

## Основные возможности (`v0.19.10`)

- **📺 Два полноценных режима (как в TunXBox: ТВ Leanback и Смартфон/Браузер):**
  - **ТВ-режим полностью на Leanback (`TvMainActivity`, `TvBrowseFragment`):** запускается по умолчанию на Android TV. Нативный `BrowseSupportFragment`: чистая шапка без дублирующей жёлтой лупы, левая панель разделов (`▶ Быстрый доступ`, `🔍 Поиск и Голос`, `🏠 Главная`, `📺 Подписки`, `🕒 История`, `📂 Плейлисты`, `⭐ Избранное`, `⚙ Система`), отключаемые **часы `HH:mm`** в правом верхнем углу, встроенная **экранная D-Pad клавиатура (`ЙЦУКЕН` / `QWERTY`)**, **русское голосовое распознавание (`SpeechRecognizer ru-RU`, `singleTop` + runtime `RECORD_AUDIO`)** и **ввод по QR с телефона**, красные полоски прогресса просмотра на карточках, полоса **`✨ Суть`** над активным рядом, правая док-панель **`370dp`** с **фокусом и плавной прокруткой текста с пульта (`↑/↓/OK`)** и **продолжением диалога в том же чате DeepSeek без повторной отправки транскрипта**, плеер (`TvWatchFragment`) с отцентрованным видео в оконном и полноэкранном режимах, частыми кнопками вокруг `⏸ Пауза` (близкий `⛶ Экран`), предсказуемым возвратом по `BACK` в исходный список/поиск без потери позиции, **графиком популярности (`Most Replayed`) и разделами/главами на шкале прогресса**, **интерактивной конечной заставкой**, двойной защитой субтитров (YouTube DOM с отступом над панелью управления в оконном режиме + нативный оверлей) и **подлинными настройками ПК-версии YouTube** (`Усиление голоса`, `Постоянный уровень громкости`, `Звуковая дорожка`, `Субтитры` + размер, `Автовыключение`, `Скорость 0.25x–2x`, `Качество`, `Повтор`, `Автовоспроизведение`, сохранение в плейлисты и лайки/подписки).
  - **📱 Режим смартфона (`MainActivity`):** классический браузер со всеми вкладками, `ПК / Мобильный / Smart TV / ⚡ Нат.` режимами, Split 2–4 экранами, курсором-мышью, кнопкой **`📺 LB ТВ`** на 3-й позиции верхней панели и кнопкой **`📺 Переключиться в ТВ-режим (Leanback)`** в самом верху меню `☰` для возврата в Leanback в 1 нажатие.

- **Ускорение загрузки, виртуализация DOM и блокировка телеметрии (`AdTrackBlocker`, `tv_nav.js v44`):** локальная заглушка `204` для рекламы и телеметрии (`doubleclick.net`, `googlesyndication.com`, `googleadservices.com`, `/pagead/`, `/api/stats/ads`, `/api/stats/qoe`, `/api/stats/atr`, `/youtubei/v1/log_event`, `/ptracking`, `play.google.com/log`) без влияния на `googlevideo.com`, историю просмотров и авторизацию; `content-visibility: auto` для скрытия расчёта невидимых карточек/комментариев, отключение hover-превью и ripple-эффектов в ПК/мобильном режимах и C++ `checkVisibility()` в навигации.
- **Универсальная синхронная озвучка субтитров во всех режимах (`🗣`, `SubtitleCueMatcher` + `TextToSpeech`):** ПК- и мобильный YouTube, ТВ-режим (`youtube.com/tv`), Shorts, полноэкранный режим, экспериментальный `SurfaceView`-плеер, многоэкранный Split-режим, произвольные HTML5 `<video>` вкладки и чтение веб-страниц/ответов ИИ выбранным мужским/женским голосом с настройкой громкости оригинала (`0%–100%`), скорости (`0.85x–1.6x`), языка и тембра (`🎚`).
- **Аппаратный H.264, `Media3 / ExoPlayer` и ровные субтитры на ТВ:** принудительное предпочтение аппаратного `H.264 (avc1)`, ограничение >32fps в `MediaCapabilities`, отключение тяжёлого фонового DOM в полноэкранном режиме (`onShowCustomView`) и фиксация контейнера субтитров в `youtube.com/tv` (2 строки у нижнего края без уезда вверх).
- **Нетронутый веб-YouTube с адаптивным User-Agent (`Авто`):** автоматически выбирает мобильный интерфейс (`m.youtube.com`) в портрете на смартфоне и ПК-версию на ТВ и в ландшафте (также есть ручное переключение **ПК / Мобильный / Smart TV**).
- **Неперекрывающий интерфейс и 2–4 вкладки рядом (`SplitLayoutPlanner`, `⊞`):** компактная верхняя панель (`◀`, `🏠`, `↻`, `🔍`, `⭐`, `📄`, `🗣`, `✨ ИИ`, `🗂`, вкладки, `⊞`, `☰`) не закрывает плеер, а режим Split открывает 2, 3 или 4 вкладки одновременно (`1×2`, `1+2`, `2×2`).
- **Кнопка «✨ Суть» на каждой карточке в ленте и поверх каждого видео:** полупрозрачная кнопка **`✨ Суть`** сверху справа на превью любого ролика в ленте YouTube (и поверх картинки открытого видео/Fullscreen) мгновенно достаёт транскрипт без запуска/открытия видео и сразу выводит краткое ИИ-резюме поверх экрана (с кнопкой `▶ Смотреть`), чипсами **`📝 Суть`**, **`📖 Подробно`**, **`⏱ Таймкоды`** (`[MM:SS]` для перемотки), **`💭 +Комменты`** и **`💬 Спросить`**, чистым форматированием таблиц/списков/цитат и кэшем «📚 История саммари».
- **Встроенный Streamable HTTP MCP-сервер (`POST :8778/mcp`) и горячий JS-обновитель:** поиск в Google/Яндексе/DDG/YouTube/Ozon/Wildberries/Avito/hh.ru, чтение страниц, клики/ввод/скролл, hot-reload JS-скриптов (`/api/v1/js_override`, `tubepilot_update_js`) без пересборки APK, строка полного URL с живым индикатором страны IP / маршрута (`🇷🇺 RU · ⚠️` при рассинхроне с виджетами проверки и точечное выравнивание `geetest.com`/`hcaptcha.com` через [TunXBox](https://github.com/LeonidYasin/TunXBox) `:8766`), а также синхронизация `WebView.setNetworkAvailable` при активном VPN (`WebViewNetworkHelper`) для корректного `navigator.onLine` при входе в Яндекс ID.
- **Управление с TV-пульта (3 режима, `tv_nav.js v41`):**
  - `D-Pad (по элементам)` — дедуплицированные карточки в ПК и мобильной ленте (`m.youtube.com`), строка `Канал ↔ Подписка ↔ Лайк ↔ Дизлайк ↔ Поделиться ↔ Ещё`, `#description-inline-expander`, комментарии, безопасный `BACK` без западней и выход `Вверх` на верхнюю панель без остановки видео.
  - `Виртуальный курсор и перетаскивание` (`🖱` / `🖐`): плавное управление указателем с пульта + режим **Захват/Перетаскивание** (удержание `OK` > 0.4 с или кнопка `🖐 Захват` отправляет `ACTION_DOWN` → точное `ACTION_MOVE` стрелками → `ACTION_UP`) для удобной работы с ползунками и ручной проверки при входе в DeepSeek на ТВ-приставке; `Плеер` (±10 сек, пауза, fullscreen).
  - Открытие TV-меню по долгому нажатию **`BACK`** (`> 0.5 с`) — удобно для пультов Xiaomi Mi Box.
- **Локальное «⭐ Избранное», вход через TV-код (`yt.be/activate`) и автозаполнение через QR (`Android Keystore`).**
- **Обязательное системное меню:** «О программе» (живая диагностика WebView, ОЗУ, LAN IP и журнал ошибок), «README» и «Справка».

## Поиск ТВ-приставки и обновление по Wi-Fi

```bash
# Найти приставку в локальной сети (UDP 8779 + fallback /24 scan :8778):
python3 scripts/push_to_tv.py --discover

# Проверить точный статус установки последнего обновления (и почему оно ждёт подтверждения/разрешения):
python3 scripts/push_to_tv.py --host 192.168.0.100 --token <TOKEN> --status

# Отправить новый APK и запустить установку (токен из Меню → Настройки → Копировать OTA-токен):
python3 scripts/push_to_tv.py --apk app/build/outputs/apk/debug/tubepilot-tv-v0.17.14-debug.apk --token <TOKEN>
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

Готовый APK сохраняется в `app/build/outputs/apk/debug/tubepilot-tv-v0.17.14-debug.apk`.
