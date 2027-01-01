package com.daveg27.huddle

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.daveg27.huddle.ui.CrashActivity
import com.daveg27.huddle.ui.MainActivity
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.firebase.firestore.ListenerRegistration
import kotlin.math.sqrt

/**
 * Shares this phone's location with the family, and while it runs also:
 * place arrive/leave alerts, low battery alerts, drive tracking and reports, crash detection,
 * location history, and shows the family's alerts as notifications.
 * Always shows a notification while running, so nobody is ever tracked without knowing.
 */
class LocationService : Service(), SensorEventListener {

    companion object {
        const val CHANNEL = "sharing"
        const val ALERTS = "alerts"
        const val SOS = "sos2"
        const val MEET = "meet"
        /** The notification about a meet-up with this person. */
        fun meetNote(uid: String) = ("meet" + uid).hashCode()
        private const val NOTE_ID = 7
        const val CRASH_NOTE = 9
        private const val ACTION_PAUSE = "pause"
        const val ACTION_CRASH_OK = "crash_ok"
        const val ACTION_CRASH_HELP = "crash_help"
        const val ACTION_TEST_CRASH = "crash_test"
        const val ACTION_FALSE_ALARM = "crash_false"
        private const val ACTION_MEET_NO = "meet_no"
        @Volatile var running = false
        /** The running service (same process), so the motion sensor can wake it from its resting mode. */
        @Volatile var live: LocationService? = null
        /** When the crash countdown ends (0 = none). Read by the crash screen. */
        @Volatile var crashDeadline = 0L

        fun hasLocation(ctx: Context) =
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

        /** Starts sharing if it should be on. Safe to call any time. */
        fun startIfNeeded(ctx: Context) {
            val s = Store(ctx)
            if (!s.inFamily || !s.sharing || !hasLocation(ctx)) return
            try { ContextCompat.startForegroundService(ctx, Intent(ctx, LocationService::class.java)) } catch (_: Exception) { }
        }

        fun stop(ctx: Context) { ctx.stopService(Intent(ctx, LocationService::class.java)) }

        fun send(ctx: Context, action: String) {
            try { ctx.startService(Intent(ctx, LocationService::class.java).setAction(action)) } catch (_: Exception) { }
        }
    }

    private val store by lazy { Store(this) }
    private val fused by lazy { LocationServices.getFusedLocationProviderClient(this) }
    private val main = Handler(Looper.getMainLooper())
    private var lastSent: Location? = null
    private var lastSentAt = 0L
    private var lastHist: Location? = null
    private var lastHistAt = 0L
    private var lastFix: Location? = null
    private var fast = false
    // Resting mode: when you've stayed put for a while, ask for far fewer, cheaper fixes
    private var still = false
    private var anchor: Location? = null
    private var anchorAt = System.currentTimeMillis()
    private val startedAt = System.currentTimeMillis()
    private var places: List<Place> = emptyList()
    private val regs = mutableListOf<ListenerRegistration>()
    private var members: List<Member> = emptyList()
    private var checks: List<Check> = emptyList()
    private var lastWidgetGeo = 0L
    private val seenEvents = HashSet<String>()

    private val callback = object : LocationCallback() {
        override fun onLocationResult(r: LocationResult) { r.lastLocation?.let { onLocation(it) } }
    }

    private val heartbeat = object : Runnable {
        @SuppressLint("MissingPermission")
        override fun run() {
            try { fused.lastLocation.addOnSuccessListener { l -> if (l != null) send(l) else Cloud.upload(this@LocationService, null) } } catch (_: Exception) { }
            main.postDelayed(this, 10 * 60_000L)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PAUSE -> {
                store.sharing = false
                Cloud.upload(this, null, paused = true)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_MEET_NO -> {
                val to = intent?.getStringExtra("to").orEmpty()
                if (to.isNotBlank()) Cloud.sendEvent(this, "meetno", "${store.name} can't meet ${intent?.getStringExtra("name").orEmpty()} this time", extra = mapOf("to" to to))
                if (to.isNotBlank()) store.clearInvite(to)
                getSystemService(NotificationManager::class.java).cancel(intent?.getIntExtra("note", 0) ?: 0)
                if (!running) stopSelf(); return if (running) START_STICKY else START_NOT_STICKY
            }
            ACTION_CRASH_OK -> { cancelCrash(); if (!running) stopSelf(); return if (running) START_STICKY else START_NOT_STICKY }
            ACTION_CRASH_HELP -> { sendCrash(); if (!running) stopSelf(); return if (running) START_STICKY else START_NOT_STICKY }
            ACTION_TEST_CRASH -> { if (running) crashSuspected(test = true); return START_STICKY }
            ACTION_FALSE_ALARM -> {
                Cloud.sendEvent(this, "ok", "${store.name} is OK - the crash alert was a false alarm")
                getSystemService(NotificationManager::class.java).cancel(CRASH_NOTE + 1)
                if (!running) stopSelf(); return if (running) START_STICKY else START_NOT_STICKY
            }
        }
        if (!store.inFamily || !store.sharing || !hasLocation(this)) { stopSelf(); return START_NOT_STICKY }
        try {
            ServiceCompat.startForeground(this, NOTE_ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
        } catch (e: Exception) {
            stopSelf(); return START_NOT_STICKY
        }
        live = this
        if (!running) {
            running = true
            places = Place.listFromJson(store.placesJson)
            request(fast = false)
            main.removeCallbacks(heartbeat)
            main.post(heartbeat)
            CheckIn.set(this)   // the heartbeat stops while the phone sleeps; this doesn't
            main.post(tripCheck)
            listenFamily()
            Moving.start(this)
        }
        return START_STICKY
    }

    private fun listenFamily() {
        Cloud.listenPlaces(this) { places = it }?.let { regs += it }
        Cloud.listenChecks(this) { checks = it }?.let { regs += it }
        Cloud.listenLive(this) { list, live, changed ->
            members = list
            if (live) reportPresence()   // never tell Home Assistant old news
            if (changed) onMembers()
        }?.let { regs += it }
        Cloud.listenEvents(this, startedAt - 2 * 60_000L) { onFamilyEvent(it) }?.let { regs += it }
        Cloud.listenRequests(this) { reqs -> onRequests(reqs) }?.let { regs += it }
        Cloud.listenRemoved(this) {
            store.leaveFamily(); store.sharing = false; stopSelf()
        }?.let { regs += it }
    }

    /** Sends the alert to Home Assistant (if set up) so it can pop up on the TV. */
    private fun forwardToHa(title: String, text: String, type: String) {
        val hook = store.haWebhook
        if (!hook.startsWith("http")) return
        Thread {
            try {
                val c = java.net.URL(hook).openConnection() as java.net.HttpURLConnection
                c.connectTimeout = 4000; c.readTimeout = 4000
                c.requestMethod = "POST"; c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                val body = org.json.JSONObject().put("kind", "alert").put("title", title).put("message", text).put("type", type).toString()
                c.outputStream.use { it.write(body.toByteArray()) }
                c.responseCode; c.disconnect()
            } catch (_: Exception) { }
        }.start()
    }

    private val seenRequests = HashSet<String>()

    /** Owner only: someone has asked to join. */
    private fun onRequests(reqs: List<Cloud.JoinRequest>) {
        for (r in reqs) {
            if (!seenRequests.add(r.uid)) continue
            val open = PendingIntent.getActivity(this, r.uid.hashCode(),
                Intent(this, MainActivity::class.java).putExtra("tab", 3).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val n = NotificationCompat.Builder(this, ALERTS).setSmallIcon(R.drawable.ic_notify)
                .setContentTitle("${r.name} wants to join ${store.familyName}")
                .setContentText("Open Huddle › Settings to accept or decline")
                .setAutoCancel(true).setContentIntent(open)
                .setPriority(NotificationCompat.PRIORITY_HIGH).build()
            try { getSystemService(NotificationManager::class.java).notify(("req" + r.uid).hashCode(), n) } catch (_: Exception) { }
        }
    }

    private fun notification(): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val pause = PendingIntent.getService(this, 1, Intent(this, LocationService::class.java).setAction(ACTION_PAUSE), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notify)
            .setContentTitle("Sharing your location")
            .setContentText("with ${store.familyName.ifBlank { "your family" }}")
            .setOngoing(true)
            .setContentIntent(open)
            .addAction(0, "Pause sharing", pause)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    /** Phone battery low and not charging: go easier on GPS. */
    private fun saver(): Boolean { val (pct, charging) = Cloud.battery(this); return pct != null && pct <= 20 && !charging }

    /**
     * Four speeds:
     *  driving  - GPS every 5 s (10 s when the battery is low) for a smooth glide on the family map
     *  walking  - GPS every 10 s (30 s when the battery is low) to record the route
     *  normal   - wifi/cell-based, about every 2 minutes or 40 m
     *  resting  - stayed in one spot 5+ minutes: about every 5 minutes or 75 m (wakes as soon as you move)
     */
    @SuppressLint("MissingPermission")
    private fun request(fast: Boolean, rest: Boolean = false) {
        this.fast = fast
        this.still = rest && !fast && !walkOn
        try { fused.removeLocationUpdates(callback) } catch (_: Exception) { }
        val low = saver()
        val req = when {
            fast -> if (low) LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 10_000L).setMinUpdateIntervalMillis(6_000L).build()
                    else LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 5_000L).setMinUpdateIntervalMillis(3_000L).build()
            // walking: GPS, but less often than driving
            walkOn -> LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, if (low) 30_000L else 10_000L)
                    .setMinUpdateIntervalMillis(5_000L).build()
            still -> LocationRequest.Builder(Priority.PRIORITY_BALANCED_POWER_ACCURACY, if (low) 600_000L else 300_000L)
                    .setMinUpdateIntervalMillis(120_000L).setMinUpdateDistanceMeters(75f).build()
            else -> LocationRequest.Builder(Priority.PRIORITY_BALANCED_POWER_ACCURACY, if (low) 180_000L else 120_000L)
                    .setMinUpdateIntervalMillis(30_000L).setMinUpdateDistanceMeters(40f).build()
        }
        try { fused.requestLocationUpdates(req, callback, Looper.getMainLooper()) } catch (_: Exception) { }
    }

    /** The motion sensor says you've started moving: leave resting mode straight away. */
    fun wake() = main.post {
        if (still) { anchorAt = System.currentTimeMillis(); request(fast = false) }
    }

    private fun speedOf(prev: Location?, l: Location): Float {
        if (l.hasSpeed()) return l.speed
        if (prev == null) return 0f
        val dt = (l.time - prev.time) / 1000f
        return if (dt in 1f..300f) prev.distanceTo(l) / dt else 0f
    }

    private fun onLocation(l: Location) {
        val prev = lastFix
        val spd = speedOf(prev, l)
        lastFix = l
        trackTrip(prev, l, spd)
        if (walkOn && l.hasAccuracy()) walk?.add(l.latitude, l.longitude, l.accuracy, l.time)
        // Fast, accurate updates while travelling; slow and battery-friendly otherwise
        val now = System.currentTimeMillis()
        val a = anchor
        if (a == null || l.distanceTo(a) > 75f) { anchor = l; anchorAt = now }
        val wantFast = tripOn || spd > 5f
        val stillFor = now - anchorAt
        val wantRest = !wantFast && !walkOn && spd < 1f &&
            (stillFor > 5 * 60_000L || (Moving.current(this) == Moving.STILL && stillFor > 2 * 60_000L))
        if (wantFast != fast || (!wantFast && wantRest != still)) request(wantFast, wantRest)
        checkPlaces(l)

        val p = lastSent
        val since = System.currentTimeMillis() - lastSentAt
        // while travelling, update every ~5 s (so the family sees a smooth glide along the road)
        val far = p == null || p.distanceTo(l) >= (if (fast) 20f else 40f)
        val gap = if (fast) 5_000L else 15_000L
        // resting: the 10-minute heartbeat keeps "last seen" fresh, no need to send every fix
        if ((far && since >= gap) || since > (if (still) 10 else 4) * 60_000L) send(l)
    }

    private fun send(l: Location) {
        lastSent = l; lastSentAt = System.currentTimeMillis()
        Cloud.upload(this, l, driving = tripOn)
        if (store.shareToken.isNotBlank()) Cloud.updateShare(this, l)
        checkBattery(l)
        val h = lastHist
        if (h == null || h.distanceTo(l) >= 100f || System.currentTimeMillis() - lastHistAt > 15 * 60_000L) {
            if (!l.hasAccuracy() || l.accuracy < 150f) { lastHist = l; lastHistAt = System.currentTimeMillis(); Cloud.appendHistory(this, l) }
        }
    }

    // ---------- Places ----------

    private fun checkPlaces(l: Location) {
        if (l.hasAccuracy() && l.accuracy > 120f) return
        val inside = store.insidePlaces.toMutableSet()
        val known = store.knownPlaces.toMutableSet()
        val r = FloatArray(1)
        for (p in places) {
            Location.distanceBetween(l.latitude, l.longitude, p.lat, p.lon, r)
            val d = r[0]
            if (p.id !in known) { known += p.id; if (d <= p.radiusM) inside += p.id; continue } // new place: no alert for being there already
            val was = p.id in inside
            if (!was && d <= p.radiusM) { inside += p.id; if (p.alerts) Cloud.sendEvent(this, "arrive", "${store.name} arrived at ${p.name}", l, mapOf("place" to p.name)) }
            else if (was && d > p.radiusM + 60) { inside -= p.id; if (p.alerts) Cloud.sendEvent(this, "leave", "${store.name} left ${p.name}", l, mapOf("place" to p.name)) }
        }
        val ids = places.map { it.id }.toSet()
        inside.retainAll(ids)
        store.insidePlaces = inside; store.knownPlaces = known
    }

    // ---------- Battery ----------

    private fun checkBattery(l: Location?) {
        val (pct, charging) = Cloud.battery(this)
        if (pct == null) return
        if (!store.lowBattSent && pct <= 15 && !charging) {
            store.lowBattSent = true
            Cloud.sendEvent(this, "lowbatt", "${store.name}'s phone battery is at $pct%", l)
        } else if (store.lowBattSent && (pct >= 25 || charging)) store.lowBattSent = false
        // About to die: send where they are now, so the family knows the last place
        if (!store.dyingSent && pct <= 5 && !charging) {
            store.dyingSent = true
            val ctx = applicationContext
            Thread {
                val where = l?.let { " Last at " + Geo.describe(ctx, it.latitude, it.longitude) + "." } ?: ""
                Cloud.sendEvent(ctx, "dying", "${store.name}'s phone is about to die ($pct%).$where", l)
            }.start()
        } else if (store.dyingSent && (pct >= 20 || charging)) store.dyingSent = false
    }

    // ---------- Drives ----------

    private var tripOn = false
    private var fastFixes = 0
    private var tripStart = 0L
    private var tripStartLoc: Location? = null
    private var tripDist = 0.0
    private var tripMax = 0f
    private var over70 = 0L
    private var hardBrakes = 0
    private var rapidAccel = 0
    private var lastHarsh = 0L
    private var lastMoving = 0L
    private val path = ArrayList<DoubleArray>()

    /** A proper satellite speed reading (not worked out from a position that may have jumped). */
    private fun goodSpeed(l: Location): Boolean =
        l.hasSpeed() && l.hasAccuracy() && l.accuracy < 30f && (!l.hasSpeedAccuracy() || l.speedAccuracyMetersPerSecond <= 3f)

    /**
     * The speed two readings in a row agree on, or 0 if they don't. One wild GPS reading can't count (it once gave
     * 127 mph for a trip round town), and the distance covered between the two has to fit as well.
     */
    private fun confirmedSpeed(prev: Location, l: Location, dt: Double): Float {
        if (dt > 15.0 || !goodSpeed(prev) || !goodSpeed(l)) return 0f
        val both = minOf(prev.speed, l.speed)
        val covered = prev.distanceTo(l) / dt
        return if (both <= covered * 1.3 + 3.0) both else 0f
    }

    private fun trackTrip(prev: Location?, l: Location, spd: Float) {
        val now = System.currentTimeMillis()
        if (!tripOn) {
            // a bike can do over 15 mph too
            val cycling = walkOn && walk?.kind == Moving.CYCLE && Moving.current(this) == Moving.CYCLE && spd < 14f
            if (spd > 6.7f && !cycling) { fastFixes++ } else fastFixes = 0   // over 15 mph twice = driving
            if (fastFixes >= 2) startTrip(prev ?: l)
            return
        }
        if (prev != null) {
            val dt = (l.time - prev.time) / 1000.0
            if (dt in 0.5..60.0) {
                if (!l.hasAccuracy() || l.accuracy < 60f) tripDist += prev.distanceTo(l)
                if (dt <= 8.0 && goodSpeed(prev) && goodSpeed(l) && now - lastHarsh > 8_000L) {
                    val a = (l.speed - prev.speed) / dt
                    if (a <= -3.4 && prev.speed > 8f) { hardBrakes++; lastHarsh = now }
                    else if (a >= 3.4 && l.speed > 5f) { rapidAccel++; lastHarsh = now }
                }
                val sure = confirmedSpeed(prev, l, dt)
                if (sure > tripMax) tripMax = sure
                if (sure > 31.3f) over70 += (dt * 1000).toLong()   // 70 mph
            }
        }
        val last = path.lastOrNull()
        val r = FloatArray(1)
        if (last != null) Location.distanceBetween(last[0], last[1], l.latitude, l.longitude, r)
        if (last == null || r[0] >= 150f) path += doubleArrayOf(l.latitude, l.longitude)
        if (spd >= 2f) lastMoving = now
        crashCheck(spd)
    }

    private fun startTrip(at: Location) {
        if (walkOn) endWalk()   // walked to the car
        tripOn = true; tripStart = System.currentTimeMillis(); tripStartLoc = at
        tripDist = 0.0; tripMax = 0f; over70 = 0L; hardBrakes = 0; rapidAccel = 0; lastMoving = tripStart
        path.clear(); path += doubleArrayOf(at.latitude, at.longitude)
        if (store.crashDetection) startSensor()
        request(fast = true)
        lastFix?.let { Cloud.upload(this, it, driving = true) }
    }

    /** Ends the drive after 3 minutes without moving. */
    private val tripCheck = object : Runnable {
        override fun run() {
            if (tripOn && System.currentTimeMillis() - lastMoving > 3 * 60_000L) endTrip()
            checkWalk()
            try { runChecks() } catch (_: Exception) { }
            if (store.shareToken.isNotBlank() && !store.shareActive) Cloud.stopShare(this@LocationService)
            main.postDelayed(this, 30_000L)
        }
    }

    private fun endTrip() {
        tripOn = false; fastFixes = 0
        stopSensor()
        val end = lastFix
        val start = tripStartLoc
        val dist = tripDist; val max = tripMax; val o70 = over70; val hb = hardBrakes; val ra = rapidAccel
        val t0 = tripStart; val t1 = lastMoving; val pts = ArrayList(path)
        request(fast = false)
        if (store.sharing) end?.let { Cloud.upload(this, it, driving = false) }   // not after pausing: that would un-pause them
        if (dist < 1000 || start == null || end == null) return
        val ctx = applicationContext
        Thread {
            val from = Geo.describe(ctx, start.latitude, start.longitude)
            val to = Geo.describe(ctx, end.latitude, end.longitude)
            val trip = Trip("", "", t0, t1, dist, max, hb, ra, o70, from, to, pts)
            Cloud.saveTrip(ctx, trip)
            Cloud.sendEvent(ctx, "drive", "${store.name} drove %.1f mi to %s".format(trip.miles, to) + (if (trip.maxMph > 0) " (top speed ${trip.maxMph} mph)" else ""), end)
        }.start()
    }

    // ---------- Walks, runs and bike rides ----------

    private var walkOn = false
    private var walk: WalkMeter? = null
    private var walkSeenFirst = 0L
    private var walkSeenLast = 0L
    private var driveReads = 0
    /** After a false start (pottering about indoors), leave GPS off for a while unless they've moved on. */
    private var walkRetryAt = 0L
    private var walkQuitSpot: Location? = null

    /** Every motion sensor reading (about twice a minute). On foot or a bike for half a minute starts recording. */
    fun onMoving(a: String) = main.post {
        val now = System.currentTimeMillis()
        if (a == Moving.DRIVE) driveReads++ else driveReads = 0
        if (a == Moving.WALK || a == Moving.RUN || a == Moving.CYCLE) {
            if (walkOn) { walk?.saw(a); return@post }
            if (tripOn || !running) return@post
            if (walkSeenFirst == 0L || now - walkSeenLast > 3 * 60_000L) walkSeenFirst = now
            walkSeenLast = now
            if (now - walkSeenFirst < 25_000L) return@post
            val spot = walkQuitSpot; val fix = lastFix
            val movedOn = spot != null && fix != null && spot.distanceTo(fix) > 100f
            if (now < walkRetryAt && !movedOn) return@post
            walkOn = true
            walk = WalkMeter(walkSeenFirst).also { it.saw(a) }
            request(fast = fast)
        } else {
            walkSeenFirst = 0L
            if (walkOn && driveReads >= 2) endWalk()
        }
    }

    /** Every 30 s: finish after 5 minutes without getting anywhere, or give up if they never left the spot. */
    private fun checkWalk() {
        val w = walk ?: return
        if (!walkOn) return
        val now = System.currentTimeMillis()
        if (now - w.startMs > 4 * 60_000L && w.farM < 60) {
            walkRetryAt = now + 10 * 60_000L; walkQuitSpot = lastFix
            endWalk()
        } else if (now - w.lastMoveMs > 5 * 60_000L) endWalk()
    }

    private fun endWalk() {
        val w = walk
        walkOn = false; walk = null; walkSeenFirst = 0L
        request(fast = tripOn)
        if (w == null) return
        w.finish()
        if (!w.worthKeeping) return
        val pts = w.route(); val a = pts.first(); val b = pts.last()
        val kind = w.kind; val t0 = w.startMs; val t1 = w.lastMoveMs; val dist = w.distM
        val ctx = applicationContext
        Thread {
            Cloud.saveWalk(ctx, Walk("", "", kind, t0, t1, dist, Geo.describe(ctx, a[0], a[1]), Geo.describe(ctx, b[0], b[1]), pts))
        }.start()
    }

    // ---------- Crash detection ----------

    private var sensorOn = false
    private var impactAt = 0L
    private var speedBeforeImpact = 0f

    private fun startSensor() {
        if (sensorOn) return
        val sm = getSystemService(SensorManager::class.java) ?: return
        val acc = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) ?: return
        sensorOn = sm.registerListener(this, acc, SensorManager.SENSOR_DELAY_GAME)
    }

    private fun stopSensor() {
        if (!sensorOn) return
        getSystemService(SensorManager::class.java)?.unregisterListener(this)
        sensorOn = false
    }

    private var freeFallAt = 0L
    private var hardSamples = 0
    private var hardStart = 0L

    override fun onSensorChanged(e: SensorEvent) {
        val g = sqrt(e.values[0] * e.values[0] + e.values[1] * e.values[1] + e.values[2] * e.values[2])
        val now = System.currentTimeMillis()
        // A dropped phone falls first (near 0g) before it hits something: remember that, so drops are ignored
        if (g < 3f) freeFallAt = now
        // Several readings over ~3g within a fifth of a second, peaking over ~5g, while driving at 25 mph+,
        // and not straight after a fall: a possible impact. It's only treated as a crash if the car then stops quickly.
        if (g > 30f) {
            if (now - hardStart > 200L) { hardStart = now; hardSamples = 0 }
            hardSamples++
        }
        if (g > 50f && hardSamples >= 3 && now - freeFallAt > 1000L && now - impactAt > 30_000L) {
            val v = lastFix?.let { if (it.hasSpeed()) it.speed else 0f } ?: 0f
            if (v > 11f) { impactAt = now; speedBeforeImpact = v }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    private fun crashCheck(spd: Float) {
        if (impactAt == 0L) return
        val since = System.currentTimeMillis() - impactAt
        // A crash stops the car within seconds; slowing for lights or a junction takes longer
        if (since > 12_000L) { impactAt = 0L; return }
        if (spd < 2f && speedBeforeImpact > 11f) { impactAt = 0L; crashSuspected(test = false) }
    }

    private val crashTimeout = Runnable { sendCrash() }
    private var crashTest = false

    private fun crashSuspected(test: Boolean) {
        if (crashDeadline > 0) return
        crashTest = test
        crashDeadline = System.currentTimeMillis() + 60_000L
        val full = PendingIntent.getActivity(this, 3, Intent(this, CrashActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE)
        val ok = PendingIntent.getService(this, 4, Intent(this, LocationService::class.java).setAction(ACTION_CRASH_OK), PendingIntent.FLAG_IMMUTABLE)
        val help = PendingIntent.getService(this, 5, Intent(this, LocationService::class.java).setAction(ACTION_CRASH_HELP), PendingIntent.FLAG_IMMUTABLE)
        val n = NotificationCompat.Builder(this, SOS)
            .setSmallIcon(R.drawable.ic_notify)
            .setContentTitle(if (test) "Crash detection test" else "Were you in a crash?")
            .setContentText("Your family will be alerted in 60 seconds unless you tap I'm OK")
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setFullScreenIntent(full, true)
            .setContentIntent(full)
            .setOngoing(true)
            .addAction(0, "I'm OK", ok)
            .addAction(0, "Get help now", help)
            .build()
        getSystemService(NotificationManager::class.java).notify(CRASH_NOTE, n)
        main.postDelayed(crashTimeout, 60_000L)
    }

    private fun cancelCrash() {
        main.removeCallbacks(crashTimeout)
        crashDeadline = 0L
        getSystemService(NotificationManager::class.java).cancel(CRASH_NOTE)
    }

    private fun sendCrash() {
        val wasTest = crashTest
        cancelCrash()
        if (wasTest) return
        val l = lastFix
        val ctx = applicationContext
        Thread {
            val where = l?.let { " near " + Geo.describe(ctx, it.latitude, it.longitude) } ?: ""
            Cloud.sendEvent(ctx, "crash", "Possible crash: ${store.name} may need help$where", l)
        }.start()
        // Let them tell the family it was a false alarm
        val ok = PendingIntent.getService(this, 6, Intent(this, LocationService::class.java).setAction(ACTION_FALSE_ALARM), PendingIntent.FLAG_IMMUTABLE)
        val n = NotificationCompat.Builder(this, ALERTS).setSmallIcon(R.drawable.ic_notify)
            .setContentTitle("Your family has been told you may have crashed")
            .setContentText("If you're OK, tap below to let them know")
            .setPriority(NotificationCompat.PRIORITY_HIGH).setAutoCancel(true)
            .addAction(0, "I'm OK - false alarm", ok).build()
        try { getSystemService(NotificationManager::class.java).notify(CRASH_NOTE + 1, n) } catch (_: Exception) { }
    }

    // ---------- Expected arrivals ("Sarah at School by 9:00") ----------

    private fun runChecks() {
        val me = Cloud.myUid ?: return
        val cal = java.util.Calendar.getInstance()
        val nowMin = cal.get(java.util.Calendar.HOUR_OF_DAY) * 60 + cal.get(java.util.Calendar.MINUTE)
        val day = cal.get(java.util.Calendar.DAY_OF_WEEK)
        val today = Cloud.dayKey(System.currentTimeMillis())
        val fired = store.firedChecks.filter { it.endsWith(today) }.toMutableSet()
        var changed = false
        for (c in checks) {
            if (c.by != me || day !in c.days) continue
            if (nowMin < c.minutes || nowMin > c.minutes + 15) continue
            val key = "${c.id}_$today"
            if (key in fired) continue
            fired += key; changed = true
            val m = members.firstOrNull { it.uid == c.uid } ?: continue
            val p = places.firstOrNull { it.id == c.placeId } ?: continue
            val lat = m.lat; val lon = m.lon
            val r = FloatArray(1)
            val there = lat != null && lon != null && !m.paused && System.currentTimeMillis() - m.updatedMs < 30 * 60_000L &&
                run { Location.distanceBetween(lat, lon, p.lat, p.lon, r); r[0] <= p.radiusM + 30 }
            if (there) continue
            val ctx = applicationContext
            Thread {
                val last = when {
                    m.paused -> "Their sharing is paused."
                    lat == null || lon == null -> "Huddle has no location for them."
                    else -> "Last seen at ${Geo.describe(ctx, lat, lon)}, ${com.daveg27.huddle.ui.ago(m.updatedMs)}."
                }
                localAlert("late-${c.id}", "${m.name} isn't at ${c.placeName} yet", "Expected by ${c.timeText}. $last", m.uid)
            }.start()
        }
        if (changed) store.firedChecks = fired
    }

    private fun localAlert(tag: String, title: String, text: String, focusUid: String?) {
        val open = PendingIntent.getActivity(this, tag.hashCode(),
            Intent(this, MainActivity::class.java).putExtra("focus", focusUid).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = NotificationCompat.Builder(this, ALERTS).setSmallIcon(R.drawable.ic_notify).setContentTitle(title).setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text)).setAutoCancel(true).setContentIntent(open)
            .setPriority(NotificationCompat.PRIORITY_HIGH).build()
        try { getSystemService(NotificationManager::class.java).notify(tag.hashCode(), n) } catch (_: Exception) { }
    }

    // ---------- Home-screen widget ----------

    private var lastPresence = ""
    private var lastPresenceAt = 0L
    private val homeTrend = HomeTrend()
    /** Spotted heading home without Zipvia: keep saying so until then, so a red light doesn't cancel it. */
    private val headingUntil = HashMap<String, Long>()

    /**
     * Tells Home Assistant who's home (from everyone's shared location vs the "Home" place), for
     * "last one out", "first one home" and lights on when someone's arriving after dark.
     * A member whose phone is paused, off, or hasn't updated for 45 min counts as "unknown"
     * (Home Assistant treats unknown as maybe-home, so nothing switches off on someone indoors).
     */
    private fun reportPresence() {
        val hook = store.haWebhook
        if (!hook.startsWith("http")) return
        val home = places.firstOrNull { it.name.trim().equals("Home", ignoreCase = true) } ?: return
        val now = System.currentTimeMillis()
        val atHome = ArrayList<String>(); val away = ArrayList<String>(); val unknown = ArrayList<String>(); val arriving = ArrayList<String>()
        val heading = ArrayList<String>(); var soonestMin = -1
        for (m in members) {
            val lat = m.lat; val lon = m.lon
            if (m.paused || lat == null || lon == null || now - m.updatedMs > 45 * 60_000L) { unknown += m.name; continue }
            val r = FloatArray(1)
            android.location.Location.distanceBetween(lat, lon, home.lat, home.lon, r)
            val d = r[0]
            homeTrend.note(m.uid, m.updatedMs, d.toDouble())
            if (d <= home.radiusM + 30) { atHome += m.name; homeTrend.forget(m.uid); headingUntil.remove(m.uid); continue }
            away += m.name
            // on a Zipvia trip to Home: lets Home Assistant warm the house well before they arrive
            if (m.onTrip && m.tripTo.contains("home", ignoreCase = true) && m.tripEta > now) {
                heading += m.name
                val mins = ((m.tripEta - now) / 60_000L).toInt()
                if (soonestMin < 0 || mins < soonestMin) soonestMin = mins
            } else {
                // no Zipvia trip: driving and steadily getting closer to home, with about 20 minutes to go
                val leaving = homeTrend.movingAway(m.uid)
                val mins = if (m.driving || (m.speedMps ?: 0f) > 6f) homeTrend.minutesAway(m.uid, now) else -1
                if (mins in 0..22) headingUntil[m.uid] = now + 5 * 60_000L
                if (now < (headingUntil[m.uid] ?: 0L) && !(leaving && mins < 0)) {
                    heading += m.name
                    val left = if (mins >= 0) mins else 20
                    if (soonestMin < 0 || left < soonestMin) soonestMin = left
                } else headingUntil.remove(m.uid)
            }
            val zipviaHome = m.onTrip && m.tripTo.contains("home", ignoreCase = true) && m.tripEta - now in 0..180_000L
            // close and moving, but not if they've just set off and are driving away
            val closeAndMoving = d < 1500 && (m.speedMps ?: 0f) > 3f && now - m.updatedMs < 3 * 60_000L && !homeTrend.movingAway(m.uid)
            if (zipviaHome || closeAndMoving) arriving += m.name
        }
        val sig = "${atHome.sorted()}|${away.sorted()}|${unknown.sorted()}|${arriving.sorted()}|${heading.sorted()}"
        if (sig == lastPresence && now - lastPresenceAt < 10 * 60_000L) return
        lastPresence = sig; lastPresenceAt = now
        val body = org.json.JSONObject().put("kind", "presence")
            .put("home", atHome.size).put("away", away.size).put("unknown", unknown.size)
            .put("home_names", atHome.joinToString(", ")).put("away_names", away.joinToString(", "))
            .put("unknown_names", unknown.joinToString(", ")).put("arriving", arriving.joinToString(", "))
            .put("heading_home", heading.joinToString(", ")).put("heading_eta_min", soonestMin)
            .put("from", store.name).toString()
        Thread {
            try {
                val c = java.net.URL(hook).openConnection() as java.net.HttpURLConnection
                c.connectTimeout = 6000; c.readTimeout = 6000
                c.requestMethod = "POST"; c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write(body.toByteArray()) }
                c.responseCode; c.disconnect()
            } catch (_: Exception) { lastPresence = "" }  // try again next update
        }.start()
    }

    private fun onMembers() {
        HuddleWidget.update(this)
        if (System.currentTimeMillis() - lastWidgetGeo < 3 * 60_000L) return
        lastWidgetGeo = System.currentTimeMillis()
        val ctx = applicationContext
        val list = members
        Thread {
            val o = org.json.JSONObject()
            for (m in list) { val lat = m.lat ?: continue; val lon = m.lon ?: continue; o.put(m.uid, Geo.describe(ctx, lat, lon)) }
            store.widgetPlaces = o.toString()
            HuddleWidget.update(ctx)
        }.start()
    }

    // ---------- Family alerts → notifications ----------

    private fun onFamilyEvent(e: FamilyEvent) {
        if (!seenEvents.add(e.id)) return
        if (e.uid == Cloud.myUid) return
        if (e.timeMs < startedAt - 2 * 60_000L) return
        if (e.type == "meet" || e.type == "meetok" || e.type == "meetno") {
            if (e.to == Cloud.myUid) onMeet(e)   // between two people: nobody else, and not the TV
            return
        }
        val urgent = e.type == "sos" || e.type == "crash"
        val wanted = when (e.type) {
            "arrive", "leave" -> store.placeAlerts
            "lowbatt" -> store.batteryAlerts
            "drive" -> store.driveAlerts
            "trip" -> store.tripAlerts
            else -> true
        }
        if (!wanted) return
        val title = when (e.type) {
            "sos" -> "🚨 SOS from ${e.name}"
            "crash" -> "🚨 Possible crash: ${e.name}"
            "checkin" -> "${e.name} checked in"
            "arrive", "leave" -> e.name
            "lowbatt" -> "Low battery"
            "drive" -> "Drive finished"
            "trip" -> "${e.name}'s trip"
            "dying" -> "Phone about to die"
            "msg" -> e.name
            "ok" -> "✅ ${e.name} is OK"
            "join" -> "👋 New in ${store.familyName.ifBlank { "the family" }}"
            else -> e.name
        }
        forwardToHa(title, e.text, e.type)
        // Christmas wording on the phone only: Home Assistant and the TV (above) keep the plain text
        val xmas = Festive.alerts(store)
        val home = e.type == "arrive" && e.text.endsWith(" arrived at Home", ignoreCase = true)
        val shownTitle = when {
            xmas && home -> "🎄 ${e.name} is home"
            xmas && e.type == "arrive" -> "🎄 ${e.name}"
            xmas && e.type == "checkin" -> "⭐ $title"
            else -> title
        }
        val open = PendingIntent.getActivity(this, e.id.hashCode(),
            Intent(this, MainActivity::class.java).putExtra("focus", e.uid).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val b = NotificationCompat.Builder(this, if (urgent) SOS else ALERTS)
            .setSmallIcon(R.drawable.ic_notify)
            .setContentTitle(shownTitle)
            .setContentText(e.text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(e.text))
            .setAutoCancel(true)
            .setContentIntent(open)
            .setPriority(if (urgent) NotificationCompat.PRIORITY_MAX else NotificationCompat.PRIORITY_DEFAULT)
        if (urgent) b.setCategory(NotificationCompat.CATEGORY_ALARM)
        if (e.lat != null && e.lon != null) {
            val nav = PendingIntent.getActivity(this, e.id.hashCode() + 1,
                Intent(Intent.ACTION_VIEW, android.net.Uri.parse("geo:${e.lat},${e.lon}?q=${e.lat},${e.lon}(${android.net.Uri.encode(e.name)})")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE)
            b.addAction(0, "Navigate", nav)
        }
        try { getSystemService(NotificationManager::class.java).notify(e.id.hashCode(), b.build()) } catch (_: Exception) { }
    }

    /** Someone wants to meet me, or has answered my invitation. */
    private fun onMeet(e: FamilyEvent) {
        val id = meetNote(e.uid)
        val nm = getSystemService(NotificationManager::class.java)
        val open = PendingIntent.getActivity(this, id,
            Intent(this, MainActivity::class.java).putExtra("focus", e.uid).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val b = NotificationCompat.Builder(this, MEET).setSmallIcon(R.drawable.ic_notify)
            .setAutoCancel(true).setContentIntent(open).setPriority(NotificationCompat.PRIORITY_HIGH)
        if (e.type != "meet") {
            store.setMeetAnswer(e.uid, if (e.type == "meetok") "yes" else "no")
            b.setContentTitle(if (e.type == "meetok") "${e.name} is on the way to meet you" else "${e.name} can't make it")
            if (e.place.isNotBlank()) b.setContentText(e.place)
            try { nm.notify(id, b.build()) } catch (_: Exception) { }
            return
        }
        val lat = e.lat ?: return; val lon = e.lon ?: return
        if (System.currentTimeMillis() - e.timeMs > 60 * 60_000L) return   // an old one, from while this phone was off
        store.meetInvite = org.json.JSONObject().put("uid", e.uid).put("name", e.name).put("place", e.place)
            .put("lat", lat).put("lon", lon).put("at", System.currentTimeMillis()).toString()
        val zipvia = Intent("com.daveg.apex.NAVIGATE").setPackage("com.daveg.apex")
            .putExtra("lat", lat).putExtra("lon", lon).putExtra("name", e.place.ifBlank { "Meet ${e.name}" }).putExtra("meet_uid", e.uid)
        val go = if (zipvia.resolveActivity(packageManager) != null) zipvia
            else Intent(Intent.ACTION_VIEW, android.net.Uri.parse("geo:$lat,$lon?q=$lat,$lon(${android.net.Uri.encode(e.place)})"))
        val yes = PendingIntent.getActivity(this, id + 1, go.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val no = PendingIntent.getService(this, id + 2,
            Intent(this, LocationService::class.java).setAction(ACTION_MEET_NO).putExtra("to", e.uid).putExtra("name", e.name).putExtra("note", id),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val at = Regex("arriving about (\\d{1,2}:\\d{2})").find(e.text)?.groupValues?.get(1)
        b.setContentTitle("${e.name} would like to meet you")
            .setContentText(e.place + (if (at != null) ", about $at" else ""))
            .setContentIntent(yes)
            .addAction(0, "Take me there", yes)
            .addAction(0, "Can't make it", no)
        try { nm.notify(id, b.build()) } catch (_: Exception) { }
    }

    override fun onDestroy() {
        if (live === this) live = null
        Moving.stop(this)
        running = false
        if (tripOn) endTrip()
        if (walkOn) endWalk()
        stopSensor()
        regs.forEach { it.remove() }; regs.clear()
        main.removeCallbacksAndMessages(null)
        try { fused.removeLocationUpdates(callback) } catch (_: Exception) { }
        super.onDestroy()
    }
}
