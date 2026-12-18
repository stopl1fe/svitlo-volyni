package ua.volyn.svitlo;

import java.io.IOException;
import java.time.LocalDate;

public final class IncidentSampleCheck {
    private static final String FORM = "Оновлено: 10-12-2026 10:00 </p><form>"
            + "<input name=\"formCity\"><input name=\"formStreet\"></form>"
            + "<p>Фільтр: Населений пункт Зразків + Вулиця Прикладна</p>";

    public static void main(String[] args) throws Exception {
        run();
        System.out.println("PASS interruptions by address");
    }

    public static void run() throws Exception {
        checkCombinedDates();
        OutageAddress address = OutageAddress.of("м. Зразків", "вул. Прикладна", "№ 15");
        long now = LocalDate.of(2026, 12, 10).atTime(10, 1).atZone(Schedule.KYIV).toInstant().toEpochMilli();
        String table = "<table><tr><th>Нас. пункт</th><th>Вулиця</th><th>Будинки</th>"
                + "<th>Назва перерви</th><th>Початок перерви</th><th>Закінчення</th></tr>"
                + row("Зразків", "Прикладна", "15, 21", "Аварійна", "10.12.2026 09:30", "10.12.2026 13:00")
                + row("Зразків", "вул. Прикладна", "12–18", "Планова", "11.12.2026 08:00", "11.12.2026 12:00")
                + row("Зразків", "Прикладна", "15, 21", "Аварійна", "10.12.2026 09:30", "10.12.2026 13:00")
                + row("Зразків", "Прикладна", "15", "Застосування ГПВ", "11.12.2026 09:00", "11.12.2026 13:00")
                + row("Зразків", "Прикладна", "15А", "Аварійна", "10.12.2026 09:00", "10.12.2026 13:00")
                + row("Зразків", "Прикладна", "15", "Ремонтна", "10.12.2026 08:00", "10.12.2026 09:00")
                + row("Зразків", "Прикладна Миколи", "15", "Аварійна", "10.12.2026 09:00", "10.12.2026 13:00")
                + row("Тестове", "Прикладна", "15", "Аварійна", "10.12.2026 09:00", "10.12.2026 13:00")
                + "</table>";
        Incident.Snapshot sample = IncidentSource.parse(FORM + table, address, now);
        require(sample.checkedAt == now && sample.publishedAt == now - 60_000, "Source timestamp");
        require(sample.incidents.size() == 2 && !sample.incidents.get(0).repair && sample.incidents.get(1).repair,
                "One emergency and one repair for this house, including no hourly duplicate");
        require(sample.incidents.get(0).end - sample.incidents.get(0).start == 210 * 60_000L, "Emergency duration");
        require(!IncidentSource.includesHouse("150, 15 А, 25–31", "15"), "Nearby addresses excluded");
        require(IncidentSource.includesHouse("усі будинки", "15"), "Explicit whole-street outage");
        require(IncidentSource.parse(FORM + "<strong>За вашим запитом вимкнень не знайдено.</strong>",
                address, now).incidents.isEmpty(), "Known empty response");
        try {
            IncidentSource.parse(FORM + "<p>Форму оновлюють.</p>", address, now);
            throw new AssertionError("Unknown publisher data should remain unknown");
        } catch (IOException expected) {
            // A changed result format does not clear the last successful address state.
        }
    }

    private static void checkCombinedDates() throws Exception {
        LocalDate date = LocalDate.of(2026, 12, 18);
        long now = date.atTime(15, 13).atZone(Schedule.KYIV).toInstant().toEpochMilli();
        long start = date.atTime(12, 3).atZone(Schedule.KYIV).toInstant().toEpochMilli();
        long end = date.atTime(20, 10).atZone(Schedule.KYIV).toInstant().toEpochMilli();
        String hr = "<hr class='m-0 p-0'>";
        String html = FORM.replace("10-12-2026 10:00", "18-12-2026 15:10")
                + "<table><tr class='fw-bold'><td>Район</td><td>Нас. пункт</td><td>Вулиця</td>"
                + "<td>Будинок</td><td>Тип</td><td>Причина</td><td>Дата та час відключення"
                + hr + "Дата орієнтовного відновлення </td></tr>"
                + "<tr><td>Зразківий</td><td>Зразків</td><td>Прикладна</td>"
                + "<td>24, 10, &lt;&gt;, 81в, 15Б, 1, 11, 81А, 81Б, 81Д, 13, 81 в</td>"
                + "<td>Аварійне вимкнення</td><td>Аварійний випадок в мережах</td>"
                + "<td>2026-12-18 12:03" + hr + "2026-12-18 20:10</td></tr></table>";
        OutageAddress address = OutageAddress.of("Зразків", "Прикладна", "81В");
        Incident.Snapshot result = IncidentSource.parse(html, address, now);
        require(result.incidents.size() == 1, "81В should have one active interruption at 15:13");
        String actual = html.replace("&lt;&gt;", "<>").replace("81 в</td>", "81 в, 19 л, 26г, 30, 22 в, 15 Д, 14, 3</td>");
        require(IncidentSource.parse(actual, address, now).incidents.size() == 1,
                "An unescaped empty tag must not drop the house list after number 10");
        require(IncidentSource.parse(actual, OutageAddress.of("Зразків", "Прикладна", "3"), now).incidents.size() == 1,
                "The last house after the placeholder is visible");
        require(IncidentSource.parse(actual, OutageAddress.of("Зразків", "Прикладна", "81Г"), now).incidents.isEmpty(),
                "An unlisted house must stay excluded");
        Incident emergency = result.incidents.get(0);
        require(!emergency.repair && emergency.start == start && emergency.end == end,
                "Combined cell holds two different times");
        require(IncidentSource.parse(html, address, end).incidents.isEmpty(), "Expired outage");
        require(IncidentSource.parse(html, OutageAddress.of("Зразків", "Прикладна", "81Г"), now)
                .incidents.isEmpty(), "Other suffix excluded");
        String unknown = html.replace("2026-12-18 20:10", "Уточнюється");
        Incident pending = IncidentSource.parse(unknown, address, now).incidents.get(0);
        require(pending.start == start && pending.end == 0, "No estimate yet");
        String repair = html.replace("Аварійне вимкнення", "Ремонтне вимкнення")
                .replace("2026-12-18 20:10", "2026-12-19 00:10").replace(hr, "<br>");
        Incident nextDay = IncidentSource.parse(repair, address, now).incidents.get(0);
        require(nextDay.repair && nextDay.start == start && nextDay.end == end + 4 * 3600_000L,
                "Repair across midnight");
    }

    private static String row(String city, String street, String houses, String kind, String from, String until) {
        return "<tr><td>" + String.join("</td><td>", city, street, houses, kind, from, until) + "</td></tr>";
    }

    private static void require(boolean passed, String message) {
        if (!passed) throw new AssertionError(message);
    }
}
