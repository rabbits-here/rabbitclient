package org.levimc.launcher.core.mods.inbuilt.overlay;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.CompoundButton;

public final class ModMenuToggle extends CompoundButton {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF track = new RectF();
    private ModMenuTheme palette;
    private float position;
    private ValueAnimator animator;

    public ModMenuToggle(Context context) { this(context, null); }

    public ModMenuToggle(Context context, AttributeSet attrs) {
        super(context, attrs);
        setButtonDrawable(null);
        setBackground(null);
        setBackgroundTintList(null);
        setPadding(0, 0, 0, 0);
        setMinWidth(dp(44));
        setMinHeight(dp(40));
        setFocusable(true);
        setClickable(true);
        palette = new ModMenuTheme(context);
        position = isChecked() ? 1 : 0;
    }

    void setPalette(ModMenuTheme palette) { this.palette = palette; invalidate(); }

    @Override public void setChecked(boolean checked) {
        boolean changed = checked != isChecked();
        super.setChecked(checked);
        if (!changed) return;
        if (animator != null) animator.cancel();
        float target = checked ? 1 : 0;
        if (!isAttachedToWindow()) { position = target; invalidate(); return; }
        animator = ValueAnimator.ofFloat(position, target);
        animator.setDuration(130);
        animator.addUpdateListener(value -> { position = (float) value.getAnimatedValue(); invalidate(); });
        animator.start();
    }

    @Override protected void onDraw(Canvas canvas) {
        if (palette == null) return;
        float size = dp(20);
        float left = (getWidth() - size) / 2f;
        float top = (getHeight() - size) / 2f;
        track.set(left, top, left + size, top + size);
        float centerX = left + size / 2f;
        float centerY = top + size / 2f;
        float stroke = dp(1.5f);
        int alpha = isEnabled() ? 255 : 130;
        int offRing = palette.dark ? 0xFF7C7090 : 0xFF9C90B4;
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(stroke);
        paint.setColor(ModMenuTheme.mix(offRing, palette.accent, position));
        paint.setAlpha(alpha);
        canvas.drawCircle(centerX, centerY, size / 2f - stroke / 2f, paint);
        if (position > 0.01f) {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(palette.accent);
            paint.setAlpha(Math.round(alpha * position));
            canvas.drawCircle(centerX, centerY, dp(5f) * position, paint);
        }
        if (isFocused()) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp(1));
            paint.setColor(palette.accent);
            canvas.drawCircle(centerX, centerY, size / 2f + dp(3), paint);
        }
        paint.setAlpha(255);
    }

    @Override protected void onDetachedFromWindow() {
        if (animator != null) animator.cancel();
        position = isChecked() ? 1 : 0;
        super.onDetachedFromWindow();
    }

    @Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
        super.onInitializeAccessibilityNodeInfo(info);
        info.setClassName("android.widget.Switch");
        info.setCheckable(true);
        info.setChecked(isChecked());
    }

    private int dp(float value) { return Math.round(value * getResources().getDisplayMetrics().density); }
}
