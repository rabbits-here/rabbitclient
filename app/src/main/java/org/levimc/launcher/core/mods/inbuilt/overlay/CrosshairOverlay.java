package org.levimc.launcher.core.mods.inbuilt.overlay;

import android.app.Activity;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;

import org.levimc.launcher.core.mods.inbuilt.manager.InbuiltModManager;
import org.levimc.launcher.core.mods.inbuilt.model.ModIds;

/**
 * Draws a configurable crosshair at the center of the screen as a non-touchable overlay.
 * Bedrock still renders its own crosshair underneath; this one adds a larger colored shape
 * without stealing any touch input from the game.
 */
public class CrosshairOverlay {
    private static final long SHOW_DELAY = 500L;
    private static final int EXTRA_SPACE_DP = 24;

    private final Activity activity;
    private final WindowManager windowManager;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private CrosshairView view;
    private WindowManager.LayoutParams wmParams;
    private boolean isShowing;
    private Runnable pendingShow;

    public CrosshairOverlay(Activity activity) {
        this.activity = activity;
        this.windowManager = (WindowManager) activity.getSystemService(Activity.WINDOW_SERVICE);
    }

    public void show() {
        if (isShowing || pendingShow != null) return;
        pendingShow = this::showInternal;
        handler.postDelayed(pendingShow, SHOW_DELAY);
    }

    private void showInternal() {
        pendingShow = null;
        if (isShowing || activity.isFinishing() || activity.isDestroyed()) return;

        view = new CrosshairView(activity);
        view.applySettings();
        int boxPx = view.getBoxSizePx();
        try {
            wmParams = new WindowManager.LayoutParams(
                    boxPx,
                    boxPx,
                    WindowManager.LayoutParams.TYPE_APPLICATION_PANEL,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                            | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.TRANSLUCENT
            );
            wmParams.gravity = Gravity.CENTER;
            wmParams.token = activity.getWindow().getDecorView().getWindowToken();
            windowManager.addView(view, wmParams);
            isShowing = true;
            refreshRuntimeVisibility();
        } catch (Exception error) {
            showFallback(boxPx);
        }
    }

    private void showFallback(int boxPx) {
        ViewGroup rootView = activity.findViewById(android.R.id.content);
        if (rootView == null) {
            view = null;
            return;
        }
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(boxPx, boxPx);
        params.gravity = Gravity.CENTER;
        rootView.addView(view, params);
        wmParams = null;
        isShowing = true;
        refreshRuntimeVisibility();
    }

    private void refreshRuntimeVisibility() {
        InbuiltOverlayManager manager = InbuiltOverlayManager.getInstance();
        if (manager != null) manager.refreshRuntimeVisibility();
    }

    public void hide() {
        if (pendingShow != null) {
            handler.removeCallbacks(pendingShow);
            pendingShow = null;
        }
        if (!isShowing || view == null) {
            isShowing = false;
            return;
        }
        isShowing = false;
        try {
            if (wmParams != null && windowManager != null) {
                windowManager.removeView(view);
            } else {
                ViewGroup rootView = activity.findViewById(android.R.id.content);
                if (rootView != null) rootView.removeView(view);
            }
        } catch (Exception ignored) {
        }
        view = null;
    }

    public void applyConfigurationChanges() {
        if (!isShowing || view == null) return;
        view.applySettings();
        int boxPx = view.getBoxSizePx();
        if (wmParams != null && windowManager != null) {
            wmParams.width = boxPx;
            wmParams.height = boxPx;
            try {
                windowManager.updateViewLayout(view, wmParams);
            } catch (Exception ignored) {
            }
        } else if (view.getLayoutParams() instanceof FrameLayout.LayoutParams) {
            FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) view.getLayoutParams();
            params.width = boxPx;
            params.height = boxPx;
            view.setLayoutParams(params);
        }
    }

    public void setVisibility(int visibility) {
        if (view != null && view.getVisibility() != visibility) {
            view.setVisibility(visibility);
        }
    }

    private final class CrosshairView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private String style = "cross";
        private String colorKey = "white";
        private int sizeDp = 22;
        private int gapDp = 4;
        private float halfPx;
        private float gapPx;
        private float thicknessPx;
        private float outlinePx;

        CrosshairView(Activity context) {
            super(context);
            setWillNotDraw(false);
        }

        void applySettings() {
            InbuiltModManager manager = InbuiltModManager.getInstance(getContext());
            style = manager.getCrosshairStyle();
            colorKey = manager.getCrosshairColor();
            sizeDp = manager.getCrosshairSize();
            gapDp = manager.getCrosshairGap();
            float density = getResources().getDisplayMetrics().density;
            halfPx = Math.max(6f * density, sizeDp * density / 2f);
            gapPx = Math.max(0f, Math.min(gapDp * density, halfPx - 2f * density));
            thicknessPx = Math.max(1f, manager.getCrosshairThickness() * density);
            outlinePx = manager.isCrosshairOutlineEnabled() ? Math.max(1f, density) : 0f;
            invalidate();
        }

        int getBoxSizePx() {
            float density = getResources().getDisplayMetrics().density;
            return Math.round(Math.max(48, sizeDp + EXTRA_SPACE_DP) * density);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float centerX = getWidth() / 2f;
            float centerY = getHeight() / 2f;
            if (outlinePx > 0f) {
                drawShape(canvas, centerX, centerY, 0x99000000, outlinePx);
            }
            drawShape(canvas, centerX, centerY, resolvedColor(), 0f);
        }

        private void drawShape(Canvas canvas, float centerX, float centerY, int color, float extra) {
            float thickness = Math.max(1f, thicknessPx + extra * 2f);
            paint.setColor(color);
            paint.setStrokeWidth(thickness);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStyle(Paint.Style.STROKE);

            if ("dot".equals(style)) {
                paint.setStyle(Paint.Style.FILL);
                canvas.drawCircle(centerX, centerY, Math.max(2f, thickness * 0.9f), paint);
                return;
            }
            if ("ring".equals(style)) {
                canvas.drawCircle(centerX, centerY, Math.max(thickness, halfPx - thickness / 2f), paint);
                return;
            }

            float gap = Math.min(gapPx + extra, Math.max(0f, halfPx - thickness));
            canvas.drawLine(centerX - halfPx, centerY, centerX - gap, centerY, paint);
            canvas.drawLine(centerX + gap, centerY, centerX + halfPx, centerY, paint);
            canvas.drawLine(centerX, centerY - halfPx, centerX, centerY - gap, paint);
            canvas.drawLine(centerX, centerY + gap, centerX, centerY + halfPx, paint);

            if ("hybrid".equals(style)) {
                paint.setStyle(Paint.Style.FILL);
                canvas.drawCircle(centerX, centerY, Math.max(1.5f, thickness * 0.75f), paint);
            }
        }

        private int resolvedColor() {
            switch (colorKey) {
                case "green": return Color.parseColor("#4CAF50");
                case "cyan": return Color.parseColor("#00E5FF");
                case "pink": return Color.parseColor("#FF4FA3");
                case "purple": return Color.parseColor("#B266FF");
                case "red": return Color.parseColor("#FF5252");
                default: return Color.WHITE;
            }
        }
    }
}
