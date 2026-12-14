package rs.trecker

import android.Manifest
import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.location.LocationManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Space
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point

class MainActivity : Activity() {
    private lateinit var repo: TreckerRepository
    private lateinit var root: FrameLayout
    private lateinit var mapView: MapView
    private lateinit var mapScreen: FrameLayout
    private lateinit var routesScreen: View
    private lateinit var timetableScreen: View
    private lateinit var titleView: TextView
    private lateinit var connectionView: TextView
    private lateinit var statusTitle: TextView
    private lateinit var statusDetails: TextView
    private lateinit var focusView: TextView
    private lateinit var infoCard: LinearLayout
    private lateinit var handler: Handler
    private var map: MapLibreMap? = null
    private var style: Style? = null
    private var raster = false
    private lateinit var mapRetry: Button
    private val mapTimeout = Runnable { mapUnavailable() }

    private fun mapUnavailable() {
        if (isDestroyed || isFinishing) return
        if (raster) mapRetry.visibility = View.VISIBLE else loadMap(true)
    }

    private fun loadMap(useRaster: Boolean) {
        val nativeMap = map ?: return
        handler.removeCallbacks(mapTimeout)
        raster = useRaster
        val json =
            if (useRaster)
                """{"version":8,"sources":{"osm":{"type":"raster","tiles":["https://tile.openstreetmap.org/{z}/{x}/{y}.png"],"tileSize":256,"attribution":"© OpenStreetMap contributors"}},"layers":[{"id":"osm","type":"raster","source":"osm"}]}"""
            else assets.open("map-style.json").bufferedReader().use { it.readText() }
        style = null
        frameRenderGuard.reset()
        busesSource = null
        stopsSource = null
        routeSource = null
        locationSource = null
        iconKeys.clear()
        mapRetry.visibility = View.GONE
        nativeMap.setStyle(Style.Builder().fromJson(json)) { loaded ->
            if (isDestroyed || useRaster != raster) return@setStyle
            style = loaded
            setupMapLayers(loaded)
            refreshMap()
        }
        handler.postDelayed(mapTimeout, 25000)
    }

    private var busesSource: GeoJsonSource? = null
    private var stopsSource: GeoJsonSource? = null
    private var routeSource: GeoJsonSource? = null
    private var locationSource: GeoJsonSource? = null
    private var groups = emptyMap<String, List<BusItem>>()
    private var expanded: String? = null
    private val iconKeys = mutableSetOf<String>()
    private var selected: BusItem? = null
    private var selectedPosition: BusItem? = null
    private val prefs by lazy { getSharedPreferences("trecker_native", MODE_PRIVATE) }
    private val metrics = mutableListOf<TextView>()
    private lateinit var chooseLine: Button
    private lateinit var eyebrow: TextView
    private lateinit var badge: TextView
    private val tabs = mutableMapOf<String, TextView>()
    private val filterButtons = mutableListOf<Button>()
    private lateinit var statusToggle: Button
    private val tabLabels = mutableMapOf<String, String>()
    private var contentTop = 0
    private var contentBottom = 0
    private var catalogMode = "routes"
    private var routeQuery = ""
    private var stopQuery = ""
    private var stopSearchItems = emptyList<StopSearchItem>()
    private var routeSearchItems = emptyList<RouteSearchItem>()
    private val frameRenderGuard = FrameRenderGuard()
    private var renderedTimetableKey = ""

    private fun dp(n: Int) = Ui.dp(this, n.toFloat())

    private fun label(ru: String, en: String) = I18n.t(ru, en)

    private fun pill(color: Int, radius: Int) = Ui.rounded(color, radius.toFloat(), this)

    private fun padded(view: View, x: Int, y: Int) = view.setPadding(dp(x), dp(y), dp(x), dp(y))

    private var gpsOnly = false
    private var screen = "map"
    private var routeRv = "rvg"
    private var routeDan = "R"
    private var timetableBase: String? = null
    private var timetableTable: JSONObject? = null
    private var lineItems: JSONArray = JSONArray()
    private var stopDialog: Dialog? = null
    private var currentStop: String? = null
    private var stopOpener: View? = null
    private var stopBody: LinearLayout? = null
    private var stopDue = 0L
    private val stopRequests = RequestGuard()
    private val timetableRequests = RequestGuard()
    private var pendingStopRestore: String? = null
    private var pendingBusRestore: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.rgb(250, 251, 248)
        window.decorView.systemUiVisibility =
            View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        MapLibre.getInstance(this)
        handler = Handler(Looper.getMainLooper())
        repo = TreckerRepository(this)
        routeDan = repo.currentDayType()
        val restored =
            savedInstanceState?.let { SessionState.fromBundle(it, routeDan) }
                ?: SessionState.fromPreferences(prefs, routeDan)
        screen = restored.screen
        catalogMode = restored.catalogMode
        gpsOnly = restored.gpsOnly
        routeQuery = restored.routeQuery
        stopQuery = restored.stopQuery
        routeRv = restored.routeRv
        routeDan = restored.routeDan
        timetableBase = restored.timetableBase
        pendingStopRestore = restored.currentStopId
        pendingBusRestore = restored.selectedBusId
        repo.setCategories(restored.city, restored.suburban)
        repo.setFocus(restored.focus)
        repo.onUpdate = { refreshMap() }
        buildUi(savedInstanceState)
        showScreen(restored.screen)
    }

    private fun buildUi(savedState: Bundle?) {
        root = FrameLayout(this)
        root.setBackgroundColor(Ui.BG)
        contentTop = dp(70)
        contentBottom = dp(68)
        val top =
            Ui.row(this).apply {
                setPadding(
                    Ui.dp(this@MainActivity, 10f),
                    Ui.dp(this@MainActivity, 12f),
                    Ui.dp(this@MainActivity, 16f),
                    Ui.dp(this@MainActivity, 10f),
                )
                setBackgroundColor(Color.rgb(250, 251, 248))
                elevation = Ui.dp(this@MainActivity, 2f).toFloat()
                addView(
                    Button(this@MainActivity).apply {
                        text = "☰"
                        textSize = 23f
                        setTextColor(Ui.GREEN)
                        background = null
                        setOnClickListener { showMenu() }
                        contentDescription = label("Меню", "Menu")
                        background =
                            Ui.rounded(
                                0xfffafbf8.toInt(),
                                15f,
                                this@MainActivity,
                                0xffe4eae1.toInt(),
                            )
                        layoutParams =
                            LinearLayout.LayoutParams(
                                Ui.dp(this@MainActivity, 48f),
                                Ui.dp(this@MainActivity, 44f),
                            )
                    }
                )
                addView(
                    Ui.column(this@MainActivity).apply {
                        addView(
                            Ui.text(this@MainActivity, "TRECKER / NOVI SAD", 9f, Ui.MUTED, true)
                        )
                        titleView =
                            Ui.text(
                                this@MainActivity,
                                I18n.t("Город в движении", "City in motion"),
                                20f,
                                Ui.TEXT,
                                true,
                            )
                        addView(titleView)
                        layoutParams =
                            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    }
                )
                connectionView =
                    Ui.text(this@MainActivity, I18n.t("Подключение", "Connecting"), 10f, Ui.MUTED)
                        .apply {
                            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
                        }
                addView(connectionView)
            }
        top.minimumHeight = dp(70)
        top.addOnLayoutChangeListener { _, _, _, _, bottom, _, _, _, _ ->
            contentTop = bottom
            updateContentMargins()
        }
        root.addView(
            top,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP,
            ),
        )

        mapScreen = FrameLayout(this)
        mapView = MapView(this)
        mapView.onCreate(savedState)
        mapScreen.addView(
            mapView,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            ),
        )
        buildMapOverlays()
        mapRetry =
            Ui.button(
                    this,
                    label("Не удалось загрузить карту · Повторить", "Map unavailable · Retry"),
                ) {
                    loadMap(false)
                }
                .apply { visibility = View.GONE }
        mapScreen.addView(mapRetry, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        mapView.addOnDidFailLoadingMapListener { handler.post { mapUnavailable() } }
        mapView.addOnDidFinishRenderingMapListener { fully ->
            if (fully && style != null) {
                handler.removeCallbacks(mapTimeout)
                mapRetry.visibility = View.GONE
            }
        }
        root.addView(mapScreen, contentParams())
        routesScreen = buildRoutesScreen()
        setCatalogMode(catalogMode)
        root.addView(routesScreen, contentParams())
        routesScreen.visibility = View.GONE
        timetableScreen = FrameLayout(this)
        root.addView(timetableScreen, contentParams())
        timetableScreen.visibility = View.GONE
        buildBottomNavigation()
        setContentView(root)
        mapView.getMapAsync { loaded ->
            map = loaded
            loaded.uiSettings.setAttributionMargins(0, 0, Ui.dp(this, 8f), Ui.dp(this, 8f))
            loaded.uiSettings.isRotateGesturesEnabled = false
            loaded.uiSettings.isTiltGesturesEnabled = false
            loaded.setMinZoomPreference(8.0)
            loaded.setMaxZoomPreference(18.0)
            if (savedState == null)
                loaded.cameraPosition =
                    CameraPosition.Builder().target(LatLng(45.2517, 19.8533)).zoom(13.0).build()
            loadMap(false)
            loaded.addOnMapClickListener { latLng -> handleMapClick(latLng) }
            loaded.addOnCameraIdleListener {
                expanded = null
                updateViewport()
                refreshMap()
            }
        }
    }

    private fun contentParams(): FrameLayout.LayoutParams =
        FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            )
            .apply {
                topMargin = contentTop
                bottomMargin = contentBottom
            }

    private fun updateContentMargins() {
        for (screenView in listOf(mapScreen, routesScreen, timetableScreen)) {
            val params = screenView.layoutParams as? FrameLayout.LayoutParams ?: continue
            params.topMargin = contentTop
            params.bottomMargin = contentBottom
            screenView.layoutParams = params
        }
    }

    private fun buildBottomNavigation() {
        val nav =
            Ui.row(this).apply {
                setBackgroundColor(Color.rgb(250, 251, 248))
                padded(this, 20, 4)
            }
        val names =
            listOf(
                "map" to label("Карта", "Map"),
                "routes" to label("Маршруты", "Routes"),
                "timetable" to label("Расписание", "Timetable"),
            )
        val icons = listOf(R.drawable.ic_map, R.drawable.ic_bus, R.drawable.ic_time)
        names.forEachIndexed { index, (target, name) ->
            val item =
                Ui.column(this).apply {
                    gravity = Gravity.CENTER
                    tag = "tab-$target"
                    setOnClickListener { showScreen(target) }
                    Ui.accessibility(this, name, AccessibilityState.UNSELECTED, AccessibilityRole.TAB)
                    tabLabels[target] = name
                }
            val icon =
                TextView(this).apply {
                    gravity = Gravity.CENTER
                    Ui.decorative(this)
                    val drawable = getDrawable(icons[index])!!
                    drawable.setBounds(0, 0, dp(21), dp(21))
                    setCompoundDrawables(null, drawable, null, null)
                    setPadding(0, dp(5), 0, 0)
                }
            tabs[target] = icon
            item.addView(icon, dp(58), dp(32))
            item.addView(
                Ui.text(this, name, 10f, Ui.GREEN, true).apply { gravity = Gravity.CENTER }
            )
            nav.addView(item, LinearLayout.LayoutParams(0, -1, 1f))
        }
        tabs["map"]?.background = pill(0xffe9f0df.toInt(), 12)
        nav.minimumHeight = dp(68)
        nav.addOnLayoutChangeListener { _, _, top, _, bottom, _, _, _, _ ->
            contentBottom = bottom - top
            updateContentMargins()
        }
        root.addView(
            nav,
            FrameLayout.LayoutParams(-1, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM),
        )
    }

    private fun buildMapOverlays() {
        val filters =
            Ui.row(this).apply {
                setPadding(
                    Ui.dp(this@MainActivity, 14f),
                    Ui.dp(this@MainActivity, 10f),
                    Ui.dp(this@MainActivity, 14f),
                    0,
                )
                addView(
                    Ui.button(this@MainActivity, I18n.t("▣ Все автобусы", "▣ All buses")) {
                            gpsOnly = false
                            refreshMap()
                        }
                        .also(filterButtons::add)
                )
                addView(
                    Space(this@MainActivity).apply {
                        layoutParams = LinearLayout.LayoutParams(Ui.dp(this@MainActivity, 8f), 1)
                    }
                )
                addView(
                    Ui.button(this@MainActivity, I18n.t("● Только GPS", "● GPS only")) {
                            gpsOnly = true
                            refreshMap()
                        }
                        .also(filterButtons::add)
                )
                addView(
                    Space(this@MainActivity).apply {
                        layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
                    }
                )
                addView(
                    Ui.button(this@MainActivity, "⛶") {
                            map?.cameraPosition =
                                CameraPosition.Builder()
                                    .target(LatLng(45.2517, 19.8533))
                                    .zoom(13.0)
                                    .build()
                        }
                        .apply {
                            tag = "map-reset"
                            Ui.accessibility(
                                this,
                                label("Сбросить масштаб карты", "Reset map view"),
                                AccessibilityState.ENABLED,
                                AccessibilityRole.BUTTON,
                            )
                        }
                )
            }
        val filterScroll =
            android.widget.HorizontalScrollView(this).apply {
                isFillViewport = true
                addView(filters)
            }
        mapScreen.addView(
            filterScroll,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP,
            ),
        )
        focusView =
            Ui.text(this, "", 12f, Ui.GREEN, true).apply {
                setPadding(
                    Ui.dp(this@MainActivity, 14f),
                    Ui.dp(this@MainActivity, 12f),
                    Ui.dp(this@MainActivity, 14f),
                    Ui.dp(this@MainActivity, 12f),
                )
                background = Ui.rounded(Color.WHITE, 15f, this@MainActivity)
                visibility = View.GONE
                setOnClickListener {
                    if (selected == null) repo.setFocus(null)
                    clearSelection()
                }
            }
        mapScreen.addView(
            focusView,
            FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    Gravity.TOP,
                )
                .apply { topMargin = Ui.dp(this@MainActivity, 58f) },
        )
        infoCard =
            Ui.column(this, Ui.dp(this, 16f)).apply {
                background = Ui.rounded(Color.WHITE, 20f, this@MainActivity)
                elevation = Ui.dp(this@MainActivity, 8f).toFloat()
                visibility = View.GONE
            }
        mapScreen.addView(
            infoCard,
            FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    Gravity.CENTER,
                )
                .apply {
                    marginStart = Ui.dp(this@MainActivity, 24f)
                    marginEnd = Ui.dp(this@MainActivity, 24f)
                },
        )
        val tools =
            Ui.column(this).apply {
                addView(Ui.button(this@MainActivity, "◎") { locate() })
                addView(
                    Ui.button(this@MainActivity, "+") {
                            map?.animateCamera(CameraUpdateFactory.zoomIn())
                        }
                        .apply {
                            tag = "map-zoom-in"
                            Ui.accessibility(
                                this,
                                label("Увеличить карту", "Zoom in"),
                                AccessibilityState.ENABLED,
                                AccessibilityRole.BUTTON,
                            )
                        }
                )
                addView(
                    Ui.button(this@MainActivity, "−") {
                            map?.animateCamera(CameraUpdateFactory.zoomOut())
                        }
                        .apply {
                            tag = "map-zoom-out"
                            Ui.accessibility(
                                this,
                                label("Уменьшить карту", "Zoom out"),
                                AccessibilityState.ENABLED,
                                AccessibilityRole.BUTTON,
                            )
                        }
                )
            }
        tools.getChildAt(0).apply {
            background = pill(Ui.GREEN, 15)
            (this as Button).setTextColor(Color.WHITE)
            contentDescription = label("Где я", "My location")
        }
        mapScreen.addView(
            tools,
            FrameLayout.LayoutParams(dp(44), -2, Gravity.END or Gravity.BOTTOM).apply {
                marginEnd = dp(18)
            },
        )
        val status =
            Ui.column(this, dp(14)).apply {
                background = pill(Color.WHITE, 22)
                elevation = dp(4).toFloat()
            }
        val grip = View(this).apply {
            background = pill(0xffd9e2d1.toInt(), 4)
            Ui.decorative(this)
        }
        status.addView(
            grip,
            LinearLayout.LayoutParams(dp(34), dp(4)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = dp(8)
            },
        )
        val heading = Ui.row(this)
        heading.addView(
            Ui.column(this).apply {
                eyebrow = Ui.text(this@MainActivity, "", 8f, Ui.MUTED, true)
                addView(eyebrow)
                statusTitle = Ui.text(this@MainActivity, "", 21f, Ui.TEXT, true)
                addView(statusTitle)
            },
            LinearLayout.LayoutParams(0, -2, 1f),
        )
        badge =
            Ui.text(this, "", 9f, Ui.GREEN, true).apply {
                padded(this, 8, 5)
                background = pill(0xffedf4e6.toInt(), 7)
            }
        heading.addView(badge)
        statusToggle = Ui.button(this, "▾") {}
        statusToggle.tag = "status-toggle"
        heading.addView(statusToggle, dp(48), dp(48))
        status.addView(heading)
        val details = Ui.column(this)
        val counts = Ui.row(this)
        val titles = listOf("GPS", label("Расчёт", "Estimated"), label("Расписание", "Timetable"))
        val notes =
            listOf(
                label("Точная позиция", "Exact position"),
                label("По последнему GPS", "From last GPS"),
                label("Без GPS", "No GPS"),
            )
        val fills = listOf(0xfff2f6ed, 0xfffaf5e9, 0xfff1f3f0)
        val inks = listOf(0xff2b654a, 0xffaa7e36, 0xff748277)
        for (i in titles.indices) {
            val metric = Ui.column(this, dp(9)).apply { background = pill(fills[i].toInt(), 13) }
            metric.addView(Ui.text(this, "●  " + titles[i], 10f, inks[i].toInt(), true))
            val count = Ui.text(this, "0", 26f, inks[i].toInt(), true)
            metrics.add(count)
            metric.addView(count)
            metric.addView(Ui.text(this, notes[i], 8f, Ui.MUTED))
            counts.addView(
                metric,
                LinearLayout.LayoutParams(0, -2, 1f).apply { if (i > 0) marginStart = dp(6) },
            )
        }
        details.addView(counts, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(9) })
        statusDetails = Ui.text(this, "", 10f, Ui.MUTED)
        details.addView(statusDetails)
        chooseLine =
            Ui.button(this, "") {
                val base = repo.focus
                if (!repo.city && !repo.suburban) {
                    repo.setCategories(true, true)
                    refreshMap()
                } else if (base == null) showScreen("routes")
                else {
                    routeRv =
                        if (
                            repo.lines().objects().any {
                                it.optText("base") == base && it.optBoolean("city")
                            }
                        )
                            "rvg"
                        else "rvp"
                    routeDan = repo.currentDayType()
                    timetableBase = base
                    showScreen("timetable")
                }
            }
        details.addView(chooseLine)
        status.addView(details)
        fun collapse(value: Boolean) {
            details.visibility = if (value) View.GONE else View.VISIBLE
            statusToggle.text = if (value) "▴" else "▾"
            Ui.accessibility(
                statusToggle,
                if (value) I18n.expandPanel() else I18n.collapsePanel(),
                if (value) AccessibilityState.COLLAPSED else AccessibilityState.EXPANDED,
                AccessibilityRole.BUTTON,
            )
            prefs.edit().putBoolean("panelCollapsed", value).apply()
        }
        statusToggle.setOnClickListener { collapse(details.visibility == View.VISIBLE) }
        collapse(prefs.getBoolean("panelCollapsed", false))
        var down = 0f
        status.setOnTouchListener { _, event ->
            when (event.action) {
                android.view.MotionEvent.ACTION_DOWN -> down = event.rawY
                android.view.MotionEvent.ACTION_UP -> {
                    val dy = event.rawY - down
                    collapse(
                        if (kotlin.math.abs(dy) > dp(16)) dy > 0
                        else details.visibility == View.VISIBLE
                    )
                }
            }
            true
        }
        status.addOnLayoutChangeListener { _, _, top, _, bottom, _, _, _, _ ->
            val params = tools.layoutParams as FrameLayout.LayoutParams
            val margin = bottom - top + dp(22)
            if (params.bottomMargin != margin) {
                params.bottomMargin = margin
                tools.layoutParams = params
            }
        }
        mapScreen.addView(
            status,
            FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply {
                setMargins(dp(14), 0, dp(14), dp(12))
            },
        )
    }

    private fun setupMapLayers(style: Style) {
        busesSource = GeoJsonSource("buses", FeatureCollection.fromFeatures(emptyList()))
        stopsSource = GeoJsonSource("stops", FeatureCollection.fromFeatures(emptyList()))
        routeSource = GeoJsonSource("route", FeatureCollection.fromFeatures(emptyList()))
        locationSource = GeoJsonSource("location", FeatureCollection.fromFeatures(emptyList()))
        style.addSource(routeSource!!)
        style.addSource(stopsSource!!)
        style.addSource(busesSource!!)
        style.addSource(locationSource!!)
        style.addLayer(
            LineLayer("route-halo", "route")
                .apply {
                    setFilter(Expression.eq(Expression.get("approx"), Expression.literal(false)))
                }
                .withProperties(
                    PropertyFactory.lineColor(Color.WHITE),
                    PropertyFactory.lineWidth(8f),
                    PropertyFactory.lineOpacity(.7f),
                )
        )
        style.addLayer(
            LineLayer("route-line", "route")
                .apply {
                    setFilter(Expression.eq(Expression.get("approx"), Expression.literal(false)))
                }
                .withProperties(
                    PropertyFactory.lineColor(Expression.toColor(Expression.get("color"))),
                    PropertyFactory.lineWidth(Expression.get("width")),
                    PropertyFactory.lineCap("round"),
                )
        )
        style.addLayer(
            LineLayer("route-approx", "route")
                .apply {
                    setFilter(Expression.eq(Expression.get("approx"), Expression.literal(true)))
                }
                .withProperties(
                    PropertyFactory.lineColor(0xff70887b.toInt()),
                    PropertyFactory.lineWidth(3f),
                    PropertyFactory.lineDasharray(arrayOf(5f, 7f)),
                )
        )
        style.addLayer(
            CircleLayer("stops-layer", "stops")
                .withProperties(
                    PropertyFactory.circleRadius(4f),
                    PropertyFactory.circleColor(Color.WHITE),
                    PropertyFactory.circleStrokeColor(Color.rgb(54, 126, 114)),
                    PropertyFactory.circleStrokeWidth(2f),
                )
        )
        style.addLayer(
            SymbolLayer("clusters", "buses")
                .apply { setFilter(Expression.has("point_count")) }
                .withProperties(
                    PropertyFactory.iconImage(Expression.get("icon")),
                    PropertyFactory.iconAllowOverlap(true),
                    PropertyFactory.iconIgnorePlacement(true),
                )
        )
        style.addLayer(
            SymbolLayer("bus-layer", "buses")
                .apply { setFilter(Expression.not(Expression.has("point_count"))) }
                .withProperties(
                    PropertyFactory.iconImage(Expression.get("icon")),
                    PropertyFactory.iconAllowOverlap(true),
                    PropertyFactory.iconIgnorePlacement(true),
                    PropertyFactory.iconAnchor(
                        org.maplibre.android.style.layers.Property.ICON_ANCHOR_BOTTOM
                    ),
                )
        )
        style.addLayer(
            CircleLayer("location-layer", "location")
                .withProperties(
                    PropertyFactory.circleRadius(8f),
                    PropertyFactory.circleColor(Color.rgb(26, 115, 232)),
                    PropertyFactory.circleStrokeColor(Color.WHITE),
                    PropertyFactory.circleStrokeWidth(3f),
                )
        )
    }

    private fun busIcon(item: BusItem, selected: Boolean): String {
        val key = "bus-${item.base}-${item.kind}-$selected"
        val currentStyle = style ?: return key
        if (!iconKeys.add(key)) return key
        val density = resources.displayMetrics.density
        val width = (58 * density).toInt()
        val height = (34 * density).toInt()
        val bitmap =
            Bitmap.createBitmap(width, height + (7 * density).toInt(), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.color =
            when (item.kind) {
                "gps" -> Color.rgb(35, 121, 99)
                "est" -> Color.rgb(189, 143, 69)
                else -> Color.WHITE
            }
        canvas.drawRoundRect(
            RectF(2f, 2f, width - 2f, height - 2f),
            9 * density,
            9 * density,
            paint,
        )
        if (selected) {
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 3 * density
            paint.color = Color.rgb(163, 204, 118)
            canvas.drawRoundRect(
                RectF(2f, 2f, width - 2f, height - 2f),
                9 * density,
                9 * density,
                paint,
            )
            paint.style = Paint.Style.FILL
        }
        paint.color = if (item.kind == "sched") Ui.MUTED else Color.WHITE
        paint.textSize = 15 * density
        paint.textAlign = Paint.Align.CENTER
        paint.isFakeBoldText = true
        canvas.drawText(item.base, width * .61f, height * .68f, paint)
        val ink = paint.color
        val icon = getDrawable(R.drawable.ic_bus)!!.mutate()
        icon.setTint(ink)
        icon.setBounds(dp(5), dp(9), dp(20), dp(24))
        icon.draw(canvas)
        paint.color =
            when (item.kind) {
                "gps" -> 0xff237963.toInt()
                "est" -> Ui.GOLD
                else -> Color.WHITE
            }
        val tip =
            android.graphics.Path().apply {
                moveTo(width * .38f, height - 3 * density)
                lineTo(width * .5f, bitmap.height - 1f)
                lineTo(width * .62f, height - 3 * density)
                close()
            }
        canvas.drawPath(tip, paint)
        currentStyle.addImage(key, bitmap)
        return key
    }

    private var pendingFrame = false
    private var visibleBuses = emptyList<BusItem>()
    private var visibleRoutes = emptyList<RouteData>()

    private fun refreshMap() {
        if (screen != "map" || pendingFrame || !repo.active) return
        val focus = repo.focus
        val id = selected?.id
        val categories = repo.city to repo.suburban
        pendingFrame = true
        repo.loadFrame(selected) { snapshot, routes ->
            pendingFrame = false
            if (screen != "map" || !repo.active) return@loadFrame
            if (
                focus != repo.focus ||
                    id != selected?.id ||
                    categories != (repo.city to repo.suburban)
            ) {
                refreshMap()
                return@loadFrame
            }
            visibleBuses = snapshot
            visibleRoutes = routes
            renderFrame(snapshot, routes)
        }
    }

    private fun renderFrame(snapshot: List<BusItem>, routes: List<RouteData>) {
        val items = snapshot.filter { !gpsOnly || it.kind == "gps" }
        val latest = items.associateBy { it.id }
        selected?.let { current -> latest[current.id]?.let { selected = it } }
        pendingBusRestore?.let { id ->
            pendingBusRestore = null
            latest[id]?.let { showBus(it) }
        }
        infoCard.findViewWithTag<TextView>("gps-age")?.let { label ->
            label.text = "${I18n.t("GPS получен", "GPS received")}: ${I18n.age(selected?.age)}"
        }
        updateStatus(snapshot)
        if (style == null) return
        val viewport =
            map?.projection?.visibleRegion?.latLngBounds?.let {
                listOf(it.latitudeSouth, it.latitudeNorth, it.longitudeWest, it.longitudeEast)
            }.orEmpty()
        val signature =
            MapFrameSignature(
                items.map { MarkerFrameSignature(it.id, it.lat, it.lng, it.kind, it.roadAligned) },
                routes.map { it.key },
                selected?.id,
                gpsOnly,
                expanded,
                viewport,
            )
        if (!frameRenderGuard.shouldRender(signature)) return
        val features = markerFeatures(items)
        busesSource?.setGeoJson(FeatureCollection.fromFeatures(features))
        drawSelectedRoute(routes)
    }

    private fun markerFeatures(items: List<BusItem>): List<Feature> {
        val projection = map?.projection ?: return emptyList()
        val buckets = mutableListOf<Pair<android.graphics.PointF, MutableList<BusItem>>>()
        val out = mutableListOf<Feature>()
        fun marker(item: BusItem, ll: LatLng) =
            Feature.fromGeometry(Point.fromLngLat(ll.longitude, ll.latitude)).apply {
                addStringProperty("id", item.id)
                addStringProperty("icon", busIcon(item, item.id == selected?.id))
            }
        for (item in items) {
            if (item.id == selected?.id) {
                val shown = selectedPosition ?: item
                out.add(marker(item, LatLng(shown.lat, shown.lng)))
                continue
            }
            val point = projection.toScreenLocation(LatLng(item.lat, item.lng))
            val bucket =
                buckets.firstOrNull { (p, _) ->
                    kotlin.math.hypot((p.x - point.x).toDouble(), (p.y - point.y).toDouble()) <
                        dp(38)
                }
            if (bucket == null) buckets.add(point to mutableListOf(item))
            else bucket.second.add(item)
        }
        val grouped = mutableMapOf<String, List<BusItem>>()
        for ((_, members) in buckets) {
            val first = members.first()
            if (members.size == 1) {
                out.add(marker(first, LatLng(first.lat, first.lng)))
                continue
            }
            val key = members.map { it.id }.sorted().joinToString("|")
            val center = LatLng(members.map { it.lat }.average(), members.map { it.lng }.average())
            grouped[key] = members
            if (key == expanded) {
                val p = projection.toScreenLocation(center)
                val radius = dp(maxOf(40, members.size * 10))
                for ((i, item) in members.withIndex()) {
                    val angle = 2 * Math.PI * i / members.size
                    out.add(
                        marker(
                            item,
                            projection.fromScreenLocation(
                                android.graphics.PointF(
                                    p.x + (radius * kotlin.math.cos(angle)).toFloat(),
                                    p.y + (radius * kotlin.math.sin(angle)).toFloat(),
                                )
                            ),
                        )
                    )
                }
            } else {
                val live = members.any { it.kind == "gps" }
                val lines =
                    members
                        .map { it.base }
                        .distinct()
                        .sortedWith(
                            compareBy<String> {
                                    it.takeWhile(Char::isDigit).toIntOrNull() ?: Int.MAX_VALUE
                                }
                                .thenBy { it }
                        )
                val name = lines.take(3).joinToString(" · ") + (if (lines.size > 3) " …" else "")
                val icon = "cluster-${members.size}-$live-$name"
                if (style != null && iconKeys.add(icon)) {
                    val bitmap = Bitmap.createBitmap(dp(76), dp(46), Bitmap.Config.ARGB_8888)
                    val canvas = Canvas(bitmap)
                    canvas.scale(resources.displayMetrics.density, resources.displayMetrics.density)
                    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
                    canvas.drawRoundRect(1f, 1f, 75f, 45f, 15f, 15f, paint)
                    paint.color = if (live) Ui.GREEN else 0xffedf3eb.toInt()
                    canvas.drawRoundRect(3f, 3f, 73f, 43f, 14f, 14f, paint)
                    paint.color = if (live) Color.WHITE else Ui.MUTED
                    paint.textAlign = Paint.Align.CENTER
                    paint.isFakeBoldText = true
                    paint.textSize = 16f
                    canvas.drawText(members.size.toString(), 38f, 21f, paint)
                    paint.isFakeBoldText = false
                    paint.textSize = 10f
                    canvas.drawText(name, 38f, 35f, paint)
                    style?.addImage(icon, bitmap)
                }
                out.add(
                    Feature.fromGeometry(Point.fromLngLat(center.longitude, center.latitude))
                        .apply {
                            addStringProperty("id", key)
                            addStringProperty("icon", icon)
                            addNumberProperty("point_count", members.size)
                        }
                )
            }
        }
        groups = grouped
        return out
    }

    private var renderedRoutes = emptyList<RouteData>()
    private var renderedSelection: String? = null
    private var renderedSource: GeoJsonSource? = null

    private fun drawSelectedRoute(routes: List<RouteData>) {
        if (
            renderedRoutes != routes ||
                renderedSelection != selected?.id ||
                renderedSource !== routeSource
        ) {
            renderedRoutes = routes
            renderedSelection = selected?.id
            renderedSource = routeSource
            val routeFeatures =
                routes.flatMap { r ->
                    r.segments.mapNotNull { (segment, approx) ->
                        if (approx && selected == null) null
                        else
                            Feature.fromGeometry(
                                    LineString.fromLngLats(
                                        segment.map { Point.fromLngLat(it.lng, it.lat) }
                                    )
                                )
                                .apply {
                                    addBooleanProperty("approx", approx)
                                    addStringProperty(
                                        "color",
                                        if (selected != null) "#087f5b"
                                        else if (r.dir == "B") "#83ae42" else "#278d9b",
                                    )
                                    addNumberProperty("width", if (selected != null) 6 else 3)
                                }
                    }
                }
            routeSource?.setGeoJson(FeatureCollection.fromFeatures(routeFeatures))
        }
        val stopStations =
            if (routes.isNotEmpty()) routes.flatMap { it.stops }.distinctBy { it.id }
            else if (repo.focus != null && selected == null)
                repo.stations.values.filter { s -> s.lines.any { lineBase(it) == repo.focus } }
            else if ((map?.cameraPosition?.zoom ?: 0.0) >= 14.0) {
                val bounds = map?.projection?.visibleRegion?.latLngBounds
                repo.stations.values
                    .filter { station ->
                        station.lat != null &&
                            station.lng != null &&
                            (bounds == null ||
                                station.lat!! >= bounds.latitudeSouth &&
                                    station.lat!! <= bounds.latitudeNorth &&
                                    station.lng!! >= bounds.longitudeWest &&
                                    station.lng!! <= bounds.longitudeEast)
                    }
                    .take(600)
            } else emptyList()
        val stopFeatures =
            stopStations
                .filter { it.lat != null && it.lng != null }
                .map { station ->
                    Feature.fromGeometry(Point.fromLngLat(station.lng!!, station.lat!!)).apply {
                        addStringProperty("id", station.id)
                    }
                }
        stopsSource?.setGeoJson(FeatureCollection.fromFeatures(stopFeatures))
    }

    private fun handleMapClick(latLng: LatLng): Boolean {
        val nativeMap = map ?: return false
        val point = nativeMap.projection.toScreenLocation(latLng)
        val area = RectF(point.x - dp(12), point.y - dp(12), point.x + dp(12), point.y + dp(12))
        val buses = nativeMap.queryRenderedFeatures(area, "bus-layer")
        if (buses.isNotEmpty()) {
            val id = buses[0].getStringProperty("id")
            visibleBuses.firstOrNull { it.id == id }?.let { showBus(it) }
            return true
        }
        val clusters = nativeMap.queryRenderedFeatures(area, "clusters")
        if (clusters.isNotEmpty()) {
            val key = clusters.first().getStringProperty("id")
            val members = groups[key].orEmpty()
            if (nativeMap.cameraPosition.zoom >= 16 || members.isEmpty()) {
                expanded = key
                refreshMap()
            } else {
                val center =
                    LatLng(members.map { it.lat }.average(), members.map { it.lng }.average())
                nativeMap.animateCamera(
                    CameraUpdateFactory.newLatLngZoom(
                        center,
                        minOf(16.0, nativeMap.cameraPosition.zoom + 2),
                    )
                )
            }
            return true
        }
        if (expanded != null) {
            expanded = null
            refreshMap()
        }
        val stops = nativeMap.queryRenderedFeatures(area, "stops-layer")
        if (stops.isNotEmpty()) {
            openStop(stops[0].getStringProperty("id"))
            return true
        }
        return false
    }

    private fun showBus(item: BusItem) {
        selected = item
        selectedPosition = item
        infoCard.removeAllViews()
        infoCard.visibility = View.VISIBLE
        infoCard.addView(
            Ui.row(this).apply {
                addView(
                    Ui.text(
                            this@MainActivity,
                            item.title.ifEmpty {
                                I18n.t("Линия ${item.base}", "Line ${item.base}")
                            },
                            15f,
                            Ui.TEXT,
                            true,
                        )
                        .apply {
                            layoutParams =
                                LinearLayout.LayoutParams(
                                    0,
                                    LinearLayout.LayoutParams.WRAP_CONTENT,
                                    1f,
                                )
                        }
                )
                addView(
                    Button(this@MainActivity).apply {
                        text = "✕"
                        background = null
                        contentDescription = label("Закрыть карточку автобуса", "Close bus details")
                        minHeight = dp(48)
                        minimumHeight = dp(48)
                        minWidth = dp(48)
                        minimumWidth = dp(48)
                        setOnClickListener { clearSelection() }
                    }
                )
            }
        )
        fun row(label: String, value: String) {
            if (value.isEmpty()) return
            infoCard.addView(Ui.text(this, "$label: $value", 12f, Ui.MUTED))
        }
        if (item.line != item.base) row(label("Вариант", "Variant"), item.line)
        row(I18n.t("Куда", "Destination"), item.dest)
        row(I18n.t("Статус", "Status"), I18n.kind(item.kind))
        if (item.garage.isNotEmpty()) row(I18n.t("Бортовой №", "Fleet no."), item.garage)
        if (item.kind != "sched")
            infoCard.addView(
                Ui.text(
                        this,
                        "${I18n.t("GPS получен", "GPS received")}: ${I18n.age(item.age)}",
                        12f,
                        Ui.MUTED,
                    )
                    .apply { tag = "gps-age" }
            )
        row(I18n.t("Следующая остановка", "Next stop"), item.next)
        row(I18n.t("Отправление с конечной", "Terminal departure"), item.dep)
        if (item.kind != "gps")
            row(
                I18n.t("Траектория", "Trajectory"),
                if (item.roadAligned) I18n.t("по дорожной сети", "road-aligned")
                else I18n.t("приблизительная", "approximate"),
            )
        infoCard.addView(
            Ui.button(this, I18n.t("Показать маршрут целиком →", "Show full route →")) {
                showFullRoute()
            }
        )
        refreshMap()
    }

    private fun clearSelection() {
        selected = null
        selectedPosition = null
        infoCard.visibility = View.GONE
        if (repo.focus == null) routeSource?.setGeoJson(FeatureCollection.fromFeatures(emptyList()))
        refreshMap()
    }

    private fun showFullRoute() {
        val bus = selected ?: return
        val route =
            visibleRoutes.singleOrNull {
                it.base == bus.base &&
                    it.line == bus.line &&
                    it.dir == bus.dir &&
                    (bus.routeKey.isEmpty() || it.key == bus.routeKey)
            }
        route
            ?: run {
                Toast.makeText(
                        this,
                        I18n.t("Маршрут ещё не получен", "Route is not available yet"),
                        Toast.LENGTH_SHORT,
                    )
                    .show()
                return
            }
        fitRoute(route)
        infoCard.visibility = View.GONE
    }

    private fun focusLine(base: String) {
        clearSelection()
        repo.setFocus(base)
        showScreen("map")
        val stops = repo.stations.values.filter { s -> s.lines.any { lineBase(it) == base } }
        fit(stops.mapNotNull { s -> s.lat?.let { lat -> s.lng?.let { LatLng(lat, it) } } })
    }

    private fun fitRoute(route: RouteData) = fit(route.shape.map { LatLng(it.first, it.second) })

    private fun fit(points: List<LatLng>) {
        if (points.isEmpty()) return
        if (points.distinct().size == 1) {
            map?.animateCamera(CameraUpdateFactory.newLatLngZoom(points.first(), 15.0))
            return
        }
        val bounds = LatLngBounds.Builder().includes(points).build()
        val bottom =
            if (prefs.getBoolean("panelCollapsed", false)) dp(75)
            else minOf(dp(230), mapScreen.height / 3)
        map?.animateCamera(
            CameraUpdateFactory.newLatLngBounds(bounds, dp(25), dp(90), dp(25), bottom)
        )
    }

    private fun updateViewport() {
        val bounds = map?.projection?.visibleRegion?.latLngBounds ?: return
        repo.viewport =
            JSONArray()
                .put(bounds.latitudeSouth)
                .put(bounds.latitudeNorth)
                .put(bounds.longitudeWest)
                .put(bounds.longitudeEast)
    }

    private fun updateStatus(items: List<BusItem>) {
        val fresh = repo.lastOkAt > 0 && System.currentTimeMillis() - repo.lastOkAt < 30_000
        val pause = repo.backoffMs()
        connectionView.text =
            when {
                pause > 0 -> label("Пауза", "Paused")
                repo.lastOkAt == 0L && repo.lastError.isEmpty() ->
                    label("Подключение", "Connecting")
                repo.lastError.isNotEmpty() && !fresh -> I18n.t("Нет связи", "Offline")
                fresh -> I18n.t("● На связи", "● Online")
                else -> I18n.t("Расчёт", "Estimated")
            }
        statusTitle.text =
            repo.focus?.let { I18n.t("Автобус $it", "Bus $it") }
                ?: I18n.t("На карте сейчас", "On the map now")
        titleView.text =
            repo.focus?.let { I18n.t("Линия $it", "Line $it") }
                ?: I18n.t("Город в движении", "City in motion")
        val gps = items.count { it.kind == "gps" }
        val est = items.count { it.kind == "est" }
        val sched = items.count { it.kind == "sched" }
        listOf(gps, est, sched).forEachIndexed { i, n -> metrics[i].text = n.toString() }
        badge.text = if (fresh && pause == 0L) "LIVE" else connectionView.text
        eyebrow.text =
            if (repo.focus == null) label("ТРАНСПОРТ ГОРОДА", "CITY TRANSPORT")
            else label("ВЫБРАННЫЙ МАРШРУТ", "SELECTED ROUTE")
        chooseLine.text =
            if (!repo.city && !repo.suburban) I18n.showAllLines()
            else if (repo.focus == null) label("Выбрать маршрут   →", "Choose a route   →")
            else label("Расписание маршрута   →", "Route timetable   →")
        statusDetails.text =
            repo.lastErrorKind?.let { I18n.error(it).message }
                ?: if (repo.lastOkAt > 0)
                    label("Обновлено", "Updated") +
                        " · " +
                        I18n.age((System.currentTimeMillis() - repo.lastOkAt) / 1000)
                else label("Подключение…", "Connecting…")
        if (pause > 0)
            statusDetails.text =
                label("Повтор через ", "Retry in ") + ((pause + 999) / 1000) + label(" с", " s")
        if (repo.scheduleError.isNotEmpty())
            statusDetails.append(label(" · Расписание недоступно", " · Timetable unavailable"))
        filterButtons.forEachIndexed { i, button ->
            val active = (i == 1) == gpsOnly
            button.background = pill(if (active) Ui.GREEN else Color.WHITE, 12)
            button.setTextColor(if (active) Color.WHITE else Ui.GREEN)
        }
        focusView.visibility =
            if (selected != null || repo.focus != null) View.VISIBLE else View.GONE
        focusView.text =
            selected?.let { "${it.line} · ${it.garage} · ${it.dest}   ✕" }
                ?: repo.focus?.let {
                    I18n.t("Линия $it · показать все   ✕", "Line $it · show all   ✕")
                }
        if (!repo.city && !repo.suburban) {
            statusTitle.text = label("Линии отключены", "No lines selected")
            statusDetails.text =
                label(
                    "Включите городские или пригородные линии, чтобы увидеть автобусы.",
                    "Enable urban or suburban lines to see buses.",
                )
        }
    }

    private val tick =
        object : Runnable {
            override fun run() {
                refreshMap()
                val uid = currentStop
                val body = stopBody
                if (uid != null && body != null && System.currentTimeMillis() >= stopDue)
                    loadArrivals(uid, body)
                handler.postDelayed(this, 1_000)
            }
        }

    private fun showScreen(target: String) {
        for ((key, tab) in tabs) {
            tab.background = if (key == target) pill(0xffe9f0df.toInt(), 12) else null
            val item = tab.parent as? View ?: continue
            Ui.accessibility(
                item,
                tabLabels[key].orEmpty(),
                if (key == target) AccessibilityState.SELECTED else AccessibilityState.UNSELECTED,
                AccessibilityRole.TAB,
            )
        }
        screen = target
        mapScreen.visibility = if (target == "map") View.VISIBLE else View.GONE
        routesScreen.visibility = if (target == "routes") View.VISIBLE else View.GONE
        timetableScreen.visibility = if (target == "timetable") View.VISIBLE else View.GONE
        when (target) {
            "map" -> {
                titleView.text =
                    repo.focus?.let { I18n.t("Линия $it", "Line $it") }
                        ?: I18n.t("Город в движении", "City in motion")
                refreshMap()
            }
            "routes" -> {
                titleView.text = if (catalogMode == "stops") I18n.stopsTab() else I18n.routesTab()
                lineItems = repo.lines()
                routeSearchItems = RouteSearch.prepare(lineItems.objects(), repo::lineName)
                stopSearchItems = StopSearch.prepare(repo.stations.values.toList())
                updateCatalogModeButtons()
                renderCatalog(routesScreen.findViewWithTag<EditText>("search").text.toString())
            }
            "timetable" -> {
                titleView.text = I18n.t("Расписание", "Timetable")
                renderTimetable()
            }
        }
    }

    private data class RouteRow(
        val base: String,
        val title: String,
        val meta: String,
        val city: Boolean,
        val count: Int?,
    )

    private object EmptyCatalog

    private inner class CatalogAdapter : android.widget.BaseAdapter() {
        var rows: List<Any> = emptyList()

        override fun getCount(): Int = rows.size

        override fun getItem(position: Int): Any = rows[position]

        override fun getItemId(position: Int): Long = position.toLong()

        override fun getViewTypeCount(): Int = 2

        override fun getItemViewType(position: Int): Int = if (getItem(position) is RouteRow || getItem(position) is StopSearchItem) 1 else 0

        override fun getView(position: Int, convertView: View?, parent: android.view.ViewGroup): View {
            val item = getItem(position)
            if (item !is RouteRow && item !is StopSearchItem) {
                val text =
                    convertView as? TextView
                        ?: TextView(this@MainActivity).apply {
                            setPadding(dp(16), dp(12), dp(16), dp(12))
                        }
                text.text =
                    when (item) {
                        is String -> item
                        else -> I18n.t("Ничего не найдено", "Nothing found")
                    }
                text.textSize = if (item is String) 11f else 14f
                text.setTextColor(Ui.MUTED)
                return text
            }
            val row =
                convertView as? LinearLayout
                    ?: Ui.row(this@MainActivity).apply {
                        padded(this, 12, 11)
                        background =
                            Ui.rounded(Color.WHITE, 18f, this@MainActivity, 0xffe7ece1.toInt())
                        layoutParams = android.widget.AbsListView.LayoutParams(-1, -2)
                    }
            when (item) {
                is RouteRow ->
                    bindCard(row, item.base, item.title, item.meta, item.city, item.count) {
                        focusLine(item.base)
                    }
                is StopSearchItem -> {
                    val station = item.station
                    bindCard(
                        row,
                        station.code,
                        station.name,
                        station.lines.joinToString(),
                        false,
                        null,
                    ) {
                        openStop(station.id, row)
                    }
                }
            }
            return row
        }
    }

    private fun buildRoutesScreen(): View {
        val container = Ui.column(this)
        val modes = Ui.row(this).apply { setPadding(dp(18), dp(10), dp(18), 0) }
        modes.addView(
            Ui.button(this, I18n.routesTab()) { setCatalogMode("routes") }.apply {
                tag = "catalog-routes"
            },
            LinearLayout.LayoutParams(0, -2, 1f),
        )
        modes.addView(
            Ui.button(this, I18n.stopsTab()) { setCatalogMode("stops") }.apply {
                tag = "catalog-stops"
            },
            LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(8) },
        )
        container.addView(modes)
        val search =
            EditText(this).apply {
                tag = "search"
                hint = I18n.t("Номер или район", "Number or area")
                contentDescription = hint
                textSize = 15f
                inputType = InputType.TYPE_CLASS_TEXT
                background = Ui.rounded(Color.WHITE, 17f, this@MainActivity, 0xffe3eadd.toInt())
                isSingleLine = true
                setPadding(dp(16), 0, dp(16), 0)
                addTextChangedListener(
                    object : android.text.TextWatcher {
                        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}

                        override fun afterTextChanged(s: android.text.Editable?) {
                            if (catalogMode == "routes") routeQuery = s?.toString().orEmpty()
                            else stopQuery = s?.toString().orEmpty()
                            renderCatalog(s?.toString().orEmpty())
                        }
                    }
                )
            }
        container.addView(
            search,
            LinearLayout.LayoutParams(-1, dp(54)).apply {
                setMargins(dp(18), dp(10), dp(18), dp(6))
            },
        )
        val list =
            android.widget.ListView(this).apply {
                tag = "list"
                adapter = CatalogAdapter()
                divider = null
                dividerHeight = 0
                setPadding(dp(12), dp(6), dp(12), dp(6))
                clipToPadding = false
            }
        container.addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
        return container
    }

    private fun setCatalogMode(mode: String) {
        catalogMode = mode
        val search = routesScreen.findViewWithTag<EditText>("search")
        search.hint =
            if (mode == "stops") I18n.stopSearchHint()
            else I18n.t("Номер или район", "Number or area")
        search.contentDescription = search.hint
        search.setText(if (mode == "stops") stopQuery else routeQuery)
        titleView.text = if (mode == "stops") I18n.stopsTab() else I18n.routesTab()
        updateCatalogModeButtons()
        renderCatalog(search.text.toString())
    }

    private fun updateCatalogModeButtons() {
        for (mode in listOf("routes", "stops")) {
            val button = routesScreen.findViewWithTag<Button>("catalog-$mode") ?: continue
            val selected = catalogMode == mode
            button.isSelected = selected
            button.background = pill(if (selected) Ui.GREEN else 0xffedf3e7.toInt(), 12)
            button.setTextColor(if (selected) Color.WHITE else Ui.GREEN)
            Ui.accessibility(
                button,
                if (mode == "routes") I18n.routesTab() else I18n.stopsTab(),
                if (selected) AccessibilityState.SELECTED else AccessibilityState.UNSELECTED,
                AccessibilityRole.TAB,
            )
        }
    }

    private fun renderCatalog(query: String) {
        val list = routesScreen.findViewWithTag<android.widget.ListView>("list") ?: return
        val adapter = list.adapter as CatalogAdapter
        val rows = mutableListOf<Any>()
        if (catalogMode == "stops") {
            rows.addAll(StopSearch.filter(stopSearchItems, query))
        } else {
            val matching = RouteSearch.filter(routeSearchItems, query)
            val counts = visibleBuses.filter { it.kind != "sched" }.groupingBy { it.base }.eachCount()
            for (city in listOf(true, false)) {
                val category = matching.filter { it.city == city }
                if (category.isEmpty()) continue
                val name = if (city) label("Городские", "Urban") else label("Пригородные", "Suburban")
                rows += "$name (${category.size})"
                for (line in category) {
                    val variants = line.variants.joinToString()
                    val meta =
                        "${line.stops} " +
                            label("остановок", "stops") +
                            if (variants.isEmpty()) "" else " · $variants"
                    rows +=
                        RouteRow(
                            line.base,
                            line.title.ifEmpty { label("Линия ", "Line ") + line.base },
                            meta,
                            city,
                            counts[line.base],
                        )
                }
            }
        }
        adapter.rows = if (rows.isEmpty()) listOf(EmptyCatalog) else rows
        adapter.notifyDataSetChanged()
    }

    private fun bindCard(
        row: LinearLayout,
        base: String,
        title: String,
        meta: String,
        city: Boolean,
        count: Int?,
        action: () -> Unit,
    ): View {
        row.removeAllViews()
        row.minimumHeight = dp(48)
        row.setOnClickListener { action() }
        Ui.accessibility(
            row,
            "$base, $title, $meta",
            AccessibilityState.ENABLED,
            AccessibilityRole.LIST_ITEM,
        )
        row.addView(
            Ui.text(this, base, 18f, Ui.GREEN, true).apply {
                gravity = Gravity.CENTER
                background = pill(if (city) 0xffe8efde.toInt() else 0xffeaf0ed.toInt(), 13)
            },
            dp(48),
            dp(48),
        )
        row.addView(
            Ui.column(this).apply {
                padded(this, 10, 0)
                addView(Ui.text(this@MainActivity, title, 13f, Ui.TEXT, true))
                addView(Ui.text(this@MainActivity, meta, 10f, Ui.MUTED))
            },
            LinearLayout.LayoutParams(0, -2, 1f),
        )
        if (count != null)
            row.addView(
                Ui.text(this, count.toString() + "\n" + label("на линии", "live"), 10f, Ui.GREEN)
            )
        return row
    }

    private fun lineCard(
        base: String,
        title: String,
        meta: String,
        city: Boolean,
        count: Int? = null,
        action: () -> Unit,
    ): View {
        val row =
            Ui.row(this).apply {
                padded(this, 12, 11)
                background = Ui.rounded(Color.WHITE, 18f, this@MainActivity, 0xffe7ece1.toInt())
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) }
            }
        return bindCard(row, base, title, meta, city, count, action)
    }

    private fun renderTimetable(force: Boolean = false) {
        val container = timetableScreen as FrameLayout
        container.removeAllViews()
        val column = Ui.column(this, Ui.dp(this, 12f))
        val scroll = ScrollView(this)
        scroll.addView(column)
        container.addView(scroll)
        val controls = Ui.row(this)
        controls.addView(
            Ui.button(this, I18n.t("Городские", "Urban")) {
                routeRv = "rvg"
                timetableBase = null
                renderTimetable()
            }
        )
        controls.addView(
            Ui.button(this, I18n.t("Пригородные", "Suburban")) {
                routeRv = "rvp"
                timetableBase = null
                renderTimetable()
            }
        )
        val days = listOf("R", "S", "N", "P")
        val names =
            listOf(
                label("Будни", "Weekday"),
                label("Суббота", "Saturday"),
                label("Воскресенье", "Sunday"),
                label("Праздник", "Holiday"),
            )
        val daySelector = android.widget.Spinner(this)
        daySelector.adapter =
            android.widget.ArrayAdapter(
                this,
                android.R.layout.simple_spinner_dropdown_item,
                names.mapIndexed { i, s ->
                    if (days[i] == repo.currentDayType()) s + " · " + label("сегодня", "today")
                    else s
                },
            )
        daySelector.setSelection(days.indexOf(routeDan).coerceAtLeast(0))
        daySelector.onItemSelectedListener =
            object : android.widget.AdapterView.OnItemSelectedListener {
                override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}

                override fun onItemSelected(
                    parent: android.widget.AdapterView<*>?,
                    view: View?,
                    position: Int,
                    id: Long,
                ) {
                    if (days[position] != routeDan && daySelector.isAttachedToWindow) {
                        routeDan = days[position]
                        timetableBase = null
                        renderTimetable()
                    }
                }
            }
        controls.addView(daySelector)
        column.addView(android.widget.HorizontalScrollView(this).apply { addView(controls) })
        val body = Ui.column(this)
        column.addView(body)
        body.addView(Ui.text(this, I18n.t("Загрузка…", "Loading…"), 14f, Ui.MUTED))
        val token = timetableRequests.next("timetable:$routeRv:$routeDan")
        repo.ensureTable(routeRv, routeDan, force) { state ->
            if (!body.isAttachedToWindow || !timetableRequests.isCurrent(token)) return@ensureTable
            when (state) {
                is ContentState.Loading -> {
                    body.removeAllViews()
                    body.addView(Ui.text(this, I18n.loading(state.previous != null), 14f, Ui.MUTED))
                    return@ensureTable
                }
                is ContentState.Empty -> {
                    body.removeAllViews()
                    body.addView(Ui.text(this, I18n.t("Нет рейсов", "No service"), 15f, Ui.MUTED))
                    return@ensureTable
                }
                is ContentState.Unavailable -> {
                    body.removeAllViews()
                    val error = I18n.error(state.error)
                    body.addView(Ui.text(this, error.message, 14f, Ui.TEXT))
                    body.addView(Ui.button(this, error.action) { renderTimetable(true) })
                    return@ensureTable
                }
                else -> Unit
            }
            val result =
                when (state) {
                    is ContentState.Fresh -> Result.success(state.data.toJson())
                    is ContentState.Cached -> Result.success(state.data.toJson())
                    else -> return@ensureTable
                }
            result
                .onSuccess { table ->
                    timetableTable = table
                    val contentKey =
                        table.optString("key") + "|$timetableBase|" + timetableStatus(state, table)
                    if (renderedTimetableKey == contentKey && body.childCount > 0) return@onSuccess
                    renderedTimetableKey = contentKey
                    body.removeAllViews()
                    body.addView(Ui.text(this, timetableStatus(state, table), 12f, Ui.MUTED))
                    val base = timetableBase
                    if (base == null) {
                        val options = table.getJSONArray("options")
                        for (option in options.objects()) {
                            val base = option.optText("value").trimEnd('.', '*')
                            val line = table.getJSONObject("lines").optJSONObject(base)
                            val counts =
                                line
                                    ?.getJSONArray("directions")
                                    ?.objects()
                                    ?.map { it.getJSONArray("departures").length() }
                                    .orEmpty()
                            val card =
                                lineCard(
                                    base,
                                    option.optText("label").substringAfter(' '),
                                    counts.joinToString(" + ") +
                                        " " +
                                        label("отправлений", "departures"),
                                    routeRv == "rvg",
                                ) {
                                    timetableBase = base
                                    renderTimetable()
                                }
                            card.isEnabled = line != null
                            body.addView(card)
                        }
                        body.addView(
                            Ui.button(this, label("Обновить", "Reload")) { renderTimetable(true) }
                        )
                    } else {
                        body.addView(
                            Ui.button(this, I18n.t("‹ Все линии", "‹ All lines")) {
                                timetableBase = null
                                renderTimetable()
                            }
                        )
                        val line = table.getJSONObject("lines").optJSONObject(base)
                        if (line == null)
                            body.addView(
                                Ui.text(this, I18n.t("Нет рейсов", "No service"), 15f, Ui.MUTED)
                            )
                        else {
                            body.addView(Ui.text(this, line.optString("title"), 17f, Ui.TEXT, true))
                            body.addView(
                                Ui.button(this, label("Показать на карте", "Show on map")) {
                                    focusLine(base)
                                }
                            )
                            val directions = line.getJSONArray("directions")
                            for (i in 0 until directions.length()) {
                                val direction = directions.getJSONObject(i)
                                body.addView(
                                    Ui.text(
                                        this,
                                        direction.optString("header"),
                                        14f,
                                        Ui.GREEN,
                                        true,
                                    )
                                )
                                val card =
                                    Ui.column(this, dp(12)).apply {
                                        background = pill(Color.WHITE, 18)
                                    }
                                val entries = direction.getJSONArray("departures").objects()
                                val today = routeDan == repo.currentDayType()
                                val now = Schedule.calendar(System.currentTimeMillis())
                                val minute =
                                    now.get(java.util.Calendar.HOUR_OF_DAY) * 60 +
                                        now.get(java.util.Calendar.MINUTE)
                                var overnight =
                                    entries.isNotEmpty() &&
                                        entries.all { it.optText("t").take(2).toInt() < 5 }
                                var previous = -1
                                var highlighted = false
                                for ((hour, group) in entries.groupBy { it.optText("t").take(2) }) {
                                    val h = hour.toInt()
                                    if (h < previous) overnight = true
                                    previous = h
                                    val row = Ui.row(this)
                                    row.addView(
                                        Ui.text(this, hour, 15f, Ui.GREEN, true),
                                        dp(40),
                                        -2,
                                    )
                                    val minutes = android.text.SpannableStringBuilder()
                                    for (dep in group) {
                                        val mm = dep.optText("t").takeLast(2)
                                        val t = (if (overnight) 1440 else 0) + h * 60 + mm.toInt()
                                        val start = minutes.length
                                        minutes.append(mm + dep.optText("mark") + "   ")
                                        val next = today && !highlighted && t >= minute
                                        if (next) highlighted = true
                                        val color =
                                            if (next) Ui.GREEN
                                            else if (today && t < minute) Ui.MUTED else Ui.TEXT
                                        minutes.setSpan(
                                            android.text.style.ForegroundColorSpan(color),
                                            start,
                                            minutes.length,
                                            0,
                                        )
                                        if (next)
                                            minutes.setSpan(
                                                android.text.style.StyleSpan(
                                                    android.graphics.Typeface.BOLD
                                                ),
                                                start,
                                                minutes.length,
                                                0,
                                            )
                                    }
                                    row.addView(
                                        Ui.text(this, "", 14f).apply {
                                            text = minutes
                                            padded(this, 0, 5)
                                        }
                                    )
                                    card.addView(row)
                                }
                                body.addView(card)
                            }
                            body.addView(Ui.text(this, line.optText("legend"), 11f, Ui.MUTED))
                        }
                    }
                }
                .onFailure {
                    body.removeAllViews()
                    body.addView(
                        Ui.text(this, I18n.error(AppErrorKind.SOURCE_UNAVAILABLE).message, 14f, Ui.TEXT)
                    )
                    body.addView(
                        Ui.button(this, I18n.retry()) { renderTimetable(true) }
                    )
                }
        }
    }

    private fun timetableStatus(state: ContentState<SavedTimetable>, table: JSONObject): String {
        val effective = label("Действует с ", "Effective from ") + table.optText("vaziod")
        if (state !is ContentState.Cached) return effective
        val date =
            java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.ROOT).apply {
                timeZone = java.util.TimeZone.getTimeZone("Europe/Belgrade")
            }
        val saved = label("Сохранено ", "Saved ") + date.format(java.util.Date(state.fetchedAt))
        val refresh =
            when {
                state.isRefreshing -> " · " + I18n.loading(true)
                state.refreshError != null ->
                    " · " +
                        label(
                            "Не удалось обновить; показана сохранённая копия",
                            "Update failed; showing the saved copy",
                        )
                else ->
                    " · " +
                        label(
                            "Сохранённая копия; проверьте актуальность",
                            "Saved copy; may be outdated",
                        )
            }
        return "$saved · $effective$refresh"
    }

    private fun openStop(uid: String, opener: View? = null) {
        currentStop = uid
        stopOpener = opener
        val station = repo.stations[uid] ?: return
        val dialog = Dialog(this)
        stopDialog = dialog
        val column = Ui.column(this, dp(18)).apply {
            background = pill(Color.WHITE, 24)
            if (android.os.Build.VERSION.SDK_INT >= 28) accessibilityPaneTitle = station.name
        }
        val handle =
            TextView(this).apply {
                text = "━━━━"
                gravity = Gravity.CENTER
                setTextColor(0xffcbd8c3.toInt())
            }
        column.addView(handle, -1, dp(28))
        val body = Ui.column(this)
        val head = Ui.row(this)
        head.addView(
            Ui.column(this).apply {
                addView(Ui.text(this@MainActivity, station.name, 17f, Ui.TEXT, true))
                addView(
                    Ui.text(
                        this@MainActivity,
                        station.code + " · " + station.lines.joinToString(),
                        11f,
                        Ui.MUTED,
                    )
                )
            },
            LinearLayout.LayoutParams(0, -2, 1f),
        )
        val reload = Ui.button(this, "↻") { loadArrivals(uid, body) }
        reload.contentDescription = label("Обновить", "Refresh")
        head.addView(reload, dp(48), dp(48))
        head.addView(
            Ui.button(this, "✕") { dialog.dismiss() }.apply {
                contentDescription = label("Закрыть остановку", "Close stop")
            },
            dp(48),
            dp(48),
        )
        column.addView(head)
        var startY = 0f
        val swipe =
            View.OnTouchListener { _, event ->
                when (event.action) {
                    android.view.MotionEvent.ACTION_DOWN -> startY = event.rawY
                    android.view.MotionEvent.ACTION_UP ->
                        if (event.rawY - startY > dp(40)) dialog.dismiss()
                }
                true
            }
        handle.setOnTouchListener(swipe)
        head.setOnTouchListener(swipe)
        column.addView(ScrollView(this).apply { addView(body) })
        body.addView(Ui.text(this, label("Загрузка…", "Loading…")))
        dialog.setContentView(column)
        stopDue = 0
        stopBody = body
        dialog.setOnDismissListener {
            currentStop = null
            stopDialog = null
            stopBody = null
            stopRequests.invalidate("stop:$uid")
            stopOpener?.takeIf { it.isAttachedToWindow }?.requestFocus()
            stopOpener = null
        }
        dialog.show()
        dialog.window?.apply {
            setBackgroundDrawableResource(android.R.color.transparent)
            setGravity(Gravity.BOTTOM)
            setLayout(-1, (root.height * .55).toInt())
        }
        loadArrivals(uid, body)
    }

    private fun loadArrivals(uid: String, body: LinearLayout) {
        if (stopDue == Long.MAX_VALUE && stopBody === body) return
        val token = stopRequests.next("stop:$uid")
        stopDue = Long.MAX_VALUE
        repo.arrivals(uid) { result ->
            if (currentStop != uid || !stopRequests.isCurrent(token)) return@arrivals
            stopDue = System.currentTimeMillis() + 30000
            body.removeAllViews()
            if (result.optBoolean("pending")) {
                stopDue = 0
                if (result.optJSONArray("list")?.length() == 0) {
                    body.addView(Ui.text(this, I18n.loading(), 13f, Ui.MUTED))
                    return@arrivals
                }
                body.addView(Ui.text(this, I18n.loading(true), 11f, Ui.MUTED))
            }
            if (result.optString("error").isNotEmpty()) {
                val kind =
                    result.optString("errorKind").takeIf { it.isNotEmpty() }?.let {
                        runCatching { AppErrorKind.valueOf(it) }.getOrNull()
                    } ?: AppErrorKind.SOURCE_UNAVAILABLE
                val error = I18n.error(kind)
                body.addView(Ui.text(this, error.message, 13f, Ui.TEXT))
                body.addView(Ui.button(this, error.action) { loadArrivals(uid, body) })
                return@arrivals
            }
            val arrivals =
                parseArrivals(result.optJSONArray("list") ?: JSONArray()).filter {
                    repo.focus == null || it.base == repo.focus
                }
            val clock =
                java.text.SimpleDateFormat("HH:mm", java.util.Locale.ROOT).apply {
                    timeZone = java.util.TimeZone.getTimeZone("Europe/Belgrade")
                }
            val at = result.optLong("at", System.currentTimeMillis())
            if (!result.has("error") && !result.optBoolean("pending"))
                body.addView(
                    Ui.text(
                        this,
                        label("Обновлено в ", "Updated at ") +
                            clock.format(java.util.Date(result.optLong("dataAt", at))),
                        11f,
                        Ui.MUTED,
                    )
                )
            if (arrivals.isEmpty())
                body.addView(
                    Ui.text(
                        this,
                        I18n.t(
                            "В ближайший час автобусов не видно",
                            "No buses expected in the next hour",
                        ),
                        13f,
                        Ui.MUTED,
                    )
                )
            for (arrival in arrivals.take(30)) {
                val minutes =
                    if (arrival.eta < 60) I18n.t("сейчас", "now")
                    else "${arrival.eta / 60} ${I18n.t("мин", "min")}"
                val row = Ui.row(this).apply { padded(this, 0, 10) }
                val color =
                    when (arrival.kind) {
                        "gps" -> Ui.GREEN
                        "est" -> Ui.GOLD
                        else -> Ui.MUTED
                    }
                row.addView(
                    Ui.text(this, arrival.base, 15f, Color.WHITE, true).apply {
                        gravity = Gravity.CENTER
                        background = pill(color, 9)
                    },
                    dp(42),
                    dp(36),
                )
                val detail =
                    when (arrival.kind) {
                        "gps" ->
                            "GPS" +
                                (arrival.between?.let { " · $it " + label("ост.", "stops away") }
                                    ?: "")
                        "sched" -> label("По расписанию · ", "Scheduled · ") + arrival.dep
                        else -> label("Расчёт", "Estimated")
                    }
                row.addView(
                    Ui.column(this).apply {
                        padded(this, 9, 0)
                        addView(Ui.text(this@MainActivity, arrival.dest, 13f, Ui.TEXT, true))
                        addView(
                            Ui.text(
                                this@MainActivity,
                                (if (arrival.line != arrival.base) arrival.line + " · " else "") +
                                    detail,
                                10f,
                                Ui.MUTED,
                            )
                        )
                    },
                    LinearLayout.LayoutParams(0, -2, 1f),
                )
                row.addView(
                    Ui.column(this).apply {
                        gravity = Gravity.END
                        addView(Ui.text(this@MainActivity, minutes, 15f, Ui.GREEN, true))
                        addView(
                            Ui.text(
                                this@MainActivity,
                                clock.format(java.util.Date(at + arrival.eta * 1000)),
                                11f,
                                Ui.MUTED,
                            )
                        )
                    }
                )
                body.addView(row)
            }
        }
    }

    private fun showMenu() {
        val dialog = Dialog(this)
        val column = Ui.column(this).apply { setBackgroundColor(Color.WHITE) }
        column.addView(
            Ui.column(this, dp(22)).apply {
                setBackgroundColor(Ui.GREEN)
                addView(Ui.text(this@MainActivity, "Trecker NS", 23f, Color.WHITE, true))
                addView(
                    Ui.text(
                        this@MainActivity,
                        label("Автобусы Нови-Сада", "Novi Sad buses"),
                        12f,
                        Color.WHITE,
                    )
                )
            }
        )
        val body = Ui.column(this, dp(16))
        column.addView(body)
        listOf(
                "map" to label("Карта всех автобусов", "All buses map"),
                "routes" to label("Выбрать автобус", "Choose a bus"),
                "timetable" to label("Расписание", "Timetable"),
            )
            .forEach { (target, name) ->
                body.addView(
                    Ui.button(this, name) {
                            dialog.dismiss()
                            showScreen(target)
                        }
                        .apply {
                            gravity = Gravity.START or Gravity.CENTER_VERTICAL
                            padded(this, 14, 0)
                            background =
                                pill(if (screen == target) 0xffedf3e5.toInt() else Color.WHITE, 13)
                        }
                )
            }
        fun section(title: String) {
            body.addView(Ui.text(this, title, 11f, Ui.MUTED, true).apply { padded(this, 2, 10) })
        }
        section(label("Язык", "Language"))
        val languages = Ui.row(this)
        for ((en, name) in listOf(false to "Русский", true to "English")) languages.addView(
            Ui.button(this, name) {
                    dialog.dismiss()
                    repo.setLanguage(en)
                    recreate()
                }
                .apply {
                    if (en == I18n.english) {
                        background = pill(Ui.GREEN, 10)
                        setTextColor(Color.WHITE)
                    }
                },
            LinearLayout.LayoutParams(0, -2, 1f),
        )
        body.addView(languages)
        section(label("Показывать на карте", "Show on map"))
        fun toggle(name: String, value: Boolean, change: (Boolean) -> Unit) {
            body.addView(
                android.widget.Switch(this).apply {
                    text = name
                    textSize = 14f
                    isChecked = value
                    padded(this, 0, 8)
                    setOnCheckedChangeListener { _, v -> change(v) }
                }
            )
        }
        toggle(label("Городские линии", "Urban lines"), repo.city) {
            repo.setCategories(it, repo.suburban)
        }
        toggle(label("Пригородные линии", "Suburban lines"), repo.suburban) {
            repo.setCategories(repo.city, it)
        }
        section(label("Цвета автобусов", "Bus colours"))
        for ((kind, color) in
            listOf("gps" to Ui.GREEN, "est" to Ui.GOLD, "sched" to Ui.MUTED)) {
            val row = Ui.row(this).apply { padded(this, 0, 6) }
            row.addView(
                Ui.text(this, "14", 14f, Color.WHITE, true).apply {
                    gravity = Gravity.CENTER
                    background = pill(color, 8)
                },
                dp(38),
                dp(32),
            )
            row.addView(Ui.text(this, I18n.kind(kind), 12f, Ui.TEXT).apply { padded(this, 8, 0) })
            body.addView(row)
        }
        section(label("Данные", "Data") + " · online.nsmart.rs, gspns.rs")
        dialog.setContentView(
            ScrollView(this).apply {
                setBackgroundColor(Color.WHITE)
                addView(column)
            }
        )
        dialog.show()
        dialog.window?.apply {
            setGravity(Gravity.START)
            setBackgroundDrawableResource(android.R.color.transparent)
            setLayout(minOf(dp(320), (root.width * .86).toInt()), -1)
        }
    }

    private var locationInFlight = false
    private var locationListener: android.location.LocationListener? = null
    private var locationTimeout: Runnable? = null
    private var lastLocationError: AppErrorKind? = null

    private fun locate() {
        if (locationInFlight) {
            Toast.makeText(this, I18n.locationBusy(), Toast.LENGTH_SHORT).show()
            return
        }
        if (
            checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) !=
                PackageManager.PERMISSION_GRANTED &&
                checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) !=
                    PackageManager.PERMISSION_GRANTED
        ) {
            android.app.AlertDialog.Builder(this)
                .setTitle(I18n.locationRationaleTitle())
                .setMessage(I18n.locationRationaleMessage())
                .setPositiveButton(I18n.continueAction()) { _, _ ->
                    requestPermissions(
                        arrayOf(
                            Manifest.permission.ACCESS_FINE_LOCATION,
                            Manifest.permission.ACCESS_COARSE_LOCATION,
                        ),
                        1,
                    )
                }
                .setNegativeButton(I18n.cancelAction(), null)
                .show()
            return
        }
        try {
            val manager = getSystemService(Context.LOCATION_SERVICE) as LocationManager
            val provider =
                if (
                    checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) ==
                        PackageManager.PERMISSION_GRANTED &&
                        manager.isProviderEnabled(LocationManager.GPS_PROVIDER)
                )
                    LocationManager.GPS_PROVIDER
                else LocationManager.NETWORK_PROVIDER
            if (!manager.isProviderEnabled(provider)) {
                finishLocationRequest(AppErrorKind.LOCATION_DISABLED)
                return
            }
            lastLocationError = null
            locationInFlight = true
            manager.getLastKnownLocation(provider)?.let { showLocation(it.latitude, it.longitude) }
            val listener =
                android.location.LocationListener { location ->
                    showLocation(location.latitude, location.longitude)
                    finishLocationRequest(null)
                }
            locationListener = listener
            manager.requestSingleUpdate(provider, listener, handler.looper)
            val timeout = Runnable { finishLocationRequest(AppErrorKind.LOCATION_UNAVAILABLE) }
            locationTimeout = timeout
            handler.postDelayed(timeout, 10_000)
        } catch (_: SecurityException) {
            finishLocationRequest(AppErrorKind.LOCATION_PERMISSION_DENIED)
        } catch (_: Exception) {
            finishLocationRequest(AppErrorKind.LOCATION_UNAVAILABLE)
        }
    }

    private fun finishLocationRequest(error: AppErrorKind?) {
        locationTimeout?.let { handler.removeCallbacks(it) }
        locationTimeout = null
        locationListener?.let {
            (getSystemService(Context.LOCATION_SERVICE) as LocationManager).removeUpdates(it)
        }
        locationListener = null
        locationInFlight = false
        lastLocationError = error
        if (error != null) Toast.makeText(this, I18n.error(error).message, Toast.LENGTH_LONG).show()
    }

    private fun showLocation(latitude: Double, longitude: Double) {
        locationSource?.setGeoJson(Feature.fromGeometry(Point.fromLngLat(longitude, latitude)))
        map?.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(latitude, longitude), 16.0))
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray,
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != 1) return
        if (grantResults.any { it == PackageManager.PERMISSION_GRANTED }) locate()
        else finishLocationRequest(AppErrorKind.LOCATION_PERMISSION_DENIED)
    }

    override fun onBackPressed() {
        when {
            stopDialog?.isShowing == true -> stopDialog?.dismiss()
            infoCard.visibility == View.VISIBLE -> clearSelection()
            screen == "timetable" && timetableBase != null -> {
                timetableBase = null
                renderTimetable()
            }
            screen != "map" -> showScreen("map")
            selected != null -> clearSelection()
            repo.focus != null -> {
                repo.setFocus(null)
                refreshMap()
            }
            else -> super.onBackPressed()
        }
    }

    override fun onStart() {
        super.onStart()
        mapView.onStart()
    }

    override fun onResume() {
        super.onResume()
        mapView.onResume()
        repo.start()
        pendingStopRestore?.let { openStop(it) }
        pendingStopRestore = null
        handler.post(tick)
    }

    override fun onPause() {
        captureSession().saveToPreferences(prefs)
        handler.removeCallbacks(tick)
        finishLocationRequest(null)
        repo.stop()
        mapView.onPause()
        super.onPause()
    }

    override fun onStop() {
        mapView.onStop()
        super.onStop()
    }

    override fun onLowMemory() {
        super.onLowMemory()
        mapView.onLowMemory()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        repo.close()
        mapView.onDestroy()
        super.onDestroy()
    }

    private fun captureSession(): SessionState =
        SessionState(
            screen = screen,
            catalogMode = catalogMode,
            focus = repo.focus,
            city = repo.city,
            suburban = repo.suburban,
            gpsOnly = gpsOnly,
            routeQuery = routeQuery,
            stopQuery = stopQuery,
            routeRv = routeRv,
            routeDan = routeDan,
            timetableBase = timetableBase,
            currentStopId = currentStop,
            selectedBusId = selected?.id,
        )

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        captureSession().saveToBundle(outState)
        mapView.onSaveInstanceState(outState)
    }
}
