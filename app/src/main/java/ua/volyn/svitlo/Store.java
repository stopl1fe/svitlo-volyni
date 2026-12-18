package ua.volyn.svitlo;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class Store {
    private static final String SNAPSHOT = "schedule";
    private static final String ADDRESSES = "saved_addresses";
    private static final String ACTIVE_ADDRESS = "active_address";
    private static final String WIDGET_ADDRESS = "widget_address";
    final SharedPreferences preferences;

    Store(Context context) {
        preferences = context.getSharedPreferences("svitlo", Context.MODE_PRIVATE);
    }

    int group() {
        SavedAddress selected = activeAddress();
        return selected == null ? legacyGroup() : selected.group;
    }

    private int legacyGroup() {
        if (preferences.contains(ADDRESSES)) return -1;
        int group = preferences.getInt("group", -1);
        return validGroup(group);
    }

    private static int validGroup(int group) {
        return group >= 0 && group < Schedule.GROUP_COUNT ? group : -1;
    }

    OutageAddress currentAddress() {
        SavedAddress selected = activeAddress();
        return selected == null ? null : selected.address;
    }

    private OutageAddress legacyAddress() {
        String city = preferences.getString("city", null);
        if (city != null) {
            return OutageAddress.of(city, preferences.getString("street", null),
                    preferences.getString("house", null));
        }
        String legacy = preferences.getString("address", "");
        int first = legacy.indexOf(", ");
        int last = legacy.lastIndexOf(", ");
        return first < 0 || last <= first ? null : OutageAddress.of(
                legacy.substring(0, first), legacy.substring(first + 2, last), legacy.substring(last + 2));
    }

    List<SavedAddress> addresses() {
        String stored = preferences.getString(ADDRESSES, null);
        if (stored == null) {
            OutageAddress legacy = legacyAddress();
            return legacy == null ? Collections.emptyList()
                    : Collections.singletonList(new SavedAddress(legacy, legacyGroup(), true, ""));
        }
        List<SavedAddress> result = new ArrayList<>();
        try {
            JSONArray items = new JSONArray(stored);
            Set<String> ids = new HashSet<>();
            for (int i = 0; i < items.length(); i++) {
                JSONObject item = items.optJSONObject(i);
                if (item == null) continue;
                if (item.optBoolean("manual", false)) {
                    int group = validGroup(item.optInt("group", -1));
                    if (group >= 0) {
                        SavedAddress manual = new SavedAddress(null, group, item.optBoolean("notifications", true),
                                item.optString("name"));
                        if (ids.add(manual.id())) result.add(manual);
                    }
                    continue;
                }
                OutageAddress address = OutageAddress.of(
                        item.optString("city"), item.optString("street"), item.optString("house"));
                if (address != null && ids.add(address.id())) {
                    result.add(new SavedAddress(address, validGroup(item.optInt("group", -1)),
                            item.optBoolean("notifications", true), item.optString("name")));
                }
            }
        } catch (JSONException error) {
            Log.e("VolynSvitlo", "Could not read saved addresses", error);
        }
        return result;
    }

    SavedAddress address(String id) {
        return findAddress(addresses(), id);
    }

    private static SavedAddress findAddress(List<SavedAddress> addresses, String id) {
        for (SavedAddress entry : addresses) {
            if (entry.id().equals(id)) return entry;
        }
        return null;
    }

    SavedAddress activeAddress() {
        List<SavedAddress> addresses = addresses();
        SavedAddress active = findAddress(addresses, preferences.getString(ACTIVE_ADDRESS, null));
        return active != null || addresses.isEmpty() ? active : addresses.get(0);
    }

    void activateAddress(String id) {
        if (address(id) != null) preferences.edit().putString(ACTIVE_ADDRESS, id).apply();
    }

    SavedAddress pinnedWidgetAddress() {
        return address(preferences.getString(WIDGET_ADDRESS, null));
    }

    SavedAddress widgetAddress() {
        SavedAddress pinned = pinnedWidgetAddress();
        return pinned == null ? activeAddress() : pinned;
    }

    void pinWidgetAddress(String id) {
        if (id == null || address(id) != null) preferences.edit().putString(WIDGET_ADDRESS, id).apply();
    }

    Set<Integer> groups(boolean notificationsOnly) {
        Set<Integer> groups = new LinkedHashSet<>();
        for (SavedAddress entry : addresses()) {
            if (entry.group >= 0 && (!notificationsOnly || entry.notifications)) groups.add(entry.group);
        }
        int legacy = legacyGroup();
        if (legacy >= 0 && legacyAddress() == null) groups.add(legacy);
        return groups;
    }

    void setSelection(int group, OutageAddress address) {
        if (address != null) {
            saveAddress(group, address, null);
        } else if (addresses().isEmpty()) {
            preferences.edit().remove(ADDRESSES).putInt("group", group).apply();
        } else {
            SavedAddress active = activeAddress();
            if (active != null) removeAddress(active.id());
        }
    }

    void saveAddress(int group, OutageAddress address, String replacing) {
        List<SavedAddress> entries = new ArrayList<>(addresses());
        if (address == null && validGroup(group) < 0) return;
        String id = new SavedAddress(address, group, true, "").id();
        SavedAddress existing = findAddress(entries, id);
        SavedAddress edited = findAddress(entries, replacing);
        SavedAddress settings = existing == null ? edited : existing;
        SavedAddress updated = new SavedAddress(address, validGroup(group), settings == null || settings.notifications,
                settings == null ? "" : settings.name);
        int position = entries.indexOf(settings);
        if (position < 0) entries.add(updated);
        else entries.set(position, updated);
        String removed = edited != null && !edited.id().equals(id) ? edited.id() : null;
        if (removed != null) entries.remove(edited);
        writeAddresses(entries, id, removed, id);
    }

    void setAddressNotifications(String id, boolean enabled) {
        setAddressNotifications(Collections.singletonMap(id, enabled));
    }

    void setAddressNotifications(Map<String, Boolean> changes) {
        List<SavedAddress> entries = new ArrayList<>(addresses());
        if (entries.isEmpty()) return;
        for (int i = 0; i < entries.size(); i++) {
            SavedAddress entry = entries.get(i);
            Boolean enabled = changes.get(entry.id());
            if (enabled != null) {
                entries.set(i, new SavedAddress(entry.address, entry.group, enabled, entry.name));
            }
        }
        writeAddresses(entries, activeAddress().id(), null, null);
    }

    void setAddressName(String id, String name) {
        List<SavedAddress> entries = new ArrayList<>(addresses());
        SavedAddress entry = findAddress(entries, id);
        if (entry == null) return;
        entries.set(entries.indexOf(entry), new SavedAddress(entry.address, entry.group, entry.notifications, name.trim()));
        writeAddresses(entries, activeAddress().id(), null, null);
    }

    void removeAddress(String id) {
        List<SavedAddress> entries = new ArrayList<>(addresses());
        if (!entries.removeIf(entry -> entry.id().equals(id))) return;
        SavedAddress active = activeAddress();
        String next = active != null && !id.equals(active.id()) ? active.id()
                : entries.isEmpty() ? null : entries.get(0).id();
        writeAddresses(entries, next, id, null);
    }

    private void writeAddresses(List<SavedAddress> entries, String active, String removed, String replacement) {
        try {
            JSONArray items = new JSONArray();
            for (SavedAddress entry : entries) {
                JSONObject item = new JSONObject().put("group", entry.group)
                        .put("notifications", entry.notifications).put("name", entry.name);
                if (entry.manual()) item.put("manual", true);
                else item.put("city", entry.address.city).put("street", entry.address.street)
                        .put("house", entry.address.house);
                items.put(item);
            }
            SharedPreferences.Editor editor = preferences.edit().putString(ADDRESSES, items.toString())
                    .putString(ACTIVE_ADDRESS, active);
            if (!preferences.contains(ADDRESSES)) migrateLegacyAddress(editor);
            if (removed != null) {
                editor.remove(addressKey("incidents", removed)).remove(addressKey("incident_failure", removed))
                        .remove(addressKey("sent_incidents", removed));
                if (removed.equals(preferences.getString(WIDGET_ADDRESS, null))) {
                    editor.putString(WIDGET_ADDRESS, replacement);
                }
            }
            editor.apply();
        } catch (JSONException error) {
            Log.e("VolynSvitlo", "Could not save addresses", error);
        }
    }

    private void migrateLegacyAddress(SharedPreferences.Editor editor) {
        OutageAddress address = legacyAddress();
        if (address != null) {
            String id = address.id();
            editor.putString(addressKey("incidents", id), preferences.getString("incidents", null))
                    .putBoolean(addressKey("incident_failure", id), preferences.getBoolean("incident_failure", false))
                    .putStringSet(addressKey("sent_incidents", id), sentIncidents(id));
        }
        editor.remove("group").remove("address").remove("city").remove("street").remove("house")
                .remove("incidents").remove("incident_failure").remove("sent_incidents");
    }

    boolean hasSelection() {
        return group() >= 0 || currentAddress() != null;
    }

    private static String addressKey(String field, String id) {
        return field + "." + id;
    }

    String incidentKey(String field, String id) {
        return id == null || !preferences.contains(ADDRESSES) ? field : addressKey(field, id);
    }

    Incident.Snapshot incidents() {
        OutageAddress address = currentAddress();
        return incidents(address == null ? null : address.id());
    }

    Incident.Snapshot incidents(String id) {
        try {
            JSONObject json = new JSONObject(preferences.getString(incidentKey("incidents", id), "{}"));
            JSONArray events = json.getJSONArray("events");
            List<Incident> incidents = new ArrayList<>();
            for (int i = 0; i < events.length(); i++) {
                JSONObject event = events.getJSONObject(i);
                incidents.add(new Incident(event.getBoolean("repair"), event.getLong("start"), event.getLong("end")));
            }
            return new Incident.Snapshot(json.getLong("checked"), json.optLong("published"), incidents);
        } catch (JSONException ignored) {
            return new Incident.Snapshot(0, 0, new ArrayList<>());
        }
    }

    void saveIncidents(Incident.Snapshot snapshot) {
        OutageAddress address = currentAddress();
        saveIncidents(address == null ? null : address.id(), snapshot);
    }

    void saveIncidents(String id, Incident.Snapshot snapshot) {
        try {
            JSONArray events = new JSONArray();
            for (Incident event : snapshot.incidents) {
                events.put(new JSONObject().put("repair", event.repair).put("start", event.start).put("end", event.end));
            }
            JSONObject json = new JSONObject().put("checked", snapshot.checkedAt)
                    .put("published", snapshot.publishedAt).put("events", events);
            preferences.edit().putString(incidentKey("incidents", id), json.toString())
                    .remove(incidentKey("incident_failure", id)).apply();
        } catch (JSONException error) {
            Log.e("VolynSvitlo", "Could not persist address outages", error);
        }
    }

    boolean incidentFailure(String id) {
        return preferences.getBoolean(incidentKey("incident_failure", id), false);
    }

    void markIncidentFailure(String id) {
        preferences.edit().putBoolean(incidentKey("incident_failure", id), true).apply();
    }

    Set<String> sentIncidents(String id) {
        return new HashSet<>(preferences.getStringSet(incidentKey("sent_incidents", id), new HashSet<>()));
    }

    void setSentIncidents(String id, Set<String> revisions) {
        preferences.edit().putStringSet(incidentKey("sent_incidents", id), new HashSet<>(revisions)).apply();
    }

    boolean publishedTomorrow(LocalDate day, int group) {
        return preferences.getStringSet("announced_tomorrow", new HashSet<>()).contains(day + "/" + group);
    }

    void recordTomorrowPublication(LocalDate day, int group) {
        Set<String> announcements = new HashSet<>(
                preferences.getStringSet("announced_tomorrow", new HashSet<>()));
        String oldest = day.minusDays(1).toString();
        announcements.removeIf(value -> value.compareTo(oldest) < 0);
        announcements.add(day + "/" + group);
        preferences.edit().putStringSet("announced_tomorrow", announcements).apply();
    }

    Set<String> scheduleNotices() {
        return new HashSet<>(preferences.getStringSet("schedule_notices", new HashSet<>()));
    }

    void rememberScheduleNotice(Set<String> seen, String key, LocalDate today) {
        String oldestDay = today.minusDays(1).toString();
        seen.removeIf(value -> value.compareTo(oldestDay) < 0);
        seen.add(key);
        preferences.edit().putStringSet("schedule_notices", new HashSet<>(seen)).apply();
    }

    long lastBackgroundRefresh() {
        return preferences.getLong("last_background_schedule_check", 0);
    }

    void recordBackgroundRefresh(long checkedAt) {
        preferences.edit().putLong("last_background_schedule_check", checkedAt).apply();
    }

    enum Notice {
        CHANGE("Зміни графіка", "Нові графіки, перенесення та скасування"),
        ADVANCE("Завчасне нагадування", "Перед відключенням за графіком"),
        START("Початок відключення", "У час вимкнення за графіком"),
        RESTORE("Повернення світла", "Коли відключення має завершитися за графіком"),
        EMERGENCY("Аварійні перерви", "Для вибраних адрес"),
        REPAIR("Ремонтні перерви", "Для вибраних адрес");

        final String title, hint;
        Notice(String title, String hint) { this.title = title; this.hint = hint; }
        String key() { return "notice_" + name(); }
    }

    boolean allows(Notice type) {
        return preferences.getBoolean(type.key(), true);
    }

    int lead() {
        return preferences.getInt("lead", 30);
    }

    void setLead(int minutes) {
        preferences.edit().putInt("lead", minutes).apply();
    }

    long lastFailure() {
        return preferences.getLong("last_failure", 0);
    }

    void failed(long now) {
        preferences.edit().putLong("last_failure", now).apply();
    }

    Schedule read() {
        try {
            JSONObject json = new JSONObject(preferences.getString(SNAPSHOT, "{}"));
            List<Schedule.Day> days = new ArrayList<>();
            JSONArray array = json.getJSONArray("days");
            for (int i = 0; i < array.length(); i++) {
                JSONObject value = array.getJSONObject(i);
                JSONArray groups = value.getJSONArray("off");
                long[] off = new long[Schedule.GROUP_COUNT];
                for (int group = 0; group < off.length; group++) {
                    off[group] = groups.getLong(group);
                }
                days.add(new Schedule.Day(LocalDate.parse(value.getString("date")), value.getString("path"), off));
            }
            return new Schedule(LocalDate.parse(json.getString("date")), json.getLong("checked"), days);
        } catch (JSONException | RuntimeException ignored) {
            return new Schedule(LocalDate.MIN, 0, new ArrayList<>());
        }
    }

    void save(Schedule schedule) {
        try {
            JSONArray days = new JSONArray();
            for (Schedule.Day day : schedule.days) {
                JSONArray groups = new JSONArray();
                for (long off : day.off) {
                    groups.put(off);
                }
                days.put(new JSONObject().put("date", day.date.toString())
                        .put("path", day.path).put("off", groups));
            }
            JSONObject json = new JSONObject().put("date", schedule.checkedDate.toString())
                    .put("checked", schedule.checkedAt).put("days", days);
            preferences.edit().putString(SNAPSHOT, json.toString()).remove("last_failure").apply();
        } catch (JSONException error) {
            Log.e("VolynSvitlo", "Could not persist the schedule", error);
        }
    }

    Set<String> sentReminders() {
        return new HashSet<>(preferences.getStringSet("sent_reminders", new HashSet<>()));
    }

    void recordReminder(Set<String> sent, String key, long now) {
        String firstDate = Schedule.dateAt(now).minusDays(2).toString();
        sent.removeIf(value -> value.compareTo(firstDate) < 0);
        sent.add(key);
        preferences.edit().putStringSet("sent_reminders", new HashSet<>(sent)).apply();
    }
}
