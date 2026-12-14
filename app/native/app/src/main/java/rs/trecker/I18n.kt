package rs.trecker

object I18n {
    @Volatile var english = false

    fun t(russian: String, english: String): String = if (this.english) english else russian

    fun kind(kind: String): String =
        when (kind) {
            "gps" -> t("GPS (точно)", "GPS (accurate)")
            "est" -> t("Расчёт по последнему GPS", "Estimated from last GPS")
            else -> t("По расписанию (без GPS)", "Timetable-based (no GPS)")
        }

    fun age(seconds: Long?): String {
        if (seconds == null) return "—"
        if (seconds < 60) return if (english) "$seconds s ago" else "$seconds с назад"
        val minutes = seconds / 60
        val rest = seconds % 60
        return if (english) "$minutes min $rest s ago" else "$minutes мин $rest с назад"
    }

    data class ErrorText(val title: String, val message: String, val action: String)

    fun error(kind: AppErrorKind): ErrorText =
        when (kind) {
            AppErrorKind.OFFLINE ->
                ErrorText(
                    t("Нет соединения", "No connection"),
                    t("Проверьте подключение к сети и повторите попытку.", "Check your connection and try again."),
                    t("Повторить", "Retry"),
                )
            AppErrorKind.RATE_LIMITED ->
                ErrorText(
                    t("Обновление приостановлено", "Updates paused"),
                    t("Слишком много запросов. Повторите после паузы.", "Too many requests. Try again after the pause."),
                    t("Повторить позже", "Retry later"),
                )
            AppErrorKind.SOURCE_UNAVAILABLE ->
                ErrorText(
                    t("Источник недоступен", "Source unavailable"),
                    t("Не удалось получить данные. Попробуйте ещё раз.", "Data could not be loaded. Try again."),
                    t("Повторить", "Retry"),
                )
            AppErrorKind.INVALID_DATA ->
                ErrorText(
                    t("Данные не прочитаны", "Unreadable data"),
                    t("Источник вернул неполный или непонятный ответ.", "The source returned an incomplete or unreadable response."),
                    t("Повторить", "Retry"),
                )
            AppErrorKind.LOCATION_PERMISSION_DENIED ->
                ErrorText(
                    t("Нет доступа к геолокации", "Location access denied"),
                    t("Разрешите доступ при следующем запросе или продолжите использовать карту.", "Allow access next time or continue using the map."),
                    t("Понятно", "OK"),
                )
            AppErrorKind.LOCATION_DISABLED ->
                ErrorText(
                    t("Геолокация выключена", "Location is off"),
                    t("Включите геолокацию на устройстве и повторите.", "Turn on device location and try again."),
                    t("Повторить", "Retry"),
                )
            AppErrorKind.LOCATION_UNAVAILABLE ->
                ErrorText(
                    t("Местоположение не найдено", "Location unavailable"),
                    t("Не удалось определить местоположение за 10 секунд.", "Your location could not be determined within 10 seconds."),
                    t("Повторить", "Retry"),
                )
            AppErrorKind.MAP_UNAVAILABLE ->
                ErrorText(
                    t("Карта недоступна", "Map unavailable"),
                    t("Повторите загрузку или откройте список маршрутов и остановок.", "Retry or open the route and stop lists."),
                    t("Повторить", "Retry"),
                )
        }

    fun routesTab(): String = t("Маршруты", "Routes")

    fun stopsTab(): String = t("Остановки", "Stops")

    fun stopSearchHint(): String = t("Остановка или линия", "Stop or line")

    fun expandPanel(): String = t("Развернуть панель статуса", "Expand status panel")

    fun collapsePanel(): String = t("Свернуть панель статуса", "Collapse status panel")

    fun showAllLines(): String = t("Показать все линии", "Show all lines")

    fun locationRationaleTitle(): String = t("Доступ к геолокации", "Location access")

    fun locationRationaleMessage(): String =
        t(
            "Разрешение нужно только для кнопки «Где я». Местоположение используется один раз, пока приложение открыто.",
            "Permission is used only by “Where am I”. Your location is requested once while the app is open.",
        )

    fun locationBusy(): String =
        t("Определяем местоположение…", "Finding your location…")

    fun continueAction(): String = t("Продолжить", "Continue")

    fun cancelAction(): String = t("Отмена", "Cancel")

    fun loading(refreshing: Boolean = false): String =
        if (refreshing) t("Обновление…", "Updating…") else t("Загрузка…", "Loading…")

    fun retry(): String = t("Повторить", "Retry")
}
