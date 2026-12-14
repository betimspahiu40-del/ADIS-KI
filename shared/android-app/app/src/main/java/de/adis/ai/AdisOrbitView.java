package de.adis.ai;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.os.Build;
import android.view.View;

/** Draws the Android chat's animated ADIS mark without relaying out its text. */
public final class AdisOrbitView extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF bounds = new RectF();
    private final Path mark = new Path();
    private int accent = Color.rgb(98, 228, 188);
    private long startedAt;

    public AdisOrbitView(Context context) {
        super(context);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    public void setAccent(int color) {
        if (accent == color) return;
        accent = color;
        invalidate();
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        startedAt = android.os.SystemClock.uptimeMillis();
    }

    @Override
    public void onVisibilityAggregated(boolean visible) {
        super.onVisibilityAggregated(visible);
        if (visible) invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        boolean motion = Build.VERSION.SDK_INT < 26 || ValueAnimator.areAnimatorsEnabled();
        float elapsed = motion ? (android.os.SystemClock.uptimeMillis() - startedAt) / 1000f : 0f;
        float unit = Math.min(getWidth(), getHeight());
        float x = getWidth() * .66f;
        float y = getHeight() * .52f;

        paint.setColor(accent);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Math.max(1f, unit * .008f));
        for (int ring = 0; ring < 3; ring++) {
            float radius = unit * (.26f + ring * .12f);
            bounds.set(x - radius, y - radius, x + radius, y + radius);
            paint.setAlpha(43 + ring * 9);
            canvas.drawOval(bounds, paint);
            paint.setAlpha(150);
            canvas.drawArc(bounds, elapsed * (17 - 9 * ring) + 110 * ring, 36 + 9 * ring, false, paint);
        }

        float radius = unit * (.15f + .012f * (float) Math.sin(elapsed * 1.8f));
        mark.reset();
        mark.moveTo(x, y - radius);
        mark.lineTo(x + radius * .26f, y - radius * .23f);
        mark.lineTo(x + radius, y);
        mark.lineTo(x + radius * .26f, y + radius * .23f);
        mark.lineTo(x, y + radius);
        mark.lineTo(x - radius * .26f, y + radius * .23f);
        mark.lineTo(x - radius, y);
        mark.lineTo(x - radius * .26f, y - radius * .23f);
        mark.close();
        paint.setStyle(Paint.Style.FILL);
        paint.setAlpha(235);
        canvas.drawPath(mark, paint);
        if (motion && isShown()) postInvalidateOnAnimation();
    }
}
