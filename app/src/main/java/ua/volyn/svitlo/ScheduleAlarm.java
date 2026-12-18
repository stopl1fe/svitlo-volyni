package ua.volyn.svitlo;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

final class ScheduleAlarm {
    private static final long TRANSITION_GRACE = 30 * 60_000L;

    enum Kind { ADVANCE, START, RESTORE }

    static final class Event {
        final Kind kind;
        final long at;
        final Schedule.Window window;
        final String key;
        final int group;

        Event(Kind kind, long at, Schedule.Window window, int group) {
            this.kind = kind;
            this.at = at;
            this.window = window;
            this.group = group;
            long time = kind == Kind.RESTORE ? window.end : window.start;
            String base = Schedule.dateAt(time) + "/" + group + "/" + time;
            // Preserve keys from earlier versions for advance reminders already sent.
            key = kind == Kind.ADVANCE ? base : base + "/" + kind.name();
        }
    }

    static String title(Kind kind, boolean cached) {
        switch (kind) {
            case ADVANCE: return cached ? "Можливе відключення" : "Наближається відключення";
            case START: return cached ? "Можливий початок відключення" : "Початок відключення за графіком";
            default: return cached ? "Орієнтовне повернення світла" : "Світло має з’явитися за графіком";
        }
    }

    static List<Event> pending(Schedule schedule, int group, int lead, long now, Set<String> sent) {
        List<Event> events = new ArrayList<>();
        // Use only the absolute windows of the published days, even when the last check is old.
        if (schedule.checkedAt <= 0 || schedule.checkedAt > now) return events;
        for (Schedule.Window window : schedule.windows(group)) {
            if (now < window.start) {
                events.add(new Event(Kind.ADVANCE, window.start - lead * 60_000L, window, group));
            }
            if (now < Math.min(window.end, window.start + TRANSITION_GRACE)) {
                events.add(new Event(Kind.START, window.start, window, group));
            }
            if (now < window.end + TRANSITION_GRACE) {
                events.add(new Event(Kind.RESTORE, window.end, window, group));
            }
        }
        events.removeIf(event -> sent.contains(event.key));
        events.sort(Comparator.comparingLong(event -> event.at));
        return events;
    }
}
