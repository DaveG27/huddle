package com.daveg27.huddle.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.util.Base64
import android.util.LruCache
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import org.osmdroid.tileprovider.tilesource.XYTileSource
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.CopyrightOverlay
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polygon
import org.osmdroid.views.overlay.Polyline

/**
 * A person on the map. [caption] is the little bubble beside the pin ("Here for" / "3 hrs, 21 mins"),
 * [badge] a small emoji at the pin's corner (e.g. a car while driving).
 */
data class Pin(val key: String, val lat: Double, val lon: Double, val label: String, val colour: Long, val stale: Boolean,
               val photo: String = "", val caption: Pair<String, String>? = null, val badge: String = "", val big: Boolean = false,
               /** walk / run / cycle / drive: shown as a little animated chip on the pin. [frame] = animation step 0-3. */
               val moving: String = "", val frame: Int = 0,
               /** Wears a Santa hat. */
               val hat: Boolean = false,
               /** Just for fun (Santa): the map doesn't zoom out to fit this one in. */
               val extra: Boolean = false)
data class Zone(val lat: Double, val lon: Double, val radiusM: Int, val name: String)

/** Free OpenStreetMap street map (no key). [softMap] tones it down to a clean, light look. */
val LightMap = XYTileSource("OsmStandard", 0, 19, 256, ".png", arrayOf("https://tile.openstreetmap.org/"), "© OpenStreetMap contributors")

/** Soften the busy OSM colours: less saturation, a little lighter - calmer, Life360-like. */
fun softMap(map: MapView) {
    // richer than raw OSM: a bit more colour and contrast so greens, water and roads pop
    val sat = android.graphics.ColorMatrix().apply { setSaturation(1.18f) }
    val lift = android.graphics.ColorMatrix(floatArrayOf(
        1.10f, 0f, 0f, 0f, -14f,
        0f, 1.10f, 0f, 0f, -12f,
        0f, 0f, 1.12f, 0f, -10f,
        0f, 0f, 0f, 1f, 0f))
    sat.postConcat(lift)
    map.overlayManager.tilesOverlay.setColorFilter(android.graphics.ColorMatrixColorFilter(sat))
}

private val photoCache = LruCache<Int, Bitmap>(24)

/** Decodes a base64 profile photo (cached). */
fun photoBitmap(b64: String): Bitmap? {
    if (b64.isBlank()) return null
    val k = b64.hashCode()
    photoCache.get(k)?.let { return it }
    return try {
        val bytes = Base64.decode(b64, Base64.DEFAULT)
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.also { photoCache.put(k, it) }
    } catch (_: Exception) { null }
}

/** Teardrop avatar pin (photo, or colour + initial/emoji), with an optional caption bubble to its right. */
fun pinIcon(ctx: Context, p: Pin): BitmapDrawable {
    val d = ctx.resources.displayMetrics.density
    val av = (if (p.big) 64 else 52) * d          // avatar diameter incl. white rim
    val tip = 9 * d                                // pointer below the circle
    val pad = 6 * d                                // room for the shadow
    val ring = 3.5f * d

    // caption bubble size
    val small = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 12.5f * d; color = 0xFF6B7280.toInt() }
    val bold = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 15f * d; color = 0xFF15171C.toInt(); typeface = Typeface.DEFAULT_BOLD }
    val cap = p.caption
    val em = when (p.moving) { "walk" -> "🚶"; "run" -> "🏃"; "cycle" -> "🚴"; "drive" -> "🚗"; else -> "" }
    val emPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 20f * d }
    // moving: a one-line pill with the icon and speed; otherwise the two-line "Here for" bubble
    val pill = cap != null && em.isNotBlank()
    val bubW = if (cap == null) 0f else if (pill) emPaint.measureText(em) + 10 * d + bold.measureText(cap.second) + 26 * d
        else maxOf(small.measureText(cap.first), bold.measureText(cap.second)) + 28 * d
    val bubH = 44 * d
    val gap = if (cap == null) 0f else 6 * d

    val w = (pad + av + gap + bubW + pad + 8 * d).toInt()
    val top0 = hatRoom(p, av)                      // room above the photo for a Santa hat
    val h = (top0 + pad + av + tip + pad).toInt()
    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val c = Canvas(bmp)
    val cx = pad + av / 2; val cy = top0 + pad + av / 2

    // Life360-style: white teardrop with a soft shadow, photo inside
    val white = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.WHITE; setShadowLayer(4.5f * d, 0f, 2f * d, 0x55000000) }
    val drop = Path().apply {
        addCircle(cx, cy, av / 2, Path.Direction.CW)
        moveTo(cx - av * 0.22f, cy + av * 0.42f); lineTo(cx, cy + av / 2 + tip); lineTo(cx + av * 0.22f, cy + av * 0.42f); close()
    }
    c.drawPath(drop, white)

    // inside: photo or colour circle
    val r = av / 2 - ring
    val photo = photoBitmap(p.photo)
    if (photo != null && !p.stale) {
        val sh = BitmapShader(photo, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        val s = (2 * r) / minOf(photo.width, photo.height)
        sh.setLocalMatrix(Matrix().apply { setScale(s, s); postTranslate(cx - photo.width * s / 2, cy - photo.height * s / 2) })
        c.drawCircle(cx, cy, r, Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = sh })
    } else {
        c.drawCircle(cx, cy, r, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = if (p.stale) 0xFFA0A6B0.toInt() else p.colour.toInt() })
        val t = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.WHITE; textSize = r * 0.95f; textAlign = Paint.Align.CENTER; typeface = Typeface.DEFAULT_BOLD
        }
        c.drawText(p.label, cx, cy - (t.descent() + t.ascent()) / 2, t)
    }
    if (photo != null && p.stale) c.drawCircle(cx, cy, r, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x88FFFFFF.toInt() })

    if (p.hat) santaHat(c, cx, cy, av)

    // corner badge (car, low battery...)
    if (p.badge.isNotBlank()) {
        val br = 11 * d; val bx = cx + av * 0.36f; val by = cy + av * 0.30f
        c.drawCircle(bx, by, br, white)
        val t = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 12 * d; textAlign = Paint.Align.CENTER }
        c.drawText(p.badge, bx, by - (t.descent() + t.ascent()) / 2, t)
    }

    // caption bubble
    if (cap != null) {
        val left = pad + av + gap; val top = cy - bubH / 2 - 6 * d
        if (pill) {
            val ph = 36 * d; val pt = cy - ph / 2 - 10 * d
            c.drawRoundRect(RectF(left, pt, left + bubW, pt + ph), ph / 2, ph / 2, white)
            val mid = pt + ph / 2
            c.drawText(em, left + 13 * d, mid - (emPaint.descent() + emPaint.ascent()) / 2, emPaint)
            c.drawText(cap.second, left + 13 * d + emPaint.measureText(em) + 10 * d, mid - (bold.descent() + bold.ascent()) / 2, bold)
        } else {
            c.drawRoundRect(RectF(left, top, left + bubW, top + bubH), 14 * d, 14 * d, white)
            c.drawText(cap.first, left + 14 * d, top + 17 * d, small)
            c.drawText(cap.second, left + 14 * d, top + 35 * d, bold)
        }
    }
    return BitmapDrawable(ctx.resources, bmp).also { it.setBounds(0, 0, w, h) }
}

private fun hatRoom(p: Pin, av: Float) = if (p.hat) av * 0.36f else 0f

/** A red hat with a white brim and bobble, worn at a slight tilt on the top of the photo. */
private fun santaHat(c: Canvas, cx: Float, cy: Float, av: Float) {
    val red = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFD32F2F.toInt() }
    val fur = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.WHITE; setShadowLayer(av * 0.03f, 0f, av * 0.015f, 0x66000000) }
    c.save()
    c.rotate(-16f, cx, cy)
    c.drawPath(Path().apply {
        moveTo(cx - av * 0.31f, cy - av * 0.38f)
        quadTo(cx - av * 0.16f, cy - av * 0.80f, cx + av * 0.20f, cy - av * 0.74f)
        quadTo(cx + av * 0.36f, cy - av * 0.70f, cx + av * 0.43f, cy - av * 0.50f)
        quadTo(cx + av * 0.30f, cy - av * 0.60f, cx + av * 0.22f, cy - av * 0.56f)
        lineTo(cx + av * 0.31f, cy - av * 0.38f)
        close()
    }, red)
    c.drawRoundRect(RectF(cx - av * 0.37f, cy - av * 0.46f, cx + av * 0.37f, cy - av * 0.31f), av * 0.075f, av * 0.075f, fur)
    c.drawCircle(cx + av * 0.43f, cy - av * 0.47f, av * 0.08f, fur)
    c.restore()
}

/** Where the pin's tip is inside its bitmap (fractions), for anchoring. */
internal fun anchorFor(ctx: Context, p: Pin, icon: BitmapDrawable): Pair<Float, Float> {
    val d = ctx.resources.displayMetrics.density
    val av = (if (p.big) 64 else 52) * d
    return ((6 * d + av / 2) / icon.bitmap.width) to ((hatRoom(p, av) + 6 * d + av + 9 * d) / icon.bitmap.height)
}

internal class MapMemo { var fitted: Any? = Any(); var focused: Any? = null; var offset = -1 }

/**
 * Full-screen light map with family pins, optional route line and place circles.
 * Fits everything in view whenever [fitKey] changes; flies to [focus] when [focusKey] changes.
 * [bottomPadPx] keeps fitted pins clear of the bottom sheet.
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
    bottomPadPx: Int = 0,
    onPin: (String) -> Unit = {},
    onMap: (MapView) -> Unit = {}
) {
    val ctx = LocalContext.current
    val memo = remember { MapMemo() }
    AndroidView(factory = { c ->
        MapView(c).apply {
            setTileSource(LightMap)
            isTilesScaledToDpi = true
            softMap(this)
            setMultiTouchControls(true)
            zoomController.setVisibility(CustomZoomButtonsController.Visibility.NEVER)
            controller.setZoom(6.0); controller.setCenter(GeoPoint(54.0, -2.5))
            overlays.add(CopyrightOverlay(c).apply { setTextSize(9); setAlignBottom(false); setAlignRight(false) })
            onMap(this)
        }
    }, update = { map ->
        map.overlays.removeAll { it is Marker || it is Polyline || it is Polygon }
        for (z in zones) {
            map.overlays.add(Polygon(map).apply {
                points = Polygon.pointsAsCircle(GeoPoint(z.lat, z.lon), z.radiusM.toDouble())
                fillPaint.color = 0x22FF6A45; outlinePaint.color = 0x99FF6A45.toInt(); outlinePaint.strokeWidth = 3f
                title = z.name
            })
        }
        if (line.size >= 2) map.overlays.add(Polyline(map).apply {
            setPoints(line); outlinePaint.color = 0xFFFF6A45.toInt(); outlinePaint.strokeWidth = 10f
        })
        val pts = mutableListOf<GeoPoint>()
        // draw the big (selected) pin last so it sits on top
        for (p in pins.sortedBy { it.big }) {
            val gp = GeoPoint(p.lat, p.lon); if (!p.extra) pts += gp
            val icon = pinIcon(ctx, p)
            val (ax, ay) = anchorFor(ctx, p, icon)
            map.overlays.add(Marker(map).apply {
                position = gp; this.icon = icon; setAnchor(ax, ay)
                setOnMarkerClickListener { _, _ -> onPin(p.key); true }
            })
        }
        pts += line
        // keep the centre in the part of the map the sheet doesn't cover
        if (memo.offset != bottomPadPx) { memo.offset = bottomPadPx; map.setMapCenterOffset(0, -bottomPadPx / 2) }
        if (focus != null && focusKey != null && memo.focused != focusKey) {
            memo.focused = focusKey; memo.fitted = fitKey
            map.controller.animateTo(focus, 16.0, 600L)
        } else if (memo.fitted != fitKey && pts.isNotEmpty()) {
            memo.fitted = fitKey
            lateinit var fit: () -> Unit
            fit = fit@{
                // not laid out yet: try again shortly (fitting a 0-height map lands somewhere random)
                if (map.width == 0 || map.height == 0) { map.postDelayed({ fit() }, 250); return@fit }
                if (pts.size == 1) { map.controller.setZoom(15.0); map.controller.setCenter(pts[0]) }
                else runCatching {
                    // fit into the visible area: grow the box downwards by the share of the map the sheet hides
                    val bb = BoundingBox.fromGeoPoints(pts)
                    val hideFrac = if (map.height > 0) bottomPadPx.toDouble() / map.height else 0.0
                    val extra = (bb.latNorth - bb.latSouth) * hideFrac / (1 - hideFrac).coerceAtLeast(0.3)
                    val box = BoundingBox(bb.latNorth, bb.lonEast, bb.latSouth - extra, bb.lonWest).increaseByScale(1.5f)
                    map.zoomToBoundingBox(box, false, 80)
                    map.controller.setCenter(GeoPoint((bb.latNorth + bb.latSouth) / 2, (bb.lonEast + bb.lonWest) / 2))
                }
            }
            map.post { fit() }
        }
        map.invalidate()
    }, modifier = modifier)
}
