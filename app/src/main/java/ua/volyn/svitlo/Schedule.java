package ua.volyn.svitlo;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.zone.ZoneOffsetTransition;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

final class Schedule {
    static final ZoneId KYIV = ZoneId.of(ZoneId.getAvailableZoneIds().contains("Europe/Kyiv")
            ? "Europe/Kyiv" : "Europe/Kiev");
    static final Locale UKRAINIAN = Locale.forLanguageTag("uk-UA");
    static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("HH:mm").withZone(KYIV);
    static final long STALE_AFTER = 3 * 60 * 60 * 1_000L;
    static final int GROUP_COUNT = 12;
    static final int SLOTS = 48;

    final LocalDate checkedDate;
    final long checkedAt;
    final List<Day> days;

    Schedule(LocalDate checkedDate, long checkedAt, List<Day> days) {
        this.checkedDate = checkedDate;
        this.checkedAt = checkedAt;
        this.days = new ArrayList<>(days);
        this.days.sort((left, right) -> left.date.compareTo(right.date));
    }

    static LocalDate dateAt(long now) {
        return Instant.ofEpochMilli(now).atZone(KYIV).toLocalDate();
    }

    static String groupName(int group) {
        return (group / 2 + 1) + "." + (group % 2 + 1);
    }

    static String slotLabel(int slot) {
        return String.format(Locale.ROOT, "%02d:%02d", slot / 2, (slot % 2) * 30);
    }

    boolean fresh(long now) {
        long age = now - checkedAt;
        return age >= 0 && age < STALE_AFTER;
    }

    Day day(LocalDate date) {
        for (Day day : days) {
            if (day.date.equals(date)) {
                return day;
            }
        }
        return null;
    }

    Day image(String path) {
        for (Day day : days) {
            if (day.path.equals(path)) {
                return day;
            }
        }
        return null;
    }

    List<Window> windows(int group) {
        List<Window> windows = new ArrayList<>();
        for (Day day : days) {
            for (Window current : day.windows(group)) {
                int lastIndex = windows.size() - 1;
                if (lastIndex >= 0 && windows.get(lastIndex).end == current.start) {
                    Window previous = windows.get(lastIndex);
                    windows.set(lastIndex, new Window(previous.start, current.end));
                } else {
                    windows.add(current);
                }
            }
        }
        return windows;
    }

    Timing timing(int group, long now) {
        Window active = null;
        for (Window window : windows(group)) {
            if (window.start > now) return new Timing(active, window);
            if (window.end > now) active = window;
        }
        return new Timing(active, null);
    }

    static final class Timing {
        final Window active;
        final Window upcoming;

        Timing(Window active, Window upcoming) {
            this.active = active;
            this.upcoming = upcoming;
        }

        Window closest() {
            return active == null ? upcoming : active;
        }
    }

    static final class Day {
        final LocalDate date;
        final String path;
        final long[] off;

        Day(LocalDate date, String path, long[] off) {
            this.date = date;
            this.path = path;
            this.off = off;
        }

        List<Window> windows(int group) {
            if (group < 0 || off[group] < 0) {
                return Collections.emptyList();
            }
            List<Window> windows = new ArrayList<>();
            int start = -1;
            for (int slot = 0; slot <= SLOTS; slot++) {
                boolean isOff = slot < SLOTS && (off[group] & (1L << slot)) != 0;
                if (isOff && start == -1) {
                    start = slot;
                } else if (!isOff && start != -1) {
                    long from = timeAt(start);
                    long until = timeAt(slot);
                    if (until > from) {
                        windows.add(new Window(from, until, start, slot));
                    }
                    start = -1;
                }
            }
            return windows;
        }

        long timeAt(int slot) {
            LocalDateTime local = date.atStartOfDay().plusMinutes(slot * 30L);
            ZoneOffsetTransition change = KYIV.getRules().getTransition(local);
            if (change != null && change.isGap()) {
                return change.getInstant().toEpochMilli();
            }
            return local.atZone(KYIV).toInstant().toEpochMilli();
        }
    }

    static final class Window {
        final long start;
        final long end;
        final int startSlot;
        final int endSlot;

        Window(long start, long end) {
            this(start, end, -1, -1);
        }

        Window(long start, long end, int startSlot, int endSlot) {
            this.start = start;
            this.end = end;
            this.startSlot = startSlot;
            this.endSlot = endSlot;
        }

        String durationLabel() {
            return durationLabel(end - start);
        }

        static String durationLabel(long millis) {
            long minutes = millis / 60000;
            long hours = minutes / 60;
            long rest = minutes % 60;
            if (hours == 0) return minutes + " хв";
            return hours + " год" + (rest == 0 ? "" : " " + rest + " хв");
        }

        String period() {
            return slotLabel(startSlot) + " – " + slotLabel(endSlot);
        }
    }
}
