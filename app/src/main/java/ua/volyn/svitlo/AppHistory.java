package ua.volyn.svitlo;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

final class AppHistory {
    private static final int LIMIT = 100;
    private static final String CHANGES = "schedule_history";
    private static final String REVISION_TITLE = "Змінено графік · ";
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("d MMMM", Schedule.UKRAINIAN);

    static final class Entry {
        final long time;
        final String title;
        final String detail;

        Entry(long time, String title, String detail) {
            this.time = time;
            this.title = title;
            this.detail = detail;
        }
    }

    static synchronized void recordChanges(Context context, Schedule previous, Schedule current, long now) {
        Store store = new Store(context);
        LocalDate today = Schedule.dateAt(now);
        Set<Integer> groups = store.groups(false);
        try {
            JSONArray updated = new JSONArray();
            for (LocalDate date : new LocalDate[] {today, today.plusDays(1)}) {
                Schedule.Day before = previous.day(date);
                Schedule.Day after = current.day(date);
                if (before == null || after == null) continue;
                for (int group : groups) {
                    if (before.off[group] < 0 || after.off[group] < 0 || !ScheduleChange.revised(before, after, group)) continue;
                    String title = REVISION_TITLE + DATE.format(date) + " · підчерга " + Schedule.groupName(group);
                    updated.put(new JSONObject().put("time", now).put("title", title)
                            .put("detail", ScheduleChange.describe(before, after, group)));
                }
            }
            if (updated.length() == 0) return;
            JSONArray saved = revisions(store.preferences);
            for (int i = 0; i < saved.length() && updated.length() < LIMIT; i++) {
                JSONObject entry = saved.optJSONObject(i);
                if (entry != null) updated.put(entry);
            }
            store.preferences.edit().putString(CHANGES, updated.toString()).apply();
        } catch (JSONException error) {
            Log.w("VolynSvitlo", "Could not save history", error);
        }
    }

    static List<Entry> read(Store store) {
        SharedPreferences preferences = store.preferences;
        List<Entry> entries = new ArrayList<>();
        JSONArray items = revisions(preferences);
        for (int i = 0; i < items.length() && i < LIMIT; i++) {
            JSONObject item = items.optJSONObject(i);
            if (item != null && item.optLong("time") > 0) {
                entries.add(new Entry(item.optLong("time"), item.optString("title"), item.optString("detail")));
            }
        }
        entries.sort(Comparator.comparingLong((Entry entry) -> entry.time).reversed());
        return entries;
    }

    private static JSONArray revisions(SharedPreferences preferences) {
        String stored = preferences.getString(CHANGES, null);
        if (stored != null) return array(stored);

        JSONArray legacy = array(preferences.getString("history_checks", "[]"));
        JSONArray revisions = new JSONArray();
        for (int i = 0; i < legacy.length(); i++) {
            JSONObject item = legacy.optJSONObject(i);
            if (item != null && item.optString("title").startsWith(REVISION_TITLE)
                    && knownLegacyChange(item.optString("detail"))) {
                revisions.put(item);
            }
        }
        return revisions;
    }

    private static boolean knownLegacyChange(String detail) {
        String before = "Було · ";
        String after = "\nСтало · ";
        int divider = detail.indexOf(after);
        return detail.startsWith(before) && divider > before.length()
                && !detail.contains("години доступні на зображенні графіка")
                && !detail.substring(before.length(), divider).equals(detail.substring(divider + after.length()));
    }

    private static JSONArray array(String stored) {
        try {
            return new JSONArray(stored);
        } catch (JSONException error) {
            return new JSONArray();
        }
    }
}
