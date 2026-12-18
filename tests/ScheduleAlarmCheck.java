package ua.volyn.svitlo;

import java.time.LocalDate;
import java.util.List;
import java.util.Set;

public final class ScheduleAlarmCheck {
    public static void main(String[] args) {
        LocalDate date = LocalDate.of(2026, 12, 10);
        long[] slots = new long[Schedule.GROUP_COUNT];
        slots[0] = (1L << 36) | (1L << 37) | (1L << 38);
        Schedule.Day day = new Schedule.Day(date, "/fixture.png", slots);
        long start = day.timeAt(36);
        long end = day.timeAt(39);
        Schedule schedule = new Schedule(date, start - 31 * 60_000L, List.of(day));

        List<ScheduleAlarm.Event> events = ScheduleAlarm.pending(schedule, 0, 30, start - 31 * 60_000L, Set.of());
        require(events.size() == 3, "Exactly three notifications for a scheduled outage");
        require(events.get(0).kind == ScheduleAlarm.Kind.ADVANCE && events.get(0).at == start - 30 * 60_000L,
                "The advance reminder retains the configured lead time");
        require(events.get(1).kind == ScheduleAlarm.Kind.START && events.get(1).at == start,
                "The start notification follows the schedule");
        require(events.get(2).kind == ScheduleAlarm.Kind.RESTORE && events.get(2).at == end,
                "The restoration notification follows the schedule");
        require(events.get(0).key.equals(date + "/0/" + start), "Already sent legacy reminders still deduplicate");
        events = ScheduleAlarm.pending(schedule, 0, 30, start + 1, Set.of(events.get(1).key));
        require(events.size() == 1 && events.get(0).kind == ScheduleAlarm.Kind.RESTORE,
                "An already delivered start notification or a late advance is skipped");
        require(ScheduleAlarm.pending(schedule, 0, 30, end + 31 * 60_000L, Set.of()).isEmpty(),
                "An old restoration notification is skipped");

        long[] beforeMidnight = new long[Schedule.GROUP_COUNT];
        beforeMidnight[0] = 1L << 47;
        long[] afterMidnight = new long[Schedule.GROUP_COUNT];
        afterMidnight[0] = 1;
        Schedule.Day next = new Schedule.Day(date.plusDays(1), "/next.png", afterMidnight);
        Schedule continuous = new Schedule(date, start, List.of(
                new Schedule.Day(date, "/tonight.png", beforeMidnight), next));
        events = ScheduleAlarm.pending(continuous, 0, 30, start, Set.of());
        require(events.size() == 3 && events.get(2).at == next.timeAt(1),
                "A continuous outage past midnight has a single restoration notification");
        Schedule cached = new Schedule(date, start - 9 * 3_600_000L, List.of(day));
        long due = start - 60 * 60_000L;
        require(!cached.fresh(due), "The offline fixture is stale");
        events = ScheduleAlarm.pending(cached, 0, 60, due, Set.of());
        require(events.size() == 3 && events.get(0).at == due, "The one-hour reminder survives a stale cache");
        require(ScheduleAlarm.pending(cached, 0, 60, due, Set.of(events.get(0).key)).size() == 2,
                "Coming online cannot duplicate a cached reminder");
        for (ScheduleAlarm.Kind kind : ScheduleAlarm.Kind.values()) {
            require(!ScheduleAlarm.title(kind, true).equals(ScheduleAlarm.title(kind, false)),
                    "A saved estimate needs distinct wording");
        }
        require(ScheduleAlarm.pending(cached, 0, 60, due + 86_400_000L, Set.of()).isEmpty(),
                "Old cached windows never repeat the next day");
        Schedule cancelled = new Schedule(date, due, List.of(new Schedule.Day(date, "/clear.png",
                new long[Schedule.GROUP_COUNT])));
        require(ScheduleAlarm.pending(cancelled, 0, 60, due, Set.of()).isEmpty(),
                "Confirmed cancellation removes scheduled alarms");
        require(ScheduleAlarm.pending(new Schedule(date, 0, List.of(day)), 0, 60, due, Set.of()).isEmpty(),
                "An unverified date is not a valid cache");
        require(ScheduleAlarm.pending(new Schedule(date, start, List.of(day)), 0, 60, due, Set.of()).isEmpty(),
                "A future check time is not a valid cache");
        System.out.println("PASS schedule alarm timing and offline transitions");
    }

    private static void require(boolean passed, String message) {
        if (!passed) throw new AssertionError(message);
    }
}
