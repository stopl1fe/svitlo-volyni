package ua.volyn.svitlo;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.os.Build;
import android.util.TypedValue;
import android.widget.RemoteViews;

import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;

public final class OutageWidget extends AppWidgetProvider {
    private static final String WIDGET_TICK = "ua.volyn.svitlo.WIDGET_TICK";
    static final String OPEN_ADDRESS = "open_widget_address";
    private static final DateTimeFormatter SHORT_DATE = DateTimeFormatter.ofPattern("d MMMM", Schedule.UKRAINIAN);

    @Override public void onUpdate(Context context, AppWidgetManager manager, int[] ids) {
        update(context);
        RefreshJob.install(context);
    }

    @Override public void onReceive(Context context, Intent intent) {
        if (WIDGET_TICK.equals(intent.getAction())) {
            update(context);
        } else {
            super.onReceive(context, intent);
        }
    }

    @Override public void onDisabled(Context context) {
        context.getSystemService(AlarmManager.class).cancel(tickIntent(context));
    }

    @Override public void onAppWidgetOptionsChanged(Context context, AppWidgetManager manager, int id, Bundle options) {
        update(context);
    }

    static void update(Context context) {
        AppWidgetManager manager = AppWidgetManager.getInstance(context);
        int[] ids = manager.getAppWidgetIds(new ComponentName(context, OutageWidget.class));
        if (ids.length == 0) return;

        Store store = new Store(context);
        long now = System.currentTimeMillis();
        Schedule schedule = store.read();
        SavedAddress address = store.widgetAddress();
        int group = address == null ? store.group() : address.group;
        boolean cached = schedule.checkedAt > 0 && (!schedule.fresh(now) || store.lastFailure() != 0);
        Incident.Snapshot snapshot = address == null || address.manual() ? null : store.incidents(address.id());
        Incident primary = snapshot == null ? null : snapshot.primary(now);
        boolean reliable = primary != null && snapshot.fresh(now) && !store.incidentFailure(address.id());
        Incident active = reliable && primary.start <= now ? primary : null;
        for (int id : ids) {
            Bundle size = manager.getAppWidgetOptions(id);
            manager.updateAppWidget(id, layout(context, schedule, group, now, cached, address,
                    size.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 230),
                    size.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 60), active));
        }

        LocalDate today = Schedule.dateAt(now);
        long nextTick = today.plusDays(1).atStartOfDay(Schedule.KYIV).toInstant().toEpochMilli();
        Schedule.Window next = schedule.timing(group, now).closest();
        if (next != null) nextTick = Math.min(nextTick, next.start > now ? next.start : next.end);
        if (schedule.fresh(now)) nextTick = Math.min(nextTick, schedule.checkedAt + Schedule.STALE_AFTER);
        if (reliable) {
            long stamp = snapshot.publishedAt > 0 ? Math.min(snapshot.checkedAt, snapshot.publishedAt) : snapshot.checkedAt;
            nextTick = Math.min(nextTick, stamp + Schedule.STALE_AFTER);
            if (primary.start > now) nextTick = Math.min(nextTick, primary.start);
            if (primary.end > now) nextTick = Math.min(nextTick, primary.end);
        }
        AlarmManager alarm = context.getSystemService(AlarmManager.class);
        if (group >= 0 || reliable) alarm.set(AlarmManager.RTC, nextTick, tickIntent(context));
        else alarm.cancel(tickIntent(context));
    }

    static RemoteViews layout(Context context, Schedule schedule, int group, long now, boolean cached,
                              SavedAddress address, int width, int height) {
        return layout(context, schedule, group, now, cached, address, width, height, null);
    }

    static RemoteViews layout(Context context, Schedule schedule, int group, long now, boolean cached,
                              SavedAddress address, int width, int height, Incident incident) {
        RemoteViews views = new RemoteViews(context.getPackageName(), R.layout.outage_widget);
        String title = "Найближче відключення";
        String time;
        String detail;
        Schedule.Timing timing = schedule.timing(group, now);
        LocalDate today = Schedule.dateAt(now);
        boolean narrow = width < 205;
        boolean tall = height >= 112;
        String queue = group < 0 ? "" : "Підчерга " + Schedule.groupName(group);
        if (address != null && !address.name.isEmpty()) {
            queue = address.name + (narrow || group < 0 ? "" : " · " + Schedule.groupName(group));
        }
        if (incident != null) {
            cached = false;
            title = incident.repair ? "Ремонтні роботи" : "Аварійна перерва";
            boolean known = incident.end > now;
            String nextDay = known && !Schedule.dateAt(incident.end).equals(today)
                    ? when(incident.end, today) + " · " : "";
            time = known ? "Орієнт. до " + clock(incident.end) : "Час уточнюють";
            detail = nextDay + (address == null ? queue : address.name.isEmpty() ? address.address.street + ", "
                    + address.address.house : address.name);
        } else if (group < 0) {
            title = "Світло Волині";
            time = address == null ? "Додайте адресу" : "Без підчерги";
            detail = queue.isEmpty() ? (address == null ? "Відкрити застосунок" : "Лише перерви за адресою") : queue;
        } else if (timing.active != null) {
            title = "Відключення за графіком";
            time = "До " + clock(timing.active.end);
            detail = when(timing.active.end, today) + " · " + queue;
        } else if (timing.upcoming != null) {
            Schedule.Window next = timing.upcoming;
            time = clock(next.start) + (narrow ? "–" : " – ") + clock(next.end);
            detail = when(next.start, today) + " · " + queue;
        } else {
            Schedule.Day day = schedule.day(today);
            boolean known = day != null && day.off[group] >= 0;
            title = known ? "До кінця дня" : "На сьогодні";
            time = known ? "Відключень немає" : "Очікуємо графік";
            detail = queue;
        }
        Palette colors = new Palette(context);
        views.setInt(android.R.id.background, "setBackgroundResource",
                colors.light ? R.drawable.widget_light : R.drawable.widget_surface);
        views.setTextColor(R.id.widget_title, incident == null ? colors.AMBER : colors.ALERT);
        views.setTextColor(R.id.widget_time, colors.TEXT);
        views.setTextColor(R.id.widget_detail, colors.MUTED);
        float fontScale = context.getResources().getConfiguration().fontScale;
        boolean compact = width < 252 && Build.VERSION.SDK_INT >= 31 && width >= 172 && fontScale <= 1.05f;
        boolean withIcon = compact || (width >= 252 && fontScale <= 1.2f);
        boolean broad = width >= 340 && fontScale <= 1.18f;
        boolean roomy = height >= 80 && width >= 245;
        int markWidth = Build.VERSION.SDK_INT < 31 ? 54 : compact ? 36 : broad && roomy ? 72 : tall ? 62 : 54;
        Schedule.Window window = timing.closest();
        boolean duration = incident == null && broad && window != null;
        views.setViewVisibility(R.id.widget_duration_panel, duration ? View.VISIBLE : View.GONE);
        if (duration) {
            String value = window.durationLabel();
            views.setTextColor(R.id.widget_duration_label, colors.MUTED);
            views.setTextColor(R.id.widget_duration, colors.AMBER);
            views.setTextViewText(R.id.widget_duration, value);
            views.setTextViewTextSize(R.id.widget_duration, TypedValue.COMPLEX_UNIT_SP,
                    fit(context, value, 80, roomy ? 22 : 18));
        }
        views.setViewVisibility(R.id.widget_mark, withIcon ? View.VISIBLE : View.GONE);
        if (withIcon && incident != null) {
            Bitmap warning = Bitmap.createBitmap(160, 160, Bitmap.Config.ARGB_8888);
            Drawable icon = context.getDrawable(R.drawable.ic_warning).mutate();
            icon.setTint(colors.ALERT);
            icon.setBounds(18, 18, 142, 142);
            icon.draw(new Canvas(warning));
            views.setImageViewBitmap(R.id.widget_mark, warning);
        } else if (withIcon) {
            if (Build.VERSION.SDK_INT >= 31) {
                views.setViewLayoutWidth(R.id.widget_mark, markWidth, TypedValue.COMPLEX_UNIT_DIP);
            }
            views.setImageViewBitmap(R.id.widget_mark, mark(context, colors, timing, now));
        }
        if (compact && !cached && incident == null) {
            if (window != null) title = timing.active != null ? "За графіком" : "Відключення";
            detail = detail.replace("Підчерга ", "");
        }
        int space = width - 20 - (withIcon ? markWidth + 9 : 0) - (duration ? 82 : 0);
        int small = roomy ? (tall ? 16 : 14) : height <= 56 ? 10 : 11;
        String heading = cached && group >= 0 && narrow ? "Збережений графік" : title;
        views.setTextViewTextSize(R.id.widget_title, TypedValue.COMPLEX_UNIT_SP,
                fit(context, heading, space, small));
        boolean hasTime = timing.closest() != null;
        int timeSize = hasTime ? (narrow ? 19 : tall ? 36 : roomy ? 31 : 22) : (narrow ? 15 : roomy ? 24 : 17);
        views.setTextViewTextSize(R.id.widget_time, TypedValue.COMPLEX_UNIT_SP,
                fit(context, time, space, height <= 56 ? Math.min(18, timeSize) : timeSize));
        views.setTextViewTextSize(R.id.widget_detail, TypedValue.COMPLEX_UNIT_SP, roomy ? (tall ? 15 : 13) : Math.min(11, small));
        views.setTextViewText(R.id.widget_title, heading);
        views.setTextViewText(R.id.widget_time, time);
        views.setTextViewText(R.id.widget_detail, cached && !narrow && group >= 0 ? detail + " · збережено" : detail);
        Intent launch = new Intent(context, MainActivity.class)
                .setFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        if (incident != null) launch.putExtra("show_incidents", true);
        if (address != null) launch.putExtra(OPEN_ADDRESS, address.id());
        views.setOnClickPendingIntent(android.R.id.background, PendingIntent.getActivity(context, 71, launch,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));
        return views;
    }

    private static float fit(Context context, String text, int width, int size) {
        android.util.DisplayMetrics metrics = context.getResources().getDisplayMetrics();
        android.graphics.Paint paint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        paint.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        paint.setTextSize(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, size, metrics));
        return Math.max(9, size * Math.min(1, (width - 3) * metrics.density / paint.measureText(text)));
    }

    private static Bitmap mark(Context context, Palette colors, Schedule.Timing timing, long now) {
        Bitmap bitmap = Bitmap.createBitmap(300, 220, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        Schedule.Window next = timing.closest();
        long target = next == null ? now : timing.active == null ? next.start : next.end;
        PowerDial.drawArc(canvas, colors, 150, 164, 143,
                Math.min(1f, (target - now) / 21600000f), next != null);
        Drawable bolt = context.getDrawable(R.drawable.ic_bolt).mutate();
        bolt.setTint(colors.GOLD);
        bolt.setBounds(74, 60, 226, 212);
        bolt.draw(canvas);
        return bitmap;
    }

    private static PendingIntent tickIntent(Context context) {
        Intent refresh = new Intent(context, OutageWidget.class).setAction(WIDGET_TICK);
        return PendingIntent.getBroadcast(context, 72, refresh,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private static String clock(long time) {
        return Schedule.CLOCK.format(Instant.ofEpochMilli(time));
    }

    private static String when(long time, LocalDate today) {
        LocalDate date = Schedule.dateAt(time);
        if (date.equals(today)) return "Сьогодні";
        if (date.equals(today.plusDays(1))) return "Завтра";
        return SHORT_DATE.format(date);
    }
}
