package ua.volyn.svitlo;

import android.Manifest;
import android.app.Activity;
import android.appwidget.AppWidgetManager;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.widget.FrameLayout;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class MainActivity extends Activity {
    private static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT;
    private static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;
    private static final int NOTIFICATIONS_PERMISSION = 41;
    private static final int ADDRESS_REQUEST = 42;
    private static final int HISTORY_PAGE_SIZE = 15;
    private static final int[] LEAD_TIMES = {10, 15, 30, 60};
    private static final DateTimeFormatter DAY_LABEL =
            DateTimeFormatter.ofPattern("d MMMM", Schedule.UKRAINIAN);

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable updateClock = new Runnable() {
        @Override public void run() {
            render();
            scheduleClockUpdate();
        }
    };
    private Store store;
    private LinearLayout body;
    private boolean loading;
    private int refreshVersion;
    private int dayOffset;
    private boolean pastOutagesExpanded;
    private String editingAddress;
    private boolean offline, watchingNetwork;
    private Runnable removeBack;
    private final ConnectivityManager.NetworkCallback network = new ConnectivityManager.NetworkCallback() {
        @Override public void onLost(Network n) { connectionChanged(); }
        @Override public void onCapabilitiesChanged(Network n, NetworkCapabilities caps) { connectionChanged(); }
    };

    private void connectionChanged() {
        if (!watchingNetwork || isFinishing() || isDestroyed()) return;
        boolean missing = !RefreshJob.connected(this);
        if (offline == missing) return;
        offline = missing;
        if (!missing && store.hasSelection() && !loading) refresh();
        else render();
    }

    private void updateBackAction() {
        if (Build.VERSION.SDK_INT < 33) return;
        if (page != 0 && removeBack == null) {
            android.window.OnBackInvokedCallback callback = () -> changePage(0);
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, callback);
            removeBack = () -> getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(callback);
        } else if (page == 0 && removeBack != null) {
            removeBack.run();
            removeBack = null;
        }
    }

    @Override
    protected void onCreate(Bundle saved) {
        colors = new Palette(this);
        if (colors.light) setTheme(R.style.AppLight);
        super.onCreate(saved);
        page = saved == null ? 0 : saved.getInt("page");
        historyLimit = saved == null ? HISTORY_PAGE_SIZE : saved.getInt("history_limit", HISTORY_PAGE_SIZE);
        store = new Store(this);
        Alerts.createChannel(this);
        dayOffset = saved == null ? 0 : saved.getInt("day_offset");
        pastOutagesExpanded = saved != null && saved.getBoolean("past_outages_expanded");
        editingAddress = saved == null ? null : saved.getString("editing_address");
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
        } else {
            getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        }

        colors.bars(this);
        LinearLayout root = vertical();
        root.setBackgroundColor(colors.BACKGROUND);
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets safe = insets.getInsets(WindowInsets.Type.systemBars()
                        | WindowInsets.Type.displayCutout());
                view.setPadding(safe.left, safe.top, safe.right, safe.bottom);
            } else {
                view.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                        insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
            }
            return insets;
        });
        scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        scroll.setVerticalScrollBarEnabled(false);
        FrameLayout column = new FrameLayout(this);
        body = vertical();
        int width = Math.min(dp(540), getResources().getDisplayMetrics().widthPixels);
        column.addView(body, new FrameLayout.LayoutParams(width, MATCH, Gravity.TOP | Gravity.CENTER_HORIZONTAL));
        scroll.addView(column, new ScrollView.LayoutParams(MATCH, WRAP));
        root.addView(scroll, new LinearLayout.LayoutParams(MATCH, 0, 1));
        View separator = new View(this);
        separator.setBackgroundColor(colors.BORDER);
        add(root, separator, 0, dp(.7f));
        navigation = horizontal();
        add(root, navigation, 0);
        setContentView(root);
        root.requestApplyInsets();
        if (saved == null) showNotificationDetails(getIntent());
    }

    @Override
    protected void onResume() {
        super.onResume();
        offline = !RefreshJob.connected(this);
        getSystemService(ConnectivityManager.class).registerDefaultNetworkCallback(network, main);
        watchingNetwork = true;
        render();
        if (store.hasSelection()) {
            RefreshJob.install(this);
            Alerts.arm(this);
            showPendingScheduleNotifications();
            showPendingIncidentNotifications();
            long now = System.currentTimeMillis();
            if ((!store.groups(false).isEmpty() && now - store.read().checkedAt > 5 * 60_000L)
                    || store.addresses().stream().anyMatch(entry -> !entry.manual() && now - store.incidents(entry.id()).checkedAt > 5 * 60_000L)) {
                refresh();
            }
        }
        scheduleClockUpdate();
    }

    private void scheduleClockUpdate() {
        long elapsedInMinute = Math.floorMod(System.currentTimeMillis(), 60_000L);
        main.postDelayed(updateClock, 60_000L - elapsedInMinute);
    }

    @Override
    protected void onPause() {
        watchingNetwork = false;
        getSystemService(ConnectivityManager.class).unregisterNetworkCallback(network);
        main.removeCallbacks(updateClock);
        super.onPause();
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        state.putInt("page", page);
        state.putInt("history_limit", historyLimit);
        state.putInt("day_offset", dayOffset);
        state.putBoolean("past_outages_expanded", pastOutagesExpanded);
        state.putString("editing_address", editingAddress);
        super.onSaveInstanceState(state);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        changePage(0);
        showNotificationDetails(intent);
    }

    private void showNotificationDetails(Intent intent) {
        String widgetAddress = intent.getStringExtra(OutageWidget.OPEN_ADDRESS);
        if (widgetAddress != null) {
            intent.removeExtra(OutageWidget.OPEN_ADDRESS);
            activateAddress(widgetAddress);
        }
        int group = intent.getIntExtra(Alerts.OPEN_SCHEDULE_GROUP, -1);
        if (group >= 0) {
            intent.removeExtra(Alerts.OPEN_SCHEDULE_GROUP);
            SavedAddress active = store.activeAddress();
            if (group != store.group() || (active != null && !active.notifications)) {
                for (SavedAddress entry : store.addresses()) {
                    if (entry.group == group && entry.notifications) {
                        activateAddress(entry.id());
                        break;
                    }
                }
            }
        }
        if (group >= 0 && intent.hasExtra(Alerts.OPEN_DATE)) {
            long date = intent.getLongExtra(Alerts.OPEN_DATE, 0);
            intent.removeExtra(Alerts.OPEN_DATE);
            dayOffset = date == Schedule.dateAt(System.currentTimeMillis()).plusDays(1).toEpochDay() ? 1 : 0;
            pastOutagesExpanded = false;
            render();
        }
        String addressId = intent.getStringExtra(Alerts.OPEN_INCIDENT_ADDRESS);
        if (addressId != null) {
            intent.removeExtra(Alerts.OPEN_INCIDENT_ADDRESS);
            SavedAddress entry = store.address(addressId);
            if (entry != null) main.post(() -> openIncidents(entry.id()));
        }
        if (intent.getBooleanExtra("show_incidents", false)) {
            intent.removeExtra("show_incidents");
            SavedAddress entry = store.activeAddress();
            if (entry != null) main.post(() -> openIncidents(entry.id()));
        }
    }

    private static final String[] TABS = {"Головна", "Адреси", "Історія", "Налаштування"};
    private static final int[] ICONS = {R.drawable.ic_home, R.drawable.ic_pin, R.drawable.ic_history, R.drawable.ic_settings};
    private Palette colors;
    private ScrollView scroll;
    private LinearLayout navigation;
    private int page;
    private int historyLimit = HISTORY_PAGE_SIZE;

    private LinearLayout.LayoutParams flex() {
        return new LinearLayout.LayoutParams(0, WRAP, 1);
    }

    private ImageView icon(int res, int color, int size) {
        ImageView image = new ImageView(this);
        image.setImageResource(res);
        image.setColorFilter(color);
        image.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        image.setLayoutParams(new LinearLayout.LayoutParams(dp(size), dp(size)));
        return image;
    }

    private void clickable(View view, String description, Runnable run) {
        view.setFocusable(true);
        if (description != null) view.setContentDescription(description);
        view.setOnClickListener(v -> run.run());
        view.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View v, android.view.accessibility.AccessibilityNodeInfo n) {
                super.onInitializeAccessibilityNodeInfo(v, n);
                n.setClassName("android.widget.Button");
            }
        });
    }

    private ImageView iconAction(int res, String description, Runnable run) {
        ImageView v = icon(res, colors.TEXT, 48);
        v.setPadding(dp(13), dp(13), dp(13), dp(13));
        v.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        v.setBackground(new RippleDrawable(ColorStateList.valueOf(colors.RIPPLE),
                shape(colors.BACKGROUND, 24, Color.TRANSPARENT), null));
        clickable(v, description, run);
        return v;
    }

    private LinearLayout strip(int fill, int stroke) {
        LinearLayout row = horizontal();
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(46));
        row.setPadding(dp(13), dp(9), dp(12), dp(9));
        row.setBackground(new RippleDrawable(ColorStateList.valueOf(colors.RIPPLE),
                shape(fill, 11, stroke), null));
        return row;
    }

    private void divider(LinearLayout row) {
        View line = new View(this);
        line.setBackgroundColor(colors.BORDER);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(dp(1), dp(23));
        p.setMargins(dp(13), 0, dp(13), 0);
        row.addView(line, p);
    }

    private void changePage(int selected) {
        page = selected;
        scroll.scrollTo(0, 0);
        render();
    }

    @Override public void onBackPressed() {
        if (page != 0) changePage(0);
        else super.onBackPressed();
    }

    private void drawNavigation() {
        navigation.removeAllViews();
        navigation.setPadding(dp(3), dp(3), dp(3), dp(2));
        for (int i = 0; i < TABS.length; i++) {
            final int index = i;
            int tint = i == page ? colors.AMBER : colors.MUTED;
            LinearLayout tab = vertical();
            tab.setGravity(Gravity.CENTER);
            tab.setMinimumHeight(dp(57));
            tab.setBackground(new RippleDrawable(ColorStateList.valueOf(colors.RIPPLE),
                    shape(colors.BACKGROUND, 14, Color.TRANSPARENT), null));
            tab.addView(icon(ICONS[i], tint, 22));
            TextView title = label(TABS[i], 10, tint, i == page);
            title.setMaxLines(1);
            title.setGravity(Gravity.CENTER);
            title.setAutoSizeTextTypeUniformWithConfiguration(8, 11, 1, TypedValue.COMPLEX_UNIT_SP);
            add(tab, title, 3, dp(16));
            tab.setSelected(i == page);
            clickable(tab, TABS[i], () -> changePage(index));
            navigation.addView(tab, flex());
        }
    }

    // The scroll view supplies the viewport height only when the content fits.
    // These gaps then share the spare space and collapse to zero for long schedules.
    private void flexibleGap(float weight) {
        body.addView(new android.widget.Space(this), new LinearLayout.LayoutParams(MATCH, 0, weight));
    }

    private void render() {
        updateBackAction();
        body.removeAllViews();
        body.setPadding(dp(14), dp(6), dp(14), dp(16));
        drawNavigation();
        long now = System.currentTimeMillis();
        int group = store.group();
        Schedule schedule = store.read();
        SavedAddress address = store.activeAddress();
        LinearLayout header = horizontal();
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setMinimumHeight(dp(50));
        if (page == 0) header.addView(icon(R.drawable.ic_bolt, colors.GOLD, 28));
        TextView title = label(page == 0 ? "Світло Волині" : TABS[page], 23, colors.TEXT, true);
        if (page == 0) title.setPadding(dp(5), 0, 0, 0);
        header.addView(title, flex());
        if (page <= 1 && store.hasSelection()) {
            ImageView reload = iconAction(R.drawable.ic_refresh, loading ? "Оновлення даних" : "Оновити дані", this::refresh);
            reload.setEnabled(!loading);
            if (loading) {
                reload.setAlpha(.65f);
                reload.animate().rotation(360).setDuration(700).start();
            }
            header.addView(reload);
        }
        add(body, header, 0);
        if (offline && page <= 1) {
            add(body, label(store.hasSelection() ? "Без інтернету · доступні лише збережені дані"
                    : "Без інтернету · для перевірки адреси потрібна мережа", 13, colors.AMBER, false), 6);
        }
        if (page == 1) { addressesPage(schedule, now); return; }
        if (page == 2) { historyPage(); return; }
        if (page == 3) { settingsPage(now); return; }
        if (!store.hasSelection()) { emptySelection(); return; }
        if (group >= 0) flexibleGap(.5f);
        if (address != null) add(body, addressButton(address), 5);
        else add(body, action("Підчерга " + Schedule.groupName(group) + " · Знайти за адресою",
                colors.SURFACE, colors.TEXT, 15, null, this::findAddress), 5);
        Incident.Snapshot snapshot = address == null || address.manual() ? null : store.incidents(address.id());
        Incident primary = snapshot == null ? null : snapshot.primary(now);
        boolean active = primary != null && primary.start <= now;
        Incident confirmed = active && snapshot.fresh(now) && !store.incidentFailure(address.id()) ? primary : null;
        if (group >= 0 || confirmed != null) {
            boolean cached = !schedule.fresh(now) || store.lastFailure() != 0;
            flexibleGap(1.25f);
            add(body, new PowerDial(this, colors, schedule, group, now, cached && schedule.checkedAt > 0, confirmed), 10);
            flexibleGap(1f);
        }
        if (active) incidentCard(now);
        if (group >= 0) {
            LocalDate today = Schedule.dateAt(now);
            scheduleCard(schedule, group, today.plusDays(dayOffset), today, now);
            flexibleGap(1.2f);
        } else {
            add(body, label("Для цієї адреси доступні лише аварійні та ремонтні перерви.", 14, colors.MUTED, false), 15);
        }
        if (snapshot != null && !active) incidentCard(now);
        if (address != null && address.notifications && !getSystemService(
                android.app.NotificationManager.class).areNotificationsEnabled()) {
            add(body, action("Увімкнути сповіщення", colors.AMBER, colors.ON_AMBER, 14, null,
                    this::askNotifications), 10);
        }
    }

    private LinearLayout addressButton(SavedAddress address) {
        LinearLayout row = strip(colors.SURFACE, colors.BORDER);
        row.addView(icon(R.drawable.ic_pin, colors.TEXT, 21));
        LinearLayout name = vertical();
        name.setPadding(dp(12), 0, dp(2), 0);
        if (address.manual()) {
            add(name, label(address.name.isEmpty() ? address.location() : address.name, 15, colors.TEXT, true), 0);
            add(name, label(address.name.isEmpty() ? address.summary() : address.location() + " · без адреси",
                    12, colors.MUTED, false), 1);
            row.addView(name, flex());
            row.addView(icon(R.drawable.ic_arrow, colors.TEXT, 17));
            clickable(row, address.label() + " · вибрати адресу або підчергу", this::openAddresses);
            return row;
        }
        boolean named = !address.name.isEmpty();
        add(name, label(named ? address.name : address.address.city, 15, colors.TEXT, true), 0);
        add(name, label(named ? address.address.label() : address.address.street + ", " + address.address.house,
                12, colors.MUTED, false), 1);
        row.addView(name, flex());
        if (address.group >= 0) {
            divider(row);
            row.addView(label(address.summary(), 12, colors.TEXT, false));
        }
        row.addView(icon(R.drawable.ic_arrow, colors.TEXT, 17));
        clickable(row, "Збережені адреси · " + address.label() + " · " + address.summary(), this::openAddresses);
        return row;
    }

    private void addressesPage(Schedule schedule, long now) {
        SavedAddress current = store.activeAddress(), widget = store.widgetAddress();
        if (current == null) { emptySelection(); return; }
        if (!store.groups(false).isEmpty() && (!schedule.fresh(now) || store.lastFailure() != 0)) {
            add(body, label(status(schedule, now), 14, colors.MUTED, false), 5);
        }
        for (SavedAddress entry : store.addresses()) {
            boolean selected = current.id().equals(entry.id());
            LinearLayout box = card(colors.SURFACE, selected ? colors.AMBER : colors.BORDER);
            LinearLayout row = horizontal();
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.addView(label(entry.name.isEmpty() ? entry.location() : entry.name, 18, colors.TEXT, true), flex());
            row.addView(icon(R.drawable.ic_arrow, colors.MUTED, 18));
            add(box, row, 0);
            if (!entry.name.isEmpty()) add(box, label(entry.location(), 14, colors.MUTED, false), 4);
            String flags = entry.summary() + (entry.notifications ? "" : " · без сповіщень")
                    + (widget != null && entry.id().equals(widget.id()) ? " · віджет" : "");
            add(box, label(flags, 13, colors.MUTED, false), 5);
            if (entry.group >= 0) {
                String value = overviewStatus(entry, schedule, schedule.timing(entry.group, now), Schedule.dateAt(now));
                add(box, label(value, 16, colors.AMBER, true), 10);
            }
            if (!entry.manual()) {
                Incident.Snapshot snapshot = store.incidents(entry.id());
                Incident event = snapshot.primary(now);
                if (event != null) {
                    add(box, label(event.title() + " · " + event.timing(), 14, colors.ALERT, true), 8);
                }
                if ((entry.group < 0 && event == null) || !snapshot.fresh(now) || store.incidentFailure(entry.id())) {
                    add(box, label(incidentStatus(entry.id(), snapshot, now), 13, colors.MUTED, false), 6);
                }
            }
            box.setSelected(selected);
            clickable(box, null, () -> activateAddress(entry.id()));
            add(box, action(entry.manual() ? "Налаштувати підчергу" : "Налаштувати адресу", colors.SURFACE_RAISED, colors.TEXT, 14, null,
                    () -> addressOptions(entry.id())), 12);
            add(body, box, 12);
        }
        add(body, action("Додати адресу", colors.AMBER, colors.ON_AMBER, 15, null, this::findAddress), 16);
        add(body, action("Додати підчергу без адреси", colors.SURFACE, colors.TEXT, 15, null, () -> chooseGroup(null)), 8);
    }

    private void historyPage() {
        List<AppHistory.Entry> entries = AppHistory.read(store);
        if (entries.isEmpty()) {
            add(body, label("Змін графіка поки немає.", 16, colors.MUTED, false), 16);
            return;
        }
        for (int i = 0; i < Math.min(entries.size(), historyLimit); i++) {
            AppHistory.Entry e = entries.get(i);
            LinearLayout box = card(colors.SURFACE, colors.BORDER);
            String stamp = DAY_LABEL.format(Schedule.dateAt(e.time)) + ", " + Schedule.CLOCK.format(Instant.ofEpochMilli(e.time));
            add(box, label(stamp, 13, colors.MUTED, false), 0);
            String title = e.title.replaceFirst("^Змінено графік · ", "");
            add(box, label(title, 16, colors.AMBER, true), 6);
            add(box, label(e.detail, 15, colors.TEXT, false), 8);
            add(body, box, 12);
        }
        if (entries.size() > historyLimit) add(body, action("Показати раніші", colors.SURFACE,
                colors.TEXT, 14, null, () -> { historyLimit += HISTORY_PAGE_SIZE; render(); }), 10);
    }

    private void settingsPage(long now) {
        LinearLayout theme = strip(colors.SURFACE, colors.BORDER);
        theme.addView(icon(R.drawable.ic_sun, colors.AMBER, 22));
        android.widget.Switch toggle = new android.widget.Switch(this);
        toggle.setText("Світла тема");
        toggle.setTextSize(16);
        toggle.setTextColor(colors.TEXT);
        toggle.setChecked(colors.light);
        toggle.setPadding(dp(12), 0, 0, 0);
        toggle.setMinHeight(dp(36));
        toggle.setOnCheckedChangeListener((v, light) -> {
            store.preferences.edit().putBoolean(Palette.KEY, light).apply();
            OutageWidget.update(this);
            recreate();
        });
        theme.addView(toggle, flex());
        theme.setOnClickListener(v -> toggle.toggle());
        add(body, theme, 8);
        if (store.hasSelection()) {
            backgroundWarning(now);
            notificationCard(!store.groups(true).isEmpty(), store.addresses());
        }
        add(body, action("Додати віджет", colors.SURFACE, colors.TEXT, 15, null, this::addWidget), 12);
        sourceLinks();
        add(body, action("Про застосунок", colors.SURFACE, colors.TEXT, 15, null, this::about), 14);
        add(body, action("Політика конфіденційності", colors.SURFACE, colors.MUTED, 13, null, this::privacy), 8);
    }

    private static final String CONTACT = "https://t.me/svtilovolyni?direct";

    private void about() {
        new SvitloDialog(this, "Світло Волині", "Версія 1.0 · Android")
                .detail("Незалежний проєкт", "Застосунок не представляє Волиньобленерго. Графіки та перерви отримуємо з його публічних сервісів.")
                .detail("Точність даних", "Час відновлення орієнтовний. Фактична наявність світла може відрізнятися від графіка. Android може затримувати сповіщення.")
                .action("Написати розробнику ↗", true, () -> open(CONTACT))
                .action("Канал у Telegram ↗", false, () -> open("https://t.me/svtilovolyni"))
                .action("Джерело даних ↗", false, () -> open(VolynSource.SCHEDULE_PAGE))
                .action("Політика конфіденційності", false, this::privacy)
                .action("Закрити", false, null).show();
    }

    private void privacy() {
        new SvitloDialog(this, "Політика конфіденційності", "Світло Волині · 18 грудня 2026")
                .detail("Хто відповідає за застосунок", "«Світло Волині» — незалежний застосунок для Android. Розробник не представляє ПрАТ «Волиньобленерго». Щодо приватності та роботи застосунку можна написати розробнику через повідомлення каналу в Telegram.")
                .detail("Адреса й підчерга", "Під час пошуку та фонових перевірок застосунок передає населений пункт і вулицю через HTTPS на www.energy.volyn.ua. Номер будинку застосунок звіряє на телефоні. Назви на кшталт «Дім» залишаються на пристрої. Якщо вибрати лише підчергу, дані адреси для неї не запитуються.")
                .detail("Запити до джерел", "Графіки та їхні зображення надходять з api-voe-poweron.inneti.net. Сервери, до яких підключається застосунок, бачать IP-адресу та технічні дані запиту. Роботу цих сервісів і строки зберігання їхніх журналів визначають їхні власники. Коли ви відкриваєте посилання або пишете в Telegram, діють правила відповідного сервісу.")
                .detail("Зберігання на телефоні", "Збережені адреси, підчерги, налаштування, графіки, історія змін і відомості про сповіщення зберігаються локально. Для роботи без інтернету кешується до чотирьох зображень. Сповіщення й віджет можуть показувати назву збереженої адреси. Застосунок не містить реклами або аналітики та не потребує облікового запису.")
                .detail("Як видалити дані", "Запис можна видалити на вкладці «Адреси». Щоб стерти також історію, діагностику та кеш, очистьте сховище застосунку в налаштуваннях Android або видаліть застосунок. Зміна налаштувань сповіщень не вимикає оновлення збережених адрес. Щоб припинити перевірку вулиці, видаліть відповідні адреси.")
                .action("Написати розробнику ↗", false, () -> open(CONTACT))
                .action("Закрити", true, null).show();
    }

    private void backgroundWarning(long now) {
        LinearLayout warning = card(colors.SURFACE, colors.BORDER);
        long last = store.groups(false).isEmpty() ? 0 : store.lastBackgroundRefresh();
        boolean delayed = last > 0 && now - last > 2 * RefreshJob.REFRESH_INTERVAL_MINUTES * 60_000L;
        String heading = delayed ? "Фонова перевірка затримується" : "Фонові перевірки";
        add(warning, label(heading, 16, delayed ? colors.AMBER : colors.TEXT, true), 0);
        add(warning, label("Приблизно раз на " + RefreshJob.REFRESH_INTERVAL_MINUTES
                + " хв. Android може відкласти перевірку й доставку сповіщень.", 14, colors.MUTED, false), 6);
        if (last > 0) {
            String date = DAY_LABEL.format(Schedule.dateAt(last));
            add(warning, label("Графік перевірено у фоні · " + date + ", "
                    + Schedule.CLOCK.format(Instant.ofEpochMilli(last)), 12, colors.MUTED, false), 7);
        }
        add(warning, action("Діагностика сповіщень", colors.SURFACE_RAISED, colors.TEXT, 14, null,
                () -> DeliveryStatus.show(this, store)), 10);
        add(body, warning, 12);
    }

    private String status(Schedule schedule, long now) {
        if (loading) {
            return "Оновлюємо графік…";
        }
        if (schedule.checkedAt == 0) {
            return "Графік не завантажено";
        }
        if (store.lastFailure() != 0 || !schedule.fresh(now)) {
            String stamp = "о " + Schedule.CLOCK.format(Instant.ofEpochMilli(schedule.checkedAt));
            LocalDate checked = Schedule.dateAt(schedule.checkedAt);
            if (!checked.equals(Schedule.dateAt(now))) stamp = DAY_LABEL.format(checked) + " " + stamp;
            return "Збережено " + stamp;
        }
        return "Оновлено о " + Schedule.CLOCK.format(Instant.ofEpochMilli(schedule.checkedAt));
    }

    private void emptySelection() {
        LinearLayout start = card(colors.SURFACE, colors.BORDER);
        add(start, label("Знайдіть свій графік", 25, colors.TEXT, true), 0);
        add(start, label("Введіть адресу, щоб стежити за погодинними, аварійними та ремонтними відключеннями.",
                15, colors.MUTED, false), 10);
        add(start, action("Знайти за адресою", colors.AMBER, colors.ON_AMBER, 15, null, this::findAddress), 19);
        add(start, action("Вибрати підчергу без адреси", colors.SURFACE_RAISED, colors.TEXT, 15, null,
                () -> chooseGroup(null)), 9);
        add(body, start, 22);
    }

    private void scheduleCard(Schedule schedule, int group, LocalDate date, LocalDate today, long now) {
        LinearLayout options = horizontal();
        for (int i = 0; i < 2; i++) {
            final int offset = i;
            boolean selected = i == dayOffset;
            LinearLayout tab = vertical();
            TextView text = label(i == 0 ? "Сьогодні" : "Завтра", 16, selected ? colors.TEXT : colors.MUTED, selected);
            text.setGravity(Gravity.CENTER);
            text.setMinHeight(dp(46));
            add(tab, text, 0);
            View line = new View(this);
            line.setBackgroundColor(selected ? colors.GOLD : colors.BORDER);
            add(tab, line, 0, dp(2));
            tab.setSelected(selected);
            clickable(tab, text.getText() + ", " + DAY_LABEL.format(today.plusDays(i)),
                    () -> { dayOffset = offset; render(); });
            options.addView(tab, flex());
        }
        add(body, options, 5);
        flexibleGap(.7f);

        Schedule.Day day = schedule.day(date);
        List<Schedule.Window> windows = day == null ? java.util.Collections.emptyList() : day.windows(group);
        long past = windows.stream().filter(window -> window.end <= now).count();
        LinearLayout heading = horizontal();
        heading.setGravity(Gravity.CENTER_VERTICAL);
        heading.addView(label("Години відключень", 18, colors.TEXT, true), flex());
        if (windows.size() > 1 || past > 0) {
            long total = windows.stream().mapToLong(w -> w.end - w.start).sum();
            String duration = Schedule.Window.durationLabel(total);
            TextView sum = label("Разом " + duration, 12, colors.MUTED, false);
            sum.setContentDescription("Загальна тривалість за графіком · " + duration);
            heading.addView(sum);
        }
        if (day != null) {
            heading.addView(iconAction(R.drawable.ic_image, "Зображення графіка", () ->
                    startActivity(new Intent(this, GraphActivity.class)
                            .putExtra("date", day.date.toEpochDay()).putExtra("group", group)
                            .putExtra("image", day.path).putExtra("checked", schedule.checkedAt))));
        }
        heading.setMinimumHeight(dp(48));
        add(body, heading, 2);
        flexibleGap(.45f);
        boolean fetchFailed = !loading && store.lastFailure() != 0;
        if (fetchFailed && !offline) {
            String warning = "Не отримали даних графіка від сервера.";
            if (day != null) warning += " Показуємо збережений графік.";
            add(body, label(warning, 14, colors.ALERT, false), 6);
        }
        if (day == null) {
            if (!fetchFailed || offline) {
                String missing = offline ? "На цю дату немає збереженого графіка." : schedule.checkedAt == 0
                        ? (loading ? "Завантажуємо дані Волиньобленерго…" : "Графік поки недоступний.")
                        : !schedule.checkedDate.equals(today) || !schedule.fresh(now)
                        ? "Свіжі дані для цієї дати поки недоступні."
                        : "Волиньобленерго поки не опублікувало графік на цю дату.";
                add(body, label(missing, 14, colors.MUTED, false), 5);
            }
        } else if (day.off[group] < 0) {
            add(body, label("Години не вдалося розпізнати. Натисніть значок зображення, щоб переглянути оригінал.",
                    14, colors.MUTED, false), 6);
        } else {
            int minute = date.equals(today) ? Instant.ofEpochMilli(now).atZone(Schedule.KYIV).toLocalTime().toSecondOfDay() / 60 : -1;
            add(body, new Timeline(day.off[group], minute), 0, dp(28));
            LinearLayout axis = horizontal();
            String[] ticks = {"00", "06", "12", "18", "24"};
            for (int i = 0; i < ticks.length; i++) {
                TextView tick = label(ticks[i], 11, colors.MUTED, false);
                tick.setGravity(i == 0 ? Gravity.START : i == 4 ? Gravity.END : Gravity.CENTER);
                axis.addView(tick, new LinearLayout.LayoutParams(0, WRAP, i == 0 || i == 4 ? .5f : 1));
            }
            axis.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            add(body, axis, 1);
            flexibleGap(.85f);
            if (windows.isEmpty() && !date.equals(today)) {
                add(body, label("На завтра відключень не заплановано", 15, colors.TEXT, true), 12);
            }
            boolean compact = windows.size() - (pastOutagesExpanded ? 0 : past) >= 3;
            if (compact) body.setPadding(dp(14), dp(6), dp(14), dp(6));
            for (Schedule.Window window : windows) {
                boolean elapsed = window.end <= now;
                if (elapsed && !pastOutagesExpanded) continue;
                LinearLayout row = strip(colors.SURFACE, colors.BORDER);
                if (compact) {
                    row.setMinimumHeight(dp(37));
                    row.setPadding(dp(13), dp(5), dp(12), dp(5));
                }
                row.addView(icon(R.drawable.ic_power, elapsed ? colors.MUTED : colors.AMBER, 21));
                divider(row);
                row.addView(label(window.period(), 17, elapsed ? colors.MUTED : colors.TEXT, true), flex());
                row.addView(label(window.durationLabel(), 13, colors.MUTED, false));
                add(body, row, compact ? 6 : 9);
            }
            if (past > 0) {
                String toggle = "Минулі відключення (" + past + ")  " + (pastOutagesExpanded ? "▴" : "▾");
                TextView expand = action(toggle, colors.BACKGROUND, colors.MUTED, 13, null, () -> {
                    pastOutagesExpanded = !pastOutagesExpanded;
                    render();
                });
                expand.setMinHeight(dp(38));
                add(body, expand, 0);
            }
        }
        TextView footer = label(DAY_LABEL.format(date) + "  ·  " + status(schedule, now), 12, colors.MUTED, false);
        footer.setGravity(Gravity.CENTER);
        flexibleGap(.4f);
        add(body, footer, 7);
    }

    static String remainingTime(long target, long now) {
        long duration = Math.max(0, target - now);
        long minutes = (duration + 59_999L) / 60_000L;
        long hours = minutes / 60;
        return hours == 0 ? minutes + " хв" : minutes % 60 == 0 ? hours + " год" : hours + " год " + minutes % 60 + " хв";
    }

    private void incidentCard(long now) {
        String id = store.activeAddress().id();
        Incident.Snapshot snapshot = store.incidents(id);
        boolean reliable = !store.incidentFailure(id) && snapshot.fresh(now);
        Incident event = snapshot.primary(now);
        boolean urgent = event != null && event.start <= now;
        LinearLayout row = strip(colors.SURFACE, urgent ? colors.ALERT : colors.BORDER);
        row.setMinimumHeight(dp(48));
        row.addView(icon(event == null && reliable ? R.drawable.ic_shield : R.drawable.ic_warning,
                urgent ? colors.ALERT : colors.AMBER, 22));
        divider(row);
        LinearLayout info = vertical();
        if (event != null) {
            if (!urgent || !reliable) add(info, label(event.title(), 15, urgent ? colors.ALERT : colors.TEXT, true), 0);
            else add(info, label("Час перерви за адресою", 14, colors.TEXT, true), 0);
            add(info, label(event.timing(), 14, colors.TEXT, false), 3);
        } else if (reliable) {
            add(info, label("Перерв за адресою немає", 14, colors.TEXT, true), 0);
        }
        if (!reliable) add(info, label(incidentStatus(id, snapshot, now), 13, colors.MUTED, false), 2);
        row.addView(info, flex());
        row.addView(icon(R.drawable.ic_arrow, colors.MUTED, 16));
        clickable(row, null, () -> openIncidents(id));
        add(body, row, 14);
    }

    private String incidentStatus(String addressId, Incident.Snapshot snapshot, long now) {
        if (loading && snapshot.checkedAt == 0) return "Перевіряємо перерви за адресою…";
        if (store.incidentFailure(addressId)) return snapshot.checkedAt == 0
                ? "Не вдалося перевірити адресу. Спробуйте оновити дані."
                : "Збережені дані. Остання перевірка не вдалася.";
        if (snapshot.checkedAt == 0) return "Дані ще не завантажено.";
        long updated = snapshot.publishedAt > 0 ? snapshot.publishedAt : snapshot.checkedAt;
        if (!snapshot.fresh(now)) return "Дані про перерви застаріли.";
        String stamp = Schedule.CLOCK.format(Instant.ofEpochMilli(updated));
        boolean active = snapshot.incidents.stream().anyMatch(event -> event.relevant(now));
        return active ? "Дані Волиньобленерго станом на " + stamp
                : "Станом на " + stamp + " перерв за адресою не опубліковано.";
    }

    private void openIncidents(String addressId) {
        if (isFinishing() || isDestroyed()) return;
        SavedAddress entry = store.address(addressId);
        if (entry == null || entry.manual()) return;
        long now = System.currentTimeMillis();
        Incident.Snapshot snapshot = store.incidents(addressId);
        SvitloDialog dialog = new SvitloDialog(this, "Перерви за адресою",
                entry.location() + "\n\n" + incidentStatus(addressId, snapshot, now));
        for (Incident event : snapshot.incidents) {
            if (event.relevant(now)) dialog.detail(event.title(), event.timing());
        }
        dialog.action("Дані Волиньобленерго ↗", false, () -> open(VolynSource.INCIDENT_PAGE))
                .action("Закрити", true, null)
                .show();
    }

    private void notificationCard(boolean hasGroup, List<SavedAddress> addresses) {
        LinearLayout panel = card(colors.SURFACE, colors.BORDER);
        add(panel, label("Сповіщення", 19, colors.TEXT, true), 0);
        long count = addresses.stream().filter(entry -> entry.notifications).count();
        boolean hasAddress = addresses.stream().anyMatch(a -> !a.manual() && a.notifications);
        boolean scheduleEnabled = hasGroup && Alerts.enabled(this);
        boolean incidentsEnabled = hasAddress && Alerts.incidentsEnabled(this);
        if (scheduleEnabled || incidentsEnabled) {
            int types = 0, total = 0;
            for (Store.Notice type : Store.Notice.values()) {
                if ((type == Store.Notice.REPAIR || type == Store.Notice.EMERGENCY) ? !incidentsEnabled : !scheduleEnabled) continue;
                total++;
                if (store.allows(type)) types++;
            }
            String info = types == 0 ? "Усі доступні типи сповіщень вимкнено"
                    : "Увімкнено типів сповіщень · " + types + " з " + total;
            add(panel, label(info, 13, colors.MUTED, false), 5);
        }
        if (!addresses.isEmpty()) {
            add(panel, action("Вибрати адреси · " + count + " з " + addresses.size() + "  ▾",
                    colors.SURFACE_RAISED, colors.TEXT, 14, null, this::pickNotificationAddresses), 12);
        }
        add(panel, action("Типи сповіщень", colors.SURFACE_RAISED, colors.TEXT, 14, null,
                this::pickNoticeTypes), 8);
        if (scheduleEnabled && store.allows(Store.Notice.ADVANCE)) {
            add(panel, action("Нагадувати за " + store.lead() + " хв  ▾", colors.SURFACE_RAISED, colors.TEXT, 14, null,
                    this::pickLead), 12);
        }
        if (scheduleEnabled && !Alerts.exact(this) && (store.allows(Store.Notice.START)
                || store.allows(Store.Notice.RESTORE) || store.allows(Store.Notice.ADVANCE))) {
            add(panel, label("Щоб нагадування надходили вчасно, дозвольте точні нагадування в Android.",
                    13, colors.MUTED, false), 13);
            add(panel, action("Дозволити точні нагадування", colors.SURFACE_RAISED, colors.TEXT, 14, null,
                    () -> startActivity(new Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                            Uri.parse("package:" + getPackageName())))), 7);
        }
        add(panel, label("Енергозбереження може затримувати оновлення та сповіщення.", 13, colors.AMBER, false), 13);
        if (!hasGroup && !hasAddress) {
            add(panel, label("Сповіщення вимкнено для всіх збережених адрес.", 14, colors.MUTED, false), 9);
        } else if (!scheduleEnabled && !incidentsEnabled) {
            add(panel, label("Увімкніть сповіщення Android, щоб отримувати повідомлення про відключення.",
                    14, colors.MUTED, false), 6);
            add(panel, action("Увімкнути сповіщення", colors.AMBER, colors.ON_AMBER, 14, null,
                    this::askNotifications), 12);
        } else if ((hasGroup && !scheduleEnabled) || (hasAddress && !incidentsEnabled)) {
            add(panel, action("Налаштувати категорії сповіщень", colors.SURFACE_RAISED, colors.TEXT, 14, null,
                    this::askNotifications), 7);
        }
        add(body, panel, 12);
    }

    private void pickNoticeTypes() {
        SvitloDialog dialog = new SvitloDialog(this, "Типи сповіщень",
                "Вибір діє для всіх адрес і підчерг, де ввімкнено сповіщення.");
        android.content.SharedPreferences.Editor editor = store.preferences.edit();
        for (Store.Notice type : Store.Notice.values()) {
            dialog.check(type.title, type.hint, store.allows(type), on -> editor.putBoolean(type.key(), on));
        }
        dialog.action("Зберегти", true, () -> {
            editor.apply();
            applyAddressSettings();
            showPendingIncidentNotifications();
        }).action("Скасувати", false, null).show();
    }

    private void pickNotificationAddresses() {
        SvitloDialog dialog = new SvitloDialog(this, "Адреси для сповіщень",
                "Позначте адреси для нагадувань, змін графіка та перерв. Для однієї підчерги "
                        + "повідомлення про графік надійде один раз.");
        Map<String, Boolean> changes = new HashMap<>();
        for (SavedAddress entry : store.addresses()) {
            String id = entry.id();
            dialog.check(entry.label(), entry.summary(), entry.notifications, checked -> {
                if (checked == entry.notifications) changes.remove(id);
                else changes.put(id, checked);
            });
        }
        dialog.action("Зберегти", true, () -> {
            if (changes.isEmpty()) return;
            store.setAddressNotifications(changes);
            applyAddressSettings();
            if (changes.containsValue(true)) {
                showPendingScheduleNotifications();
                showPendingIncidentNotifications();
            }
        }).action("Скасувати", false, null).show();
    }

    private void sourceLinks() {
        add(body, label("Волиньобленерго", 14, colors.MUTED, true), 18);
        add(body, action("Офіційний графік ↗", colors.SURFACE, colors.TEXT, 13, null,
                () -> open(VolynSource.SCHEDULE_PAGE)), 7);
        add(body, action("Аварійні та ремонтні перерви ↗", colors.SURFACE, colors.TEXT, 13, null,
                () -> open(VolynSource.INCIDENT_PAGE)), 7);
    }

    private void findAddress() {
        editAddress(null);
    }

    private void editAddress(SavedAddress entry) {
        Intent intent = new Intent(this, AddressActivity.class);
        editingAddress = entry == null ? null : entry.id();
        if (entry != null) entry.address.putInto(intent).putExtra(AddressActivity.EXISTING_GROUP, entry.group);
        startActivityForResult(intent, ADDRESS_REQUEST);
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != ADDRESS_REQUEST) return;
        String replacing = editingAddress;
        editingAddress = null;
        if (result == RESULT_OK && data != null) {
            select(data.getIntExtra("group", -1), OutageAddress.from(data), replacing);
        }
    }

    private void select(int group, OutageAddress address, String replacing) {
        if ((address == null && group < 0) || group < -1 || group >= Schedule.GROUP_COUNT) {
            return;
        }
        store.saveAddress(group, address, replacing);
        page = 0;
        scroll.scrollTo(0, 0);
        dayOffset = 0;
        pastOutagesExpanded = false;
        loading = false;
        applyAddressSettings();
        refresh();
    }

    private void chooseGroup(SavedAddress editing) {
        SvitloDialog dialog = new SvitloDialog(this, "Виберіть підчергу",
                "Без адреси доступні погодинний графік і нагадування. Для аварійних і ремонтних перерв потрібна адреса.");
        String replacing = editing == null ? null : editing.id();
        for (int i = 0; i < Schedule.GROUP_COUNT; i += 2) {
            final int first = i;
            dialog.secondaryPair(Schedule.groupName(i), () -> select(first, null, replacing),
                    Schedule.groupName(i + 1), () -> select(first + 1, null, replacing));
        }
        dialog.action("Скасувати", false, null).show();
    }

    private void openAddresses() {
        SavedAddress current = store.activeAddress();
        if (current == null) { findAddress(); return; }
        SvitloDialog dialog = new SvitloDialog(this, "Збережені адреси", "Виберіть адресу для перегляду графіка.");
        List<SavedAddress> addresses = store.addresses();
        if (addresses.size() > 1) dialog.choice("Усі адреси", false, () -> changePage(1));
        for (SavedAddress entry : addresses) {
            String details = entry.summary() + (entry.notifications ? "" : " · без сповіщень");
            dialog.choice(entry.label() + "\n" + details, entry.id().equals(current.id()),
                    () -> activateAddress(entry.id()));
        }
        dialog.action("Додати адресу", true, this::findAddress)
                .action("Додати підчергу без адреси", false, () -> chooseGroup(null))
                .action(current.manual() ? "Налаштувати підчергу" : "Налаштувати вибрану адресу", false, () -> addressOptions(current.id()))
                .action("Закрити", false, null).show();
    }

    private String overviewStatus(SavedAddress entry, Schedule schedule, Schedule.Timing timing, LocalDate today) {
        Schedule.Window window = timing.closest();
        if (window == null) {
            Schedule.Day day = schedule.day(today);
            return day != null && day.off[entry.group] >= 0 ? "Сьогодні більше відключень немає" : "Очікуємо графік";
        }
        long point = timing.active == null ? window.start : window.end;
        LocalDate date = Schedule.dateAt(point);
        String dateLabel = date.equals(today) ? "Сьогодні" : date.equals(today.plusDays(1)) ? "Завтра" : DAY_LABEL.format(date);
        String end = Schedule.CLOCK.format(Instant.ofEpochMilli(window.end));
        if (timing.active != null) return dateLabel + " до " + end + "\nВідключення за графіком";
        String start = Schedule.CLOCK.format(Instant.ofEpochMilli(window.start));
        if (!date.equals(Schedule.dateAt(window.end))) end = DAY_LABEL.format(Schedule.dateAt(window.end)) + ", " + end;
        return dateLabel + " " + start + "–" + end;
    }

    private void activateAddress(String id) {
        store.activateAddress(id);
        page = 0;
        scroll.scrollTo(0, 0);
        dayOffset = 0;
        pastOutagesExpanded = false;
        OutageWidget.update(this);
        render();
    }

    private void addressOptions(String id) {
        SavedAddress entry = store.address(id);
        if (entry == null) return;
        SavedAddress widget = store.widgetAddress();
        SavedAddress pinned = store.pinnedWidgetAddress();
        boolean inWidget = widget != null && id.equals(widget.id());
        boolean fixed = pinned != null && id.equals(pinned.id());
        boolean blocked = !getSystemService(android.app.NotificationManager.class).areNotificationsEnabled();
        String status = !entry.notifications ? "Сповіщення вимкнено"
                : blocked ? "Сповіщення заблоковано в Android" : "Сповіщення увімкнено";
        SvitloDialog dialog = new SvitloDialog(this, entry.label(), entry.summary() + " · " + status);
        dialog.action(entry.name.isEmpty() ? (entry.manual() ? "Назвати підчергу" : "Назвати адресу") : "Змінити назву", false, () -> renameAddress(entry));
        dialog.action(entry.notifications ? "Вимкнути сповіщення" : "Увімкнути сповіщення", false, () -> {
            store.setAddressNotifications(id, !entry.notifications);
            applyAddressSettings();
            if (!entry.notifications) {
                showPendingScheduleNotifications();
                showPendingIncidentNotifications();
            }
            addressOptions(id);
        });
        if (blocked && entry.notifications) dialog.action("Дозволити в Android", false, this::askNotifications);
        if (entry.group >= 0 || fixed) {
            if (inWidget) dialog.detail("Адреса у віджеті", fixed ? "Закріплено" : "Віджет показує вибрану адресу");
            dialog.action(fixed ? "Відкріпити від віджета" : "Закріпити у віджеті", false, () -> {
                store.pinWidgetAddress(fixed ? null : id);
                OutageWidget.update(this);
                render();
                addressOptions(id);
            });
        }
        dialog.action(entry.manual() ? "Змінити підчергу" : "Редагувати адресу", false, () -> {
                    if (entry.manual()) chooseGroup(entry); else editAddress(entry);
                })
                .action(entry.manual() ? "Видалити підчергу" : "Видалити адресу", false, () -> confirmRemoveAddress(entry))
                .action("Закрити", false, null).show();
    }

    private void renameAddress(SavedAddress entry) {
        SvitloDialog dialog = new SvitloDialog(this, entry.manual() ? "Назва підчерги" : "Назва адреси", entry.location());
        EditText name = dialog.nameField(entry.name);
        dialog.action("Зберегти", true, () -> {
            store.setAddressName(entry.id(), name.getText().toString());
            OutageWidget.update(this);
            render();
            addressOptions(entry.id());
        }).action("Скасувати", false, () -> addressOptions(entry.id())).show();
    }

    private void addWidget() {
        AppWidgetManager manager = AppWidgetManager.getInstance(this);
        ComponentName widget = new ComponentName(this, OutageWidget.class);
        try {
            if (manager.isRequestPinAppWidgetSupported() && manager.requestPinAppWidget(widget, null, null)) return;
        } catch (IllegalStateException | SecurityException unavailable) {
            // Some launchers only support adding widgets from their own picker.
        }
        new SvitloDialog(this, "Додати віджет", "Затисніть вільне місце на головному екрані, відкрийте «Віджети» "
                + "і виберіть «Найближче відключення» у списку «Світло Волині».")
                .action("Зрозуміло", true, null).show();
    }

    private void confirmRemoveAddress(SavedAddress entry) {
        new SvitloDialog(this, entry.manual() ? "Видалити підчергу?" : "Видалити адресу?", entry.location())
                .action("Видалити адресу", true, () -> {
                    store.removeAddress(entry.id());
                    dayOffset = 0;
                    applyAddressSettings();
                    if (page == 0 && store.activeAddress() != null) openAddresses();
                })
                .action("Скасувати", false, () -> addressOptions(entry.id())).show();
    }

    private void applyAddressSettings() {
        Alerts.cancelUnwatched(this);
        Alerts.arm(this);
        OutageWidget.update(this);
        RefreshJob.install(this);
        render();
    }

    private void pickLead() {
        SvitloDialog dialog = new SvitloDialog(this, "Час нагадування", "До відключення за погодинним графіком");
        for (int minutes : LEAD_TIMES) {
            dialog.choice("За " + minutes + " хв", store.lead() == minutes, () -> {
                store.setLead(minutes);
                Alerts.arm(this);
                render();
            });
        }
        dialog.action("Скасувати", false, null).show();
    }

    private void askNotifications() {
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                && (!store.preferences.getBoolean("notification_asked", false)
                || shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS))) {
            store.preferences.edit().putBoolean("notification_asked", true).apply();
            requestPermissions(new String[] {Manifest.permission.POST_NOTIFICATIONS}, NOTIFICATIONS_PERMISSION);
        } else {
            startActivity(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName()));
        }
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] permissions, int[] grants) {
        super.onRequestPermissionsResult(code, permissions, grants);
        if (code == NOTIFICATIONS_PERMISSION) {
            Alerts.arm(this);
            showPendingScheduleNotifications();
            showPendingIncidentNotifications();
            render();
        }
    }

    private void refresh() {
        if (loading || !store.hasSelection()) {
            return;
        }
        loading = true;
        int version = ++refreshVersion;
        render();
        RefreshJob.refresh(this, success -> {
            if (version == refreshVersion && !isFinishing() && !isDestroyed()) {
                loading = false;
                render();
            }
        });
    }

    private void showPendingScheduleNotifications() {
        Schedule schedule = store.read();
        long now = System.currentTimeMillis();
        if (schedule.fresh(now)) {
            for (int group : store.groups(true)) Alerts.notifyChanges(this, schedule, schedule, group, now);
        }
    }

    private void showPendingIncidentNotifications() {
        long now = System.currentTimeMillis();
        for (SavedAddress entry : store.addresses()) {
            if (entry.manual()) continue;
            Incident.Snapshot snapshot = store.incidents(entry.id());
            if (now - snapshot.checkedAt < Schedule.STALE_AFTER) Alerts.notifyIncidents(this, entry, snapshot, now);
        }
    }

    private void open(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (android.content.ActivityNotFoundException error) {
            new SvitloDialog(this, "Не вдалося відкрити посилання", "На телефоні немає доступного браузера.")
                    .action("Закрити", true, null).show();
        }
    }

    private LinearLayout vertical() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    private LinearLayout horizontal() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.HORIZONTAL);
        return layout;
    }

    private LinearLayout card(int color, int stroke) {
        LinearLayout panel = vertical();
        panel.setPadding(dp(16), dp(15), dp(16), dp(15));
        panel.setBackground(shape(color, 14, stroke));
        return panel;
    }

    private TextView label(String value, int size, int color, boolean strong) {
        TextView text = new TextView(this);
        text.setText(value);
        text.setTextColor(color);
        text.setTextSize(TypedValue.COMPLEX_UNIT_SP, size);
        text.setTypeface(strong ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        text.setIncludeFontPadding(false);
        text.setLineSpacing(dp(1), 1.06f);
        return text;
    }

    private TextView action(String value, int background, int foreground, int size, String description,
                            Runnable run) {
        TextView action = label(value, size, foreground, true);
        action.setPadding(dp(10), dp(7), dp(10), dp(7));
        action.setMinHeight(dp(48));
        action.setGravity(Gravity.CENTER);
        action.setBackground(new RippleDrawable(ColorStateList.valueOf(colors.RIPPLE),
                shape(background, 11, background == colors.SURFACE ? colors.BORDER : Color.TRANSPARENT), null));
        action.setFocusable(true);
        action.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View view,
                    android.view.accessibility.AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(view, info);
                info.setClassName("android.widget.Button");
            }
        });
        if (description != null) {
            action.setContentDescription(description);
        }
        action.setOnClickListener(view -> run.run());
        return action;
    }

    private GradientDrawable shape(int fill, int radius, int stroke) {
        GradientDrawable background = new GradientDrawable();
        background.setColor(fill);
        background.setCornerRadius(dp(radius));
        if (stroke != Color.TRANSPARENT) {
            background.setStroke(dp(.7f), stroke);
        }
        return background;
    }

    private void add(LinearLayout parent, View view, int top) {
        add(parent, view, top, WRAP);
    }

    private void add(LinearLayout parent, View view, int top, int height) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(MATCH, height);
        params.topMargin = dp(top);
        parent.addView(view, params);
    }

    private int dp(float value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private final class Timeline extends View {
        private final long slots;
        private final int minute;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        Timeline(long slots, int minute) {
            super(MainActivity.this);
            this.slots = slots;
            this.minute = minute;
            setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        @Override protected void onDraw(Canvas canvas) {
            float width = getWidth(), cell = width / Schedule.SLOTS;
            float top = dp(6), bottom = dp(19);
            paint.setColor(colors.TILE_POWER);
            canvas.drawRoundRect(0, top, width, bottom, dp(7), dp(7), paint);
            paint.setColor(colors.GOLD);
            for (int i = 0; i < Schedule.SLOTS;) {
                if ((slots & (1L << i)) == 0) { i++; continue; }
                int start = i++;
                while (i < Schedule.SLOTS && (slots & (1L << i)) != 0) i++;
                canvas.drawRoundRect(start * cell, top, i * cell, bottom, dp(4), dp(4), paint);
            }
            paint.setColor(colors.MUTED);
            paint.setStrokeWidth(dp(.8f));
            for (int i = 0; i < 5; i++) {
                float x = Math.max(dp(4), Math.min(width - dp(4), width * i / 4));
                canvas.drawLine(x, dp(22), x, dp(27), paint);
            }
            if (minute >= 0) {
                float x = Math.max(dp(1), Math.min(width - dp(1), width * minute / 1440f));
                paint.setStrokeWidth(dp(2));
                paint.setColor(colors.TEXT);
                canvas.drawLine(x, 0, x, dp(25), paint);
            }
        }
    }
}
