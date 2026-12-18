package ua.volyn.svitlo;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class AddressDirectory {
    private static final Pattern SUBGROUP = Pattern.compile("^([1-6])[.,]([12])$");

    static House find(String city, String street, String number) throws IOException {
        String form = "formCity=" + URLEncoder.encode(city, "UTF-8")
                + "&formStreet=" + URLEncoder.encode(street, "UTF-8");
        byte[] response = VolynSource.request(VolynSource.ADDRESS_PAGE, "text/html",
                form.getBytes(StandardCharsets.UTF_8), 3_000_000);
        return parse(new String(response, StandardCharsets.UTF_8), city, street, number);
    }

    static House parse(String html, String locality, String road, String number) throws IOException {
        Matcher tables = HtmlTables.TABLE.matcher(html);
        boolean recognized = false;
        House match = null;
        String expectedCity = placeKey(locality);
        String expectedStreet = placeKey(OutageAddress.cleanStreet(road));
        String expectedNumber = houseKey(number);
        while (tables.find()) {
            Matcher rows = HtmlTables.ROW.matcher(tables.group(1));
            if (!rows.find()) {
                continue;
            }
            List<String> header = HtmlTables.cells(rows.group(1));
            int city = header.indexOf("Нас. пункт");
            int street = header.indexOf("Вулиця");
            int house = header.indexOf("Будинок");
            int queue = header.indexOf("Черга у ГПВ");
            if (city < 0 || street < 0 || house < 0 || queue < 0) {
                continue;
            }
            recognized = true;
            while (rows.find()) {
                List<String> values = HtmlTables.cells(rows.group(1));
                if (values.size() != header.size() || !placeKey(values.get(city)).equals(expectedCity)
                        || !placeKey(OutageAddress.cleanStreet(values.get(street))).equals(expectedStreet)) {
                    continue;
                }
                for (String address : values.get(house).split("[,;\\n]")) {
                    if (houseKey(address).equals(expectedNumber)) {
                        if (match == null) {
                            match = new House(locality, values.get(street), expectedNumber);
                        }
                        match.addQueue(values.get(queue));
                        break;
                    }
                }
            }
        }
        if (!recognized && (!html.contains("name=\"formCity\"") || !html.contains("name=\"formStreet\"")
                || html.contains("Фільтр:"))) {
            throw new IOException("Address search response not recognized");
        }
        return match;
    }

    static String placeKey(String value) {
        return value.trim().toLowerCase(Schedule.UKRAINIAN).replaceAll("\\s+", " ")
                .replace('’', '\'').replace('ʼ', '\'').replace('–', '-').replace('—', '-');
    }

    static String houseKey(String number) {
        return number.toUpperCase(Schedule.UKRAINIAN).replace('\u00a0', ' ')
                .replaceAll("\\s+", "").replaceFirst("^№", "")
                .replace('–', '-').replace('—', '-');
    }

    static final class House {
        final String city;
        final String street;
        final String number;
        final Set<Integer> groups = new TreeSet<>();
        boolean notInSchedule;
        boolean unknown;

        House(String city, String street, String number) {
            this.city = city;
            this.street = street;
            this.number = number;
        }

        void addQueue(String value) {
            Matcher subgroup = SUBGROUP.matcher(value);
            if (subgroup.matches()) {
                groups.add((Integer.parseInt(subgroup.group(1)) - 1) * 2
                        + Integer.parseInt(subgroup.group(2)) - 1);
            } else if ("Не залучено".equalsIgnoreCase(value)) {
                notInSchedule = true;
            } else {
                unknown = true;
            }
        }
    }
}
