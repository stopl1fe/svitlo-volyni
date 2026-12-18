package ua.volyn.svitlo;

import android.app.Activity;
import android.app.Dialog;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.EditText;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.function.Consumer;

final class SvitloDialog {
    private final Activity activity;
    private final Palette colors;
    private final Dialog dialog;
    private final LinearLayout body;
    private final LinearLayout footer;

    SvitloDialog(Activity activity, String title, String description) {
        this.activity = activity;
        colors = new Palette(activity);
        dialog = new Dialog(activity);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setCanceledOnTouchOutside(true);

        ScrollView scroll = new ScrollView(activity);
        scroll.setVerticalScrollBarEnabled(false);
        body = new LinearLayout(activity);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(20), dp(19), dp(20), dp(16));
        body.setBackground(shape(colors.SURFACE, 18, colors.BORDER));
        scroll.addView(body);
        TextView heading = text(title, 22, colors.TEXT, true);
        if (android.os.Build.VERSION.SDK_INT >= 28) {
            heading.setAccessibilityHeading(true);
        }
        add(heading, 0);
        if (description != null && !description.isEmpty()) {
            add(text(description, 14, colors.MUTED, false), 8);
        }
        footer = new LinearLayout(activity);
        footer.setOrientation(LinearLayout.VERTICAL);
        dialog.setContentView(scroll);
    }

    SvitloDialog choice(String label, boolean selected, Runnable pick) {
        TextView row = button(label, selected ? colors.AMBER_DARK : colors.SURFACE_RAISED, selected ? colors.AMBER : colors.TEXT,
                selected ? colors.AMBER : colors.BORDER, Gravity.START | Gravity.CENTER_VERTICAL, pick);
        row.setSelected(selected);
        add(row, 8);
        return this;
    }

    void check(String title, String summary, boolean checked, Consumer<Boolean> changed) {
        CheckBox row = new CheckBox(activity);
        SpannableString label = new SpannableString(title + "\n" + summary);
        label.setSpan(new RelativeSizeSpan(.86f), title.length() + 1, label.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        label.setSpan(new ForegroundColorSpan(colors.MUTED), title.length() + 1, label.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        row.setText(label);
        row.setTextSize(15);
        row.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        row.setPadding(dp(8), dp(12), dp(12), dp(12));
        row.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        row.setChecked(checked);
        styleCheck(row, checked);
        row.setOnCheckedChangeListener((button, selected) -> {
            styleCheck(row, selected);
            changed.accept(selected);
        });
        add(row, 8);
    }

    private void styleCheck(CheckBox row, boolean checked) {
        row.setTextColor(checked ? colors.AMBER : colors.TEXT);
        row.setButtonTintList(ColorStateList.valueOf(checked ? colors.AMBER : colors.MUTED));
        row.setBackground(new RippleDrawable(ColorStateList.valueOf(colors.RIPPLE),
                shape(checked ? colors.AMBER_DARK : colors.SURFACE_RAISED, 12, checked ? colors.AMBER : colors.BORDER), null));
    }

    SvitloDialog detail(String title, String description) {
        LinearLayout block = new LinearLayout(activity);
        block.setOrientation(LinearLayout.VERTICAL);
        block.setPadding(dp(13), dp(11), dp(13), dp(11));
        block.setBackground(shape(colors.SURFACE_RAISED, 12, colors.BORDER));
        block.addView(text(title, 15, colors.AMBER, true));
        TextView subtitle = text(description, 14, colors.MUTED, false);
        subtitle.setPadding(0, dp(4), 0, 0);
        block.addView(subtitle);
        add(block, 8);
        return this;
    }

    EditText nameField(String value) {
        EditText field = new EditText(activity);
        field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        field.setSingleLine(true);
        field.setTextSize(16);
        field.setTextColor(colors.TEXT);
        field.setHintTextColor(colors.MUTED);
        field.setHint("Наприклад, Дім");
        field.setBackground(shape(colors.SURFACE_RAISED, 12, colors.BORDER));
        field.setPadding(dp(13), dp(10), dp(13), dp(10));
        field.setFilters(new InputFilter[] {new InputFilter.LengthFilter(32)});
        field.setText(value);
        field.setSelection(field.length());
        add(field, 12);
        return field;
    }

    SvitloDialog action(String label, boolean primary, Runnable run) {
        TextView button = button(label, primary ? colors.AMBER : colors.SURFACE_RAISED, primary ? colors.ON_AMBER : colors.AMBER,
                primary ? colors.AMBER : colors.BORDER, Gravity.CENTER, run);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(6);
        footer.addView(button, params);
        return this;
    }

    SvitloDialog secondaryPair(String leading, Runnable lead, String trailing, Runnable end) {
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams first = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        first.setMarginEnd(dp(7));
        row.addView(button(leading, colors.SURFACE, colors.AMBER, colors.BORDER, Gravity.CENTER, lead), first);
        row.addView(button(trailing, colors.SURFACE, colors.AMBER, colors.BORDER, Gravity.CENTER, end),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(6);
        footer.addView(row, params);
        return this;
    }

    void show() {
        if (footer.getChildCount() > 0) {
            add(footer, 10);
        }
        dialog.show();
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            window.setDimAmount(0.64f);
            int width = activity.findViewById(android.R.id.content).getWidth();
            if (width <= 0) {
                width = activity.getResources().getDisplayMetrics().widthPixels;
            }
            window.setLayout(Math.min(dp(440), width - dp(40)), ViewGroup.LayoutParams.WRAP_CONTENT);
        }
    }

    private TextView button(String label, int fill, int foreground, int stroke, int gravity, Runnable run) {
        TextView view = text(label, 15, foreground, true);
        view.setMinHeight(dp(48));
        view.setPadding(dp(13), dp(9), dp(13), dp(9));
        view.setGravity(gravity);
        view.setBackground(new RippleDrawable(ColorStateList.valueOf(colors.RIPPLE),
                shape(fill, 12, stroke), null));
        view.setFocusable(true);
        view.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View widget,
                    android.view.accessibility.AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(widget, info);
                info.setClassName("android.widget.Button");
            }
        });
        view.setOnClickListener(clicked -> {
            dialog.dismiss();
            if (run != null) run.run();
        });
        return view;
    }

    private TextView text(String value, int size, int color, boolean medium) {
        TextView view = new TextView(activity);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        view.setTypeface(Typeface.create(medium ? "sans-serif-medium" : "sans-serif", Typeface.NORMAL));
        view.setLineSpacing(dp(1), 1.06f);
        return view;
    }

    private void add(View view, int top) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(top);
        body.addView(view, params);
    }

    private GradientDrawable shape(int fill, int radius, int stroke) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(fill);
        shape.setCornerRadius(dp(radius));
        shape.setStroke(Math.max(1, dp(.65f)), stroke);
        return shape;
    }

    private int dp(float value) {
        return Math.round(value * activity.getResources().getDisplayMetrics().density);
    }
}
