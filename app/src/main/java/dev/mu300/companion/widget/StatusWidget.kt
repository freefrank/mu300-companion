package dev.mu300.companion.widget

import android.content.Context
import android.text.format.DateFormat
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.glance.ColorFilter
import androidx.glance.appwidget.appWidgetBackground
import androidx.glance.color.ColorProvider
import androidx.glance.layout.Box
import androidx.glance.layout.ColumnScope
import dev.mu300.companion.data.Cooling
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
import androidx.glance.text.TextAlign
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import dev.mu300.companion.R
import dev.mu300.companion.data.Fmt
import dev.mu300.companion.ui.Appearance
import dev.mu300.companion.ui.MainActivity
import java.util.Date

class StatusWidget : GlanceAppWidget() {

    // laid out for the real size, so the rows grow with the widget instead of leaving bands of empty space
    // (Responsive only ever tells a layout which of a few sizes it is in, never how much bigger it really is)
    override val sizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        provideContent {
            GlanceTheme {
                val json = currentState<Preferences>()[WidgetUpdater.KEY]
                val data = if (json != null) WidgetData.fromJson(json) else WidgetUpdater.last(context)
                Content(data)
            }
        }
    }
}

/** Amber for a reading near thermal-guard's alarm or a low battery, on the light and the dark widget. */
private val Warn = ColorProvider(day = Color(0xFF925100), night = Color(0xFFFFB95C))

@Composable
private fun Content(d: WidgetData) {
    // the app's own language also below Android 13, where per-app locales do not reach widgets
    val ctx = Appearance.localized(LocalContext.current)
    val size = LocalSize.current
    val l = WidgetLayout.of(size.width.value, size.height.value, ctx.resources.configuration.fontScale)
    Column(
        modifier = GlanceModifier.fillMaxSize()
            .appWidgetBackground()
            .background(GlanceTheme.colors.widgetBackground)
            .cornerRadius(20.dp)
            // 8 dp on top: the 32 dp refresh target already leaves 7 dp of air above its icon
            .padding(start = l.side.dp, end = l.side.dp, top = l.top.dp, bottom = l.bottom.dp)
            .clickable(actionStartActivity<MainActivity>()),
        // what height the rows do not use stays outside them, the same above and below
        verticalAlignment = Alignment.CenterVertically,
    ) {
        when {
            !d.configured -> Text(
                ctx.getString(R.string.widget_not_configured),
                style = TextStyle(color = GlanceTheme.colors.onSurface, fontSize = 13.sp),
            )
            l.kind == WidgetLayout.Kind.ROW -> OneRow(d, l.rateSp)
            l.kind == WidgetLayout.Kind.TINY -> Tiny(d, l.rateSp)
            else -> Full(ctx, d, l, width = size.width.value - 2 * l.side)
        }
    }
}

/** 2x1: the two rates, one under the other. */
@Composable
private fun Tiny(d: WidgetData, rate: Float) {
    Rate(R.drawable.ic_arrow_down, d.down, d.online, GlanceTheme.colors.primary, rate, GlanceModifier)
    Spacer(GlanceModifier.height(2.dp))
    Rate(R.drawable.ic_arrow_up, d.up, d.online, GlanceTheme.colors.tertiary, rate, GlanceModifier)
}

/** 4x1: signal, both rates and the temperature on one line. */
@Composable
private fun OneRow(d: WidgetData, rate: Float) {
    Row(modifier = GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        if (d.online) {
            Image(
                provider = ImageProvider(SIGNAL[d.bars.coerceIn(0, 4)]),
                contentDescription = null,
                modifier = GlanceModifier.size(18.dp, 16.dp),
                colorFilter = ColorFilter.tint(GlanceTheme.colors.primary),
            )
            Spacer(GlanceModifier.width(10.dp))
        }
        Rate(R.drawable.ic_arrow_down, d.down, d.online, GlanceTheme.colors.primary, rate, GlanceModifier.defaultWeight())
        Rate(R.drawable.ic_arrow_up, d.up, d.online, GlanceTheme.colors.tertiary, rate, GlanceModifier.defaultWeight())
        val temp = d.soc ?: d.temp
        Text(
            Fmt.temp(temp),
            style = TextStyle(color = tempColor(temp, d.online) ?: GlanceTheme.colors.onSurface, fontSize = (rate * 0.6f).sp, fontWeight = FontWeight.Medium),
            maxLines = 1,
        )
    }
}

@Composable
private fun tempColor(c: Double?, online: Boolean): ColorProvider? = when {
    !online -> GlanceTheme.colors.onSurfaceVariant
    else -> when (Cooling.chipLevel(c)) {
        Cooling.Level.HOT -> GlanceTheme.colors.error
        Cooling.Level.WARN -> Warn
        Cooling.Level.OK -> null
    }
}

/** Everything from 2x2 up, sized by [l]. */
@Composable
private fun ColumnScope.Full(ctx: Context, d: WidgetData, l: WidgetLayout, width: Float) {
    val k = l.scale
    val narrow = l.stats == 2
    val fs = ctx.resources.configuration.fontScale
    val fg = GlanceTheme.colors.onSurface
    val dim = GlanceTheme.colors.onSurfaceVariant
    // header: signal, network (and operator when wide), the time of the values, refresh
    Row(modifier = GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        if (d.online) {
            Image(
                provider = ImageProvider(SIGNAL[d.bars.coerceIn(0, 4)]),
                contentDescription = null,
                modifier = GlanceModifier.size((18 * k).dp, (16 * k).dp),
                colorFilter = ColorFilter.tint(GlanceTheme.colors.primary),
            )
            Spacer(GlanceModifier.width(8.dp))
        }
        val time = when {
            d.refreshing -> ctx.getString(R.string.widget_refreshing)
            d.updatedAt > 0 -> DateFormat.getTimeFormat(ctx).format(Date(d.updatedAt))
            else -> null
        }?.takeIf { !narrow }
        // the room the title has once the signal, the time and the refresh target have theirs; it gets smaller rather
        // than cut, and the operator only shows where it fits whole
        val room = width - (if (d.online) 18 * k + 8 else 0f) - l.headerHeight -
            (time?.let { 8 + textWidth(it, l.smallSp, fs) } ?: 0f)
        // the band goes before the title gets small
        val full = listOfNotNull(d.rat, d.band).joinToString(" · ").ifEmpty { d.name ?: "MU300" }
        val network = if (narrow || textWidth(full, l.headerSp * 0.9f, fs) > room) d.rat ?: full else full
        val title = if (d.online) network else ctx.getString(R.string.widget_offline)
        val titleSp = minOf(l.headerSp, l.headerSp * room / textWidth(title, l.headerSp, fs)).coerceAtLeast(11f)
        val operator = d.operator?.let { "  " + Fmt.operator(it) }?.takeIf {
            d.online && textWidth(title, titleSp, fs) + textWidth(it, 12 * k, fs) <= room
        }
        // the weighted text gives way first, so the time and the refresh icon always keep their room
        Text(
            title,
            style = TextStyle(
                color = if (d.online) fg else GlanceTheme.colors.error,
                fontSize = titleSp.sp, fontWeight = FontWeight.Medium,
            ),
            maxLines = 1,
            modifier = if (operator == null) GlanceModifier.defaultWeight() else GlanceModifier,
        )
        if (operator != null) {
            Text(
                operator,
                style = TextStyle(color = dim, fontSize = (12 * k).sp),
                maxLines = 1,
                modifier = GlanceModifier.defaultWeight(),
            )
        }
        if (time != null) {
            Text(time, style = TextStyle(color = dim, fontSize = l.smallSp.sp), maxLines = 1, modifier = GlanceModifier.padding(start = 8.dp))
        }
        // a 32 dp target around the 18 dp icon, so a tap near it does not open the app instead
        Box(
            modifier = GlanceModifier.size(l.headerHeight.dp).clickable(actionRunCallback<RefreshAction>()),
            contentAlignment = Alignment.CenterEnd,
        ) {
            Image(
                provider = ImageProvider(R.drawable.ic_refresh),
                contentDescription = ctx.getString(R.string.refresh),
                modifier = GlanceModifier.size((18 * k).dp),
                colorFilter = ColorFilter.tint(dim),
            )
        }
    }
    Spacer(GlanceModifier.height(l.gap.dp))
    // the rates: a big number with a small unit, as big as the widget allows
    if (l.stacked) {
        Rate(R.drawable.ic_arrow_down, d.down, d.online, GlanceTheme.colors.primary, l.rateSp, GlanceModifier)
        Rate(R.drawable.ic_arrow_up, d.up, d.online, GlanceTheme.colors.tertiary, l.rateSp, GlanceModifier)
    } else {
        // download on the left edge, upload on the right one, like every other row
        Row(modifier = GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Rate(R.drawable.ic_arrow_down, d.down, d.online, GlanceTheme.colors.primary, l.rateSp, GlanceModifier)
            Spacer(GlanceModifier.defaultWeight())
            Rate(R.drawable.ic_arrow_up, d.up, d.online, GlanceTheme.colors.tertiary, l.rateSp, GlanceModifier)
        }
    }
    Spacer(GlanceModifier.height(l.gap.dp))
    // the numbers: clients, battery (else today's data), temperature; today's data as a fourth when wide
    Row(modifier = GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
        val labels = l.labels
        // first number on the left edge, last on the right, the gaps between them equal; 2x2 keeps two equal halves
        val cell = if (narrow) GlanceModifier.defaultWeight() else GlanceModifier
        val cells = mutableListOf<@Composable () -> Unit>()
        if (l.stats == 4 || (d.battery == null && l.stats == 3 && !l.footer)) {
            cells += { Stat(ctx.getString(R.string.widget_today), Fmt.bytes(d.today), d.online, labels, cell, size = l.statSp, labelSize = l.labelSp) }
        }
        if (!narrow || d.battery == null) {
            cells += { Stat(ctx.getString(R.string.widget_clients), d.clients?.toString() ?: "—", d.online, labels, cell, size = l.statSp, labelSize = l.labelSp) }
        }
        d.battery?.let { b -> cells += { BatteryStat(ctx, b, d, labels, cell, l.statSp, l.labelSp) } }
        val temp = d.soc ?: d.temp
        cells += {
            Stat(
                if (d.soc != null) "SoC" else ctx.getString(R.string.widget_temp),
                Fmt.temp(temp), d.online, labels, cell,
                color = tempColor(temp, true), size = l.statSp, labelSize = l.labelSp,
            )
        }
        cells.forEachIndexed { i, c ->
            if (i > 0 && !narrow) Spacer(GlanceModifier.defaultWeight())
            c()
        }
    }
    if (l.footer) {
        // what is not among the numbers: the cycle and RSRP when today's data is one of them, else today and the cycle
        Spacer(GlanceModifier.height((WidgetLayout.FOOTER_GAP * k).dp))
        val small = TextStyle(color = dim, fontSize = l.smallSp.sp)
        val today = ctx.getString(R.string.widget_today) + " " + Fmt.bytes(d.today)
        val beside = if (l.stats == 4) d.rsrp?.takeIf { d.online }?.let { Fmt.dbm(it) } else today.takeIf { !narrow }
        // the cap only where it fits whole next to the other text
        val used = ctx.getString(R.string.widget_cycle) + " " + Fmt.bytes(d.cycleUsed)
        val withCap = d.cap?.let { "$used / " + Fmt.bytes(it) }
        fun fits(text: String) = textWidth(text, l.smallSp, fs) + (beside?.let { 8 + textWidth(it, l.smallSp, fs) } ?: 0f) <= width
        // whole or not at all: the cap first, then the cycle itself
        val cycle = withCap?.takeIf { fits(it) } ?: used.takeIf { fits(it) }
        Row(modifier = GlanceModifier.fillMaxWidth()) {
            if (l.stats == 4) {
                Text(cycle ?: "", style = small, maxLines = 1, modifier = GlanceModifier.defaultWeight())
                if (d.online && d.rsrp != null) Text(Fmt.dbm(d.rsrp), style = small, maxLines = 1, modifier = GlanceModifier.padding(start = 8.dp))
            } else {
                Text(today, style = small, maxLines = 1)
                if (!narrow && cycle != null) {
                    Text(
                        cycle,
                        style = TextStyle(color = dim, fontSize = l.smallSp.sp, textAlign = TextAlign.End),
                        maxLines = 1,
                        modifier = GlanceModifier.defaultWeight().padding(start = 8.dp),
                    )
                }
            }
        }
    }
}

/** Rough width of a line of text in dp: a Chinese character a full em, anything else a little over half. */
private fun textWidth(text: String, sp: Float, fontScale: Float): Float =
    text.sumOf { if (it.code >= 0x2E80) 1.0 else 0.58 }.toFloat() * sp * fontScale

@Composable
private fun Rate(icon: Int, v: Double?, online: Boolean, tint: ColorProvider, size: Float, modifier: GlanceModifier) {
    // a rate from before the device went away is not a rate now
    val (num, unit) = Fmt.rateParts(if (online) v else null)
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        Image(
            provider = ImageProvider(icon),
            contentDescription = null,
            modifier = GlanceModifier.size((size * 0.7f).dp),
            colorFilter = ColorFilter.tint(if (online) tint else GlanceTheme.colors.onSurfaceVariant),
        )
        Spacer(GlanceModifier.width(3.dp))
        Text(
            num,
            style = TextStyle(
                color = if (online) GlanceTheme.colors.onSurface else GlanceTheme.colors.onSurfaceVariant,
                fontSize = size.sp, fontWeight = FontWeight.Bold,
            ),
            maxLines = 1,
        )
        if (unit.isNotEmpty()) {
            Spacer(GlanceModifier.width(3.dp))
            Text(unit, style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant, fontSize = (size / 2 + 2).sp), maxLines = 1)
        }
    }
}

@Composable
private fun Stat(
    label: String,
    value: String,
    online: Boolean,
    withLabel: Boolean,
    modifier: GlanceModifier,
    color: ColorProvider? = null,
    size: Float = 14f,
    labelSize: Float = 11f,
) {
    val fg = if (!online) GlanceTheme.colors.onSurfaceVariant else color ?: GlanceTheme.colors.onSurface
    if (withLabel) {
        Column(modifier = modifier) {
            Text(label, style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant, fontSize = labelSize.sp), maxLines = 1)
            Text(value, style = TextStyle(color = fg, fontSize = size.sp, fontWeight = FontWeight.Medium), maxLines = 1)
        }
    } else {
        // a small widget: "label value" on one line
        Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
            Text(label + " ", style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant, fontSize = 11.sp), maxLines = 1)
            Text(value, style = TextStyle(color = fg, fontSize = size.sp, fontWeight = FontWeight.Medium), maxLines = 1)
        }
    }
}

@Composable
private fun BatteryStat(ctx: Context, b: Int, d: WidgetData, withLabel: Boolean, modifier: GlanceModifier, size: Float, labelSize: Float) {
    val low = when {
        d.charging || d.full -> null
        b <= 10 -> GlanceTheme.colors.error
        b <= 20 -> Warn
        else -> null
    }
    Row(modifier = modifier, verticalAlignment = Alignment.Bottom) {
        Stat(ctx.getString(R.string.widget_battery), "$b%", d.online, withLabel, GlanceModifier, color = low, size = size, labelSize = labelSize)
        if (d.charging) {
            Image(
                provider = ImageProvider(R.drawable.ic_bolt),
                contentDescription = ctx.getString(R.string.bat_charging),
                modifier = GlanceModifier.size((size + 2).dp),
                colorFilter = ColorFilter.tint(GlanceTheme.colors.primary),
            )
        }
    }
}

private val SIGNAL = intArrayOf(
    R.drawable.ic_signal_0, R.drawable.ic_signal_1, R.drawable.ic_signal_2, R.drawable.ic_signal_3, R.drawable.ic_signal_4,
)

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
