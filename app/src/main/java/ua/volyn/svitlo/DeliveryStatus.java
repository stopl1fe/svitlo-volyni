package ua.volyn.svitlo;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.job.JobScheduler;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.PowerManager;

import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.List;

// Bounded local state. No address, user-provided name or server response is stored here.
final class DeliveryStatus {
    private static final DateTimeFormatter STAMP =
            DateTimeFormatter.ofPattern("d MMM, HH:mm", Schedule.UKRAINIAN).withZone(Schedule.KYIV);
    private static final String NEXT = "alarm_next_at";
    private static final String KEY = "alarm_next_key";
    private static final String INFO = "alarm_next_info";
    private static final String ISSUE = "alarm_issue";
    private static final String POST = "notification_post";
    private static final String START = "background_started";
    private static final String FINISH = "background_finished";
    private static final String FAILURE = "check_issue";

    static String time(long at) {
        return STAMP.format(Instant.ofEpochMilli(at));
    }

    static void started(Store store) {
        store.preferences.edit().putLong(START, System.currentTimeMillis()).apply();
    }

    static void checked(Context app, Store store, boolean background, boolean scheduleOk, boolean addressesOk) {
        long now = System.currentTimeMillis();
        SharedPreferences.Editor edit = store.preferences.edit();
        if (background) edit.putLong(FINISH, now);
        if (!scheduleOk || !addressesOk) {
            String affected = !scheduleOk && !addressesOk ? "графік і перерви за адресами"
                    : !scheduleOk ? "графік" : "перерви за адресами";
            String problem = "Не вдалося оновити " + affected + ".";
            if (!RefreshJob.connected(app)) problem += " Android не підтвердив доступ до інтернету.";
            edit.putString(FAILURE, time(now) + " · " + problem);
        }
        edit.apply();
    }

    static void plan(Store store, ScheduleAlarm.Event event, boolean exact) {
        String type = event.kind == ScheduleAlarm.Kind.ADVANCE ? "Попередження"
                : event.kind == ScheduleAlarm.Kind.START ? "Вимкнення" : "Повернення світла";
        String info = type + " · підчерга " + Schedule.groupName(event.group)
                + (exact ? "" : " · час приблизний");
        store.preferences.edit().putLong(NEXT, event.at).putString(KEY, event.key).putString(INFO, info).apply();
    }

    static void clearPlan(Store store) {
        store.preferences.edit().remove(NEXT).remove(KEY).remove(INFO).apply();
    }

    static void disarm(Store store, long now, String reason) {
        long due = store.preferences.getLong(NEXT, 0);
        if (due > 0) issue(store, now, reason + " Нагадування на " + time(due) + " скасовано.");
        clearPlan(store);
    }

    static void checkMissed(Store store, long now, List<ScheduleAlarm.Event> pending) {
        long due = store.preferences.getLong(NEXT, 0);
        if (due <= 0 || due > now) return;
        String key = store.preferences.getString(KEY, "");
        for (ScheduleAlarm.Event event : pending) if (event.key.equals(key)) return;
        if (!store.sentReminders().contains(key)) {
            issue(store, now, "Нагадування на " + time(due)
                    + " пропущено. Час минув або змінилися графік чи налаштування.");
        }
    }

    static void issue(Store store, long now, String message) {
        store.preferences.edit().putString(ISSUE, time(now) + " · " + message).apply();
    }

    static void reminder(Store store, ScheduleAlarm.Event event, long now, boolean posted, boolean cached) {
        if (!posted) {
            issue(store, now, "Не вдалося передати нагадування в Android.");
            return;
        }
        long late = (now - event.at) / 60_000L;
        if (late > 0) {
            issue(store, now, "Нагадування на " + time(event.at) + " передано на " + late + " хв пізніше."
                    + (cached ? " Використано збережений графік." : ""));
        }
    }

    static void posted(Context context, String type) {
        new Store(context).preferences.edit().putString(POST, time(System.currentTimeMillis()) + " · " + type).apply();
    }

    static void show(Activity activity, Store store) {
        long now = System.currentTimeMillis();
        SharedPreferences prefs = store.preferences;
        JobScheduler jobs = activity.getSystemService(JobScheduler.class);
        boolean groups = !store.groups(true).isEmpty();
        boolean addresses = store.addresses().stream().anyMatch(a -> !a.manual() && a.notifications);
        SvitloDialog dialog = new SvitloDialog(activity, "Діагностика сповіщень", null);
        StringBuilder access = new StringBuilder();
        if (!groups && !addresses) access.append("Не вибрано адрес для сповіщень.\n");
        if (groups) {
            access.append(Alerts.enabled(activity) ? "Графік · дозволено\n" : "Графік · вимкнено в Android\n");
            access.append(Alerts.exact(activity) ? "Точні нагадування · дозволено\n" : "Точні нагадування · немає дозволу\n");
        }
        if (addresses) access.append(Alerts.incidentsEnabled(activity)
                ? "Перерви за адресою · дозволено\n" : "Перерви за адресою · вимкнено в Android\n");
        if (Build.VERSION.SDK_INT >= 28 && activity.getSystemService(ActivityManager.class).isBackgroundRestricted()) {
            access.append("Android обмежує фонову роботу.\n");
        }
        if (activity.getSystemService(PowerManager.class).isPowerSaveMode()) {
            access.append("Енергозбереження ввімкнено.\n");
        }
        access.append(RefreshJob.connected(activity) ? "Є доступ до інтернету" : "Доступ до інтернету не підтверджено");
        dialog.detail("Стан зараз", access.toString());

        long started = prefs.getLong(START, 0);
        long finished = prefs.getLong(FINISH, 0);
        long previousSuccess = store.lastBackgroundRefresh();
        String background = jobs.getPendingJob(RefreshJob.JOB_ID) == null ? "Фонову перевірку не заплановано."
                : started > finished ? "Розпочато " + time(started) + ". Завершення не зафіксовано."
                : finished > 0 ? "Останню спробу завершено " + time(finished)
                : previousSuccess > 0 && !store.groups(false).isEmpty() ? "Графік перевірено " + time(previousSuccess)
                : "Заплановано. Очікуємо першої фонової перевірки.";
        if (jobs.getPendingJob(RefreshJob.RETRY_ID) != null) {
            background += "\nЗаплановано повторну спробу з доступом до мережі.";
        }
        if (prefs.contains(FAILURE)) background += "\nОстання помилка · " + prefs.getString(FAILURE, "");
        dialog.detail("Фонові перевірки", background);
        if (groups) {
            long due = prefs.getLong(NEXT, 0);
            Schedule schedule = store.read();
            String info = due == 0 ? "Нагадувань не заплановано."
                    : time(due) + "\n" + prefs.getString(INFO, "");
            if (due > 0 && due < now) info += "\nЧас нагадування вже минув.";
            if (schedule.checkedAt == 0) info += "\nГрафік ще не завантажено.";
            else if (!schedule.fresh(now) || store.lastFailure() > 0) {
                info += "\nЗбережений графік на " + time(schedule.checkedAt) + " міг змінитися.";
            }
            dialog.detail("Наступне нагадування", info);
        }
        if (prefs.contains(ISSUE)) dialog.detail("Остання проблема зі сповіщенням", prefs.getString(ISSUE, ""));
        dialog.detail("Останнє сповіщення", prefs.contains(POST)
                ? prefs.getString(POST, "") + "\nПередано в Android. Показ на екрані не підтверджено."
                : "Ще немає записів про надсилання.");
        dialog.action("Закрити", true, null).show();
    }
}
