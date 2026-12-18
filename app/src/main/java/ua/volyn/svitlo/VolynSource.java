package ua.volyn.svitlo;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.SystemClock;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;
import java.util.Comparator;
import java.util.UUID;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import javax.net.ssl.HttpsURLConnection;

final class VolynSource {
    private static final String SITE_HOST = "www.energy.volyn.ua";
    private static final String SCHEDULE_HOST = "api-voe-poweron.inneti.net";
    static final String SITE = "https://" + SITE_HOST + "/spozhyvacham/perervy-u-elektropostachanni/";
    static final String SCHEDULE_PAGE = SITE + "hrafik-vidkliuchen/";
    static final String ADDRESS_PAGE = SITE + "cherga/";
    static final String INCIDENT_PAGE = SITE + "chomu-nemaie-elektropostachannia/";
    static final String HOST = "https://" + SCHEDULE_HOST;
    private static final String TODAY = "pw_gpv_image_today";
    private static final String TOMORROW = "pw_gpv_image_tomorrow";
    private static final Pattern IMAGE = Pattern.compile("/media/\\d{4}/\\d{2}/[A-Za-z0-9_.-]+\\.png",
            Pattern.CASE_INSENSITIVE);

    static Schedule fetch(Context context, Schedule previous) throws Exception {
        long now = System.currentTimeMillis();
        LocalDate today = Schedule.dateAt(now);
        JSONObject options = json("/api/options?option_key%5B%5D=" + TODAY + "&option_key%5B%5D=" + TOMORROW);
        Set<String> keys = new LinkedHashSet<>();
        Set<String> paths = new LinkedHashSet<>();
        JSONArray members = options.getJSONArray("hydra:member");
        for (int i = 0; i < members.length(); i++) {
            JSONObject item = members.getJSONObject(i);
            String key = item.getString("option_key");
            if (TODAY.equals(key) || TOMORROW.equals(key)) {
                keys.add(key);
                String path = item.getString("value").trim();
                if (!path.isEmpty()) {
                    if (!IMAGE.matcher(path).matches()) {
                        throw new IOException("Unexpected schedule image path");
                    }
                    paths.add(path);
                }
            }
        }
        if (keys.size() != 2) {
            throw new IOException("Incomplete schedule options");
        }

        List<Schedule.Day> result = new ArrayList<>();
        Set<String> unresolved = new LinkedHashSet<>();
        Schedule.Day yesterday = previous.day(today.minusDays(1));
        if (yesterday != null) {
            result.add(yesterday);
        }
        for (String path : paths) {
            if (previous.image(path) == null) {
                unresolved.add(path);
            }
        }
        // Both published slots can briefly reference different editions for the same day.
        Map<String, PublishedImage> dated = archive(unresolved.isEmpty() ? unresolved : paths, today);
        if (!unresolved.isEmpty() && dated.size() != paths.size()) {
            throw new IOException("No archive date for current image");
        }
        for (String path : paths) {
            Schedule.Day known = previous.image(path);
            PublishedImage image = dated.get(path);
            LocalDate date = image == null ? known.date : image.date;
            if (!isCurrent(date, today)) {
                continue;
            }
            boolean superseded = false;
            for (PublishedImage other : dated.values()) {
                if (other.date.equals(date) && image != null && other.id > image.id) {
                    superseded = true;
                    break;
                }
            }
            if (!superseded) {
                result.add(known != null && known.date.equals(date)
                        ? known : new Schedule.Day(date, path, readGrid(context, path)));
            }
        }
        return new Schedule(today, System.currentTimeMillis(), result);
    }

    private static boolean isCurrent(LocalDate date, LocalDate today) {
        return date.equals(today) || date.equals(today.plusDays(1));
    }

    private static Map<String, PublishedImage> archive(Set<String> wanted, LocalDate today)
            throws Exception {
        Map<String, PublishedImage> dated = readArchive(wanted,
                "/api/archive_gpv_graphs?dateGraph%5Bafter%5D=" + today.minusDays(3), 3);
        if (dated.size() != wanted.size()) {
            Set<String> missing = new LinkedHashSet<>(wanted);
            missing.removeAll(dated.keySet());
            dated.putAll(readArchive(missing, "/api/archive_gpv_graphs", 3));
        }
        return dated;
    }

    private static Map<String, PublishedImage> readArchive(Set<String> wanted, String page, int limit)
            throws Exception {
        Map<String, PublishedImage> dated = new HashMap<>();
        for (int i = 0; i < limit && dated.size() < wanted.size() && !page.isEmpty(); i++) {
            JSONObject response = json(page);
            JSONArray items = response.getJSONArray("hydra:member");
            for (int j = 0; j < items.length(); j++) {
                JSONObject item = items.getJSONObject(j);
                JSONObject media = item.optJSONObject("imageUrl");
                if (media == null || !wanted.contains(media.optString("contentUrl"))) {
                    continue;
                }
                String path = media.getString("contentUrl");
                LocalDate date = LocalDate.parse(item.getString("dateGraph").substring(0, 10));
                dated.put(path, new PublishedImage(date, item.getLong("id")));
            }
            JSONObject view = response.optJSONObject("hydra:view");
            page = view == null ? "" : view.optString("hydra:next");
            if (!page.startsWith("/api/archive_gpv_graphs?")) {
                break;
            }
        }
        return dated;
    }

    private static final int IMAGE_LIMIT = 6_000_000;

    private static File imageFile(Context context, String path) throws IOException {
        if (path == null || !IMAGE.matcher(path).matches()) throw new IOException("Invalid schedule path");
        String key = UUID.nameUUIDFromBytes(path.getBytes(StandardCharsets.UTF_8)).toString();
        return new File(new File(context.getCacheDir(), "schedules"), key + ".png");
    }

    private static synchronized void remember(File file, byte[] data) {
        // The viewer is optional. A cache write failure must never block schedule alerts.
        File folder = file.getParentFile();
        File temp = null;
        try {
            if (!folder.isDirectory() && !folder.mkdirs()) return;
            temp = File.createTempFile("download-", ".tmp", folder);
            Files.write(temp.toPath(), data);
            Files.move(temp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            File[] older = folder.listFiles(f -> f.getName().endsWith(".png") && !file.equals(f));
            if (older != null && older.length > 3) {
                Arrays.sort(older, Comparator.comparingLong(File::lastModified).reversed());
                for (int i = 3; i < older.length; i++) older[i].delete();
            }
        } catch (IOException ignored) {
            // Android may evict temporary files when storage is low.
        } finally {
            if (temp != null && temp.exists()) temp.delete();
        }
    }

    static Bitmap cachedImage(Context context, String path) throws IOException {
        File file = imageFile(context, path);
        if (file.length() <= 0 || file.length() > IMAGE_LIMIT) return null;
        try {
            return decode(Files.readAllBytes(file.toPath()));
        } catch (IOException missingOrInvalid) {
            return null;
        }
    }

    static Bitmap openImage(Context context, String path) throws IOException {
        Bitmap cached = cachedImage(context, path);
        if (cached != null) return cached;
        byte[] data = download(path, "image/png", IMAGE_LIMIT);
        Bitmap bitmap = decode(data);
        remember(imageFile(context, path), data);
        return bitmap;
    }

    private static Bitmap decode(byte[] bytes) throws IOException {
        return decode(bytes, new BitmapFactory.Options());
    }

    private static Bitmap decode(byte[] bytes, BitmapFactory.Options options) throws IOException {
        options.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(bytes, 0, bytes.length, options);
        long pixels = (long) options.outWidth * options.outHeight;
        if (!"image/png".equals(options.outMimeType) || options.outWidth < 160 || options.outHeight < 160
                || options.outWidth > 8192 || options.outHeight > 8192 || pixels > 24_000_000L) {
            throw new IOException("Invalid schedule image dimensions");
        }
        // A new layout may be safe to display but unsafe to interpret. Never parse a downsampled image.
        options.inSampleSize = 1;
        while (pixels / (options.inSampleSize * options.inSampleSize) > 6_000_000L
                || Math.max(options.outWidth, options.outHeight) / options.inSampleSize > 4096) {
            options.inSampleSize *= 2;
        }
        options.inJustDecodeBounds = false;
        options.inPreferredConfig = Bitmap.Config.ARGB_8888;
        Bitmap bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.length, options);
        if (bitmap == null) {
            throw new IOException("Invalid schedule image");
        }
        return bitmap;
    }

    static long[] parseOrPreview(Bitmap bitmap) {
        try {
            return GridParser.parse(bitmap.getWidth(), bitmap.getHeight(), bitmap::getPixel);
        } catch (IOException layoutChanged) {
            long[] unknown = new long[Schedule.GROUP_COUNT];
            Arrays.fill(unknown, -1);
            return unknown;
        }
    }

    private static long[] readGrid(Context context, String path) throws IOException {
        byte[] bytes = download(path, "image/png", IMAGE_LIMIT);
        BitmapFactory.Options options = new BitmapFactory.Options();
        Bitmap bitmap = decode(bytes, options);
        try {
            long[] slots;
            if (options.inSampleSize == 1) slots = parseOrPreview(bitmap);
            else {
                slots = new long[Schedule.GROUP_COUNT];
                Arrays.fill(slots, -1);
            }
            remember(imageFile(context, path), bytes);
            return slots;
        } finally {
            bitmap.recycle();
        }
    }

    private static JSONObject json(String path) throws Exception {
        return new JSONObject(new String(download(path, "application/ld+json", 800_000),
                StandardCharsets.UTF_8));
    }

    private static byte[] download(String path, String accept, int limit) throws IOException {
        return request(HOST + path, accept, null, limit);
    }

    static byte[] request(String url, String accept, byte[] form, int limit) throws IOException {
        URL target = new URL(url);
        if (!"https".equals(target.getProtocol()) || target.getUserInfo() != null
                || (target.getPort() != -1 && target.getPort() != 443)
                || (!SITE_HOST.equals(target.getHost()) && !SCHEDULE_HOST.equals(target.getHost()))) {
            throw new IOException("Unsupported outage data source");
        }
        long deadline = SystemClock.elapsedRealtime() + 20_000L;
        HttpsURLConnection connection = (HttpsURLConnection) target.openConnection();
        connection.setConnectTimeout(8_000);
        connection.setReadTimeout(8_000);
        connection.setInstanceFollowRedirects(false);
        connection.setRequestProperty("Accept", accept);
        connection.setRequestProperty("User-Agent", "Volyn-Svitlo-Android/1.0");
        connection.setRequestProperty("Cache-Control", "no-cache");
        try {
            if (form != null) {
                connection.setRequestMethod("POST");
                connection.setDoOutput(true);
                connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
                connection.setFixedLengthStreamingMode(form.length);
                try (OutputStream output = connection.getOutputStream()) {
                    output.write(form);
                }
            }
            int status = connection.getResponseCode();
            if (status != HttpURLConnection.HTTP_OK) {
                throw new IOException("Schedule server HTTP " + status);
            }
            try (InputStream input = connection.getInputStream();
                 ByteArrayOutputStream output = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[8_192];
                int count;
                while ((count = input.read(buffer)) != -1) {
                    if (SystemClock.elapsedRealtime() > deadline) {
                        throw new IOException("Outage data response deadline exceeded");
                    }
                    if (output.size() + count > limit) {
                        throw new IOException("Schedule response too large");
                    }
                    output.write(buffer, 0, count);
                }
                return output.toByteArray();
            }
        } finally {
            connection.disconnect();
        }
    }

    private static final class PublishedImage {
        final LocalDate date;
        final long id;

        PublishedImage(LocalDate date, long id) {
            this.date = date;
            this.id = id;
        }
    }
}
