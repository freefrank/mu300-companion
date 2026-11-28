package dev.mu300.companion.widget

import android.content.Context
import android.text.format.DateFormat
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.datastore.preferences.core.Preferences
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.currentState
import androidx.glance.layout.Alignment
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import dev.mu300.companion.R
import dev.mu300.companion.data.Fmt
import dev.mu300.companion.ui.Appearance
import dev.mu300.companion.ui.MainActivity
import java.util.Date

class StatusWidget : GlanceAppWidget() {

    override val sizeMode = SizeMode.Responsive(setOf(SMALL, MEDIUM, LARGE))

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        provideContent {
            GlanceTheme {
                val json = currentState<Preferences>()[WidgetUpdater.KEY]
                val data = if (json != null) WidgetData.fromJson(json) else WidgetUpdater.last(context)
                Content(data)
            }
        }
    }

    companion object {
        val SMALL = DpSize(110.dp, 48.dp)
        val MEDIUM = DpSize(180.dp, 110.dp)
        val LARGE = DpSize(250.dp, 160.dp)
    }
}

@Composable
private fun Content(d: WidgetData) {
    // the app's own language also below Android 13, where per-app locales do not reach widgets
    val ctx = Appearance.localized(LocalContext.current)
    val size = LocalSize.current
    val fg = GlanceTheme.colors.onSurface
    val dim = GlanceTheme.colors.onSurfaceVariant
    val accent = GlanceTheme.colors.primary
    Column(
        modifier = GlanceModifier.fillMaxSize()
            .background(GlanceTheme.colors.widgetBackground)
            .cornerRadius(16.dp)
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .clickable(actionStartActivity<MainActivity>()),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (!d.configured) {
            Text(ctx.getString(R.string.widget_not_configured), style = TextStyle(color = fg, fontSize = 13.sp))
            return@Column
        }
        // rows by the room there is (16 dp padding; header ~18, rates ~24, a stat row ~32, the time ~14 dp)
        val h = size.height
        val w = size.width
        val header = h >= 100.dp && w >= 160.dp
        val stats = h >= 80.dp
        val updated = h >= 130.dp
        val extra = h >= 170.dp
        val big = h >= 100.dp
        if (header) {
            Row(modifier = GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    listOfNotNull(d.rat, d.band, d.operator).joinToString(" · ").ifEmpty { d.name ?: "MU300" },
                    style = TextStyle(color = accent, fontSize = 12.sp, fontWeight = FontWeight.Medium),
                    maxLines = 1,
                    modifier = GlanceModifier.defaultWeight(),
                )
                Text(
                    if (d.online) bars(d.bars) else ctx.getString(R.string.widget_offline),
                    style = TextStyle(color = if (d.online) accent else dim, fontSize = 12.sp),
                )
                Spacer(GlanceModifier.width(6.dp))
                Image(
                    provider = ImageProvider(R.drawable.ic_refresh),
                    contentDescription = ctx.getString(R.string.refresh),
                    modifier = GlanceModifier.size(20.dp).clickable(actionRunCallback<RefreshAction>()),
                    colorFilter = androidx.glance.ColorFilter.tint(dim),
                )
            }
            Spacer(GlanceModifier.height(4.dp))
        }
        Row(modifier = GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            // the full "12.4 MB/s" fits from about 250 dp; narrower widgets get "12.4M"
            val short = w < 250.dp
            val color = if (d.online) fg else dim
            Rate("↓", d.down, short, color, accent, if (big) 20 else 16, GlanceModifier.defaultWeight())
            Rate("↑", d.up, short, color, accent, if (big) 20 else 16, GlanceModifier.defaultWeight())
        }
        if (stats) {
            Spacer(GlanceModifier.height(6.dp))
            Row(modifier = GlanceModifier.fillMaxWidth()) {
                // two columns under 200 dp, three under 280, the battery as a fourth after that
                if (w >= 200.dp) {
                    Stat(ctx.getString(R.string.widget_today), Fmt.bytes(d.today), fg, dim, GlanceModifier.defaultWeight())
                }
                Stat(ctx.getString(R.string.widget_clients), d.clients?.toString() ?: "--", fg, dim, GlanceModifier.defaultWeight())
                Stat(ctx.getString(R.string.widget_temp), Fmt.temp(d.temp), fg, dim, GlanceModifier.defaultWeight())
                if (w >= 280.dp && d.battery != null) {
                    Stat(
                        ctx.getString(R.string.widget_battery),
                        "${d.battery}%" + if (d.charging) "⚡" else "",
                        fg, dim, GlanceModifier.defaultWeight(),
                    )
                }
            }
        }
        if (extra) {
            Spacer(GlanceModifier.height(6.dp))
            Row(modifier = GlanceModifier.fillMaxWidth()) {
                Stat(
                    ctx.getString(R.string.widget_cycle),
                    Fmt.bytes(d.cycleUsed) + (d.cap?.let { " / " + Fmt.bytes(it) } ?: ""),
                    fg, dim, GlanceModifier.defaultWeight(),
                )
                Stat("RSRP", Fmt.dbm(d.rsrp), fg, dim, GlanceModifier.defaultWeight())
            }
        }
        if (updated && (d.updatedAt > 0 || d.refreshing)) {
            Spacer(GlanceModifier.height(2.dp))
            Text(
                if (d.refreshing) ctx.getString(R.string.widget_refreshing)
                else ctx.getString(R.string.widget_updated, DateFormat.getTimeFormat(ctx).format(Date(d.updatedAt))),
                style = TextStyle(color = dim, fontSize = 10.sp),
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun Rate(arrow: String, v: Double?, short: Boolean, fg: ColorProvider, accent: ColorProvider, size: Int, modifier: GlanceModifier) {
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        Text(arrow, style = TextStyle(color = accent, fontSize = size.sp, fontWeight = FontWeight.Bold))
        Text(if (short) Fmt.rateShort(v) else Fmt.rate(v), style = TextStyle(color = fg, fontSize = size.sp, fontWeight = FontWeight.Bold), maxLines = 1)
    }
}

@Composable
private fun Stat(label: String, value: String, fg: ColorProvider, dim: ColorProvider, modifier: GlanceModifier) {
    Column(modifier = modifier) {
        Text(label, style = TextStyle(color = dim, fontSize = 10.sp), maxLines = 1)
        Text(value, style = TextStyle(color = fg, fontSize = 13.sp, fontWeight = FontWeight.Medium), maxLines = 1)
    }
}

private fun bars(n: Int): String = "▂▄▆█".take(n.coerceIn(0, 4)).padEnd(4, '·')

class RefreshAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        // show that the tap landed, then let WorkManager do the network part
        WidgetUpdater.push(context, WidgetUpdater.last(context).copy(refreshing = true))
        WidgetUpdater.refreshSoon(context)
    }
}

class StatusWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = StatusWidget()

    override fun onUpdate(
        context: Context,
        appWidgetManager: android.appwidget.AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        super.onUpdate(context, appWidgetManager, appWidgetIds)
        // a widget just placed shows real values at once instead of waiting for the next period
        WidgetUpdater.refreshSoon(context)
    }

    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        WidgetUpdater.schedule(context)
    }

    override fun onDisabled(context: Context) {
        super.onDisabled(context)
        WidgetUpdater.cancel(context)
    }
}
