package org.levimc.launcher.core.mods.inbuilt.overlay;

import android.app.Activity;
import android.content.Context;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.TextView;

import org.levimc.launcher.R;
import org.levimc.launcher.core.mods.inbuilt.manager.InbuiltModManager;
import org.levimc.launcher.core.mods.inbuilt.model.ModIds;

/**
 * Small HUD line with the heading of the device compass. This reads the phone's own rotation
 * sensor, so it is real data on every device that has a compass; it is not the direction the
 * Minecraft player faces, which the launcher cannot read.
 */
public class CompassOverlay implements SensorEventListener {
    private static final float DRAG_THRESHOLD = 10f;
    private static final int[] SENSOR_TYPES = {
            Sensor.TYPE_ROTATION_VECTOR,
            Sensor.TYPE_GEOMAGNETIC_ROTATION_VECTOR,
            Sensor.TYPE_GAME_ROTATION_VECTOR
    };

    private final Activity activity;
    private final WindowManager windowManager;
    private final SensorManager sensorManager;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final float[] rotationMatrix = new float[9];
    private final float[] orientation = new float[3];

    private View overlayView;
    private TextView compassText;
    private WindowManager.LayoutParams wmParams;
    private Sensor sensor;
    private boolean isShowing = false;
    private boolean runtimeActive = true;
    private boolean isHudEditorMode = false;
    private boolean isLocked = false;
    private float heading = -1f;
    private String lastText;
    private Runnable pendingShowRunnable;

    private float initialX, initialY;
    private float initialTouchX, initialTouchY;
    private boolean isDragging = false;

    public CompassOverlay(Activity activity) {
        this.activity = activity;
        this.windowManager = (WindowManager) activity.getSystemService(Activity.WINDOW_SERVICE);
        this.sensorManager = (SensorManager) activity.getSystemService(Context.SENSOR_SERVICE);
    }

    public void show(int startX, int startY) {
        if (isShowing) return;
        if (pendingShowRunnable != null) handler.removeCallbacks(pendingShowRunnable);
        pendingShowRunnable = () -> showInternal(startX, startY);
        handler.postDelayed(pendingShowRunnable, 500);
    }

    private void showInternal(int startX, int startY) {
        pendingShowRunnable = null;
        if (isShowing || activity.isFinishing() || activity.isDestroyed()) return;
        try {
            overlayView = LayoutInflater.from(activity).inflate(R.layout.overlay_stats_display, null);
            compassText = overlayView.findViewById(R.id.stats_text);
            compassText.setText(R.string.launcher_tools_compass_unavailable);

            wmParams = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.TYPE_APPLICATION_PANEL,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                            | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.TRANSLUCENT
            );
            wmParams.gravity = Gravity.TOP | Gravity.START;
            wmParams.x = startX;
            wmParams.y = startY;
            wmParams.token = activity.getWindow().getDecorView().getWindowToken();

            overlayView.setOnTouchListener(this::handleTouch);
            overlayView.setVisibility(View.GONE);
            windowManager.addView(overlayView, wmParams);
            isShowing = true;

            applySize();
            applyOpacity();
            updateLockState();
            startSensor();
            updateText();
            updatePosition(wmParams.x, wmParams.y);
            refreshRuntimeVisibility();
        } catch (Exception error) {
            showFallback(startX, startY);
        }
    }

    private void showFallback(int startX, int startY) {
        if (isShowing) return;
        ViewGroup rootView = activity.findViewById(android.R.id.content);
        if (rootView == null) return;

        overlayView = LayoutInflater.from(activity).inflate(R.layout.overlay_stats_display, null);
        compassText = overlayView.findViewById(R.id.stats_text);
        compassText.setText(R.string.launcher_tools_compass_unavailable);

        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT
        );
        params.gravity = Gravity.TOP | Gravity.START;
        OverlayBounds.Position position = OverlayBounds.clampPosition(activity, overlayView, startX, startY);
        params.leftMargin = position.x;
        params.topMargin = position.y;

        overlayView.setOnTouchListener(this::handleTouchFallback);
        overlayView.setVisibility(View.GONE);
        rootView.addView(overlayView, params);
        isShowing = true;
        wmParams = null;

        applySize();
        applyOpacity();
        updateLockState();
        startSensor();
        updateText();
        refreshRuntimeVisibility();
    }

    private void startSensor() {
        if (sensorManager == null || sensor != null) return;
        for (int type : SENSOR_TYPES) {
            Sensor found = sensorManager.getDefaultSensor(type);
            if (found != null) {
                sensor = found;
                break;
            }
        }
        if (sensor != null) {
            sensorManager.registerListener(this, sensor, SensorManager.SENSOR_DELAY_UI);
        }
    }

    private void stopSensor() {
        if (sensorManager == null || sensor == null) return;
        sensorManager.unregisterListener(this);
        sensor = null;
        heading = -1f;
    }

    private void refreshRuntimeVisibility() {
        InbuiltOverlayManager manager = InbuiltOverlayManager.getInstance();
        if (manager != null) manager.refreshRuntimeVisibility();
    }

    @Override
    public void onSensorChanged(SensorEvent event) {
        if (event.values.length < 3) return;
        try {
            SensorManager.getRotationMatrixFromVector(rotationMatrix, event.values);
            SensorManager.getOrientation(rotationMatrix, orientation);
        } catch (IllegalArgumentException error) {
            return;
        }
        float degrees = (float) Math.toDegrees(orientation[0]);
        while (degrees < 0) degrees += 360f;
        while (degrees >= 360f) degrees -= 360f;
        heading = degrees;
        updateText();
    }

    @Override
    public void onAccuracyChanged(Sensor changed, int accuracy) {
    }

    private void updateText() {
        if (compassText == null) return;
        String text;
        if (heading < 0) {
            text = activity.getString(R.string.launcher_tools_compass_unavailable);
        } else {
            int degrees = Math.round(heading) % 360;
            text = activity.getString(R.string.launcher_tools_compass_value, cardinal(degrees), degrees);
        }
        if (text.equals(lastText)) return;
        lastText = text;
        compassText.setText(text);
        compassText.post(() -> {
            if (canUpdate()) clampCurrentPosition(false);
        });
    }

    private static String cardinal(int degrees) {
        String[] names = {"N", "NE", "E", "SE", "S", "SW", "W", "NW"};
        return names[Math.round(degrees / 45f) % 8];
    }

    private void applyOpacity() {
        if (overlayView == null || overlayView.getBackground() == null) return;
        int opacity = InbuiltModManager.getInstance(activity).getOverlayOpacity(ModIds.DIRECTION_HUD);
        overlayView.getBackground().mutate().setAlpha((int) (opacity * 2.55f));
    }

    private void applySize() {
        if (compassText == null) return;
        int sizeDp = InbuiltModManager.getInstance(activity).getOverlayButtonSize(ModIds.DIRECTION_HUD);
        float scale = sizeDp / 56f;
        compassText.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 12 * scale);

        float density = activity.getResources().getDisplayMetrics().density;
        int hPad = (int) (8 * scale * density);
        int vPad = (int) (4 * scale * density);
        compassText.setPadding(hPad, vPad, hPad, vPad);

        if (wmParams != null && windowManager != null && overlayView != null && isShowing) {
            try {
                clampCurrentPosition(true);
            } catch (Exception ignored) {
            }
        }
    }

    private void updateLockState() {
        isLocked = InbuiltModManager.getInstance(activity).isOverlayLocked(ModIds.DIRECTION_HUD);
    }

    public void setHudEditorMode(boolean active) {
        this.isHudEditorMode = active;
        if (overlayView != null) {
            overlayView.setBackgroundColor(active ? 0x44FFFFFF : Color.TRANSPARENT);
            if (!active) applyOpacity();
        }
    }

    public void updatePosition(int x, int y) {
        if (wmParams != null && windowManager != null && overlayView != null && isShowing) {
            OverlayBounds.Position position = OverlayBounds.clampPosition(activity, overlayView, x, y);
            wmParams.x = position.x;
            wmParams.y = position.y;
            windowManager.updateViewLayout(overlayView, wmParams);
        } else if (overlayView != null && isShowing) {
            FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) overlayView.getLayoutParams();
            if (params != null) {
                OverlayBounds.Position position = OverlayBounds.clampPosition(activity, overlayView, x, y);
                params.leftMargin = position.x;
                params.topMargin = position.y;
                overlayView.setLayoutParams(params);
            }
        }
    }

    private boolean handleTouch(View v, MotionEvent event) {
        if (wmParams == null) return false;
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                if (isHudEditorMode) {
                    InbuiltOverlayManager manager = InbuiltOverlayManager.getInstance();
                    if (manager != null) manager.selectHudEditorDisplay(ModIds.DIRECTION_HUD);
                }
                initialX = wmParams.x;
                initialY = wmParams.y;
                initialTouchX = event.getRawX();
                initialTouchY = event.getRawY();
                isDragging = false;
                v.getParent().requestDisallowInterceptTouchEvent(isHudEditorMode);
                return true;
            case MotionEvent.ACTION_MOVE:
                float dx = event.getRawX() - initialTouchX;
                float dy = event.getRawY() - initialTouchY;
                if (Math.abs(dx) > DRAG_THRESHOLD || Math.abs(dy) > DRAG_THRESHOLD) {
                    if (isHudEditorMode && !isLocked) isDragging = true;
                }
                if (isDragging && isHudEditorMode && windowManager != null && overlayView != null) {
                    OverlayBounds.Position position = OverlayBounds.clampPosition(
                            activity, overlayView, (int) (initialX + dx), (int) (initialY + dy));
                    wmParams.x = position.x;
                    wmParams.y = position.y;
                    windowManager.updateViewLayout(overlayView, wmParams);
                }
                return isHudEditorMode || !isDragging;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (isDragging && isHudEditorMode) savePosition(wmParams.x, wmParams.y);
                isDragging = false;
                v.getParent().requestDisallowInterceptTouchEvent(false);
                return true;
        }
        return false;
    }

    private boolean handleTouchFallback(View v, MotionEvent event) {
        if (overlayView == null) return false;
        FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) overlayView.getLayoutParams();
        if (params == null) return false;
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                if (isHudEditorMode) {
                    InbuiltOverlayManager manager = InbuiltOverlayManager.getInstance();
                    if (manager != null) manager.selectHudEditorDisplay(ModIds.DIRECTION_HUD);
                }
                initialX = params.leftMargin;
                initialY = params.topMargin;
                initialTouchX = event.getRawX();
                initialTouchY = event.getRawY();
                isDragging = false;
                v.getParent().requestDisallowInterceptTouchEvent(isHudEditorMode);
                return true;
            case MotionEvent.ACTION_MOVE:
                float dx = event.getRawX() - initialTouchX;
                float dy = event.getRawY() - initialTouchY;
                if (Math.abs(dx) > DRAG_THRESHOLD || Math.abs(dy) > DRAG_THRESHOLD) {
                    if (isHudEditorMode && !isLocked) isDragging = true;
                }
                if (isDragging && isHudEditorMode) {
                    OverlayBounds.Position position = OverlayBounds.clampPosition(
                            activity, overlayView, (int) (initialX + dx), (int) (initialY + dy));
                    params.leftMargin = position.x;
                    params.topMargin = position.y;
                    overlayView.setLayoutParams(params);
                }
                return isHudEditorMode || !isDragging;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (isDragging && isHudEditorMode) savePosition(params.leftMargin, params.topMargin);
                isDragging = false;
                v.getParent().requestDisallowInterceptTouchEvent(false);
                return true;
        }
        return false;
    }

    private void savePosition(int x, int y) {
        InbuiltModManager.getInstance(activity).setOverlayPosition(ModIds.DIRECTION_HUD, x, y);
    }

    public void hide() {
        lastText = null;
        if (pendingShowRunnable != null) {
            handler.removeCallbacks(pendingShowRunnable);
            pendingShowRunnable = null;
        }
        stopSensor();
        if (!isShowing) return;
        isShowing = false;
        try {
            if (wmParams != null && windowManager != null) {
                windowManager.removeView(overlayView);
            } else {
                ViewGroup rootView = activity.findViewById(android.R.id.content);
                if (rootView != null) rootView.removeView(overlayView);
            }
        } catch (Exception ignored) {
        }
        overlayView = null;
        compassText = null;
    }

    public void applyConfigurationChanges() {
        if (!isShowing || overlayView == null) return;
        applyOpacity();
        updateLockState();
        applySize();
        updateText();
    }

    public void setVisibility(int visibility) {
        if (overlayView != null && overlayView.getVisibility() != visibility) {
            overlayView.setVisibility(visibility);
        }
        boolean listening = visibility == View.VISIBLE;
        if (listening) startSensor();
        else stopSensor();
    }

    public void setRuntimeActive(boolean active) {
        runtimeActive = active;
        if (active && isShowing) startSensor();
        else stopSensor();
    }

    private boolean canUpdate() {
        return isShowing && runtimeActive && overlayView != null
                && overlayView.getVisibility() == View.VISIBLE;
    }

    private void clampCurrentPosition(boolean save) {
        if (overlayView == null || !isShowing) return;
        if (wmParams != null && windowManager != null) {
            OverlayBounds.Position position = OverlayBounds.clampPosition(
                    activity, overlayView, wmParams.x, wmParams.y);
            if (position.x != wmParams.x || position.y != wmParams.y) {
                wmParams.x = position.x;
                wmParams.y = position.y;
                windowManager.updateViewLayout(overlayView, wmParams);
                if (save) savePosition(position.x, position.y);
            }
        } else {
            FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) overlayView.getLayoutParams();
            if (params == null) return;
            OverlayBounds.Position position = OverlayBounds.clampPosition(
                    activity, overlayView, params.leftMargin, params.topMargin);
            if (position.x != params.leftMargin || position.y != params.topMargin) {
                params.leftMargin = position.x;
                params.topMargin = position.y;
                overlayView.setLayoutParams(params);
                if (save) savePosition(position.x, position.y);
            }
        }
    }
}
