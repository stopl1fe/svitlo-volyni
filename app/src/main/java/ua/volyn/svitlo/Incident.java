package ua.volyn.svitlo;

import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.List;

final class Incident {
    private static final DateTimeFormatter DATE_AND_TIME =
            DateTimeFormatter.ofPattern("d MMMM, HH:mm", Schedule.UKRAINIAN).withZone(Schedule.KYIV);
    final boolean repair;
    final long start;
    final long end;

    Incident(boolean repair, long start, long end) {
        this.repair = repair;
        this.start = start;
        this.end = end;
    }

    String title() {
        return repair ? "Ремонтне відключення" : "Аварійне відключення";
    }

    String timing() {
        if (start > 0 && end > 0 && Schedule.dateAt(start).equals(Schedule.dateAt(end))) {
            return DATE_AND_TIME.format(Instant.ofEpochMilli(start)) + " – "
                    + Schedule.CLOCK.format(Instant.ofEpochMilli(end));
        }
        if (start > 0 && end > 0) {
            return DATE_AND_TIME.format(Instant.ofEpochMilli(start)) + " → "
                    + DATE_AND_TIME.format(Instant.ofEpochMilli(end));
        }
        if (end > 0) {
            return "Орієнтовно до " + DATE_AND_TIME.format(Instant.ofEpochMilli(end));
        }
        if (start > 0) {
            return "Початок " + DATE_AND_TIME.format(Instant.ofEpochMilli(start));
        }
        return "Час перерви поки не зазначено";
    }

    boolean relevant(long now) {
        return end == 0 || end > now;
    }

    String id() {
        return (repair ? "repair/" : "emergency/") + start;
    }

    String revision() {
        return id() + "/" + end;
    }

    static final class Snapshot {
        final long checkedAt;
        final long publishedAt;
        final List<Incident> incidents;

        boolean fresh(long now) {
            long stamp = publishedAt > 0 ? Math.min(publishedAt, checkedAt) : checkedAt;
            return stamp > 0 && stamp <= now && now - stamp < Schedule.STALE_AFTER;
        }

        // A still active incident takes priority over upcoming maintenance.
        // For overlapping outages avoid promising power before the last estimated end.
        Incident primary(long now) {
            Incident current = null;
            Incident upcoming = null;
            for (Incident e : incidents) {
                if (!e.relevant(now)) continue;
                if (e.start > now) {
                    if (upcoming == null || e.start < upcoming.start) upcoming = e;
                } else if (current == null || (current.end != 0 && (e.end == 0 || e.end > current.end))) {
                    current = e;
                }
            }
            return current != null ? current : upcoming;
        }

        Snapshot(long checkedAt, long publishedAt, List<Incident> incidents) {
            this.checkedAt = checkedAt;
            this.publishedAt = publishedAt;
            this.incidents = incidents;
        }
    }
}
