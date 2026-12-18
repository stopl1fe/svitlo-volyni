package ua.volyn.svitlo;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.os.Bundle;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.WindowInsets;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.IOException;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class GraphActivity extends Activity {
    private static final int MATCH = -1, WRAP = -2;
    private final ExecutorService loader = Executors.newSingleThreadExecutor();
    private Palette colors;
    private GraphView graph;
    private LinearLayout controls;
    private TextView status, retry, reset, minus, plus;

    @Override protected void onCreate(Bundle saved) {
        colors = new Palette(this);
        if (colors.light) setTheme(R.style.AppLight);
        super.onCreate(saved);
        colors.bars(this);
        LinearLayout root = column();
        root.setBackgroundColor(colors.BACKGROUND);
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            root.setOnApplyWindowInsetsListener((v, insets) -> {
                android.graphics.Insets safe = insets.getInsets(WindowInsets.Type.systemBars()
                        | WindowInsets.Type.displayCutout());
                v.setPadding(safe.left, safe.top, safe.right, safe.bottom);
                return insets;
            });
        }
        LocalDate date = LocalDate.ofEpochDay(getIntent().getLongExtra("date", 0));
        String title = "Графік на " + date.format(DateTimeFormatter.ofPattern("d MMMM", Schedule.UKRAINIAN));
        int group = getIntent().getIntExtra("group", -1);
        String line = (group < 0 ? "" : "Підчерга " + Schedule.groupName(group) + "  ·  ") + "Волиньобленерго";
        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(14), dp(10), dp(14), dp(10));
        ImageView back = new ImageView(this);
        back.setImageResource(R.drawable.ic_arrow);
        back.setColorFilter(colors.TEXT);
        back.setRotation(180);
        back.setScaleType(ImageView.ScaleType.CENTER);
        action(back, "Назад", this::finish);
        header.addView(back, dp(48), dp(48));
        LinearLayout info = column();
        info.setPadding(dp(14), 0, 0, 0);
        TextView heading = label(title, 20, colors.TEXT);
        heading.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        info.addView(heading);
        info.addView(label(line, 13, colors.MUTED));
        header.addView(info, new LinearLayout.LayoutParams(0, WRAP, 1));
        root.addView(header, MATCH, WRAP);

        FrameLayout stage = new FrameLayout(this);
        graph = new GraphView();
        graph.setContentDescription(title + ". " + line);
        stage.addView(graph, MATCH, MATCH);
        LinearLayout message = column();
        message.setGravity(Gravity.CENTER);
        message.setPadding(dp(20), 0, dp(20), 0);
        status = label("", 16, colors.MUTED);
        status.setGravity(Gravity.CENTER);
        status.setPadding(0, 0, 0, dp(14));
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        message.addView(status);
        retry = button("Спробувати ще раз", 15, "Спробувати ще раз", this::load);
        message.addView(retry, dp(196), dp(48));
        stage.addView(message, new FrameLayout.LayoutParams(MATCH, WRAP, Gravity.CENTER));
        root.addView(stage, new LinearLayout.LayoutParams(MATCH, 0, 1));

        long age = System.currentTimeMillis() - getIntent().getLongExtra("checked", 0);
        if (age < 0 || age >= Schedule.STALE_AFTER) {
            TextView stale = label("Збережений графік може бути застарілим", 13, colors.ALERT);
            stale.setGravity(Gravity.CENTER);
            root.addView(stale, MATCH, WRAP);
        }
        controls = new LinearLayout(this);
        controls.setGravity(Gravity.CENTER);
        controls.setPadding(0, dp(10), 0, dp(14));
        minus = button("−", 26, "Зменшити", () -> graph.centerZoom(graph.zoom / 1.5f));
        reset = button("", 15, "Показати весь графік", () -> graph.centerZoom(1));
        plus = button("+", 26, "Збільшити", () -> graph.centerZoom(graph.zoom * 1.5f));
        controls.addView(minus, dp(50), dp(48));
        LinearLayout.LayoutParams middle = new LinearLayout.LayoutParams(dp(116), dp(48));
        middle.setMargins(dp(10), 0, dp(10), 0);
        controls.addView(reset, middle);
        controls.addView(plus, dp(50), dp(48));
        root.addView(controls, MATCH, WRAP);
        setContentView(root);
        load();
    }

    private void load() {
        controls.setVisibility(View.INVISIBLE);
        retry.setVisibility(View.GONE);
        status.setText("Завантажуємо графік…");
        String path = getIntent().getStringExtra("image");
        loader.execute(() -> {
            try {
                Bitmap image = VolynSource.openImage(getApplicationContext(), path);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) {
                        image.recycle();
                        return;
                    }
                    status.setVisibility(View.GONE);
                    graph.image = image;
                    graph.centerZoom(1);
                    controls.setVisibility(View.VISIBLE);
                });
            } catch (IOException failure) {
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    status.setText("Не вдалося завантажити зображення графіка.");
                    retry.setVisibility(View.VISIBLE);
                });
            }
        });
    }

    @Override protected void onDestroy() {
        loader.shutdownNow();
        graph.image = null;
        super.onDestroy();
    }

    private final class GraphView extends View {
        final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
        final RectF bounds = new RectF();
        Bitmap image;
        float zoom = 1, x, y;
        final ScaleGestureDetector pinch;
        final GestureDetector taps;

        GraphView() {
            super(GraphActivity.this);
            pinch = new ScaleGestureDetector(getContext(), new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                @Override public boolean onScale(ScaleGestureDetector d) {
                    zoomAt(zoom * d.getScaleFactor(), d.getFocusX(), d.getFocusY());
                    return true;
                }
            });
            pinch.setQuickScaleEnabled(false);
            taps = new GestureDetector(getContext(), new GestureDetector.SimpleOnGestureListener() {
                @Override public boolean onDown(MotionEvent e) { return true; }
                @Override public boolean onDoubleTap(MotionEvent e) {
                    zoomAt(zoom > 1 ? 1 : 3, e.getX(), e.getY());
                    return true;
                }
                @Override public boolean onScroll(MotionEvent start, MotionEvent end, float dx, float dy) {
                    if (!pinch.isInProgress() && end.getPointerCount() == 1 && zoom > 1) {
                        x -= dx;
                        y -= dy;
                        position();
                    }
                    return true;
                }
            });
        }

        @Override public boolean onTouchEvent(MotionEvent event) {
            if (image == null) return false;
            pinch.onTouchEvent(event);
            taps.onTouchEvent(event);
            return true;
        }

        void centerZoom(float factor) { zoomAt(factor, getWidth() / 2f, getHeight() / 2f); }

        void zoomAt(float factor, float fx, float fy) {
            float next = Math.max(1, Math.min(8, factor));
            x = fx - (fx - x) * next / zoom;
            y = fy - (fy - y) * next / zoom;
            zoom = next;
            position();
            reset.setText(zoom == 1 ? "100 %" : "Увесь графік");
            minus.setEnabled(zoom > 1);
            minus.setAlpha(zoom > 1 ? 1 : .38f);
            plus.setEnabled(zoom < 8);
            plus.setAlpha(zoom < 8 ? 1 : .38f);
        }

        void position() {
            if (image == null) return;
            float scale = zoom * Math.min((float)getWidth() / image.getWidth(), (float)getHeight() / image.getHeight());
            float w = image.getWidth() * scale, h = image.getHeight() * scale;
            x = w <= getWidth() ? (getWidth() - w) / 2 : Math.max(getWidth() - w, Math.min(0, x));
            y = h <= getHeight() ? (getHeight() - h) / 2 : Math.max(getHeight() - h, Math.min(0, y));
            bounds.set(x, y, x + w, y + h);
            invalidate();
        }

        @Override protected void onSizeChanged(int w, int h, int oldW, int oldH) { position(); }
        @Override protected void onDraw(Canvas canvas) {
            if (image != null) canvas.drawBitmap(image, null, bounds, paint);
        }
    }

    private int dp(int n) { return Math.round(n * getResources().getDisplayMetrics().density); }
    private LinearLayout column() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        return col;
    }
    private TextView label(String text, int size, int color) {
        TextView v = new TextView(this);
        v.setText(text);
        v.setTextSize(size);
        v.setTextColor(color);
        return v;
    }
    private TextView button(String text, int size, String description, Runnable task) {
        TextView v = label(text, size, colors.AMBER);
        v.setGravity(Gravity.CENTER);
        action(v, description, task);
        return v;
    }
    private void action(View v, String description, Runnable task) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(colors.SURFACE);
        bg.setCornerRadius(dp(14));
        bg.setStroke(dp(1), colors.BORDER);
        v.setBackground(new RippleDrawable(ColorStateList.valueOf(colors.RIPPLE), bg, null));
        v.setContentDescription(description);
        v.setOnClickListener(view -> task.run());
        v.setFocusable(true);
    }
}
