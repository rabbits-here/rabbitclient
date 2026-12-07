package org.levimc.launcher.core.mods.inbuilt.overlay;

import android.app.Activity;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.levimc.launcher.R;
import org.levimc.launcher.core.auth.MsftAccountStore;
import org.levimc.launcher.core.discord.DiscordRankService;
import org.levimc.launcher.core.mods.inbuilt.manager.InbuiltModManager;
import org.levimc.launcher.core.mods.inbuilt.model.ModIds;
import org.levimc.launcher.util.AccountTextUtils;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Draws the local player's gamertag with the Rabbit rank badge sitting right after it.
 * The badge art is the crowned bunny asset, recoloured per rank:
 * purple for Members, pink for Booster and crimson for Owner.
 */
public class RankBadgeOverlay {
    private static final float DRAG_THRESHOLD = 10f;
    private static final int BASE_SIZE_DP = 56;
    private static final int BASE_TEXT_SP = 12;
    private static final int BASE_BADGE_DP = 18;
    private static final long RANK_REFRESH_INTERVAL_MS = 2L * 60L * 1000L;

    private static final ConcurrentHashMap<String, Bitmap> BADGE_CACHE = new ConcurrentHashMap<>();
    private static final ExecutorService BADGE_WORKER = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "RankBadgeArt");
        thread.setDaemon(true);
        return thread;
    });

    private final Activity activity;
    private final WindowManager windowManager;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private LinearLayout chipView;
    private TextView nameText;
    private ImageView badgeView;
    private GradientDrawable chipBackground;
    private WindowManager.LayoutParams wmParams;
    private boolean isShowing = false;
    private boolean runtimeActive = true;
    private boolean isHudEditorMode = false;
    private boolean isLocked = false;
    private Runnable pendingShowRunnable = null;

    private float initialX, initialY;
    private float initialTouchX, initialTouchY;
    private boolean isDragging = false;
    private long touchDownTime = 0;

    private int badgeResId = 0;
    private String resolvedRank;
    private final Runnable periodicRankRefresh = new Runnable() {
        @Override
        public void run() {
            if (!isShowing) return;
            refreshRank();
            handler.postDelayed(this, RANK_REFRESH_INTERVAL_MS);
        }
    };

    public RankBadgeOverlay(Activity activity) {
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

        try {
            buildView();
            updateContent();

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

            chipView.setOnTouchListener(this::handleTouch);
            chipView.setVisibility(View.GONE);
            windowManager.addView(chipView, wmParams);
            isShowing = true;

            applySize();
            applyOpacity();
            updateLockState();
            boolean centerOnShow = startX == activity.getResources().getDisplayMetrics().widthPixels / 2;
            chipView.post(() -> {
                if (!isShowing || chipView == null || wmParams == null) return;
                int screenWidth = activity.getResources().getDisplayMetrics().widthPixels;
                int targetX = centerOnShow
                        ? Math.max(0, (screenWidth - chipView.getWidth()) / 2)
                        : wmParams.x;
                updatePosition(targetX, wmParams.y);
            });

            InbuiltOverlayManager manager = InbuiltOverlayManager.getInstance();
            if (manager != null) manager.refreshRuntimeVisibility();
            handler.postDelayed(periodicRankRefresh, RANK_REFRESH_INTERVAL_MS);
        } catch (Exception ignored) {
        }
    }

    private void buildView() {
        chipView = new LinearLayout(activity);
        chipView.setOrientation(LinearLayout.HORIZONTAL);
        chipView.setGravity(Gravity.CENTER_VERTICAL);

        chipBackground = new GradientDrawable();
        chipBackground.setColor(0xCC000000);
        chipView.setBackground(chipBackground);

        nameText = new TextView(activity);
        nameText.setTextColor(Color.WHITE);
        nameText.setTypeface(Typeface.DEFAULT_BOLD);
        nameText.setShadowLayer(3f, 1f, 1f, 0xFF000000);
        nameText.setIncludeFontPadding(false);
        chipView.addView(nameText);

        badgeView = new ImageView(activity);
        badgeView.setScaleType(ImageView.ScaleType.FIT_CENTER);
        LinearLayout.LayoutParams badgeParams = new LinearLayout.LayoutParams(0, 0);
        badgeView.setLayoutParams(badgeParams);
        chipView.addView(badgeView);
    }

    private void updateContent() {
        if (nameText == null) return;
        MsftAccountStore.MsftAccount account = MsftAccountStore.getActive(activity);
        String name = account != null
                ? AccountTextUtils.displayNameOrNotSigned(activity, account)
                : activity.getString(R.string.rank_badge_no_account);
        if (!name.contentEquals(nameText.getText())) {
            nameText.setText(name);
        }
        updateBadge();
        refreshRank();
    }

    private void updateBadge() {
        if (badgeView == null) return;
        String rank = effectiveRank();
        int resId = badgeResourceForRank(rank);
        if (resId == badgeResId) return;
        badgeResId = resId;

        Bitmap cached = BADGE_CACHE.get(rank);
        if (cached != null && !cached.isRecycled()) {
            badgeView.setImageBitmap(cached);
            return;
        }
        int requested = resId;
        BADGE_WORKER.execute(() -> {
            Bitmap cutout = loadCutout(resId);
            if (cutout != null) BADGE_CACHE.put(rank, cutout);
            handler.post(() -> {
                if (badgeView != null && badgeResId == requested && cutout != null) {
                    badgeView.setImageBitmap(cutout);
                }
            });
        });
    }

    /** The rank read from Discord, or the manual setting while it is unresolved. */
    private String effectiveRank() {
        if (resolvedRank != null) return resolvedRank;
        return InbuiltModManager.getInstance(activity).getRankBadgeRank();
    }

    /** Asks Discord for the signed-in account's server rank; the manual setting is the fallback. */
    private void refreshRank() {
        MsftAccountStore.MsftAccount account = MsftAccountStore.getActive(activity);
        final String xuid = account != null ? account.xuid : null;
        if (xuid == null || xuid.isEmpty()) {
            setResolvedRank(null);
            return;
        }
        DiscordRankService.getRank(activity, xuid, rank -> {
            if (!isShowing) return;
            setResolvedRank(rank);
        });
    }

    private void setResolvedRank(String rank) {
        boolean changed = rank == null ? resolvedRank != null : !rank.equals(resolvedRank);
        resolvedRank = rank;
        if (changed) updateBadge();
    }

    private static int badgeResourceForRank(String rank) {
        if ("booster".equals(rank)) return R.drawable.rank_badge_booster;
        if ("owner".equals(rank)) return R.drawable.rank_badge_owner;
        return R.drawable.rank_badge_member;
    }

    /**
     * Flood fills the near-white background from the edges so the crowned bunny keeps a
     * transparent backdrop, then crops to the mark. The bunny body stays white because the
     * dark outline keeps the fill from reaching it.
     */
    private Bitmap loadCutout(int resId) {
        Resources resources = activity.getResources();
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inScaled = false;
        Bitmap source;
        try {
            source = BitmapFactory.decodeResource(resources, resId, options);
        } catch (RuntimeException | OutOfMemoryError error) {
            return null;
        }
        if (source == null) return null;

        try {
            int maxSide = 192;
            int sourceSide = Math.max(source.getWidth(), source.getHeight());
            if (sourceSide > maxSide) {
                float scale = maxSide / (float) sourceSide;
                Bitmap scaled = Bitmap.createScaledBitmap(source,
                        Math.max(1, Math.round(source.getWidth() * scale)),
                        Math.max(1, Math.round(source.getHeight() * scale)), true);
                if (scaled != source) source.recycle();
                source = scaled;
            }

            int width = source.getWidth();
            int height = source.getHeight();
            int[] pixels = new int[width * height];
            source.getPixels(pixels, 0, width, 0, 0, width, height);
            boolean[] background = new boolean[pixels.length];
            int[] queue = new int[pixels.length];
            int head = 0;
            int tail = 0;

            for (int x = 0; x < width; x++) {
                tail = enqueueBackground(pixels, background, queue, tail, x);
                tail = enqueueBackground(pixels, background, queue, tail, (height - 1) * width + x);
            }
            for (int y = 0; y < height; y++) {
                tail = enqueueBackground(pixels, background, queue, tail, y * width);
                tail = enqueueBackground(pixels, background, queue, tail, y * width + width - 1);
            }
            while (head < tail) {
                int index = queue[head++];
                int x = index % width;
                int y = index / width;
                if (x > 0) tail = enqueueBackground(pixels, background, queue, tail, index - 1);
                if (x < width - 1) tail = enqueueBackground(pixels, background, queue, tail, index + 1);
                if (y > 0) tail = enqueueBackground(pixels, background, queue, tail, index - width);
                if (y < height - 1) tail = enqueueBackground(pixels, background, queue, tail, index + width);
            }

            int left = width;
            int top = height;
            int right = -1;
            int bottom = -1;
            for (int index = 0; index < pixels.length; index++) {
                if (background[index]) {
                    pixels[index] = 0;
                    continue;
                }
                int x = index % width;
                int y = index / width;
                if (x < left) left = x;
                if (x > right) right = x;
                if (y < top) top = y;
                if (y > bottom) bottom = y;
            }
            if (right < left || bottom < top) {
                source.recycle();
                return null;
            }

            Bitmap cutout = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
            cutout.setPixels(pixels, 0, width, 0, 0, width, height);
            source.recycle();

            int padding = 2;
            int cropLeft = Math.max(0, left - padding);
            int cropTop = Math.max(0, top - padding);
            int cropRight = Math.min(width - 1, right + padding);
            int cropBottom = Math.min(height - 1, bottom + padding);
            Bitmap cropped = Bitmap.createBitmap(cutout, cropLeft, cropTop,
                    cropRight - cropLeft + 1, cropBottom - cropTop + 1);
            if (cropped != cutout) cutout.recycle();
            return cropped;
        } catch (RuntimeException | OutOfMemoryError error) {
            source.recycle();
            return null;
        }
    }

    private static int enqueueBackground(int[] pixels, boolean[] background, int[] queue, int tail, int index) {
        if (background[index]) return tail;
        int color = pixels[index];
        int alpha = (color >>> 24) & 0xFF;
        int red = (color >> 16) & 0xFF;
        int green = (color >> 8) & 0xFF;
        int blue = color & 0xFF;
        if (alpha == 0 || red < 236 || green < 236 || blue < 236) return tail;
        background[index] = true;
        queue[tail] = index;
        return tail + 1;
    }

    private void applySize() {
        if (chipView == null || nameText == null || badgeView == null) return;
        InbuiltModManager manager = InbuiltModManager.getInstance(activity);
        int sizeDp = manager.getOverlayButtonSize(ModIds.RANK_BADGE);
        float scale = Math.max(0.35f, sizeDp / (float) BASE_SIZE_DP);
        float density = activity.getResources().getDisplayMetrics().density;

        nameText.setTextSize(TypedValue.COMPLEX_UNIT_SP, BASE_TEXT_SP * scale);
        int badgePx = Math.max(8, Math.round(BASE_BADGE_DP * scale * density));
        LinearLayout.LayoutParams badgeParams = (LinearLayout.LayoutParams) badgeView.getLayoutParams();
        badgeParams.width = badgePx;
        badgeParams.height = badgePx;
        badgeParams.setMarginStart((int) (4 * scale * density));
        badgeView.setLayoutParams(badgeParams);

        int hPad = (int) (7 * scale * density);
        int vPad = (int) (3 * scale * density);
        chipView.setPadding(hPad, vPad, hPad, vPad);
        if (chipBackground != null) chipBackground.setCornerRadius(6 * scale * density);

        if (isShowing && wmParams != null && windowManager != null) {
            try {
                updatePosition(wmParams.x, wmParams.y);
            } catch (Exception ignored) {
            }
        }
    }

    private void applyOpacity() {
        if (chipBackground == null) return;
        int opacity = InbuiltModManager.getInstance(activity).getOverlayOpacity(ModIds.RANK_BADGE);
        chipBackground.setColor((Math.round(opacity * 2.55f) << 24) | 0x000000);
    }

    private void updateLockState() {
        isLocked = InbuiltModManager.getInstance(activity).isOverlayLocked(ModIds.RANK_BADGE);
    }

    public void applyConfigurationChanges() {
        if (!isShowing || chipView == null) return;
        applySize();
        applyOpacity();
        updateLockState();
        updateContent();
    }

    public void setHudEditorMode(boolean active) {
        this.isHudEditorMode = active;
    }

    public void updatePosition(int x, int y) {
        if (wmParams == null || windowManager == null || chipView == null || !isShowing) return;
        OverlayBounds.Position position = OverlayBounds.clampPosition(activity, chipView, x, y);
        if (position.x == wmParams.x && position.y == wmParams.y) return;
        wmParams.x = position.x;
        wmParams.y = position.y;
        windowManager.updateViewLayout(chipView, wmParams);
    }

    private boolean handleTouch(View v, MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                if (isHudEditorMode) {
                    InbuiltOverlayManager manager = InbuiltOverlayManager.getInstance();
                    if (manager != null) manager.selectHudEditorDisplay(ModIds.RANK_BADGE);
                }
                initialX = wmParams.x;
                initialY = wmParams.y;
                initialTouchX = event.getRawX();
                initialTouchY = event.getRawY();
                isDragging = false;
                touchDownTime = SystemClock.uptimeMillis();
                v.getParent().requestDisallowInterceptTouchEvent(isHudEditorMode);
                return isHudEditorMode;
            case MotionEvent.ACTION_MOVE:
                float dx = event.getRawX() - initialTouchX;
                float dy = event.getRawY() - initialTouchY;
                if (Math.abs(dx) > DRAG_THRESHOLD || Math.abs(dy) > DRAG_THRESHOLD) {
                    if (isHudEditorMode && !isLocked) isDragging = true;
                }
                if (isDragging && isHudEditorMode) {
                    OverlayBounds.Position position = OverlayBounds.clampPosition(
                            activity, chipView, (int) (initialX + dx), (int) (initialY + dy));
                    wmParams.x = position.x;
                    wmParams.y = position.y;
                    windowManager.updateViewLayout(chipView, wmParams);
                }
                return isHudEditorMode || !isDragging;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (isDragging && isHudEditorMode) {
                    savePosition(wmParams.x, wmParams.y);
                }
                isDragging = false;
                v.getParent().requestDisallowInterceptTouchEvent(false);
                return isHudEditorMode;
        }
        return isHudEditorMode;
    }

    private void savePosition(int x, int y) {
        InbuiltModManager.getInstance(activity).setOverlayPosition(ModIds.RANK_BADGE, x, y);
    }

    public void hide() {
        if (pendingShowRunnable != null) {
            handler.removeCallbacks(pendingShowRunnable);
            pendingShowRunnable = null;
        }
        if (!isShowing) return;
        handler.removeCallbacks(periodicRankRefresh);
        isShowing = false;
        badgeResId = 0;
        resolvedRank = null;
        try {
            if (chipView != null && windowManager != null) {
                windowManager.removeView(chipView);
            }
        } catch (Exception ignored) {
        }
        chipView = null;
        nameText = null;
        badgeView = null;
        chipBackground = null;
        wmParams = null;
    }

    public void setVisibility(int visibility) {
        if (chipView != null && chipView.getVisibility() != visibility) {
            chipView.setVisibility(visibility);
        }
    }

    public void setRuntimeActive(boolean active) {
        runtimeActive = active;
        if (!runtimeActive && isDragging) {
            isDragging = false;
        }
    }

    public boolean isRuntimeActive() {
        return runtimeActive;
    }
}
