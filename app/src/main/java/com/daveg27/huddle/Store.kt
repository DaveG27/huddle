package com.daveg27.huddle

import android.content.Context

/** Small settings store (this phone only). */
class Store(ctx: Context) {
    private val p = ctx.applicationContext.getSharedPreferences("huddle", Context.MODE_PRIVATE)

    private fun str(k: String, d: String = "") = p.getString(k, d) ?: d
    private fun put(k: String, v: String) = p.edit().putString(k, v).apply()
    private fun bool(k: String, d: Boolean) = p.getBoolean(k, d)
    private fun put(k: String, v: Boolean) = p.edit().putBoolean(k, v).apply()

    var name: String get() = str("name"); set(v) = put("name", v)
    var colour: Long get() = p.getLong("colour", 0L); set(v) = p.edit().putLong("colour", v).apply()
    var emoji: String get() = str("emoji"); set(v) = put("emoji", v)
    /** Small square profile photo (JPEG, base64) shown on the map pin. */
    var photo: String get() = str("photo"); set(v) = put("photo", v)
    /** Where I've been staying (for "Here for 2 hrs"): anchor point and since when. */
    var stayLat: Float get() = p.getFloat("stayLat", 0f); set(v) = p.edit().putFloat("stayLat", v).apply()
    var stayLon: Float get() = p.getFloat("stayLon", 0f); set(v) = p.edit().putFloat("stayLon", v).apply()
    var staySince: Long get() = p.getLong("staySince", 0L); set(v) = p.edit().putLong("staySince", v).apply()
    var familyId: String get() = str("family"); set(v) = put("family", v)
    var familyName: String get() = str("family_name"); set(v) = put("family_name", v)
    var code: String get() = str("code"); set(v) = put("code", v)
    var owner: String get() = str("owner"); set(v) = put("owner", v)
    /** Sharing my location (the person can pause it any time). */
    var sharing: Boolean get() = bool("sharing", true); set(v) = put("sharing", v)
    /** Last copy of the family's locations (JSON), so Zipvia and the app open instantly. */
    var membersJson: String get() = str("members", "[]"); set(v) = put("members", v)
    var placesJson: String get() = str("places", "[]"); set(v) = put("places", v)
    var askedBattery: Boolean get() = bool("asked_batt", false); set(v) = put("asked_batt", v)

    // Alerts I want to receive
    var placeAlerts: Boolean get() = bool("a_place", true); set(v) = put("a_place", v)
    var batteryAlerts: Boolean get() = bool("a_batt", true); set(v) = put("a_batt", v)
    var driveAlerts: Boolean get() = bool("a_drive", false); set(v) = put("a_drive", v)
    var crashDetection: Boolean get() = bool("crash", true); set(v) = put("crash", v)

    // Internal state for the sharing service
    var insidePlaces: Set<String> get() = p.getStringSet("inside", emptySet()) ?: emptySet(); set(v) = p.edit().putStringSet("inside", v).apply()
    var knownPlaces: Set<String> get() = p.getStringSet("known", emptySet()) ?: emptySet(); set(v) = p.edit().putStringSet("known", v).apply()
    var lowBattSent: Boolean get() = bool("lowb", false); set(v) = put("lowb", v)
    /** Google Maps (true) or the free OpenStreetMap (false) for the family map. */
    var googleMap: Boolean get() = bool("gmap", true); set(v) = put("gmap", v)
    /** Walking / driving etc from the motion sensors, and when it was last seen. */
    var activity: String get() = str("activity"); set(v) = put("activity", v)
    var askedActivity: Boolean get() = bool("asked_act", false); set(v) = put("asked_act", v)
    var activityAt: Long get() = p.getLong("activityAt", 0L); set(v) = p.edit().putLong("activityAt", v).apply()
    /** The Christmas look (only shows 1 December to 5 January). */
    var christmas: Boolean get() = bool("xmas", true); set(v) = put("xmas", v)
    /** The latest meet-up invitation to me that I haven't answered (JSON), so Zipvia can show it on the car screen. */
    var meetInvite: String get() = str("meetInvite"); set(v) = put("meetInvite", v)
    /** Answered: forget it if it was from this person. */
    fun clearInvite(from: String) { if (meetInvite.contains(from)) meetInvite = "" }

    /** Answers to my meet-up invitations, one per person: "uid|yes|time;uid|no|time" (Zipvia says them out loud). */
    private var meetReplies: String get() = str("meetReply"); set(v) = put("meetReply", v)
    /** uid -> (yes or no, when) */
    fun meetAnswers(): Map<String, Pair<String, Long>> = meetReplies.split(";").map { it.split("|") }.filter { it.size == 3 }
        .associate { it[0] to (it[1] to (it[2].toLongOrNull() ?: 0L)) }
    /** answer null = forget the last one (asking them again). */
    @Synchronized fun setMeetAnswer(uid: String, answer: String?) {
        val m = LinkedHashMap(meetAnswers())
        m.remove(uid)
        if (answer != null) m[uid] = answer to System.currentTimeMillis()
        meetReplies = m.entries.joinToString(";") { (u, a) -> "$u|${a.first}|${a.second}" }
    }
    /** When the family last definitely heard from this phone. */
    var lastUpload: Long get() = p.getLong("lastUp", 0L); set(v) = p.edit().putLong("lastUp", v).apply()
    var lastPrune: Long get() = p.getLong("prune", 0L); set(v) = p.edit().putLong("prune", v).apply()

    var tripAlerts: Boolean get() = bool("a_trip", true); set(v) = put("a_trip", v)
    var weeklySummary: Boolean get() = bool("a_week", true); set(v) = put("a_week", v)
    var dyingSent: Boolean get() = bool("dying", false); set(v) = put("dying", v)
    var lastWeekly: String get() = str("lastWeekly"); set(v) = put("lastWeekly", v)
    var firedChecks: Set<String> get() = p.getStringSet("fired", emptySet()) ?: emptySet(); set(v) = p.edit().putStringSet("fired", v).apply()
    /** Place names for the widget: uid -> "Home" / street. */
    var widgetPlaces: String get() = str("wplaces", "{}"); set(v) = put("wplaces", v)

    // Temporary share link
    var shareToken: String get() = str("shareTok"); set(v) = put("shareTok", v)
    var shareUntil: Long get() = p.getLong("shareUntil", 0L); set(v) = p.edit().putLong("shareUntil", v).apply()
    val shareActive: Boolean get() = shareToken.isNotBlank() && shareUntil > System.currentTimeMillis()

    val inFamily: Boolean get() = familyId.isNotBlank()

    /** Home Assistant webhook: family alerts are forwarded so they can pop up on the TV (Lumen). */
    var haWebhook: String get() = str("haHook").ifBlank { str("famHaHook") }; set(v) = put("haHook", v.trim())
    /** The family's Home Assistant link, set once by the owner and shared with every phone. */
    var familyHaWebhook: String get() = str("famHaHook"); set(v) = put("famHaHook", v.trim())

    // Joining a family that needs the owner's OK
    var pendingFamily: String get() = str("pendFam"); set(v) = put("pendFam", v)
    var pendingCode: String get() = str("pendCode"); set(v) = put("pendCode", v)
    /** Owner setting: new members need accepting. */
    var approval: Boolean get() = bool("approval", false); set(v) = put("approval", v)

    fun leaveFamily() {
        p.edit().remove("family").remove("family_name").remove("code").remove("owner").remove("inside").remove("known")
            .putString("members", "[]").putString("places", "[]").apply()
    }
}
