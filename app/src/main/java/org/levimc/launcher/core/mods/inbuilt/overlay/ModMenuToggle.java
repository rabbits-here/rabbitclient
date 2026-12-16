package org.levimc.launcher.core.mods.inbuilt.overlay;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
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
        float trackWidth = dp(36);
        float trackHeight = dp(20);
        float left = (getWidth() - trackWidth) / 2f;
        float top = (getHeight() - trackHeight) / 2f;
        track.set(left, top, left + trackWidth, top + trackHeight);
        float radius = trackHeight / 2f;
        int alpha = isEnabled() ? 255 : 130;
        int trackOff = palette.dark ? 0xFF3A3346 : 0xFFD7CDE4;
        int trackColor = ModMenuTheme.mix(trackOff, palette.accent, position);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(trackColor);
        paint.setAlpha(alpha);
        canvas.drawRoundRect(track, radius, radius, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(1));
        paint.setColor(ModMenuTheme.mix(palette.outline, palette.accent, position));
        paint.setAlpha(alpha);
        canvas.drawRoundRect(track, radius, radius, paint);
        float knobRadius = radius - dp(3);
        float knobStart = left + radius;
        float knobEnd = left + trackWidth - radius;
        float knobX = knobStart + (knobEnd - knobStart) * position;
        float knobY = top + trackHeight / 2f;
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(ModMenuTheme.mix(palette.dark ? 0xFFB9AECB : 0xFF9A8FB0, Color.WHITE, position));
        paint.setAlpha(alpha);
        canvas.drawCircle(knobX, knobY, knobRadius, paint);
        if (isFocused()) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp(1.2f));
            paint.setColor(palette.accent);
            paint.setAlpha(alpha);
            canvas.drawRoundRect(track.left - dp(2), track.top - dp(2), track.right + dp(2), track.bottom + dp(2), radius + dp(2), radius + dp(2), paint);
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
