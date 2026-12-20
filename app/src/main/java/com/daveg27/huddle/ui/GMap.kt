package com.daveg27.huddle.ui

import android.graphics.Point
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.daveg27.huddle.Store
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.GoogleMap
import com.google.android.gms.maps.MapView
import com.google.android.gms.maps.MapsInitializer
import com.google.android.gms.maps.model.BitmapDescriptorFactory
import com.google.android.gms.maps.model.CircleOptions
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.LatLngBounds
import com.google.android.gms.maps.model.MapStyleOptions
import com.google.android.gms.maps.model.MarkerOptions
import com.google.android.gms.maps.model.PolylineOptions
import kotlinx.coroutines.flow.MutableStateFlow
import org.osmdroid.util.GeoPoint
import kotlin.math.roundToInt

/** Google Maps or OpenStreetMap, switchable in Settings. */
object HuddleMapPref { val value = MutableStateFlow<Boolean?>(null) }

/** The family map: Google Maps by default, OpenStreetMap if turned off in Settings. Same options as [OsmMap]. */
@Composable
fun HuddleMap(
    pins: List<Pin>,
    modifier: Modifier = Modifier,
    line: List<GeoPoint> = emptyList(),
    zones: List<Zone> = emptyList(),
    fitKey: Any? = null,
    focus: GeoPoint? = null,
    focusKey: Any? = null,
    bottomPadPx: Int = 0,
    edgePins: Boolean = false,
    onPin: (String) -> Unit = {}
) {
    val ctx = LocalContext.current
    val pref by HuddleMapPref.value.collectAsState()
    val google = pref ?: Store(ctx).googleMap
    if (google) GMap(pins, modifier, line, zones, fitKey, focus, focusKey, bottomPadPx, edgePins, onPin)
    else OsmMap(pins, modifier, line, zones, fitKey, focus, focusKey, bottomPadPx, onPin)
}

// Life360-style: no shop/business clutter, no transit icons
private const val CLEAN_STYLE = """[
 {"featureType":"poi","elementType":"labels","stylers":[{"visibility":"off"}]},
 {"featureType":"poi.business","stylers":[{"visibility":"off"}]},
 {"featureType":"transit","elementType":"labels.icon","stylers":[{"visibility":"off"}]}
]"""

@Composable
private fun GMap(
    pins: List<Pin>, modifier: Modifier, line: List<GeoPoint>, zones: List<Zone>, fitKey: Any?,
    focus: GeoPoint?, focusKey: Any?, bottomPadPx: Int, edgePins: Boolean, onPin: (String) -> Unit
) {
    val ctx = LocalContext.current
    val memo = remember { MapMemo() }
    val onPinNow by rememberUpdatedState(onPin)
    val mapView = rememberMapView()
    var gmap by remember { mutableStateOf<GoogleMap?>(null) }
    val camTick = remember { mutableStateOf(0) }
    val idleTick = remember { mutableStateOf(0) }
    // markers stay on the map between updates so they can glide to each new position
    val live = remember { LiveMarkers() }
    DisposableEffect(Unit) { onDispose { live.anims.values.forEach { it.cancel() } } }

    LaunchedEffect(mapView) {
        mapView.getMapAsync { m ->
            m.huddleStyle()
            m.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng(54.0, -2.5), 5.5f))
            m.setOnMarkerClickListener { mk -> (mk.tag as? String)?.let { onPinNow(it) }; true }
            m.setOnCameraMoveListener { camTick.value++ }
            m.setOnCameraIdleListener { camTick.value++; idleTick.value++ }
            gmap = m
        }
    }

    Box(modifier) {
        AndroidView(factory = { mapView }, modifier = Modifier.matchParentSize(), update = { _ ->
            val m = gmap ?: return@AndroidView
            idleTick.value.hashCode()   // re-spread overlapping pins whenever the map settles
            val spread = spreadPins(pins, m, mapView, ctx.resources.displayMetrics.density)
            live.circles.forEach { it.remove() }; live.circles.clear()
            live.lines.forEach { it.remove() }; live.lines.clear()
            for (z in zones) m.addCircle(CircleOptions().center(LatLng(z.lat, z.lon)).radius(z.radiusM.toDouble())
                .fillColor(0x226D4AFF).strokeColor(0x996D4AFF.toInt()).strokeWidth(4f))?.let { live.circles += it }
            if (line.size >= 2) m.addPolyline(PolylineOptions().addAll(line.map { LatLng(it.latitude, it.longitude) })
                .color(0xFF6D4AFF.toInt()).width(12f))?.let { live.lines += it }
            val pts = mutableListOf<LatLng>()
            val keys = pins.map { it.key }.toSet()
            for (k in live.markers.keys.filter { it !in keys }) {
                live.anims.remove(k)?.cancel(); live.markers.remove(k)?.first?.remove(); live.lastMove.remove(k)
            }
            for (p in pins) {
                val ll = LatLng(p.lat, p.lon); if (!p.extra) pts += ll
                val shownAt = spread[p.key] ?: ll
                val icon = cachedIcon(ctx, p)
                val (ax, ay) = anchorFor(ctx, p, icon)
                val old = live.markers[p.key]
                if (old == null) {
                    m.addMarker(MarkerOptions().position(shownAt).icon(BitmapDescriptorFactory.fromBitmap(icon.bitmap))
                        .anchor(ax, ay).zIndex(if (p.big) 2f else 1f))?.let { mk ->
                        mk.tag = p.key; live.markers[p.key] = mk to p; live.lastMove[p.key] = System.currentTimeMillis()
                    }
                    continue
                }
                val (mk, before) = old
                if (before.copy(lat = 0.0, lon = 0.0) != p.copy(lat = 0.0, lon = 0.0)) {
                    runCatching { mk.setIcon(BitmapDescriptorFactory.fromBitmap(icon.bitmap)); mk.setAnchor(ax, ay); mk.zIndex = if (p.big) 2f else 1f }
                }
                live.markers[p.key] = mk to p
                glide(live, p.key, mk, shownAt, moved = before.lat != p.lat || before.lon != p.lon)
            }
            pts += line.map { LatLng(it.latitude, it.longitude) }
            // the sheet covers the bottom: keep the map's centre and fits in the part you can see
            if (memo.offset != bottomPadPx) { memo.offset = bottomPadPx; m.setPadding(0, 0, 0, bottomPadPx) }
            if (focus != null && focusKey != null && memo.focused != focusKey) {
                memo.focused = focusKey; memo.fitted = fitKey
                m.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(focus.latitude, focus.longitude), 16f), 600, null)
            } else if (memo.fitted != fitKey && pts.isNotEmpty()) {
                memo.fitted = fitKey
                lateinit var fit: () -> Unit
                fit = fit@{
                    if (mapView.width == 0 || mapView.height == 0) { mapView.postDelayed({ fit() }, 250); return@fit }
                    runCatching {
                        if (pts.size == 1) m.moveCamera(CameraUpdateFactory.newLatLngZoom(pts[0], 15f))
                        else {
                            val b = LatLngBounds.builder().apply { pts.forEach { include(it) } }.build()
                            m.moveCamera(CameraUpdateFactory.newLatLngBounds(b, (90 * ctx.resources.displayMetrics.density).roundToInt()))
                        }
                    }
                }
                mapView.post { fit() }
            }
        })

        // Life360-style: anyone off the screen sits as a small photo on the nearest edge; tap to fly there
        val m = gmap
        if (edgePins && m != null) EdgeLayer(m, mapView, pins, bottomPadPx, camTick) { onPinNow(it) }
    }
}

private class LiveMarkers {
    val markers = mutableMapOf<String, Pair<com.google.android.gms.maps.model.Marker, Pin>>()
    val anims = mutableMapOf<String, android.animation.ValueAnimator>()
    val lastMove = mutableMapOf<String, Long>()
    val circles = mutableListOf<com.google.android.gms.maps.model.Circle>()
    val lines = mutableListOf<com.google.android.gms.maps.model.Polyline>()
}

/**
 * Slide a pin smoothly to its new spot instead of jumping. A real move takes about as long as the
 * gap between their updates, so a moving car keeps rolling along the road until the next fix arrives.
 * Big jumps (first fix after a long gap) just snap.
 */
private fun glide(live: LiveMarkers, key: String, mk: com.google.android.gms.maps.model.Marker, to: LatLng, moved: Boolean) {
    val from = runCatching { mk.position }.getOrNull() ?: return
    if (from.latitude == to.latitude && from.longitude == to.longitude) return
    val now = System.currentTimeMillis()
    val gap = now - (live.lastMove[key] ?: now)
    if (moved) live.lastMove[key] = now
    val distM = FloatArray(1).also { android.location.Location.distanceBetween(from.latitude, from.longitude, to.latitude, to.longitude, it) }[0]
    live.anims.remove(key)?.cancel()
    if (distM > 3000f) { runCatching { mk.position = to }; return }
    val dur = if (moved) gap.coerceIn(800L, 8000L) else 350L
    live.anims[key] = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
        duration = dur
        interpolator = android.view.animation.LinearInterpolator()
        addUpdateListener { va ->
            val f = va.animatedFraction.toDouble()
            runCatching { mk.position = LatLng(from.latitude + (to.latitude - from.latitude) * f, from.longitude + (to.longitude - from.longitude) * f) }
        }
        start()
    }
}

/**
 * People standing in the same spot would hide each other: fan them out in a small circle on screen
 * (worked out at the current zoom, so they come back together as you zoom in far enough to separate).
 */
private fun spreadPins(pins: List<Pin>, m: GoogleMap, mapView: MapView, density: Float): Map<String, LatLng> {
    if (pins.size < 2 || mapView.width == 0) return emptyMap()
    val proj = runCatching { m.projection }.getOrNull() ?: return emptyMap()
    val pts = pins.mapNotNull { p -> runCatching { p to proj.toScreenLocation(LatLng(p.lat, p.lon)) }.getOrNull() }
    val near = 46 * density
    val done = mutableSetOf<String>()
    val out = mutableMapOf<String, LatLng>()
    for ((p, sp) in pts) {
        if (p.key in done) continue
        val group = pts.filter { (q, qp) -> q.key !in done && Math.hypot((qp.x - sp.x).toDouble(), (qp.y - sp.y).toDouble()) < near }
        if (group.size < 2) { done += p.key; continue }
        val cx = group.map { it.second.x }.average(); val cy = group.map { it.second.y }.average()
        val r = 30 * density * maxOf(1f, group.size / 4f)
        group.sortedBy { it.first.key }.forEachIndexed { i, (q, _) ->
            val a = -Math.PI / 2 + 2 * Math.PI * i / group.size
            val x = (cx + r * Math.cos(a)).roundToInt(); val y = (cy + r * Math.sin(a)).roundToInt()
            runCatching { out[q.key] = proj.fromScreenLocation(Point(x, y)) }
            done += q.key
        }
    }
    return out
}

/** Separate so camera moves only redraw the edge photos, not the whole map. */
@Composable
private fun EdgeLayer(m: GoogleMap, mapView: MapView, pins: List<Pin>, bottomPadPx: Int, camTick: State<Int>, onPin: (String) -> Unit) {
    camTick.value.hashCode()
    val d = LocalDensity.current.density
    val w = mapView.width; val h = mapView.height - bottomPadPx
    val size = 44; val margin = (8 * d).roundToInt(); val half = (size * d / 2).roundToInt()
    if (w <= 0 || h <= 0) return
    for (p in pins) {
        val sp: Point = runCatching { m.projection.toScreenLocation(LatLng(p.lat, p.lon)) }.getOrNull() ?: continue
        if (sp.x in 0..w && sp.y in 0..h) continue
        val x = sp.x.coerceIn(margin + half, w - margin - half) - half
        val y = sp.y.coerceIn(margin + half, h - margin - half) - half
        key(p.key) {
            EdgeAvatar(p, size, Modifier.offset { IntOffset(x, y) }) {
                m.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(p.lat, p.lon), if (p.extra) 5f else 15f), 600, null)
                onPin(p.key)
            }
        }
    }
}

/** A Google MapView that follows the screen's lifecycle (start/resume/pause/stop/destroy). */
@Composable
fun rememberMapView(): MapView {
    val ctx = LocalContext.current
    val mapView = remember { MapsInitializer.initialize(ctx); MapView(ctx).apply { onCreate(null) } }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val obs = LifecycleEventObserver { _, e ->
            when (e) {
                Lifecycle.Event.ON_START -> mapView.onStart()
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                Lifecycle.Event.ON_STOP -> mapView.onStop()
                else -> {}
            }
        }
        lifecycle.addObserver(obs)
        onDispose {
            lifecycle.removeObserver(obs)
            val s = lifecycle.currentState
            if (s.isAtLeast(Lifecycle.State.RESUMED)) mapView.onPause()
            if (s.isAtLeast(Lifecycle.State.STARTED)) mapView.onStop()
            mapView.onDestroy()
        }
    }
    return mapView
}

private val iconCache = android.util.LruCache<Pin, android.graphics.drawable.BitmapDrawable>(48)
/** Pin pictures are re-used (the animation asks for the same few frames over and over). */
fun cachedIcon(ctx: android.content.Context, p: Pin) = iconCache.get(p) ?: pinIcon(ctx, p).also { iconCache.put(p, it) }

/** Clean Life360-style look and no extra buttons. */
fun GoogleMap.huddleStyle() {
    // Google's own look with shop, park and place names showing, like Life360
    runCatching { setMapStyle(null) }
    uiSettings.apply {
        isMapToolbarEnabled = false; isZoomControlsEnabled = false; isCompassEnabled = false
        isMyLocationButtonEnabled = false; isRotateGesturesEnabled = false; isTiltGesturesEnabled = false
    }
}

/**
 * Google map for choosing a place: the pin stays in the middle, you move the map under it.
 * Reports the centre via [onCenter]; flies to [target] whenever it changes.
 */
@Composable
fun GPlacePicker(start: GeoPoint, startZoom: Float, center: GeoPoint?, radiusM: Double, target: Pair<GeoPoint, Double>?,
                 modifier: Modifier, onCenter: (GeoPoint) -> Unit) {
    val mapView = rememberMapView()
    var gmap by remember { mutableStateOf<GoogleMap?>(null) }
    val onCenterNow by rememberUpdatedState(onCenter)
    LaunchedEffect(mapView) {
        mapView.getMapAsync { m ->
            m.huddleStyle()
            m.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng(start.latitude, start.longitude), startZoom))
            val report = { val t = m.cameraPosition.target; onCenterNow(GeoPoint(t.latitude, t.longitude)) }
            m.setOnCameraMoveListener { report() }
            m.setOnCameraIdleListener { report() }
            gmap = m
        }
    }
    LaunchedEffect(gmap, target) {
        val m = gmap ?: return@LaunchedEffect; val t = target ?: return@LaunchedEffect
        m.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng(t.first.latitude, t.first.longitude), t.second.toFloat()))
    }
    AndroidView(factory = { mapView }, modifier = modifier, update = { _ ->
        val m = gmap ?: return@AndroidView
        m.clear()
        center?.let { c ->
            m.addCircle(CircleOptions().center(LatLng(c.latitude, c.longitude)).radius(radiusM)
                .fillColor(0x336D4AFF).strokeColor(0xFF6D4AFF.toInt()).strokeWidth(5f))
        }
    })
}

@Composable
private fun EdgeAvatar(p: Pin, sizeDp: Int, modifier: Modifier, onTap: () -> Unit) {
    val bmp = remember(p.photo) { photoBitmap(p.photo)?.asImageBitmap() }
    Surface(shape = CircleShape, color = Color.White, shadowElevation = 6.dp, modifier = modifier.size(sizeDp.dp).clickable { onTap() }) {
        Box(Modifier.size(sizeDp.dp).clip(CircleShape).border(2.5.dp, Color.White, CircleShape)
            .background(if (p.stale) Color(0xFFA0A6B0) else Color(p.colour)), contentAlignment = Alignment.Center) {
            if (bmp != null) Image(bmp, null, Modifier.size(sizeDp.dp).clip(CircleShape), contentScale = ContentScale.Crop)
            else Text(p.label, color = Color.White, fontWeight = FontWeight.Bold, fontSize = (sizeDp * 0.4f).sp)
        }
    }
}
