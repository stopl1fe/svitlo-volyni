package ua.volyn.svitlo;

import android.app.Activity;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class AddressActivity extends Activity {
    static final String EXISTING_GROUP = "existing_group";
    private static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT;
    private static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;
    private static final ExecutorService SEARCH = Executors.newSingleThreadExecutor();
    private Palette colors;
    private EditText city;
    private EditText street;
    private EditText number;
    private TextView search;
    private TextView status;
    private boolean loading;

    @Override
    protected void onCreate(Bundle saved) {
        colors = new Palette(this);
        if (colors.light) setTheme(R.style.AppLight);
        super.onCreate(saved);
        colors.bars(this);
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
        }
        ScrollView root = new ScrollView(this);
        root.setBackgroundColor(colors.BACKGROUND);
        root.setFillViewport(true);
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setBackgroundColor(colors.BACKGROUND);
        layout.setFocusableInTouchMode(true);
        if (Build.VERSION.SDK_INT >= 30) {
            root.setOnApplyWindowInsetsListener((v, insets) -> {
                android.graphics.Insets safe = insets.getInsets(WindowInsets.Type.systemBars()
                        | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
                v.setPadding(safe.left + dp(20), safe.top + dp(12), safe.right + dp(20), safe.bottom + dp(12));
                return insets;
            });
        } else {
            layout.setPadding(dp(20), dp(12), dp(20), dp(12));
        }

        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView back = button("‹", colors.SURFACE, colors.TEXT, this::finish);
        back.setTextSize(29);
        back.setContentDescription("Назад");
        header.addView(back, new LinearLayout.LayoutParams(dp(48), dp(48)));
        TextView title = text("Пошук за адресою", 22, colors.TEXT, true);
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(0, WRAP, 1);
        titleParams.setMarginStart(dp(10));
        header.addView(title, titleParams);
        add(layout, header, 0);
        add(layout, text("Введіть назви без скорочень «м.» і «вул.».", 14, colors.MUTED, false), 13);
        city = field("Місто або населений пункт", EditorInfo.IME_ACTION_NEXT);
        street = field("Вулиця або мікрорайон", EditorInfo.IME_ACTION_NEXT);
        number = field("Номер будинку", EditorInfo.IME_ACTION_SEARCH);
        city.setOnEditorActionListener((v, action, event) -> {
            if (action != EditorInfo.IME_ACTION_NEXT) return false;
            street.requestFocus();
            return true;
        });
        street.setOnEditorActionListener((v, action, event) -> {
            if (action != EditorInfo.IME_ACTION_NEXT) return false;
            number.requestFocus();
            return true;
        });
        number.setOnEditorActionListener((v, action, event) -> {
            if (action == EditorInfo.IME_ACTION_SEARCH) {
                lookup();
                return true;
            }
            return false;
        });
        add(layout, city, 15);
        add(layout, street, 8);
        add(layout, number, 8);
        search = button("Перевірити адресу", colors.AMBER, colors.ON_AMBER, this::lookup);
        add(layout, text("Для перевірки адреси й перерв у фоні надсилаємо місто та вулицю Волиньобленерго. Номер будинку звіряємо на телефоні.", 13, colors.MUTED, false), 12);
        add(layout, search, 13);
        status = text("", 14, colors.MUTED, false);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        status.setVisibility(View.GONE);
        add(layout, status, 13);
        add(layout, button("Довідник Волиньобленерго ↗", colors.SURFACE, colors.TEXT, this::official), 9);
        root.addView(layout);
        setContentView(root);
        layout.requestFocus();
        if (saved != null) {
            city.setText(saved.getString("city", ""));
            street.setText(saved.getString("street", ""));
            number.setText(saved.getString("number", ""));
        } else {
            OutageAddress current = OutageAddress.from(getIntent());
            if (current != null) {
                city.setText(current.city);
                street.setText(current.street);
                number.setText(current.house);
            }
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        state.putString("city", city.getText().toString());
        state.putString("street", street.getText().toString());
        state.putString("number", number.getText().toString());
        super.onSaveInstanceState(state);
    }

    private void lookup() {
        if (loading) {
            return;
        }
        OutageAddress address = OutageAddress.of(city.getText().toString(),
                street.getText().toString(), number.getText().toString());
        if (address == null) {
            status("Заповніть населений пункт, вулицю й номер будинку.");
            return;
        }
        getSystemService(InputMethodManager.class).hideSoftInputFromWindow(number.getWindowToken(), 0);
        city.clearFocus();
        street.clearFocus();
        number.clearFocus();
        loading = true;
        search.setEnabled(false);
        city.setEnabled(false);
        street.setEnabled(false);
        number.setEnabled(false);
        status("Перевіряємо в довіднику Волиньобленерго…");
        SEARCH.execute(() -> {
            try {
                AddressDirectory.House result = AddressDirectory.find(address.city, address.street, address.house);
                runOnUiThread(() -> applyResult(address, result, false));
            } catch (Exception error) {
                runOnUiThread(() -> applyResult(address, null, true));
            }
        });
    }

    private void applyResult(OutageAddress entered, AddressDirectory.House result, boolean failed) {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        loading = false;
        search.setEnabled(true);
        city.setEnabled(true);
        street.setEnabled(true);
        number.setEnabled(true);
        status.setVisibility(View.GONE);
        if (result == null) {
            String reason = failed
                    ? "Не отримали даних від довідника Волиньобленерго."
                    : "Цю адресу не знайдено в довіднику погодинних відключень.";
            OutageAddress original = OutageAddress.from(getIntent());
            int existingGroup = getIntent().getIntExtra(EXISTING_GROUP, -1);
            boolean keepGroup = failed && original != null && original.key().equals(entered.key())
                    && existingGroup >= 0 && existingGroup < Schedule.GROUP_COUNT;
            if (keepGroup) {
                new SvitloDialog(this, "Довідник недоступний", reason + " Можна залишити збережений графік для цієї адреси.")
                        .action("Залишити підчергу " + Schedule.groupName(existingGroup), true, this::finish)
                        .action("Редагувати адресу", false, null).show();
            } else {
                new SvitloDialog(this, "Перевірте адресу", entered.label() + "\n\n" + reason)
                        .action("Зберегти для адресних сповіщень", true, () -> done(entered, -1))
                        .action("Редагувати адресу", false, null).show();
            }
            return;
        }
        choose(result);
    }

    private void choose(AddressDirectory.House house) {
        OutageAddress address = OutageAddress.of(house.city, house.street, house.number);
        if (house.groups.size() == 1 && !house.notInSchedule && !house.unknown) {
            done(address, house.groups.iterator().next());
            return;
        }
        if (house.groups.isEmpty()) {
            new SvitloDialog(this, "Адресу знайдено", address.label() + "\n\n" + (house.notInSchedule
                    ? "Для цього будинку погодинні відключення не застосовуються."
                    : "Для цього будинку підчергу не вказано."))
                    .action("Зберегти адресу", true, () -> done(address, -1))
                    .action("Назад", false, null)
                    .show();
            return;
        }
        SvitloDialog dialog = new SvitloDialog(this, "Уточніть підчергу",
                address.label() + "\nДля цього будинку Волиньобленерго вказує кілька записів.");
        for (int group : house.groups) {
            dialog.choice("Підчерга " + Schedule.groupName(group), false, () -> done(address, group));
        }
        dialog.action("Лише адресні сповіщення", false, () -> done(address, -1))
                .secondaryPair("Довідник ↗", this::official, "Назад", null);
        dialog.show();
    }

    private void done(OutageAddress address, int group) {
        if (address != null) {
            setResult(RESULT_OK, address.putInto(new Intent().putExtra("group", group)));
            finish();
        }
    }

    private void status(String value) {
        status.setText(value);
        status.setVisibility(View.VISIBLE);
    }

    private void official() {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(VolynSource.ADDRESS_PAGE)));
        } catch (android.content.ActivityNotFoundException error) {
            status("На телефоні немає браузера.");
        }
    }

    private EditText field(String hint, int ime) {
        EditText field = new EditText(this);
        field.setHint(hint);
        field.setHintTextColor(colors.MUTED);
        field.setTextColor(colors.TEXT);
        field.setTextSize(16);
        field.setSingleLine(true);
        field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        field.setImeOptions(ime);
        field.setMinHeight(dp(55));
        field.setPadding(dp(13), dp(5), dp(13), dp(5));
        field.setBackground(surface(colors.SURFACE));
        field.setOnFocusChangeListener((view, focused) -> {
            GradientDrawable bg = surface(colors.SURFACE);
            if (focused) bg.setStroke(dp(1), colors.AMBER);
            view.setBackground(bg);
        });
        field.setFilters(new android.text.InputFilter[] {new android.text.InputFilter.LengthFilter(100)});
        return field;
    }

    private TextView button(String title, int fill, int foreground, Runnable action) {
        TextView button = text(title, 15, foreground, true);
        button.setGravity(Gravity.CENTER);
        button.setMinHeight(dp(48));
        button.setPadding(dp(10), dp(6), dp(10), dp(6));
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(colors.RIPPLE), surface(fill), null));
        button.setFocusable(true);
        button.setOnClickListener(v -> action.run());
        return button;
    }

    private GradientDrawable surface(int fill) {
        GradientDrawable background = new GradientDrawable();
        background.setColor(fill);
        background.setCornerRadius(dp(11));
        if (fill == colors.SURFACE) background.setStroke(dp(1), colors.BORDER);
        return background;
    }

    private TextView text(String value, int size, int color, boolean strong) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        view.setTypeface(Typeface.create(strong ? "sans-serif-medium" : "sans-serif", Typeface.NORMAL));
        return view;
    }

    private void add(LinearLayout parent, View view, int top) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(MATCH, WRAP);
        params.topMargin = dp(top);
        parent.addView(view, params);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
