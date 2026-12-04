package com.daveg27.huddle

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.View
import android.widget.RemoteViews
import com.daveg27.huddle.ui.MainActivity
import org.json.JSONObject

/** Home-screen widget: everyone's name, where they are and when they were last seen. */
class HuddleWidget : AppWidgetProvider() {

    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) { update(ctx) }

    companion object {
        private val ROWS = intArrayOf(R.id.w_row1, R.id.w_row2, R.id.w_row3, R.id.w_row4, R.id.w_row5, R.id.w_row6)
        private val PALETTE = longArrayOf(0xFFFF7A59, 0xFF4FC3F7, 0xFF7CE08A, 0xFFFFC857, 0xFFB39DDB, 0xFFF06292, 0xFF4DB6AC, 0xFFFF8A65)

        private fun ago(ms: Long): String {
            if (ms <= 0) return ""
            val m = (System.currentTimeMillis() - ms) / 60_000
            return when { m < 1 -> "now"; m < 60 -> "${m}m"; m < 1440 -> "${m / 60}h"; else -> "${m / 1440}d" }
        }

        fun update(ctx: Context) {
            val mgr = AppWidgetManager.getInstance(ctx)
            val ids = try { mgr.getAppWidgetIds(ComponentName(ctx, HuddleWidget::class.java)) } catch (_: Exception) { return }
            if (ids.isEmpty()) return
            val s = Store(ctx)
            val members = Member.listFromJson(s.membersJson).sortedByDescending { it.updatedMs }
            val places = try { JSONObject(s.widgetPlaces) } catch (_: Exception) { JSONObject() }
            val v = RemoteViews(ctx.packageName, R.layout.widget)
            v.setTextViewText(R.id.w_title, s.familyName.ifBlank { "Huddle" })
            for ((i, row) in ROWS.withIndex()) {
                val m = members.getOrNull(i)
                if (m == null) { v.setViewVisibility(row, View.GONE); continue }
                v.setViewVisibility(row, View.VISIBLE)
                val colour = (if (m.colour != 0L) m.colour else PALETTE[(m.uid.hashCode() and 0x7fffffff) % PALETTE.size]).toInt()
                val where = when {
                    m.paused -> "paused"
                    m.onTrip -> "→ ${m.tripTo}"
                    m.lat == null -> "no location yet"
                    else -> places.optString(m.uid).ifBlank { "…" }
                }
                val sb = SpannableStringBuilder()
                sb.append("● ", ForegroundColorSpan(colour), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                sb.append(m.name, ForegroundColorSpan(0xFFFFFFFF.toInt()), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                sb.append("  $where", ForegroundColorSpan(0xFFD6DCE4.toInt()), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                val a = ago(m.updatedMs)
                if (a.isNotBlank()) sb.append("  · $a", ForegroundColorSpan(0xFF9AA4B2.toInt()), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                v.setTextViewText(row, sb)
            }
            v.setViewVisibility(R.id.w_empty, if (members.isEmpty()) View.VISIBLE else View.GONE)
            val open = PendingIntent.getActivity(ctx, 0, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
            v.setOnClickPendingIntent(R.id.w_root, open)
            try { mgr.updateAppWidget(ids, v) } catch (_: Exception) { }
        }
    }
}
