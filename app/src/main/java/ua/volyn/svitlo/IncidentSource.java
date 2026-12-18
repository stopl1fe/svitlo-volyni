package ua.volyn.svitlo;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class IncidentSource {
    private static final Pattern SOURCE_TIME = Pattern.compile("(?iu)оновлено\\s*:\\s*([^<]+)");
    private static final Pattern DATE_AND_TIME = Pattern.compile(
            "(?:(\\d{1,2})[.\\-/](\\d{1,2})[.\\-/](\\d{4})|(?:(\\d{4})-(\\d{2})-(\\d{2})))"
            + "[T ,\\n]+(\\d{1,2}):(\\d{2})");
    private static final Pattern CLOCK = Pattern.compile("(?<![\\d:])(\\d{1,2}):(\\d{2})(?![\\d:])");
    private static final Pattern DIVIDER = Pattern.compile("(?i)<hr\\b[^>]*>");
    private static final Pattern RANGE = Pattern.compile("^(\\d{1,7})\\s*[-–—]\\s*(\\d{1,7})$");
    private static final Pattern FYI = Pattern.compile("(?iu)(всі|усі)\\s+будинки(?:\\s+вулиці)?|вся\\s+вулиця");
    private static final Pattern EMERGENCY_GRAPH = Pattern.compile("(^|[^\\p{L}])с?гав(?!\\p{L})");

    static String fetchStreet(OutageAddress address) throws IOException {
        String form = "formCity=" + URLEncoder.encode(address.city, "UTF-8")
                + "&formStreet=" + URLEncoder.encode(address.street, "UTF-8");
        byte[] bytes = VolynSource.request(VolynSource.INCIDENT_PAGE, "text/html",
                form.getBytes(StandardCharsets.UTF_8), 3_000_000);
        return new String(bytes, StandardCharsets.UTF_8);
    }

    static Incident.Snapshot parse(String page, OutageAddress address, long now) throws IOException {
        int form = page.indexOf("name=\"formCity\"");
        int results = form < 0 ? -1 : page.indexOf("</form>", form);
        if (results < 0) throw new IOException("Unknown incident search page");
        int notes = page.indexOf("поля позначені", results);
        String output = page.substring(results + "</form>".length(), notes < 0 ? page.length() : notes);
        String outputText = HtmlTables.text(output);
        if (!AddressDirectory.placeKey(outputText).contains("фільтр:")) {
            throw new IOException("Missing address search result");
        }
        Matcher updated = SOURCE_TIME.matcher(page);
        long published = updated.find() ? time(updated.group(1), null) : 0;
        if (AddressDirectory.placeKey(outputText).contains("вимкнень не знайдено")) {
            return new Incident.Snapshot(now, published, new ArrayList<>());
        }

        Matcher tables = HtmlTables.TABLE.matcher(output);
        Map<String, Incident> result = new LinkedHashMap<>();
        LocalDate context = Schedule.dateAt(published > 0 ? published : now);
        boolean recognized = false;
        while (tables.find()) {
            recognized |= readRows(tables.group(1), address, context, now, result);
        }
        if (!recognized) {
            throw new IOException("Unknown incident result table");
        }
        List<Incident> incidents = new ArrayList<>(result.values());
        incidents.sort(Comparator.comparingLong(event -> event.start));
        return new Incident.Snapshot(now, published, incidents);
    }

    private static boolean readRows(String table, OutageAddress address, LocalDate context, long now,
                                    Map<String, Incident> result) {
        // Android's HTML reader drops <hr>, joining the start and restoration timestamps.
        Matcher rows = HtmlTables.ROW.matcher(DIVIDER.matcher(table).replaceAll("<br>"));
        if (!rows.find()) return false;
        List<String> headers = HtmlTables.cells(rows.group(1));
        int city = column(headers, "нас. пункт", "насел. пункт", "населен", "місто");
        int street = column(headers, "вулиц", "назва вулиці");
        int house = column(headers, "будин", "корпус", "номер");
        int combined = column(headers, "адрес");
        int kind = column(headers, "назва перерв", "вид ", "тип", "причин", "характер");
        int start = column(headers, "почат", "час вимкнення", "час відключення", "дата вимкнення", "дата відключення");
        int end = column(headers, "закінч", "заверш", "відновлен", "включен", "увімкнен", "кінець");
        if (combined < 0 && (city < 0 || street < 0 || house < 0)) return false;
        while (rows.find()) {
            List<String> cells = HtmlTables.cells(rows.group(1));
            if (cells.size() != headers.size()) continue;
            boolean matches = city >= 0 && street >= 0 && house >= 0
                    ? matchesAddress(address, cells.get(city), cells.get(street), cells.get(house))
                    : matchesCombined(address, cells.get(combined));
            if (!matches) continue;
            Boolean repair = kind >= 0 ? classify(cell(cells, kind))
                    : findType(cells, city, street, house, combined, start, end);
            if (repair == null) continue;
            String from = cell(cells, start);
            String until = cell(cells, end);
            if (start >= 0 && start == end) {
                // A single column can contain both dates, or only the start if the estimate is unknown.
                Matcher times = DATE_AND_TIME.matcher(from);
                if (times.find() && times.find()) {
                    until = times.group();
                    from = from.substring(0, times.start());
                } else {
                    String[] parts = from.split("\\n+", 2);
                    from = parts[0];
                    until = parts.length == 2 ? parts[1] : "";
                }
            }
            long begins = time(from, context);
            long ends = time(until, begins > 0 ? Schedule.dateAt(begins) : context);
            if (begins > 0 && ends <= begins && !DATE_AND_TIME.matcher(until).find() && ends > 0) {
                ends = time(until, Schedule.dateAt(begins).plusDays(1));
            }
            if (ends > 0 && ends < begins) ends = 0;
            Incident event = new Incident(repair, begins, ends);
            if (event.relevant(now)) result.put(event.revision(), event);
        }
        return true;
    }

    private static String cell(List<String> values, int index) {
        return index < 0 ? "" : values.get(index);
    }

    private static int column(List<String> headers, String... names) {
        for (String name : names) {
            for (int i = 0; i < headers.size(); i++) {
                if (AddressDirectory.placeKey(headers.get(i)).contains(name)) return i;
            }
        }
        return -1;
    }

    private static Boolean classify(String type) {
        String value = AddressDirectory.placeKey(type);
        if (value.contains("годинн") || value.contains("гпв")) return null;
        if (value.contains("аварійн") || EMERGENCY_GRAPH.matcher(value).find()) return false;
        if (value.contains("обмеження спожив")) return null;
        if (value.contains("планов") || value.contains("ремонт")) return true;
        return null;
    }

    private static Boolean findType(List<String> row, int city, int street, int house, int combined, int from, int until) {
        for (int i = 0; i < row.size(); i++) {
            if (i == city || i == street || i == house || i == combined || i == from || i == until) continue;
            Boolean repair = classify(row.get(i));
            if (repair != null) return repair;
        }
        return null;
    }

    private static boolean matchesCombined(OutageAddress address, String text) {
        String candidate = text.replace('\n', ',').trim();
        String[] parts = candidate.split("\\s*,\\s*", 3);
        return parts.length == 3 && matchesAddress(address, parts[0], parts[1], parts[2]);
    }

    private static boolean matchesAddress(OutageAddress address, String city, String street, String houses) {
        return AddressDirectory.placeKey(OutageAddress.cleanCity(city)).equals(AddressDirectory.placeKey(address.city))
                && AddressDirectory.placeKey(OutageAddress.cleanStreet(street)).equals(AddressDirectory.placeKey(address.street))
                && includesHouse(houses, address.house);
    }

    static boolean includesHouse(String listed, String house) {
        if (FYI.matcher(listed.trim()).matches()) return true;
        String values = listed.trim().replaceFirst("(?iu)^(?:будинки?|буд\\.)\\s*", "");
        for (String value : values.split("[,;\\n]")) {
            String token = value.trim().replaceFirst("^№\\s*", "");
            if (AddressDirectory.houseKey(token).equals(house)) return true;
            Matcher range = RANGE.matcher(token);
            if (range.matches() && house.matches("\\d{1,7}")) {
                int number = Integer.parseInt(house);
                if (number >= Integer.parseInt(range.group(1)) && number <= Integer.parseInt(range.group(2))) return true;
            }
        }
        return false;
    }

    private static long time(String value, LocalDate context) {
        try {
            Matcher date = DATE_AND_TIME.matcher(value);
            if (date.find()) {
                boolean iso = date.group(4) != null;
                LocalDate day = iso ? LocalDate.of(number(date, 4), number(date, 5), number(date, 6))
                        : LocalDate.of(number(date, 3), number(date, 2), number(date, 1));
                return time(day, number(date, 7), number(date, 8));
            }
            Matcher clock = CLOCK.matcher(value);
            if (context != null && clock.find()) return time(context, number(clock, 1), number(clock, 2));
        } catch (DateTimeException ignored) {
            return 0;
        }
        return 0;
    }

    private static long time(LocalDate day, int hour, int minute) {
        if (hour == 24 && minute == 0) return day.plusDays(1).atStartOfDay(Schedule.KYIV).toInstant().toEpochMilli();
        return day.atTime(LocalTime.of(hour, minute)).atZone(Schedule.KYIV).toInstant().toEpochMilli();
    }

    private static int number(Matcher matcher, int group) {
        return Integer.parseInt(matcher.group(group));
    }
}
