package com.daveg27.huddle

import android.content.Context

/** Small settings store (this phone only). */
class Store(ctx: Context) {
    private val p = ctx.applicationContext.getSharedPreferences("huddle", Context.MODE_PRIVATE)

    var name: String get() = p.getString("name", "") ?: ""; set(v) = p.edit().putString("name", v).apply()
    var familyId: String get() = p.getString("family", "") ?: ""; set(v) = p.edit().putString("family", v).apply()
    var familyName: String get() = p.getString("family_name", "") ?: ""; set(v) = p.edit().putString("family_name", v).apply()
    var code: String get() = p.getString("code", "") ?: ""; set(v) = p.edit().putString("code", v).apply()
    /** Sharing my location (the person can pause it any time). */
    var sharing: Boolean get() = p.getBoolean("sharing", true); set(v) = p.edit().putBoolean("sharing", v).apply()
    /** Last copy of the family's locations (JSON), so Zipvia and the app open instantly. */
    var membersJson: String get() = p.getString("members", "[]") ?: "[]"; set(v) = p.edit().putString("members", v).apply()
    var askedBattery: Boolean get() = p.getBoolean("asked_batt", false); set(v) = p.edit().putBoolean("asked_batt", v).apply()

    val inFamily: Boolean get() = familyId.isNotBlank()

    fun leaveFamily() {
        p.edit().remove("family").remove("family_name").remove("code").putString("members", "[]").apply()
    }
}
