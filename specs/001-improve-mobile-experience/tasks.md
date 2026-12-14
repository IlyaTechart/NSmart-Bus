---
description: "Tasks for Trecker NS reliability and mobile experience improvements"
---

# Tasks: Trecker NS — надёжность и удобство мобильного приложения

**Input**: Design documents from `specs/001-improve-mobile-experience/`

**Prerequisites**: `plan.md`, `spec.md`, `research.md`, `data-model.md`, `contracts/`, `quickstart.md`

**Tests**: Включены, поскольку `plan.md` и `quickstart.md` требуют автоматические regression/state/UI checks наряду с ручной приёмкой. Тесты каждой истории пишутся первыми и должны упасть до реализации.

**Organization**: Задачи сгруппированы по пользовательским историям. Все ссылки на ограничения полей ведут к канонической `data-model.md`.

## Phase 1: Setup (Shared Infrastructure)

**Purpose**: Воспроизводимая среда, исходные тесты и измерения до изменений.

- [X] T001 Настроить JDK 17 и Android SDK 34, проверить соответствие версий в `app/native/app/build.gradle` и запуск wrapper `app/native/gradlew.bat`
- [X] T002 Зафиксировать baseline `assembleDebug` и четырёх существующих instrumentation-тестов через `app/native/gradlew.bat` и `app/native/app/src/androidTest/java/rs/trecker/TransitTest.kt`
- [X] T003 Измерить исходные SC-007 на эталонных устройствах по сценарию 8 в `specs/001-improve-mobile-experience/quickstart.md`

---

## Phase 2: Foundational (Blocking Prerequisites)

**Purpose**: Общие состояния, ошибки и защита асинхронных операций для всех историй.

**CRITICAL**: До завершения Phase 2 нельзя начинать пользовательские истории.

- [X] T004 [P] Написать failing tests переходов ContentState, freshness и AppErrorKind в `app/native/app/src/androidTest/java/rs/trecker/ContentStateTest.kt`
- [X] T005 [P] Написать failing tests RequestToken, дедупликации и отбрасывания поздних callbacks в `app/native/app/src/androidTest/java/rs/trecker/MainActivityTest.kt`
- [X] T006 Создать модели ContentState, DataOrigin, DataFreshness, PositionKind и AppErrorKind в `app/native/app/src/main/java/rs/trecker/ContentState.kt` по `data-model.md`: `ContentState.Loading.previous`, `ContentState.Loading.startedAt`, `ContentState.Fresh.data`, `ContentState.Fresh.observedAt`, `ContentState.Fresh.source`, `ContentState.Empty.observedAt`, `ContentState.Empty.source`, `ContentState.Cached.data`, `ContentState.Cached.fetchedAt`, `ContentState.Cached.effectiveFrom`, `ContentState.Cached.isRefreshing`, `ContentState.Cached.refreshError`, `ContentState.Unavailable.error`, `ContentState.Unavailable.retryAllowed`, `ContentState.Unavailable.retryAfterMs`, `DataOrigin.NSMART/GSP/BUNDLED/PERSISTED_CACHE`, `DataFreshness.observedAt`, `DataFreshness.effectiveFrom`, `DataFreshness.origin`, `DataFreshness.positionKind`, `PositionKind.gps/est/sched`, `AppErrorKind.OFFLINE/RATE_LIMITED/SOURCE_UNAVAILABLE/INVALID_DATA/LOCATION_PERMISSION_DENIED/LOCATION_DISABLED/LOCATION_UNAVAILABLE/MAP_UNAVAILABLE`
- [X] T007 [P] Добавить RU/EN title, supporting text и action labels для всех AppErrorKind в `app/native/app/src/main/java/rs/trecker/I18n.kt` по `data-model.md` и `contracts/ui-content-states.md`
- [X] T008 [P] Реализовать RequestToken, репозиторную дедупликацию по ключу и generation guard для UI callbacks в `app/native/app/src/main/java/rs/trecker/TreckerRepository.kt` и `app/native/app/src/main/java/rs/trecker/MainActivity.kt` по `data-model.md`: `RequestToken.key`, `RequestToken.generation`, `RequestToken.submittedAt`

**Checkpoint**: ContentState и RequestToken протестированы; все истории могут начинаться.

---

## Phase 3: User Story 1 — Понятные и достоверные данные при любой связи (Priority: P1) — MVP

**Goal**: Пассажир отличает fresh/cached/empty/unavailable и получает сохранённое расписание при любой связи без технических ошибок.

**Independent Test**: Выполнить сценарии 1–3 из `quickstart.md`: offline-расписание, ошибка против пустого результата, malformed response и первый запуск offline.

### Tests for User Story 1

> Написать тесты первыми и убедиться в их падении до реализации.

- [X] T009 [P] [US1] Добавить failing tests кэша любого возраста, stale-while-revalidate и сохранения последнего корректного расписания в `app/native/app/src/androidTest/java/rs/trecker/ContentStateTest.kt`
- [X] T010 [P] [US1] Добавить failing tests различения error/empty, cached `dataAt` и поздних callbacks прибытий в `app/native/app/src/androidTest/java/rs/trecker/MainActivityTest.kt`
- [X] T011 [P] [US1] Создать минимальные malformed variants в `app/tools/fixtures/raw_nsmart_malformed.json` и `app/tools/fixtures/gsp_timetable_malformed.html`

### Implementation for User Story 1

- [X] T012 [US1] Реализовать TimetableKey, выбор последнего корректного кэша и stale-while-revalidate в `app/native/app/src/main/java/rs/trecker/TreckerRepository.kt` по `data-model.md`: `TimetableKey.rv`, `TimetableKey.dan`, `TimetableKey.force`, `SavedTimetable.key`, `SavedTimetable.rv`, `SavedTimetable.dan`, `SavedTimetable.vaziod`, `SavedTimetable.fetched`, `SavedTimetable.options`, `SavedTimetable.lines`
- [X] T013 [US1] Преобразовать результаты прибытий во Fresh/Empty/Cached/Unavailable, сохранить исходный `dataAt`, RequestGate и GSP-паузы в `app/native/app/src/main/java/rs/trecker/TreckerRepository.kt`
- [X] T014 [US1] Отобразить timetable ContentState, `fetched`, `vaziod`, refreshing, stale warning и дедуплированный Retry в `app/native/app/src/main/java/rs/trecker/MainActivity.kt` по `specs/001-improve-mobile-experience/contracts/ui-content-states.md`
- [X] T015 [US1] Завершать ошибочную ветку прибытий до empty rendering и показать локализованный Unavailable/Retry с freshness в `app/native/app/src/main/java/rs/trecker/MainActivity.kt`
- [X] T016 [US1] Обновить отображение GPS/estimated/schedule, возраста наблюдения и однократных accessibility announcements в `app/native/app/src/main/java/rs/trecker/MainActivity.kt` и `app/native/app/src/main/java/rs/trecker/I18n.kt`
- [X] T017 [US1] Выполнить сценарии 1–3 в `specs/001-improve-mobile-experience/quickstart.md` и связанные тесты в `app/native/app/src/androidTest/java/rs/trecker/ContentStateTest.kt` и `app/native/app/src/androidTest/java/rs/trecker/MainActivityTest.kt`

**Checkpoint**: US1 полностью работает и проверяется отдельно; MVP можно демонстрировать.

---

## Phase 4: User Story 2 — Основные задачи доступны каждому пассажиру (Priority: P2)

**Goal**: Пять основных сценариев доступны с экранным диктором, шрифтом 200%, достаточными touch targets и поиском остановки без карты.

**Independent Test**: Выполнить сценарии 5–6 из `quickstart.md` с TalkBack, Switch Access, font scale 200%, RU/EN и Accessibility Scanner.

### Tests for User Story 2

> Написать тесты первыми и убедиться в их падении до реализации.

- [X] T018 [P] [US2] Добавить failing tests поиска остановки по имени, коду, линии, сортировки и остановок без координат в `app/native/app/src/androidTest/java/rs/trecker/StopSearchTest.kt`
- [X] T019 [P] [US2] Добавить failing tests labels, roles, states, 48dp targets, gesture alternatives и font scale 200% в `app/native/app/src/androidTest/java/rs/trecker/MainActivityTest.kt`

### Implementation for User Story 2

- [X] T020 [P] [US2] Создать подготовку и фильтрацию StopSearchItem в `app/native/app/src/main/java/rs/trecker/StopSearch.kt` по `data-model.md`: `StopSearchItem.station`, `StopSearchItem.normalizedName`, `StopSearchItem.normalizedCode`, `StopSearchItem.normalizedLines`
- [X] T021 [P] [US2] Добавить RU/EN строки вкладок каталога, действий, состояний и gesture alternatives в `app/native/app/src/main/java/rs/trecker/I18n.kt`
- [X] T022 [P] [US2] Централизовать accessibility semantics, 48dp targets, stateDescription fallback и скрытие декоративных Views в `app/native/app/src/main/java/rs/trecker/Ui.kt` по `data-model.md`: `AccessibilitySemantics.label`, `AccessibilitySemantics.role`, `AccessibilitySemantics.state`, `AccessibilitySemantics.decorative`
- [X] T023 [US2] Применить семантические controls, уникальные labels, selected/busy states, pane titles, focus return и кнопки collapse/Close в `app/native/app/src/main/java/rs/trecker/MainActivity.kt`
- [X] T024 [US2] Заменить фиксированные высоты панелей на адаптивные размеры и поддержать длинный текст при font scale 200% в `app/native/app/src/main/java/rs/trecker/MainActivity.kt`
- [X] T025 [P] [US2] Исправить контраст MUTED/gold/graphics и добавить нецветовые индикаторы состояний в `app/native/app/src/main/java/rs/trecker/Ui.kt`
- [X] T026 [US2] Добавить режимы «Маршруты/Остановки», ListView adapters и открытие прибытия из списка остановок в `app/native/app/src/main/java/rs/trecker/MainActivity.kt`
- [ ] T027 [US2] Выполнить сценарии 5–6 в `specs/001-improve-mobile-experience/quickstart.md` и тесты в `app/native/app/src/androidTest/java/rs/trecker/StopSearchTest.kt` и `app/native/app/src/androidTest/java/rs/trecker/MainActivityTest.kt`

**Checkpoint**: US2 независимо проверена с assistive technologies и увеличенным шрифтом.

---

## Phase 5: User Story 3 — Продолжение работы после прерывания (Priority: P2)

**Goal**: Восстанавливать контекст после configuration/process recreation, безопасно разрешать динамические ID и обрабатывать геолокацию.

**Independent Test**: Выполнить сценарии 4 и 7 из `quickstart.md`: rotation, process death, устаревшие ID, permission denial, coarse-only, disabled provider и timeout.

### Tests for User Story 3

> Написать тесты первыми и убедиться в их падении до реализации.

- [X] T028 [P] [US3] Добавить failing tests defaults, validation, Bundle/preferences round-trip и запрета крупных динамических объектов в `app/native/app/src/androidTest/java/rs/trecker/SessionStateTest.kt`
- [X] T029 [P] [US3] Добавить failing tests восстановления stop/bus ID, coarse-only, denied/disabled/null/timeout и очистки location listener в `app/native/app/src/androidTest/java/rs/trecker/MainActivityTest.kt`

### Implementation for User Story 3

- [X] T030 [US3] Создать SessionState с defaults, validation и сериализацией в `app/native/app/src/main/java/rs/trecker/SessionState.kt` по `data-model.md`: `SessionState.screen`, `SessionState.catalogMode`, `SessionState.focus`, `SessionState.city`, `SessionState.suburban`, `SessionState.gpsOnly`, `SessionState.routeQuery`, `SessionState.stopQuery`, `SessionState.routeRv`, `SessionState.routeDan`, `SessionState.timetableBase`, `SessionState.currentStopId`, `SessionState.selectedBusId`
- [X] T031 [P] [US3] Добавить RU/EN сообщения permission rationale, denied, disabled, unavailable и busy location states в `app/native/app/src/main/java/rs/trecker/I18n.kt`
- [X] T032 [P] [US3] Интегрировать SessionState с инициализацией, `onSaveInstanceState`, preferences и Back behavior в `app/native/app/src/main/java/rs/trecker/MainActivity.kt`
- [X] T033 [US3] Восстанавливать остановку и автобус только по ID через актуальные repository data, очищая неизвестные ID в `app/native/app/src/main/java/rs/trecker/MainActivity.kt`
- [X] T034 [US3] Реализовать coarse-only, permission denial, disabled provider, null/10s timeout, один активный request и lifecycle cleanup в `app/native/app/src/main/java/rs/trecker/MainActivity.kt`
- [X] T035 [US3] Добавить empty state при отключённых категориях с действием «Показать все линии» в `app/native/app/src/main/java/rs/trecker/MainActivity.kt`
- [X] T036 [US3] Выполнить сценарии 4 и 7 в `specs/001-improve-mobile-experience/quickstart.md` и тесты в `app/native/app/src/androidTest/java/rs/trecker/SessionStateTest.kt` и `app/native/app/src/androidTest/java/rs/trecker/MainActivityTest.kt`

**Checkpoint**: US3 независимо проверена после configuration/process recreation и всех location outcomes.

---

## Phase 6: User Story 4 — Быстрый и предсказуемый интерфейс (Priority: P3)

**Goal**: Достичь целей поиска, cached timetable и холодного запуска без дублирования операций и регрессий свежести.

**Independent Test**: Выполнить сценарий 8 из `quickstart.md` на API 24 и современном API, зафиксировав p95 и холодные запуски.

### Tests for User Story 4

> Написать тесты первыми и убедиться в их падении до измеряемой оптимизации.

- [X] T037 [P] [US4] Добавить latency tests для 20 поисковых запросов и проверки пропуска неизменённого map frame в `app/native/app/src/androidTest/java/rs/trecker/MainActivityTest.kt`
- [X] T038 [P] [US4] Добавить latency tests для 20 открытий cached timetable и сохранения freshness в `app/native/app/src/androidTest/java/rs/trecker/ContentStateTest.kt`

### Implementation for User Story 4

- [X] T039 [P] [US4] Подготавливать типизированные route search items при обновлении каталога и выполнять TextWatcher-фильтрацию только в памяти в `app/native/app/src/main/java/rs/trecker/MainActivity.kt`
- [X] T040 [P] [US4] Индексировать выбор и чтение cached timetable без повторного сканирования неизменных preference keys в `app/native/app/src/main/java/rs/trecker/TreckerRepository.kt`
- [X] T041 [US4] Пропускать неизменённые GeoJSON frames и переиспользовать сгруппированные timetable rows без остановки ETA/age updates в `app/native/app/src/main/java/rs/trecker/MainActivity.kt`
- [X] T042 [US4] Выполнить сценарий 8 в `specs/001-improve-mobile-experience/quickstart.md`, зафиксировать p95 и cold-start результаты для `app/native/app/src/androidTest/java/rs/trecker/MainActivityTest.kt` и `app/native/app/src/androidTest/java/rs/trecker/ContentStateTest.kt`

**Checkpoint**: US4 подтверждает SC-007 на двух API levels без изменения request limits.

---

## Phase 7: Polish & Cross-Cutting Concerns

**Purpose**: Полная регрессия, документация и финальная приёмка всех историй.

- [X] T043 Выполнить clean assembleDebug, lintDebug и connectedDebugAndroidTest через `app/native/gradlew.bat` для всех тестов в `app/native/app/src/androidTest/java/rs/trecker/`
- [ ] T044 Выполнить сценарии 1–9 и completion gate в `specs/001-improve-mobile-experience/quickstart.md`, проверив SC-001…SC-009 из `specs/001-improve-mobile-experience/spec.md`
- [X] T045 [P] Обновить описание offline-расписаний, поиска остановок, accessibility и команд проверки в `README.md`
- [X] T046 Проверить отсутствие raw errors и устаревших комментариев в `app/native/app/src/main/java/rs/trecker/MainActivity.kt`, `app/native/app/src/main/java/rs/trecker/TreckerRepository.kt` и `app/native/app/src/main/java/rs/trecker/I18n.kt`

---

## Dependencies & Execution Order

### Phase Dependencies

- **Phase 1 Setup**: Начинается немедленно; T001 блокирует достоверную сборку и тесты.
- **Phase 2 Foundational**: Зависит от Phase 1 и блокирует все пользовательские истории.
- **Phase 3 US1**: Зависит только от Phase 2; образует MVP.
- **Phase 4 US2**: Функционально независима после Phase 2; использует общие ContentState и errors.
- **Phase 5 US3**: Функционально независима после Phase 2; при наличии US2 дополнительно сохраняет catalog mode/query.
- **Phase 6 US4**: Зависит от cached timetable US1 и каталога US2; базовые performance tests могут начинаться после их checkpoints.
- **Phase 7 Polish**: Зависит от завершения всех включённых в delivery историй.

### Dependency Graph

```text
Setup → Foundational → US1 (MVP) ─────────────┐
                      ├→ US2 ──────────────────┤
                      └→ US3 ──────────────────┤
                              US1 + US2 → US4 ─┤
                                               └→ Polish
```

### Within Each Story

1. Failing tests до реализации.
2. Модели и repository до UI.
3. Общие UI helpers до экранной интеграции.
4. Story-specific quickstart и tests до checkpoint.
5. Следующий приоритет начинается после проверки предыдущего checkpoint в последовательной стратегии.

## Parallel Execution Examples

### User Story 1

```text
Сначала параллельно: T009 (cache tests), T010 (arrival tests), T011 (malformed fixtures).
Во время T012–T016: T011 остаётся независимой задачей fixtures, если ещё не завершена.
```

### User Story 2

```text
Сначала параллельно: T018 (search tests), T019 (accessibility tests).
После них параллельно: T020 (StopSearch), T021 (I18n), T022 (Ui semantics).
После T022: T025 (Ui contrast) параллельно с T023–T024 (MainActivity).
```

### User Story 3

```text
Сначала параллельно: T028 (SessionState tests), T029 (Activity restore/location tests).
После T030: T031 (location strings) параллельно с T032 (SessionState integration).
```

### User Story 4

```text
Сначала параллельно: T037 (search/frame benchmarks), T038 (timetable benchmarks).
После tests: T039 (MainActivity search) параллельно с T040 (repository cache indexing).
```

### Cross-Story Coordination

- Истории функционально независимы, но `MainActivity.kt` является общим файлом. При параллельной работе назначать одному исполнителю интеграцию MainActivity, а остальным отдельные модели, repository, fixtures и тесты.
- Последовательная стратегия P1 → P2 → P3 → P4 исключает file conflicts и предпочтительна для одного исполнителя.

## Implementation Strategy

### MVP First (User Story 1 Only)

1. Завершить Setup и Foundational.
2. Завершить US1 и сценарии 1–3.
3. Остановиться и независимо проверить offline-расписания, ошибки/empty и request limits.
4. Продемонстрировать MVP до начала accessibility и performance работ.

### Incremental Delivery

1. Setup + Foundational → общая безопасная инфраструктура.
2. US1 → достоверный MVP.
3. US2 → доступный интерфейс и остановки без карты.
4. US3 → непрерывность контекста и надёжная геолокация.
5. US4 → подтверждённые performance goals.
6. Polish → полная приёмка SC-001…SC-009.

## Notes

- `[P]` означает разные файлы и отсутствие зависимости от незавершённых задач в указанной parallel group.
- `[US1]`…`[US4]` связывают задачи с пользовательскими историями из `spec.md`.
- Не добавлять runtime-зависимости, permissions или изменения алгоритмов TransitEngine.
- Не ослаблять RequestGate/backoff ради ручного Retry или производительности.
- Любая недоступная device/manual проверка фиксируется отдельно и не считается пройденной.

## Validation Status

- T001–T026 и T028–T043, T045–T046 выполнены и отмечены `[X]`.
- Clean `assembleDebug`, `lintDebug` и все 33 instrumentation-теста проходят на Android 14 / API 34.
- Performance на API 34: поиск p95 = 3 мс, cached timetable p95 = 4 мс, холодный запуск 0,84–1,05 с.
- T027: TalkBack, доступный поиск остановок и шрифт 200% проверены. Switch Access отсутствует в образе эмулятора, поэтому задача остаётся открытой.
- T044: API 24 system image отсутствует, а SC-008 требует отдельного исследования минимум с 10 участниками. Задача остаётся открытой до этих внешних проверок.
