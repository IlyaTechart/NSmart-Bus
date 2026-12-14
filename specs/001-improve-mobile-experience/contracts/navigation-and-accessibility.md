# UI Contract: Navigation, restoration and accessibility

**Feature**: `specs/001-improve-mobile-experience/spec.md`
**Model**: [data-model.md](../data-model.md)

## Navigation surfaces

### Map

- Сохраняются существующие All buses / GPS only, route focus, bus card, stop dialog, zoom, reset и «Где я».
- Каждая icon-only кнопка имеет уникальное локализованное назначение: zoom in, zoom out, reset map, my location, close, refresh.
- Выбранные filters имеют selected state и текстовый признак; типы маркеров различаются текстом/формой в карточке и легенде.
- Status panel имеет видимую кнопку «Свернуть/Развернуть»; swipe остаётся дополнительным действием.
- Списки маршрутов и остановок доступны без взаимодействия с картой, включая состояние «карта недоступна».

### Catalog

- Переключатель «Маршруты/Остановки» имеет две выбранные вкладки с доступными состояниями.
- В режиме маршрутов поиск работает по номеру, району и варианту линии; в режиме остановок — по названию, коду и линии.
- Каждый list item имеет уникальное имя, включающее номер/название, и активируется как единый элемент.
- Выбор остановки открывает ту же панель прибытий, что и маркер на карте.
- Поисковый запрос и выбранный режим восстанавливаются после пересоздания.

### Timetable

- Urban/Suburban, day и line имеют доступные selected states и понятные имена.
- «Все линии», «Показать на карте» и Retry остаются доступными при 200% font scale.
- Ближайшее отправление различается текстом/weight, а не только цветом; прошедшие отправления не исчезают.

### Stop dialog and menu

- Dialog имеет локализованный pane title на API 28+ и доступные Refresh/Close.
- Swipe-to-dismiss имеет видимую Close-альтернативу.
- Меню использует стандартные buttons/switches; decorative grip, icons и spacer Views исключаются из accessibility traversal.
- При открытии dialog фокус переводится на заголовок или первое значимое действие; при закрытии возвращается инициатору.

## Accessibility acceptance contract

- Все actionable Views имеют `isClickable`/`isFocusable`, видимое или accessibility имя, роль и enabled/selected/busy state по ситуации.
- Каждая actionable область имеет размер не менее 48 × 48dp, включая icon-only controls и list items.
- Текстовые элементы не получают избыточные descriptions; декоративные элементы имеют `importantForAccessibility=no`.
- Порядок linear traversal совпадает с визуальным порядком и не зацикливается.
- Обычный текст имеет контраст ≥ 4,5:1; крупный текст и значимые графические элементы ≥ 3:1.
- При font scale 2.0 top/bottom bars растут по содержимому, content area не перекрывается, действия доступны через scroll при необходимости.
- Длинные названия переносятся; обрезание недопустимо для номера маршрута, остановки, ошибки и основного действия.
- TalkBack позволяет выполнить пять основных сценариев без explore-by-touch по карте.
- Switch Access позволяет активировать каждое действие, для которого ранее требовался swipe.

## Restoration contract

1. Сначала восстанавливаются defaults, затем validated preferences, затем saved instance values.
2. `screen`, `catalogMode`, `focus`, categories, `gpsOnly`, queries, `rv`, `dan`, `timetableBase` восстанавливаются после поворота и system-initiated process death.
3. `currentStopId` и `selectedBusId` восстанавливаются только из Bundle и разрешаются через актуальные repository data.
4. При явном Back пользователь закрывает выбор; это действие сохраняет новый контекст, а не воскрешает старый при следующем recreate.
5. Восстановление остановки запускает свежую загрузку и показывает Loading/Unavailable по факту; прежние прибытия не объявляются актуальными.
6. Неизвестная линия или остановка очищается без сброса языка, категорий и остального контекста.
7. Поздний callback предыдущего Activity или generation не изменяет новый UI.

## Location contract

- «Где я» используется только в foreground и требует только существующие coarse/fine permissions.
- При отсутствии permission пользователь получает краткое объяснение назначения перед системным запросом.
- Coarse-only считается успешным разрешением; fine не требуется.
- Отказ показывает `LOCATION_PERMISSION_DENIED` и не вызывает повторный request до следующего нажатия.
- Disabled provider, null и timeout 10 секунд имеют различимые локализованные сообщения.
- Одновременно существует не более одного location request; повторное нажатие во время ожидания показывает текущий busy state.
- Listener и timeout очищаются после результата, нового нажатия, `onPause` и `onDestroy`.
- Ошибка геолокации не меняет маршрут, filters, camera до получения координат и не блокирует остальное приложение.

## Back behavior

Приоритет остаётся существующим: закрыть stop dialog, закрыть bus card, вернуться от линии к списку расписаний, вернуться на карту, сбросить route focus, затем завершить Activity. Восстановленное состояние не изменяет этот порядок.
