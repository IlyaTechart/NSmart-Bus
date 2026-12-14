# Implementation Plan: Trecker NS — надёжность и удобство мобильного приложения

**Branch**: `001-improve-mobile-experience` | **Date**: 2026-12-11 | **Spec**: [spec.md](spec.md)

**Input**: Feature specification from `specs/001-improve-mobile-experience/spec.md`

## Summary

Улучшить существующее Android-приложение в четырёх направлениях: достоверное представление данных и offline-расписания, доступность основных сценариев, восстановление пользовательского контекста и измеримая отзывчивость. Технический подход сохраняет Kotlin, Android Views, MapLibre и текущие источники данных. В репозиторий добавляются единая модель `ContentState<T>`, типизированные ошибки, stale-while-revalidate для расписаний, объединение одинаковых запросов и generation tokens, компактный `SessionState`, доступный поиск остановок и адаптивные Views. Алгоритмы позиций, дорожная геометрия и лимиты запросов остаются прежними.

## Technical Context

**Language/Version**: Kotlin 2.0.21, Java/Kotlin JVM target 17

**Primary Dependencies**: Android SDK 34, Android Views, MapLibre Native 11.8.0, `org.json`, `HttpURLConnection`; новых runtime-зависимостей нет

**Storage**: `SharedPreferences` для каталогов, расписаний и небольшого пользовательского контекста; `Bundle` для instance state; существующие bundled assets для исходных данных

**Testing**: Android instrumentation (`InstrumentationTestCase`) с fixtures из `app/tools/fixtures`; ручные TalkBack, Switch Access, Accessibility Scanner, font scale 200%, offline и performance-проверки

**Target Platform**: Android 7.0 / API 24 и новее; compile/target SDK 34; эталонное устройство нижнего поддерживаемого класса

**Project Type**: single-module native mobile app

**Performance Goals**: поиск маршрута p95 ≤ 300 мс; открытие сохранённого расписания ≤ 1 с; полезный контент при холодном запуске с кэшем ≤ 2 с

**Constraints**: никаких новых разрешений и runtime-зависимостей; RU/EN; offline-расписание любого возраста с явной свежестью; сохранить 20 NSmart-запросов за 60 секунд, адаптивный интервал 10–15 секунд с jitter, backoff и существующие GSP-паузы; не менять смысл прогнозов

**Scale/Scope**: 5 основных пользовательских поверхностей (карта, каталог, расписание, панель остановки, меню), 4 пользовательские истории, 18 требований, 2 языка, существующий Android-модуль и его instrumentation-тесты

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

**Pre-design**: PASS. `.specify/memory/constitution.md` содержит только незаполненные placeholders и не устанавливает ратифицированных принципов или gates. Дополнительных нарушений нет. План использует существующие архитектурные границы и test conventions из README.

**Post-design**: PASS. Модель данных, UI-контракты и quickstart не вводят новых проектов, хранилищ, runtime-зависимостей или внешних источников. Требования FR-001…FR-018 отображаются на проверяемые изменения; открытых `NEEDS CLARIFICATION` нет.

## Project Structure

### Documentation (this feature)

```text
specs/001-improve-mobile-experience/
├── plan.md
├── research.md
├── data-model.md
├── quickstart.md
├── contracts/
│   ├── ui-content-states.md
│   └── navigation-and-accessibility.md
├── checklists/
│   └── requirements.md
└── spec.md
```

`tasks.md` создаётся следующей командой `/skill:speckit-tasks`.

### Source Code (repository root)

```text
app/native/app/src/main/java/rs/trecker/
├── ContentState.kt          # Типы контента, ошибок, ключи и request tokens
├── SessionState.kt          # Сериализация и валидация пользовательского контекста
├── StopSearch.kt            # Типизированный поиск остановок без зависимости от UI
├── Models.kt                # Существующие Station, BusItem, Arrival, RouteData
├── TreckerRepository.kt     # Кэш, stale-while-revalidate, объединение запросов
├── I18n.kt                  # RU/EN-сообщения состояний и ошибок
├── Ui.kt                    # 48dp targets, semantics, контраст, адаптивные размеры
├── MainActivity.kt          # Интеграция экранов, списки, состояние, геолокация
├── TransitEngine.kt         # Существующие позиции и прибытия; алгоритмы сохраняются
├── RequestGate.kt           # Существующие лимиты и backoff сохраняются
└── Network.kt               # Существующие внешние источники сохраняются

app/native/app/src/androidTest/java/rs/trecker/
├── TransitTest.kt           # Существующие регрессионные сценарии
├── ContentStateTest.kt      # Переходы, ошибки, кэш и дедупликация
├── SessionStateTest.kt      # Bundle/preferences и восстановление по ID
├── StopSearchTest.kt        # Поиск по имени, коду и линии
└── MainActivityTest.kt      # View semantics, восстановление и пользовательские состояния

app/tools/fixtures/          # Существующие NSmart/GSP fixtures и новые минимальные variants
specs/001-improve-mobile-experience/quickstart.md  # End-to-end приёмка
```

**Structure Decision**: Используется текущий `app/native` Android Studio project. Небольшие чистые модели выносятся из `MainActivity` и репозитория в тот же package `rs.trecker`, чтобы тестировать их без перестройки приложения. UI остаётся в `MainActivity`, общие accessibility-правила концентрируются в `Ui`, а не копируются по экранам. Внешние server/firmware/browser directories не затрагиваются.

## Implementation Sequence

### Stage 0 — Воспроизводимая база

1. Настроить JDK 17 и Android SDK 34 согласно README; зафиксировать baseline `assembleDebug` и `connectedDebugAndroidTest`.
2. Сохранить существующие четыре теста как регрессионный минимум и измерить исходные SC-007 на эталонном устройстве.
3. Зафиксировать текущие RU/EN-сообщения и существующие request-limit правила до рефакторинга.

### Stage 1 — Состояния данных и offline-расписания (P1)

1. Ввести `ContentState<T>`, `AppErrorKind`, `DataFreshness` и форматирование свежести согласно `data-model.md` и `contracts/ui-content-states.md`.
2. Перевести `TreckerRepository.ensureTable` на поток состояний для ключа `(rv, dan)`: немедленный корректный кэш любого возраста, затем фоновое обновление; без кэша — Loading, затем Fresh/Empty/Unavailable.
3. Сохранять только успешно разобранные расписания. При malformed network response оставлять прежний кэш неизменным и возвращать `Cached(refreshError=INVALID_DATA)` либо `Unavailable`, если кэша нет.
4. В `MainActivity.renderTimetable` отображать содержимое и состояние независимо: кэш не блокируется индикатором обновления; дата `fetched`, `vaziod` и предупреждение видимы.
5. В `loadArrivals` завершать ветку ошибки до рендера пустого списка. Empty создаётся только после успешного результата. Добавить Retry и локализованные сообщения вместо `error.message`.
6. Сохранить текущие типы `gps`, `est`, `sched`, возраст GPS и ограничения `RequestGate`; ручной Retry проходит через тот же gate и существующие GSP-паузы.

### Stage 2 — Целостность асинхронных операций (P1)

1. Добавить неизменяемые `TimetableKey`, `StopRequestKey` и generation token на каждый UI-запрос.
2. Объединять одинаковые активные загрузки в репозитории по ключу; повторный Retry во время выполнения не создаёт вторую операцию.
3. Применять callback только когда token и ключ совпадают с текущим экраном. Обобщить существующие защиты `stopRequest` и `loadFrame` на расписания, восстановленные остановки и смену языка.
4. При `onPause` прекращать новые запросы и слушатели геолокации, при `onResume` пересматривать свежесть восстановленных динамических данных. Поздний ответ может обновить репозиторий, но не невидимый или устаревший UI.

### Stage 3 — Пользовательский контекст и геолокация (P2)

1. Реализовать `SessionState` с defaults и валидацией из `data-model.md`. В `Bundle` сохранять только primitive values и ID; в `SharedPreferences` сохранять устойчивый контекст при его изменении.
2. Восстанавливать раздел, focus, категории, GPS-фильтр, route/stop query, `rv`, `dan`, timetable line, stop ID и selected bus ID. Неизвестные ID очищать без сбоя; выбранный автобус разрешать только из свежего snapshot.
3. Восстанавливать панель остановки через её ID и запускать новую загрузку; не сериализовать прошлые прибытия или координаты как актуальные.
4. Добавить понятные результаты отказа в permission, disabled provider, null location и 10-секундного тайм-аута. Поддерживать coarse-only, одно активное обновление и очистку listener в lifecycle.
5. При отключении обеих категорий показать пустое состояние с прямым действием для повторного включения.

### Stage 4 — Доступность и поиск остановок (P2)

1. Централизовать в `Ui` минимальный touch target 48dp, доступные описания, selected/disabled/loading states, headings и скрытие декоративных Views. На API 30+ использовать `stateDescription`; на более ранних версиях включать состояние в описание.
2. Заменить clickable containers на семантические controls там, где это возможно; дать уникальные имена картам маршрутов и остановок. Добавить явную кнопку collapse/expand и Close как альтернативы swipe.
3. Заменить фиксированные высоты top/bottom bars на minHeight/wrap_content, вычислять content margins после layout и проверять длинные исходные названия при font scale 2.0.
4. Обновить `Ui.MUTED`, золотой и остальные проблемные пары до контраста 4,5:1/3:1; дублировать цвет текстом и формой. Проверить selected tabs и filters в обоих языках.
5. Добавить переключатель «Маршруты/Остановки» в каталог. Реализовать `StopSearch` по названию, коду и линии; открывать существующую панель прибытия из списка.
6. Перевести длинные route/stop lists на платформенный `ListView` с переиспользованием Views. Сохранить независимые запросы поиска и восстановление выбранного режима.
7. Проверить пять основных сценариев с TalkBack и Switch Access по `contracts/navigation-and-accessibility.md`.

### Stage 5 — Производительность и приёмка (P3)

1. Подготавливать типизированные route/stop search items при обновлении каталога, чтобы TextWatcher выполнял только фильтрацию по памяти.
2. Не перерисовывать GeoJSON, если snapshot, выбор, viewport и фильтры не изменили видимый кадр; сохранить ежесекундное обновление возраста и ETA.
3. Измерить SC-007 на API 24 и современном API, при необходимости оптимизировать только подтверждённые bottlenecks.
4. Выполнить все сценарии `quickstart.md`, регрессию `TransitTest`, RU/EN, offline, process recreation и accessibility. Добиться полного прохождения SC-001…SC-009 до завершения feature.

## Risk Controls

- **Противоречивые состояния**: одна sealed-модель вместо независимых флагов; contract tests для каждого перехода.
- **Повреждённый кэш**: кэш заменяется только после полного успешного parse; ошибки чтения отдельного ключа не мешают bundled data.
- **Поздние callbacks**: ключ + generation token, тесты смены остановки и расписания до завершения предыдущего запроса.
- **Регрессия прогнозов**: `TransitEngine`, дорожная геометрия и fixtures остаются неизменными, кроме необходимых новых тестовых variants.
- **Рост нагрузки на источники**: дедупликация, существующие gate/backoff и GSP-паузы обязательны для автоматических и ручных обновлений.
- **Доступность старых Android**: platform APIs с version guards; minSdk остаётся 24, проверка на API 24 обязательна.
- **Среда проверки**: JDK 17 настраивается до Stage 0; Java 8 на текущей машине не позволяет собрать проект и не считается проходным baseline.
