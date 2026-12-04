package com.daveg27.huddle.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.BitmapDrawable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polygon
import org.osmdroid.views.overlay.Polyline

data class Pin(val key: String, val lat: Double, val lon: Double, val label: String, val colour: Long, val stale: Boolean)
data class Zone(val lat: Double, val lon: Double, val radiusM: Int, val name: String)

fun pinIcon(ctx: Context, label: String, colour: Long, stale: Boolean): BitmapDrawable {
    val d = ctx.resources.displayMetrics.density
    val size = (44 * d).toInt()
    val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val c = Canvas(bmp)
    val p = Paint(Paint.ANTI_ALIAS_FLAG)
    p.color = android.graphics.Color.WHITE; c.drawCircle(size / 2f, size / 2f, size / 2f, p)
    p.color = if (stale) 0xFF7A828E.toInt() else colour.toInt(); c.drawCircle(size / 2f, size / 2f, size / 2f - 3 * d, p)
    p.color = android.graphics.Color.BLACK; p.textSize = 20 * d; p.textAlign = Paint.Align.CENTER; p.isFakeBoldText = true
    c.drawText(label, size / 2f, size / 2f - (p.descent() + p.ascent()) / 2, p)
    return BitmapDrawable(ctx.resources, bmp)
}

private class MapMemo { var fitted: Any? = Any(); var focused: Any? = null }

/**
 * OpenStreetMap with family pins, optional route line and place circles.
 * Fits everything in view whenever [fitKey] changes; flies to [focus] when [focusKey] changes.
 */
@Composable
fun OsmMap(
    pins: List<Pin>,
    modifier: Modifier = Modifier,
    line: List<GeoPoint> = emptyList(),
    zones: List<Zone> = emptyList(),
    fitKey: Any? = null,
    focus: GeoPoint? = null,
    focusKey: Any? = null,
    onPin: (String) -> Unit = {},
    onMap: (MapView) -> Unit = {}
) {
    val ctx = LocalContext.current
    val memo = remember { MapMemo() }
    AndroidView(factory = { c ->
        MapView(c).apply {
            setTileSource(TileSourceFactory.MAPNIK)
            setMultiTouchControls(true)
            zoomController.setVisibility(CustomZoomButtonsController.Visibility.NEVER)
            controller.setZoom(6.0); controller.setCenter(GeoPoint(54.0, -2.5))
            onMap(this)
        }
    }, update = { map ->
        map.overlays.removeAll { it is Marker || it is Polyline || it is Polygon }
        for (z in zones) {
            map.overlays.add(Polygon(map).apply {
                points = Polygon.pointsAsCircle(GeoPoint(z.lat, z.lon), z.radiusM.toDouble())
                fillPaint.color = 0x22FF7A59; outlinePaint.color = 0x88FF7A59.toInt(); outlinePaint.strokeWidth = 3f
                title = z.name
            })
        }
        if (line.size >= 2) map.overlays.add(Polyline(map).apply {
            setPoints(line); outlinePaint.color = 0xFF4FC3F7.toInt(); outlinePaint.strokeWidth = 10f
        })
        val pts = mutableListOf<GeoPoint>()
        for (p in pins) {
            val gp = GeoPoint(p.lat, p.lon); pts += gp
            map.overlays.add(Marker(map).apply {
                position = gp; icon = pinIcon(ctx, p.label, p.colour, p.stale); setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                setOnMarkerClickListener { _, _ -> onPin(p.key); true }
            })
        }
        pts += line
        if (focus != null && focusKey != null && memo.focused != focusKey) {
            memo.focused = focusKey; memo.fitted = fitKey
            map.controller.animateTo(focus, 16.0, 600L)
        } else if (memo.fitted != fitKey && pts.isNotEmpty()) {
            memo.fitted = fitKey
            map.post {
                if (pts.size == 1) { map.controller.setZoom(15.0); map.controller.setCenter(pts[0]) }
                else runCatching { map.zoomToBoundingBox(BoundingBox.fromGeoPoints(pts).increaseByScale(1.4f), false, 60) }
            }
        }
        map.invalidate()
    }, modifier = modifier)
}
