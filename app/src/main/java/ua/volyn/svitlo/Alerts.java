package ua.volyn.svitlo;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.service.notification.StatusBarNotification;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

final class Alerts {
    private static final String CHANNEL = "outages";
    private static final String INCIDENT_CHANNEL = "address_outages";
    private static final String GROUP_TAG = "group/";
    private static final String ADDRESS_TAG = "address/";
    static final String OPEN_INCIDENT_ADDRESS = "open_incident_address";
    static final String OPEN_DATE = "open_graph_date";
    static final String OPEN_SCHEDULE_GROUP = "open_schedule_group";
    private static final int REMINDER_ID = 31;
    private static final int UPDATE_ID = 32;
    static final int INCIDENT_ID = 34;
    static final int TOMORROW_ID = 35;
    static final int START_ID = 36;
    static final int RESTORE_ID = 37;
    static final String REMINDER_ACTION = "ua.volyn.svitlo.REMINDER";

    static void createChannel(Context context) {
        NotificationChannel channel = new NotificationChannel(CHANNEL, "Графік відключень",
                NotificationManager.IMPORTANCE_HIGH);
        channel.setDescription("Нагадування та зміни для вашої підчерги");
        NotificationChannel incidents = new NotificationChannel(INCIDENT_CHANNEL,
                "Перерви за адресою", NotificationManager.IMPORTANCE_HIGH);
        incidents.setDescription("Нові аварійні та ремонтні відключення за збереженою адресою");
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        manager.createNotificationChannel(channel);
        manager.createNotificationChannel(incidents);
    }

    static boolean enabled(Context context) {
        return enabled(context, CHANNEL);
    }

    static boolean incidentsEnabled(Context context) {
        return enabled(context, INCIDENT_CHANNEL);
    }

    private static boolean enabled(Context context, String id) {
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        NotificationChannel channel = manager.getNotificationChannel(id);
        return manager.areNotificationsEnabled() && channel != null
                && channel.getImportance() != NotificationManager.IMPORTANCE_NONE;
    }

    static boolean exact(Context context) {
        return Build.VERSION.SDK_INT < 31
                || context.getSystemService(AlarmManager.class).canScheduleExactAlarms();
    }

    static void cancelLegacyScheduleNotifications(Context context) {
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        manager.cancel(REMINDER_ID);
        manager.cancel(UPDATE_ID);
        manager.cancel(TOMORROW_ID);
        manager.cancel(START_ID);
        manager.cancel(RESTORE_ID);
    }

    static void cancelIncidents(Context context) {
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        for (android.service.notification.StatusBarNotification notification : manager.getActiveNotifications()) {
            if (notification.getId() == INCIDENT_ID) manager.cancel(notification.getTag(), INCIDENT_ID);
        }
    }

    static void cancelUnwatched(Context context) {
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        Store store = new Store(context);
        Set<String> groupTags = new HashSet<>();
        for (int group : store.groups(true)) groupTags.add(groupTag(group));
        Set<String> addressTags = new HashSet<>();
        for (SavedAddress entry : store.addresses()) {
            if (entry.notifications) addressTags.add(ADDRESS_TAG + entry.id());
        }
        for (StatusBarNotification notification : manager.getActiveNotifications()) {
            String tag = notification.getTag();
            if (tag == null) continue;
            boolean mutedGroup = tag.startsWith(GROUP_TAG) && !groupTags.contains(tag);
            int separator = tag.indexOf('/', ADDRESS_TAG.length());
            boolean mutedAddress = tag.startsWith(ADDRESS_TAG) && separator > 0
                    && !addressTags.contains(tag.substring(0, separator));
            if (mutedGroup || mutedAddress) manager.cancel(tag, notification.getId());
        }
    }

    static String groupTag(int group) {
        return GROUP_TAG + group;
    }

    static String incidentTag(SavedAddress entry, Incident event) {
        return ADDRESS_TAG + entry.id() + "/" + event.id();
    }

    static void notifyIncidents(Context context, SavedAddress entry, Incident.Snapshot snapshot, long now) {
        if (entry.manual() || !entry.notifications) return;
        if (snapshot.publishedAt > 0 && now - snapshot.publishedAt >= Schedule.STALE_AFTER) return;
        createChannel(context);
        Store store = new Store(context);
        Set<String> seen = store.sentIncidents(entry.id());
        long oldest = now - 7 * 24 * 60 * 60_000L;
        Set<String> active = new HashSet<>();
        for (Incident event : snapshot.incidents) {
            if (event.relevant(now)) active.add(event.id());
        }
        seen.removeIf(revision -> {
            String[] parts = revision.split("/");
            long start = Long.parseLong(parts[1]);
            long end = Long.parseLong(parts[2]);
            return !active.contains(parts[0] + "/" + start) && (start == 0 || Math.max(start, end) < oldest);
        });
        for (Incident event : snapshot.incidents) {
            if (!event.relevant(now) || seen.contains(event.revision())
                    || !store.allows(event.repair ? Store.Notice.REPAIR : Store.Notice.EMERGENCY)) continue;
            boolean updated = seen.stream().anyMatch(old -> old.startsWith(event.id() + "/"));
            String title = updated ? "Змінено час · " + event.title().toLowerCase(Schedule.UKRAINIAN)
                    : event.title();
            String location = entry.name.isEmpty() ? "За збереженою адресою" : entry.name;
            if (post(context, INCIDENT_CHANNEL, incidentTag(entry, event), INCIDENT_ID, title,
                    location + "\n" + event.timing(), entry, -1, title, location + "\n" + event.timing(), null)) {
                seen.add(event.revision());
            }
        }
        store.setSentIncidents(entry.id(), seen);
    }

    static void notifyChanges(Context context, Schedule previous, Schedule current, int group, long now) {
        if (group < 0 || !enabled(context)) {
            return;
        }
        LocalDate today = Schedule.dateAt(now);
        Store store = new Store(context);
        String label = groupLabel(store, group);
        Set<String> seen = store.scheduleNotices();
        boolean migrating = !store.preferences.contains("schedule_notices");
        for (LocalDate date : new LocalDate[] {today, today.plusDays(1)}) {
            Schedule.Day before = previous.day(date);
            Schedule.Day after = current.day(date);
            boolean isToday = date.equals(today);
            String day = isToday ? "сьогодні" : "завтра";
            int id = isToday ? UPDATE_ID : TOMORROW_ID;
            if (after == null) {
                if (before != null && !ScheduleChange.periods(before, group, now).isEmpty()) {
                    cancelReminderFor(context, group, date);
                    if (store.allows(Store.Notice.CHANGE)) post(context, group, id, date, "Графік на " + day + " зараз недоступний",
                            label + " · Перевірте нові дані в застосунку.");
                }
                continue;
            }

            String prefix = date + "/" + group;
            String key = prefix + after.path;
            // The utility can replace the image at the same URL or revert to earlier hours.
            String hours = prefix + "=" + after.off[group];
            boolean revised = ScheduleChange.revised(before, after, group);
            if (seen.contains(key) && (!revised || seen.contains(hours))) continue;
            if (revised) cancelReminderFor(context, group, date);
            seen.removeIf(item -> item.startsWith(prefix + "/") || item.startsWith(prefix + "="));
            seen.add(hours);
            if (!store.allows(Store.Notice.CHANGE)) {
                store.rememberScheduleNotice(seen, key, today);
                continue;
            }
            if (before != null && !revised && (!before.path.equals(after.path)
                    || (migrating && store.publishedTomorrow(date, group)))) {
                store.rememberScheduleNotice(seen, key, today);
                continue;
            }
            String upcoming = ScheduleChange.periods(after, group, now);
            boolean posted;
            if (revised) {
                boolean canceled = after.off[group] >= 0 && upcoming.isEmpty()
                        && !ScheduleChange.periods(before, group, now).isEmpty();
                posted = canceled
                        ? post(context, group, id, date, isToday ? "Більше не вимикатимуть" : "Завтра не вимикатимуть",
                                isToday ? "Сьогодні за графіком · " + label : label)
                        : postRevision(context, group, id, isToday, label, before, after);
            } else {
                String detail = after.off[group] < 0 ? "Години доступні на зображенні графіка."
                        : upcoming.isEmpty() ? "Майбутніх відключень за графіком немає."
                        : "Години відключень: " + upcoming;
                posted = post(context, group, id, date, "Опубліковано графік на " + day, label + "\n" + detail);
            }
            if (posted) {
                store.rememberScheduleNotice(seen, key, today);
                if (!isToday) store.recordTomorrowPublication(date, group);
            }
        }
    }

    private static void cancelReminderFor(Context context, int group, LocalDate date) {
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        for (StatusBarNotification n : manager.getActiveNotifications()) {
            if (n.getId() == REMINDER_ID && groupTag(group).equals(n.getTag())
                    && n.getNotification().extras.getLong(OPEN_DATE, Long.MIN_VALUE) == date.toEpochDay()) {
                manager.cancel(n.getTag(), REMINDER_ID);
            }
        }
    }

    private static boolean postRevision(Context context, int group, int id, boolean today, String label,
                                        Schedule.Day before, Schedule.Day after) {
        String title = "Оновлено графік на " + (today ? "сьогодні" : "завтра");
        String message = label + "\n" + ScheduleChange.describe(before, after, group);
        String oldPeriod = ScheduleChange.singlePeriod(before, group);
        String newPeriod = ScheduleChange.singlePeriod(after, group);
        if (oldPeriod == null || newPeriod == null) return post(context, group, id, after.date, title, message);

        String compactTitle = "Було " + oldPeriod + " · " + Schedule.groupName(group);
        String compactText = "Стало " + newPeriod + " · " + (today ? "сьогодні" : "завтра");
        return post(context, CHANNEL, groupTag(group), id, title, message, null, group, compactTitle, compactText, after.date);
    }

    static synchronized void arm(Context context) {
        createChannel(context);
        Store store = new Store(context);
        Schedule schedule = store.read();
        long now = System.currentTimeMillis();
        AlarmManager alarm = context.getSystemService(AlarmManager.class);
        PendingIntent signal = PendingIntent.getBroadcast(context, 1,
                new Intent(context, ReminderReceiver.class).setAction(REMINDER_ACTION),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        if (!enabled(context)) {
            DeliveryStatus.disarm(store, now, "Сповіщення про графік вимкнено в Android.");
            alarm.cancel(signal);
            return;
        }

        Set<String> sent = store.sentReminders();
        int lead = store.lead();
        List<ScheduleAlarm.Event> events = new ArrayList<>();
        for (int group : store.groups(true)) {
            events.addAll(ScheduleAlarm.pending(schedule, group, lead, now, sent));
        }
        boolean advance = store.allows(Store.Notice.ADVANCE), start = store.allows(Store.Notice.START),
                restore = store.allows(Store.Notice.RESTORE);
        events.removeIf(event -> event.kind == ScheduleAlarm.Kind.ADVANCE ? !advance
                : event.kind == ScheduleAlarm.Kind.START ? !start : !restore);
        events.sort(Comparator.comparingLong(event -> event.at));
        boolean cached = !schedule.fresh(now) || store.lastFailure() > 0;
        DeliveryStatus.checkMissed(store, now, events);
        for (ScheduleAlarm.Event event : events) {
            if (event.at <= now) {
                boolean posted = postScheduleAlarm(context, store, event, cached, schedule.checkedAt);
                DeliveryStatus.reminder(store, event, now, posted, cached);
                if (posted) {
                    store.recordReminder(sent, event.key, now);
                }
                continue;
            }
            boolean precise = exact(context);
            try {
                if (precise) {
                    alarm.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, event.at, signal);
                } else {
                    alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, event.at, signal);
                }
            } catch (SecurityException permissionChanged) {
                precise = false;
                alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, event.at, signal);
            }
            DeliveryStatus.plan(store, event, precise);
            return;
        }
        DeliveryStatus.clearPlan(store);
        alarm.cancel(signal);
    }

    private static String groupLabel(Store store, int group) {
        Set<String> names = new LinkedHashSet<>();
        for (SavedAddress entry : store.addresses()) {
            if (entry.group == group && entry.notifications && !entry.name.isEmpty()) names.add(entry.name);
        }
        String queue = "Підчерга " + Schedule.groupName(group);
        return names.isEmpty() ? queue : queue + " · " + String.join(", ", names);
    }

    private static boolean postScheduleAlarm(Context context, Store store, ScheduleAlarm.Event event,
                                             boolean cached, long checkedAt) {
        String label = groupLabel(store, event.group);
        String from = Schedule.CLOCK.format(Instant.ofEpochMilli(event.window.start));
        String until = Schedule.CLOCK.format(Instant.ofEpochMilli(event.window.end));
        boolean restore = event.kind == ScheduleAlarm.Kind.RESTORE;
        int id = restore ? RESTORE_ID : event.kind == ScheduleAlarm.Kind.START ? START_ID : REMINDER_ID;
        String title = ScheduleAlarm.title(event.kind, cached);
        String hours = restore ? "завершення о " + until : from + " – " + until;
        LocalDate date = Schedule.dateAt(restore ? event.window.end : event.window.start);
        if (!cached) return post(context, event.group, id, date, title, label + " · " + hours);
        String summary = "Збережений графік · " + hours;
        String detail = summary + "\n" + label + "\nДані на " + DeliveryStatus.time(checkedAt)
                + ". Графік міг змінитися.";
        return post(context, CHANNEL, groupTag(event.group), id, title, detail, null, event.group, title, summary, date);
    }

    private static boolean post(Context context, int group, int id, LocalDate date, String title, String message) {
        return post(context, CHANNEL, groupTag(group), id, title, message, null, group, title, message, date);
    }

    private static boolean post(Context context, String channel, String tag, int id, String title,
                                String message, SavedAddress entry, int scheduleGroup, String compactTitle, String compactText, LocalDate date) {
        String category = INCIDENT_CHANNEL.equals(channel) ? "Перерви за адресою"
                : id == REMINDER_ID ? "Попередження про вимкнення"
                : id == START_ID ? "Початок відключення"
                : id == RESTORE_ID ? "Повернення світла" : "Оновлення графіка";
        if (!enabled(context, channel)) {
            DeliveryStatus.issue(new Store(context), System.currentTimeMillis(), category + " · вимкнено в Android.");
            return false;
        }
        Intent target = new Intent(context, MainActivity.class).setFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP
                | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        if (entry != null) {
            target.setData(Uri.fromParts("svitlo-address", entry.id(), null));
            target.putExtra(OPEN_INCIDENT_ADDRESS, entry.id());
        } else if (scheduleGroup >= 0) {
            target.setData(Uri.fromParts("svitlo-group", scheduleGroup + "/" + date, null));
            target.putExtra(OPEN_DATE, date.toEpochDay());
            target.putExtra(OPEN_SCHEDULE_GROUP, scheduleGroup);
        }
        PendingIntent open = PendingIntent.getActivity(context, entry == null ? 0 : INCIDENT_ID, target,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        android.os.Bundle extra = new android.os.Bundle();
        if (date != null) extra.putLong(OPEN_DATE, date.toEpochDay());
        Notification notification = new Notification.Builder(context, channel)
                .addExtras(extra)
                .setSmallIcon(R.drawable.ic_bolt)
                .setColor(0xffffb02e)
                .setContentTitle(compactTitle)
                .setContentText(compactText)
                .setStyle(new Notification.BigTextStyle().setBigContentTitle(title).bigText(message))
                .setContentIntent(open)
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .setAutoCancel(true)
                .build();
        try {
            context.getSystemService(NotificationManager.class).notify(tag, id, notification);
            DeliveryStatus.posted(context, category);
            return true;
        } catch (SecurityException permissionChanged) {
            DeliveryStatus.issue(new Store(context), System.currentTimeMillis(), category + " · Android відхилив сповіщення.");
            return false;
        }
    }
}
