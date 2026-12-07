package org.levimc.launcher.core.mods.inbuilt.overlay;

import android.app.Activity;
import android.graphics.PixelFormat;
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

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Movable HUD showing the real Bedrock server-list latency of a server the user configures.
 * The ping uses the same RakNet unconnected ping a server list sends, so the number is a true
 * round trip to that server. Bedrock does not expose the latency of the live game session, so
 * this module never pretends to read it.
 */
public class PingDisplayOverlay {
    private static final int UPDATE_INTERVAL = 5000;
    private static final int PING_TIMEOUT_MS = 1500;
    private static final int DEFAULT_PORT = 19132;
    private static final float DRAG_THRESHOLD = 10f;
    private static final byte[] RAKNET_MAGIC = {
            0x00, (byte) 0xff, (byte) 0xff, 0x00, (byte) 0xfe, (byte) 0xfe, (byte) 0xfe, (byte) 0xfe,
            (byte) 0xfd, (byte) 0xfd, (byte) 0xfd, (byte) 0xfd, 0x12, 0x34, 0x56, 0x78
    };

    private final Activity activity;
    private final WindowManager windowManager;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private View overlayView;
    private TextView statsText;
    private WindowManager.LayoutParams wmParams;
    private boolean isShowing;
    private boolean runtimeActive = true;
    private boolean updatesRunning;
    private boolean isHudEditorMode;
    private boolean isLocked;
    private String lastText;
    private String lastHost;
    private int lastPing = Integer.MIN_VALUE;
    private boolean pingInFlight;
    private ExecutorService pingExecutor;
    private Runnable pendingShowRunnable;

    private float initialX, initialY;
    private float initialTouchX, initialTouchY;
    private boolean isDragging;

    private final Runnable updateRunnable = new Runnable() {
        @Override
        public void run() {
            if (!updatesRunning || !canUpdate()) {
                updatesRunning = false;
                return;
            }
            updateDisplay();
            handler.postDelayed(this, UPDATE_INTERVAL);
        }
    };

    public PingDisplayOverlay(Activity activity) {
        this.activity = activity;
        this.windowManager = (WindowManager) activity.getSystemService(Activity.WINDOW_SERVICE);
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
        ensureExecutor();
        try {
            overlayView = LayoutInflater.from(activity).inflate(R.layout.overlay_stats_display, null);
            statsText = overlayView.findViewById(R.id.stats_text);
            statsText.setText(activity.getString(R.string.mod_overlay_ping_unset));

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
            updateDisplay();
            syncUpdates();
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
        statsText = overlayView.findViewById(R.id.stats_text);
        statsText.setText(activity.getString(R.string.mod_overlay_ping_unset));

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
        updateDisplay();
        syncUpdates();
        refreshRuntimeVisibility();
    }

    private void refreshRuntimeVisibility() {
        InbuiltOverlayManager manager = InbuiltOverlayManager.getInstance();
        if (manager != null) manager.refreshRuntimeVisibility();
    }

    private void ensureExecutor() {
        if (pingExecutor == null || pingExecutor.isShutdown()) {
            pingExecutor = Executors.newSingleThreadExecutor(runnable -> {
                Thread thread = new Thread(runnable, "rabbit-server-ping");
                thread.setDaemon(true);
                return thread;
            });
        }
    }

    private void updateDisplay() {
        if (statsText == null) return;
        String host = InbuiltModManager.getInstance(activity).getPingHost();
        if (!host.equals(lastHost)) {
            lastHost = host;
            lastPing = Integer.MIN_VALUE;
        }
        if (!host.isEmpty() && !pingInFlight) {
            startPing(host);
        }
        renderText();
    }

    private void startPing(String host) {
        if (pingExecutor == null || pingExecutor.isShutdown()) return;
        pingInFlight = true;
        pingExecutor.execute(() -> {
            int result = pingServer(host);
            handler.post(() -> {
                pingInFlight = false;
                if (!canUpdate()) return;
                if (!host.equals(InbuiltModManager.getInstance(activity).getPingHost())) return;
                lastPing = result;
                renderText();
            });
        });
    }

    private void renderText() {
        if (statsText == null) return;
        String host = InbuiltModManager.getInstance(activity).getPingHost();
        String text;
        if (host.isEmpty()) {
            text = activity.getString(R.string.mod_overlay_ping_unset);
        } else if (lastPing == Integer.MIN_VALUE) {
            text = activity.getString(R.string.mod_overlay_ping_checking);
        } else if (lastPing < 0) {
            text = activity.getString(R.string.mod_overlay_ping_offline);
        } else {
            text = activity.getString(R.string.mod_overlay_ping_value, lastPing);
        }
        if (text.equals(lastText)) return;
        lastText = text;
        statsText.setText(text);
        statsText.post(() -> {
            if (canUpdate()) clampCurrentPosition(false);
        });
    }

    /**
     * Sends a RakNet unconnected ping (0x01) and reads the unconnected pong (0x1c).
     * Returns the round-trip time in milliseconds or -1 when the server cannot be reached.
     */
    private static int pingServer(String target) {
        String host = target.trim();
        int port = DEFAULT_PORT;
        int separator = host.lastIndexOf(':');
        if (separator > 0 && separator < host.length() - 1) {
            String portPart = host.substring(separator + 1);
            if (portPart.matches("\\d{1,5}")) {
                try {
                    port = Integer.parseInt(portPart);
                } catch (NumberFormatException ignored) {
                    port = DEFAULT_PORT;
                }
                host = host.substring(0, separator);
            }
        }
        if (host.isEmpty() || port < 1 || port > 65535) return -1;

        try (DatagramSocket socket = new DatagramSocket()) {
            socket.setSoTimeout(PING_TIMEOUT_MS);
            InetAddress address = InetAddress.getByName(host);

            ByteBuffer buffer = ByteBuffer.allocate(33).order(ByteOrder.BIG_ENDIAN);
            buffer.put((byte) 0x01);
            buffer.putLong(System.currentTimeMillis());
            buffer.put(RAKNET_MAGIC);
            buffer.putLong(0x5261626269744C00L);
            byte[] request = buffer.array();

            long started = System.nanoTime();
            socket.send(new DatagramPacket(request, request.length, address, port));

            byte[] response = new byte[2048];
            DatagramPacket packet = new DatagramPacket(response, response.length);
            socket.receive(packet);
            if (packet.getLength() < 35 || response[0] != (byte) 0x1c) return -1;
            long elapsedMs = (System.nanoTime() - started) / 1_000_000L;
            return (int) Math.max(0L, elapsedMs);
        } catch (Exception error) {
            return -1;
        }
    }

    private void applyOpacity() {
        if (overlayView == null || overlayView.getBackground() == null) return;
        int opacity = InbuiltModManager.getInstance(activity).getOverlayOpacity(ModIds.PING_DISPLAY);
        overlayView.getBackground().mutate().setAlpha((int) (opacity * 2.55f));
    }

    private void applySize() {
        if (statsText == null) return;
        int sizeDp = InbuiltModManager.getInstance(activity).getOverlayButtonSize(ModIds.PING_DISPLAY);
        float scale = sizeDp / 56f;
        statsText.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 12 * scale);

        float density = activity.getResources().getDisplayMetrics().density;
        int hPad = (int) (8 * scale * density);
        int vPad = (int) (4 * scale * density);
        statsText.setPadding(hPad, vPad, hPad, vPad);

        if (wmParams != null && windowManager != null && overlayView != null && isShowing) {
            try {
                clampCurrentPosition(true);
            } catch (Exception ignored) {
            }
        }
    }

    private void updateLockState() {
        isLocked = InbuiltModManager.getInstance(activity).isOverlayLocked(ModIds.PING_DISPLAY);
    }

    public void setHudEditorMode(boolean active) {
        this.isHudEditorMode = active;
        if (overlayView != null) {
            overlayView.setBackgroundColor(active ? 0x44FFFFFF : android.graphics.Color.TRANSPARENT);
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
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                if (isHudEditorMode) {
                    InbuiltOverlayManager manager = InbuiltOverlayManager.getInstance();
                    if (manager != null) manager.selectHudEditorDisplay(ModIds.PING_DISPLAY);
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
        FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) overlayView.getLayoutParams();
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                if (isHudEditorMode) {
                    InbuiltOverlayManager manager = InbuiltOverlayManager.getInstance();
                    if (manager != null) manager.selectHudEditorDisplay(ModIds.PING_DISPLAY);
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
        InbuiltModManager.getInstance(activity).setOverlayPosition(ModIds.PING_DISPLAY, x, y);
    }

    public void hide() {
        updatesRunning = false;
        handler.removeCallbacks(updateRunnable);
        lastText = null;
        lastHost = null;
        lastPing = Integer.MIN_VALUE;
        pingInFlight = false;
        if (pingExecutor != null) {
            pingExecutor.shutdownNow();
            pingExecutor = null;
        }
        if (pendingShowRunnable != null) {
            handler.removeCallbacks(pendingShowRunnable);
            pendingShowRunnable = null;
        }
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
        statsText = null;
    }

    public void applyConfigurationChanges() {
        if (!isShowing || overlayView == null) return;
        applyOpacity();
        updateLockState();
        applySize();
        updateDisplay();
    }

    public void setVisibility(int visibility) {
        if (overlayView != null && overlayView.getVisibility() != visibility) {
            overlayView.setVisibility(visibility);
        }
        syncUpdates();
    }

    public void setRuntimeActive(boolean active) {
        runtimeActive = active;
        syncUpdates();
    }

    private boolean canUpdate() {
        return isShowing && runtimeActive && overlayView != null
                && overlayView.getVisibility() == View.VISIBLE;
    }

    private void syncUpdates() {
        if (!canUpdate()) {
            updatesRunning = false;
            handler.removeCallbacks(updateRunnable);
        } else if (!updatesRunning) {
            updatesRunning = true;
            handler.post(updateRunnable);
        }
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
