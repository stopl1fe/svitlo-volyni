package ua.volyn.svitlo;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.view.View;

import java.time.Instant;

/** A half dial. The highlighted quarter represents the next six hours. */
final class PowerDial extends View {
    private final Paint ink = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Palette colors;
    private final float density;
    private final float fontScale;
    private final String state, caption, value;
    private final int dot;
    private final float fraction;
    private final boolean timed;
    private final Typeface medium = Typeface.create("sans-serif-medium", Typeface.NORMAL);

    PowerDial(Context context, Palette palette, Schedule schedule, int group, long now,
              boolean cached, Incident activeIncident) {
        super(context);
        colors = palette;
        density = getResources().getDisplayMetrics().density;
        fontScale = getResources().getConfiguration().fontScale;
        Schedule.Timing timing = schedule.timing(group, now);
        boolean off = timing.active != null;
        Schedule.Day today = schedule.day(Schedule.dateAt(now));
        boolean known = group >= 0 && today != null && today.off[group] >= 0;
        long target = off ? timing.active.end : timing.upcoming == null ? 0 : timing.upcoming.start;
        if (activeIncident != null) target = activeIncident.end;
        timed = target > now;
        fraction = timed ? Math.min(1f, (target - now) / 21600000f) : 0f;
        state = activeIncident != null ? activeIncident.title() : cached ? "Збережений графік"
                : !known ? "Погодинний графік" : off ? "Відключення за графіком" : "За графіком світло є";
        dot = activeIncident != null ? colors.ALERT : !known || cached ? colors.MUTED : off ? colors.GOLD : colors.GOOD;
        if (activeIncident != null) {
            caption = timed ? "Орієнтовно до відновлення" : "Час відновлення";
            value = timed ? MainActivity.remainingTime(target, now) : "Уточнюється";
        } else if (timed) {
            boolean tomorrow = !Schedule.dateAt(target).equals(Schedule.dateAt(now));
            caption = (off ? "До увімкнення" : "До вимкнення") + (tomorrow
                    ? " · " + Schedule.CLOCK.format(Instant.ofEpochMilli(target)) + " завтра" : "");
            value = MainActivity.remainingTime(target, now);
        } else {
            caption = known ? "До кінця дня" : "На сьогодні";
            value = known ? "Відключень немає" : "Очікуємо графік";
        }
        setContentDescription(state + ". " + caption + ". " + value);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
    }

    @Override protected void onMeasure(int w, int h) {
        int width = MeasureSpec.getSize(w);
        int height = Math.round(Math.min(width * .55f, 232 * density));
        setMeasuredDimension(width, resolveSize(height, h));
    }

    @Override protected void onDraw(Canvas canvas) {
        float cx = getWidth() / 2f, h = getHeight(), unit = h / 182f;
        float r = Math.min(cx - 2 * unit, h - 12 * unit);
        float cy = r + 8 * unit;
        drawArc(canvas, colors, cx, cy, r, fraction, timed);
        float scale = Math.min(fontScale, 1.18f);
        ink.setTypeface(medium);
        ink.setTextSize(14.5f * unit * scale);
        fit(state, r * 1.38f);
        float w = ink.measureText(state);
        float baseline = 78 * unit;
        ink.setColor(dot);
        canvas.drawCircle(cx - w / 2 - 8 * unit, baseline - 5 * unit, 4.3f * unit, ink);
        ink.setColor(colors.TEXT);
        canvas.drawText(state, cx - w / 2 + 5 * unit, baseline, ink);
        ink.setTypeface(Typeface.DEFAULT);
        ink.setTextSize(15 * unit * scale);
        fit(caption, r * 1.62f);
        canvas.drawText(caption, cx - ink.measureText(caption) / 2, 112 * unit, ink);
        if (!timed) {
            ink.setTypeface(Typeface.DEFAULT_BOLD);
            ink.setTextSize(29 * unit * scale);
            fit(value, r * 1.68f);
            ink.setColor(colors.AMBER);
            canvas.drawText(value, cx - ink.measureText(value) / 2, 158 * unit, ink);
            return;
        }
        String[] parts = value.split(" ");
        float width = 0;
        for (String part : parts) {
            type(part, unit);
            width += ink.measureText(part) + 7 * unit;
        }
        width -= 7 * unit;
        float k = Math.min(1, r * 1.68f / width);
        float x = cx - width * k / 2;
        for (String part : parts) {
            type(part, unit * k);
            canvas.drawText(part, x, 175 * unit - (ink.getTextSize() < 40 * unit ? 8 : 0) * unit, ink);
            x += ink.measureText(part) + 7 * unit * k;
        }
    }

    private void type(String part, float scale) {
        boolean number = Character.isDigit(part.charAt(0));
        ink.setTextSize((number ? 72 : 26) * scale);
        ink.setTypeface(number ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        ink.setColor(number ? colors.AMBER : colors.TEXT);
    }

    private void fit(String text, float limit) {
        float w = ink.measureText(text);
        if (w > limit) ink.setTextSize(ink.getTextSize() * limit / w);
    }

    static void drawArc(Canvas canvas, Palette colors, float cx, float cy, float r, float fraction, boolean active) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeWidth(r * .009f);
        int index = 48 + Math.round(fraction * 48);
        for (int i = 0; i <= 96; i++) {
            double angle = Math.PI * (1 + i / 96.0);
            float dx = r * (float) Math.cos(angle), dy = r * (float) Math.sin(angle);
            boolean lit = active && i >= 48 && i <= index;
            p.setColor(lit ? colors.GOLD : colors.MUTED);
            if (!lit) p.setAlpha((int) (42 + 150 * -Math.sin(angle)));
            canvas.drawLine(cx + dx, cy + dy, cx + dx * .942f, cy + dy * .942f, p);
        }
        if (!active) return;
        double a = Math.PI * (1 + index / 96.0);
        float x = cx + r * .97f * (float) Math.cos(a);
        float y = cy + r * .97f * (float) Math.sin(a);
        p.setColor(colors.GOLD);
        p.setShader(new RadialGradient(x, y, r * .14f, 0xadff9900, 0x00ff9900, Shader.TileMode.CLAMP));
        canvas.drawCircle(x, y, r * .14f, p);
        p.setShader(null);
        canvas.drawCircle(x, y, r * .028f, p);
    }
}
