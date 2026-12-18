package ua.volyn.svitlo;

import android.text.Html;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class HtmlTables {
    private static final int FLAGS = Pattern.DOTALL | Pattern.CASE_INSENSITIVE;
    static final Pattern TABLE = Pattern.compile("<table\\b[^>]*>(.*?)</table\\s*>", FLAGS);
    static final Pattern ROW = Pattern.compile("<tr\\b[^>]*>(.*?)</tr\\s*>", FLAGS);
    private static final Pattern CELL = Pattern.compile("<t[dh]\\b[^>]*>(.*?)</t[dh]\\s*>", FLAGS);

    static List<String> cells(String row) {
        List<String> cells = new ArrayList<>();
        Matcher matcher = CELL.matcher(row);
        while (matcher.find()) cells.add(text(matcher.group(1)));
        return cells;
    }

    static String text(String html) {
        // The operator sometimes publishes a literal <> placeholder between house numbers.
        // Android HTML drops the remainder of the cell if this malformed tag reaches it.
        return Html.fromHtml(html.replaceAll("<\\s*>", " "), Html.FROM_HTML_MODE_COMPACT).toString()
                .replace('\u00a0', ' ').trim().replaceAll("[ \\t]+", " ");
    }
}
