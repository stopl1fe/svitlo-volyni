package ua.volyn.svitlo;

import java.util.ArrayList;
import java.util.List;

final class ScheduleChange {
    static boolean revised(Schedule.Day before, Schedule.Day after, int group) {
        return before != null && after != null && before.off[group] != after.off[group];
    }

    static String describe(Schedule.Day before, Schedule.Day after, int group) {
        return "Було · " + hours(before, group) + "\nСтало · " + hours(after, group);
    }

    static String singlePeriod(Schedule.Day day, int group) {
        List<Schedule.Window> windows = day.windows(group);
        if (windows.size() != 1) return null;
        Schedule.Window window = windows.get(0);
        return Schedule.slotLabel(window.startSlot) + "–" + Schedule.slotLabel(window.endSlot);
    }

    private static String hours(Schedule.Day day, int group) {
        if (day.off[group] < 0) return "години доступні на зображенні графіка";
        String periods = periods(day, group, Long.MIN_VALUE);
        return periods.isEmpty() ? "без відключень" : periods;
    }

    static String periods(Schedule.Day day, int group, long now) {
        List<String> windows = new ArrayList<>();
        for (Schedule.Window window : day.windows(group)) {
            if (window.end > now) windows.add(window.period());
        }
        return String.join(", ", windows);
    }
}
