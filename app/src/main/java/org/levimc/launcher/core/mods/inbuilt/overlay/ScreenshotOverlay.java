package org.levimc.launcher.core.mods.inbuilt.overlay;

import android.app.Activity;
import android.content.ContentValues;
import android.graphics.Bitmap;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.view.PixelCopy;
import android.view.Surface;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Toast;

import org.levimc.launcher.R;
import org.levimc.launcher.core.mods.inbuilt.model.ModIds;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Floating shutter button. Tapping it copies the game's own SurfaceView with PixelCopy and
 * writes a full-resolution PNG into Pictures/Rabbit Client, so launcher overlays never end
 * up in the shot.
 */
public class ScreenshotOverlay extends BaseOverlayButton {
    private static final long CAPTURE_DELAY = 60L;
    private static final long CAPTURE_TIMEOUT = 5000L;
    private static final String FOLDER = "Rabbit Client";

    private final Handler shotHandler = new Handler(Looper.getMainLooper());
    private boolean capturing;

    private final Runnable captureTimeout = () -> capturing = false;

    public ScreenshotOverlay(Activity activity) {
        super(activity);
    }

    @Override
    protected String getModId() {
        return ModIds.SCREENSHOT;
    }

    @Override
    protected int getIconResource() {
        return R.drawable.ic_screenshot_white;
    }

    @Override
    protected void onButtonClick() {
        capture();
    }

    private void capture() {
        if (capturing || activity.isFinishing() || activity.isDestroyed()) return;
        capturing = true;
        shotHandler.postDelayed(this::takeScreenshot, CAPTURE_DELAY);
        shotHandler.postDelayed(captureTimeout, CAPTURE_TIMEOUT);
    }

    private void takeScreenshot() {
        if (!capturing) return;
        View decor = activity.getWindow().getDecorView();

        SurfaceView gameSurface = findSurfaceView(decor);
        if (gameSurface != null && gameSurface.getWidth() > 0 && gameSurface.getHeight() > 0) {
            Surface surface = gameSurface.getHolder().getSurface();
            if (surface != null && surface.isValid()) {
                Bitmap bitmap;
                try {
                    bitmap = Bitmap.createBitmap(gameSurface.getWidth(), gameSurface.getHeight(),
                            Bitmap.Config.ARGB_8888);
                } catch (OutOfMemoryError error) {
                    finishCapture(null);
                    return;
                }
                try {
                    PixelCopy.request(gameSurface, bitmap,
                            result -> finishCapture(result == PixelCopy.SUCCESS ? bitmap : null), shotHandler);
                    return;
                } catch (RuntimeException error) {
                    bitmap.recycle();
                }
            }
        }

        int width = decor.getWidth();
        int height = decor.getHeight();
        if (width <= 0 || height <= 0) {
            finishCapture(null);
            return;
        }

        Bitmap bitmap;
        try {
            bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        } catch (OutOfMemoryError error) {
            finishCapture(null);
            return;
        }

        try {
            PixelCopy.request(activity.getWindow(), bitmap,
                    result -> finishCapture(result == PixelCopy.SUCCESS ? bitmap : null), shotHandler);
        } catch (RuntimeException error) {
            bitmap.recycle();
            finishCapture(null);
        }
    }

    private SurfaceView findSurfaceView(View view) {
        if (view instanceof SurfaceView) return (SurfaceView) view;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                SurfaceView found = findSurfaceView(group.getChildAt(i));
                if (found != null) return found;
            }
        }
        return null;
    }

    private void finishCapture(Bitmap bitmap) {
        shotHandler.removeCallbacks(captureTimeout);
        capturing = false;
        if (bitmap == null) {
            Toast.makeText(activity, R.string.screenshot_capture_failed, Toast.LENGTH_SHORT).show();
            return;
        }
        saveBitmap(bitmap);
    }

    private void saveBitmap(Bitmap bitmap) {
        Thread thread = new Thread(() -> {
            boolean saved;
            try {
                saved = writeBitmap(bitmap);
            } catch (Exception error) {
                saved = false;
            } finally {
                bitmap.recycle();
            }
            boolean result = saved;
            shotHandler.post(() -> {
                if (activity.isFinishing() || activity.isDestroyed()) return;
                Toast.makeText(activity,
                        result ? R.string.screenshot_capture_saved : R.string.screenshot_capture_failed,
                        Toast.LENGTH_LONG).show();
            });
        }, "rabbit-screenshot");
        thread.start();
    }

    private boolean writeBitmap(Bitmap bitmap) {
        String name = "Rabbit_" + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date()) + ".png";
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ContentValues values = new ContentValues();
            values.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
            values.put(MediaStore.MediaColumns.MIME_TYPE, "image/png");
            values.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/" + FOLDER);
            values.put(MediaStore.MediaColumns.IS_PENDING, 1);
            Uri uri = activity.getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
            if (uri == null) return false;
            try (OutputStream output = activity.getContentResolver().openOutputStream(uri)) {
                if (output == null || !bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)) {
                    activity.getContentResolver().delete(uri, null, null);
                    return false;
                }
            } catch (Exception error) {
                activity.getContentResolver().delete(uri, null, null);
                return false;
            }
            ContentValues ready = new ContentValues();
            ready.put(MediaStore.MediaColumns.IS_PENDING, 0);
            activity.getContentResolver().update(uri, ready, null, null);
            return true;
        }

        File pictures = activity.getExternalFilesDir(Environment.DIRECTORY_PICTURES);
        if (pictures == null) return false;
        File directory = new File(pictures, FOLDER);
        if (!directory.exists() && !directory.mkdirs()) return false;
        File file = new File(directory, name);
        try (FileOutputStream output = new FileOutputStream(file)) {
            if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)) return false;
        } catch (Exception error) {
            return false;
        }
        MediaScannerConnection.scanFile(activity,
                new String[]{file.getAbsolutePath()}, new String[]{"image/png"}, null);
        return true;
    }
}
