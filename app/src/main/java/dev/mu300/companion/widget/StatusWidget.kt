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

    // Glance composes once per size below and the launcher shows the largest that fits: a check in Content can only
    // tell these sizes apart, so each layout below has a size of its own
    override val sizeMode = SizeMode.Responsive(setOf(TINY, ROW, SQUARE, MEDIUM, MEDIUM_TALL, ROOMY, WIDE, LARGE))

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
        /** Two rates, one under the other (2x1). */
        val TINY = DpSize(110.dp, 48.dp)
        /** One line: signal, rates, temperature (4x1). */
        val ROW = DpSize(250.dp, 48.dp)
        /** Network, the rates one under the other, two numbers (2x2). */
        val SQUARE = DpSize(140.dp, 110.dp)
        /** Network, rates, three numbers (a small 3x2). */
        val MEDIUM = DpSize(180.dp, 110.dp)
        /** The same with labels over the numbers and more room (a tall 3x2). */
        val MEDIUM_TALL = DpSize(180.dp, 140.dp)
        /** A tall 3x2 on most phones (210 to 249 dp): bigger rates and a footer with today's data and the cycle. */
        val ROOMY = DpSize(210.dp, 140.dp)
        /** Operator in the header, four numbers (4x2 on most launchers, and 3x2 on large phones). */
        val WIDE = DpSize(250.dp, 110.dp)
        /** All of it, with the billing cycle and RSRP in a footer (4x2 and larger). */
        val LARGE = DpSize(250.dp, 150.dp)
    }
}

/** Amber for a reading near thermal-guard's alarm or a low battery, on the light and the dark widget. */
private val Warn = ColorProvider(day = Color(0xFF925100), night = Color(0xFFFFB95C))

@Composable
private fun Content(d: WidgetData) {
    // the app's own language also below Android 13, where per-app locales do not reach widgets
    val ctx = Appearance.localized(LocalContext.current)
    val size = LocalSize.current
    val wide = size.width >= WidgetSizes.WIDE_DP
    val tall = size.height >= WidgetSizes.TALL_DP
    val short = size.height < WidgetSizes.SQUARE_H
    val side = if (wide || size.width >= WidgetSizes.ROOMY_DP) 16.dp else 12.dp
    Column(
        modifier = GlanceModifier.fillMaxSize()
            .appWidgetBackground()
            .background(GlanceTheme.colors.widgetBackground)
            .cornerRadius(20.dp)
            .padding(
                // 16 dp where the rates have room for it; 12 dp below 210 dp, where "12.4 MB/s" twice needs the width
                start = side,
                end = side,
                // less on top: the 32 dp refresh target already leaves 7 dp of air above its icon
                top = if (short) 6.dp else 8.dp,
                bottom = if (short) 6.dp else 12.dp,
            )
            .clickable(actionStartActivity<MainActivity>()),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        when {
            !d.configured -> Text(
                ctx.getString(R.string.widget_not_configured),
                style = TextStyle(color = GlanceTheme.colors.onSurface, fontSize = 13.sp),
            )
            short -> if (wide) OneRow(d) else Tiny(d)
            size.width < WidgetSizes.MEDIUM_DP -> Full(ctx, d, wide = false, tall = tall, narrow = true)
            else -> Full(ctx, d, wide, tall, roomy = !wide && tall && size.width >= WidgetSizes.ROOMY_DP)
        }
    }
}

/** 2x1: the two rates, one under the other. */
@Composable
private fun Tiny(d: WidgetData) {
    Rate(R.drawable.ic_arrow_down, d.down, d.online, GlanceTheme.colors.primary, 16, GlanceModifier)
    Spacer(GlanceModifier.height(2.dp))
    Rate(R.drawable.ic_arrow_up, d.up, d.online, GlanceTheme.colors.tertiary, 16, GlanceModifier)
}

/** 4x1: signal, both rates and the temperature on one line. */
@Composable
private fun OneRow(d: WidgetData) {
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
        Rate(R.drawable.ic_arrow_down, d.down, d.online, GlanceTheme.colors.primary, 18, GlanceModifier.defaultWeight())
        Rate(R.drawable.ic_arrow_up, d.up, d.online, GlanceTheme.colors.tertiary, 18, GlanceModifier.defaultWeight())
        val temp = d.soc ?: d.temp
        Text(
            Fmt.temp(temp),
            style = TextStyle(color = tempColor(temp, d.online) ?: GlanceTheme.colors.onSurface, fontSize = 14.sp, fontWeight = FontWeight.Medium),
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

/** Everything from 2x2 up; [narrow] (2x2) stacks the rates and keeps two numbers. */
@Composable
private fun ColumnScope.Full(
    ctx: Context,
    d: WidgetData,
    wide: Boolean,
    tall: Boolean,
    narrow: Boolean = false,
    roomy: Boolean = false,
) {
    val fg = GlanceTheme.colors.onSurface
    val dim = GlanceTheme.colors.onSurfaceVariant
    // header: signal, network (and operator when wide), the time of the values, refresh
    Row(modifier = GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        if (d.online) {
            Image(
                provider = ImageProvider(SIGNAL[d.bars.coerceIn(0, 4)]),
                contentDescription = null,
                modifier = GlanceModifier.size(18.dp, 16.dp),
                colorFilter = ColorFilter.tint(GlanceTheme.colors.primary),
            )
            Spacer(GlanceModifier.width(8.dp))
        }
        val network = (if (narrow) listOfNotNull(d.rat) else listOfNotNull(d.rat, d.band)).joinToString(" · ").ifEmpty { d.name ?: "MU300" }
        // the weighted text gives way first, so the time and the refresh icon always keep their room
        val operator = d.operator?.takeIf { wide && d.online }
        Text(
            if (d.online) network else ctx.getString(R.string.widget_offline),
            style = TextStyle(
                color = if (d.online) fg else GlanceTheme.colors.error,
                fontSize = 13.sp, fontWeight = FontWeight.Medium,
            ),
            maxLines = 1,
            modifier = if (operator == null) GlanceModifier.defaultWeight() else GlanceModifier,
        )
        if (operator != null) {
            Text(
                "  " + Fmt.operator(operator),
                style = TextStyle(color = dim, fontSize = 12.sp),
                maxLines = 1,
                modifier = GlanceModifier.defaultWeight(),
            )
        }
        val time = when {
            d.refreshing -> ctx.getString(R.string.widget_refreshing)
            d.updatedAt > 0 -> DateFormat.getTimeFormat(ctx).format(Date(d.updatedAt))
            else -> null
        }
        if (time != null && !narrow) {
            Text(time, style = TextStyle(color = dim, fontSize = 11.sp), maxLines = 1, modifier = GlanceModifier.padding(start = 8.dp))
        }
        // a 32 dp target around the 18 dp icon, so a tap near it does not open the app instead
        Box(
            modifier = GlanceModifier.size(32.dp).clickable(actionRunCallback<RefreshAction>()),
            contentAlignment = Alignment.CenterEnd,
        ) {
            Image(
                provider = ImageProvider(R.drawable.ic_refresh),
                contentDescription = ctx.getString(R.string.refresh),
                modifier = GlanceModifier.size(18.dp),
                colorFilter = ColorFilter.tint(dim),
            )
        }
    }
    Spacer(GlanceModifier.defaultWeight())
    // the rates: a big number with a small unit
    // each rate gets half the width less padding: at 180 dp (78 dp each) "12.4 MB/s" fits at 17 sp, at 210 dp (93 dp) at 20 sp
    val big = if (wide && tall) 26 else if (wide) 22 else if (roomy) 20 else 17
    if (narrow) {
        Rate(R.drawable.ic_arrow_down, d.down, d.online, GlanceTheme.colors.primary, 20, GlanceModifier)
        Rate(R.drawable.ic_arrow_up, d.up, d.online, GlanceTheme.colors.tertiary, 20, GlanceModifier)
    } else {
        // download on the left edge, upload on the right one, like every other row
        Row(modifier = GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Rate(R.drawable.ic_arrow_down, d.down, d.online, GlanceTheme.colors.primary, big, GlanceModifier)
            Spacer(GlanceModifier.defaultWeight())
            Rate(R.drawable.ic_arrow_up, d.up, d.online, GlanceTheme.colors.tertiary, big, GlanceModifier)
        }
    }
    Spacer(GlanceModifier.defaultWeight())
    // the numbers: clients, battery (else today's data), temperature; today's data as a fourth when wide
    Row(modifier = GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
        // labels over the numbers: three of them fit in 148 dp, "label value" on one line does not
        val labels = !narrow
        // first number on the left edge, last on the right, the gaps between them equal; 2x2 keeps two equal halves
        val cell = if (narrow) GlanceModifier.defaultWeight() else GlanceModifier
        val cells = mutableListOf<@Composable () -> Unit>()
        if (wide || (d.battery == null && !narrow)) {
            cells += { Stat(ctx.getString(R.string.widget_today), Fmt.bytes(d.today), d.online, labels, cell) }
        }
        if (!narrow || d.battery == null) {
            cells += { Stat(ctx.getString(R.string.widget_clients), d.clients?.toString() ?: "—", d.online, labels, cell) }
        }
        d.battery?.let { b -> cells += { BatteryStat(ctx, b, d, labels, cell) } }
        val temp = d.soc ?: d.temp
        cells += {
            Stat(
                if (d.soc != null) "SoC" else ctx.getString(R.string.widget_temp),
                Fmt.temp(temp), d.online, labels, cell,
                color = tempColor(temp, true),
            )
        }
        cells.forEachIndexed { i, c ->
            if (i > 0 && !narrow) Spacer(GlanceModifier.defaultWeight())
            c()
        }
    }
    if (roomy) {
        // today's data is not among the three numbers here, so it goes in the footer with the cycle
        Spacer(GlanceModifier.height(6.dp))
        Row(modifier = GlanceModifier.fillMaxWidth()) {
            Text(
                ctx.getString(R.string.widget_today) + " " + Fmt.bytes(d.today),
                style = TextStyle(color = dim, fontSize = 11.sp),
                maxLines = 1,
            )
            Text(
                ctx.getString(R.string.widget_cycle) + " " + Fmt.bytes(d.cycleUsed) + (d.cap?.let { " / " + Fmt.bytes(it) } ?: ""),
                style = TextStyle(color = dim, fontSize = 11.sp, textAlign = TextAlign.End),
                maxLines = 1,
                modifier = GlanceModifier.defaultWeight().padding(start = 8.dp),
            )
        }
    }
    if (wide && tall) {
        Spacer(GlanceModifier.height(6.dp))
        Row(modifier = GlanceModifier.fillMaxWidth()) {
            Text(
                ctx.getString(R.string.widget_cycle) + " " + Fmt.bytes(d.cycleUsed) + (d.cap?.let { " / " + Fmt.bytes(it) } ?: ""),
                style = TextStyle(color = dim, fontSize = 11.sp),
                maxLines = 1,
                modifier = GlanceModifier.defaultWeight(),
            )
            if (d.online && d.rsrp != null) Text(Fmt.dbm(d.rsrp), style = TextStyle(color = dim, fontSize = 11.sp), maxLines = 1)
        }
    }
}

@Composable
private fun Rate(icon: Int, v: Double?, online: Boolean, tint: ColorProvider, size: Int, modifier: GlanceModifier) {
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
) {
    val fg = if (!online) GlanceTheme.colors.onSurfaceVariant else color ?: GlanceTheme.colors.onSurface
    if (withLabel) {
        Column(modifier = modifier) {
            Text(label, style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant, fontSize = 11.sp), maxLines = 1)
            Text(value, style = TextStyle(color = fg, fontSize = 14.sp, fontWeight = FontWeight.Medium), maxLines = 1)
        }
    } else {
        // a small widget: "label value" on one line
        Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
            Text(label + " ", style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant, fontSize = 11.sp), maxLines = 1)
            Text(value, style = TextStyle(color = fg, fontSize = 13.sp, fontWeight = FontWeight.Medium), maxLines = 1)
        }
    }
}

@Composable
private fun BatteryStat(ctx: Context, b: Int, d: WidgetData, withLabel: Boolean, modifier: GlanceModifier) {
    val low = when {
        d.charging || d.full -> null
        b <= 10 -> GlanceTheme.colors.error
        b <= 20 -> Warn
        else -> null
    }
    Row(modifier = modifier, verticalAlignment = Alignment.Bottom) {
        Stat(ctx.getString(R.string.widget_battery), "$b%", d.online, withLabel, GlanceModifier, color = low)
        if (d.charging) {
            Image(
                provider = ImageProvider(R.drawable.ic_bolt),
                contentDescription = ctx.getString(R.string.bat_charging),
                modifier = GlanceModifier.size(16.dp),
                colorFilter = ColorFilter.tint(GlanceTheme.colors.primary),
            )
        }
    }
}

private val SIGNAL = intArrayOf(
    R.drawable.ic_signal_0, R.drawable.ic_signal_1, R.drawable.ic_signal_2, R.drawable.ic_signal_3, R.drawable.ic_signal_4,
)

/** The size thresholds of the layouts, the same numbers as the sizes in [StatusWidget]. */
private object WidgetSizes {
    val MEDIUM_DP = StatusWidget.MEDIUM.width
    val SQUARE_H = StatusWidget.SQUARE.height
    val WIDE_DP = StatusWidget.WIDE.width
    val TALL_DP = StatusWidget.MEDIUM_TALL.height
    val ROOMY_DP = StatusWidget.ROOMY.width
}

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
