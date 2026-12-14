# Data Model: Trecker NS improvements

**Feature**: `specs/001-improve-mobile-experience/spec.md`
**Date**: 2026-12-11

## ContentState<T>

Единое состояние любой пользовательской загрузки. В одном экземпляре допускается только один основной variant.

| Variant | Fields | Meaning | Allowed user message |
|---|---|---|---|
| `Loading` | `previous: T?`, `startedAt: Long` | Первичная загрузка или refresh | «Загрузка» или «Обновление»; не «нет рейсов» |
| `Fresh` | `data: T`, `observedAt: Long`, `source: DataOrigin` | Успешный достаточно свежий результат | Время обновления и тип данных |
| `Empty` | `observedAt: Long`, `source: DataOrigin` | Успешный результат без элементов | «Нет рейсов» только при применимости к успешному ответу |
| `Cached` | `data: T`, `fetchedAt: Long`, `effectiveFrom: String?`, `isRefreshing: Boolean`, `refreshError: AppErrorKind?` | Последний корректный сохранённый результат | Дата загрузки, срок действия, stale/offline warning |
| `Unavailable` | `error: AppErrorKind`, `retryAllowed: Boolean`, `retryAfterMs: Long?` | Нет пригодного результата для показа | Локализованная причина и Retry; никакого empty state |

### Validation rules

- `observedAt`, `fetchedAt`, `startedAt` — epoch milliseconds больше нуля.
- `Cached` создаётся только после успешного разбора полного содержимого.
- `Cached.data` не заменяется malformed или partial response.
- `Empty` не имеет `AppErrorKind` и не создаётся из `StopResult.error`.
- `Unavailable` не содержит пользовательский raw exception text.
- `Cached` допустим независимо от возраста; возраст влияет на предупреждение, а не на доступность.
- `Fresh` для GPS означает возраст не более 40 секунд; затем существующая модель переводит позицию в `est`. Расписание не становится `Fresh` только из-за чтения кэша.

### State transitions

```text
Loading(previous=null) ──success/data──> Fresh
Loading(previous=null) ──success/empty─> Empty
Loading(previous=null) ──failure───────> Unavailable
Loading(previous=cache) ─immediate─────> Cached(isRefreshing=true)
Cached(isRefreshing=true) ──success────> Fresh
Cached(isRefreshing=true) ──failure────> Cached(isRefreshing=false, refreshError=kind)
Fresh / Empty / Cached / Unavailable ──user retry──> Loading или Cached(isRefreshing=true)
```

Повторный запрос с тем же ключом во время активной загрузки присоединяется к ней и не меняет generation.

## DataOrigin и DataFreshness

- **DataOrigin**: `NSMART`, `GSP`, `BUNDLED`, `PERSISTED_CACHE`.
- **DataFreshness**: `observedAt`, `effectiveFrom?`, `origin`, `positionKind?`.
- **PositionKind**: существующие `gps`, `est`, `sched`; новые алгоритмы не добавляются.
- UI показывает относительный возраст для GPS/прибытий и дату загрузки плюс `vaziod` для расписаний.

## AppErrorKind

Допустимые значения:

- `OFFLINE` — нет соединения или сетевой сбой без HTTP-статуса.
- `RATE_LIMITED` — HTTP 403/429 или активный backoff.
- `SOURCE_UNAVAILABLE` — другой HTTP-статус или timeout.
- `INVALID_DATA` — malformed/partial response или повреждённый кэш.
- `LOCATION_PERMISSION_DENIED` — пользователь не выдал доступ.
- `LOCATION_DISABLED` — нет включённого provider.
- `LOCATION_UNAVAILABLE` — null или 10-секундный timeout.
- `MAP_UNAVAILABLE` — карта не загрузилась, доступен Retry.

Каждый kind имеет RU/EN title, supporting text и action label в `I18n`. Исходное исключение не входит в публичную модель UI.

## TimetableKey и SavedTimetable

**TimetableKey**: `rv: String`, `dan: String`.

- `rv` — только `rvg` или `rvp`.
- `dan` — только `R`, `S`, `N`, `P`.
- Для refresh дополнительно используется `force: Boolean`, но он не создаёт параллельную копию того же активного ключа.

**SavedTimetable** продолжает использовать существующий JSON:

- `key`, `rv`, `dan`, `vaziod`, `fetched`, `options`, `lines`.
- Preference key: `tt2|<vaziod>|<rv>|<dan>`.
- Последняя корректная запись выбирается по существующему правилу даты; чтение и разбор изолированы per key.
- `fetched` и `vaziod` обязательны для отображения свежести; отсутствие даты показывается как «дата обновления неизвестна», без выдумывания актуальности.

## RequestToken

- `key: String` — стабильный ключ запроса, например `timetable:rvg:R` или `stop:6712`.
- `generation: Long` — монотонно возрастающий номер в пределах Activity.
- `submittedAt: Long` — диагностическое время начала.

Callback применяется только если `key` и `generation` совпадают с последним выданным token для текущего UI-потребителя. Одинаковые сетевые запросы могут иметь несколько UI-подписчиков, но одну репозиторную операцию.

## SessionState

| Field | Type/default | Persistence | Restoration rule |
|---|---|---|---|
| `screen` | `map` | Bundle + preferences | Только `map`, `routes`, `timetable` |
| `catalogMode` | `routes` | Bundle + preferences | `routes` или `stops` |
| `focus` | `String? = null` | Bundle + preferences | Сохранить, если линия ещё существует |
| `city` | `true` | Preferences | Текущая настройка |
| `suburban` | `true` | Preferences | Текущая настройка |
| `gpsOnly` | `false` | Bundle + preferences | Применить к новому snapshot |
| `routeQuery` | `""` | Bundle + preferences | Восстановить текст и фильтр |
| `stopQuery` | `""` | Bundle + preferences | Восстановить текст и фильтр |
| `routeRv` | `rvg` | Bundle + preferences | Только `rvg`/`rvp` |
| `routeDan` | current day type | Bundle + preferences | Только `R`/`S`/`N`/`P` |
| `timetableBase` | `String? = null` | Bundle + preferences | Очистить, если линии нет в таблице |
| `currentStopId` | `String? = null` | Bundle | Открыть по Station ID и заново загрузить |
| `selectedBusId` | `String? = null` | Bundle | Восстановить только из актуального snapshot |

- Bundle содержит только primitive values и короткие строки; полные `BusItem`, `Station`, JSON tables и coordinates запрещены.
- Preferences не хранят выбранный автобус и открытую остановку как постоянные динамические данные.
- При невозможности разрешить ID элемент очищается, остальной контекст сохраняется.
- Язык и `panelCollapsed` продолжают использовать существующие preferences.

## StopSearchItem

- `station: Station` — существующая модель остановки.
- `normalizedName`, `normalizedCode`, `normalizedLines` — заранее подготовленные строки для фильтрации.
- Поиск case-insensitive по подстроке названия, коду или любой линии.
- Пустой запрос возвращает все остановки с валидным ID, отсортированные по имени затем коду.
- Остановки без координат доступны в списке, потому что прибытия не зависят от отображения на карте.

## AccessibilitySemantics

- `label: String` — уникальное локализованное назначение.
- `role: BUTTON | SWITCH | TAB | SEARCH | LIST_ITEM | DIALOG`.
- `state: SELECTED | UNSELECTED | ENABLED | DISABLED | BUSY | EXPANDED | COLLAPSED`.
- `decorative: Boolean` — декоративные элементы исключаются из accessibility-дерева.
- Минимальная clickable/focusable область — 48 × 48dp.
- Цвет не является единственным носителем состояния.

## Relationships

```text
SessionState ──selects──> TimetableKey ──loads──> ContentState<SavedTimetable>
SessionState ──selects──> Station ──loads──> ContentState<List<Arrival>>
SessionState ──selects──> BusItem ID ──resolves through──> актуальный snapshot
StopSearchItem ──references──> Station
RequestToken ──guards──> ContentState<T> delivery
AppErrorKind ──localizes through──> I18n
AccessibilitySemantics ──describes──> каждый интерактивный View
```
