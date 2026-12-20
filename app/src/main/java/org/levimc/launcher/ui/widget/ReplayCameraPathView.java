package org.levimc.launcher.ui.widget;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;

import androidx.annotation.NonNull;

import org.levimc.launcher.core.replay.CameraPose;

import java.util.ArrayList;
import java.util.List;

/**
 * Top-down preview of a camera path (X/Z plane). It draws only the poses it is given; it
 * does not move the Minecraft camera.
 */
public class ReplayCameraPathView extends View {
    private static final int COLOR_GRID = 0x1AFFFFFF;
    private static final int COLOR_PATH = 0xFF8B5CF6;
    private static final int COLOR_KEY = 0xFF22D3EE;
    private static final int COLOR_POSE = 0xFFF8FAFC;
    private static final int COLOR_MUTED = 0x99FFFFFF;

    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final List<CameraPose> path = new ArrayList<>();
    private final List<CameraPose> keys = new ArrayList<>();
    private CameraPose current;

    public ReplayCameraPathView(Context context) {
        super(context);
        stroke.setStyle(Paint.Style.STROKE);
        textPaint.setColor(COLOR_MUTED);
        textPaint.setTextSize(10f * context.getResources().getDisplayMetrics().scaledDensity);
    }

    public void setPath(List<CameraPose> samples, List<CameraPose> keyframes, CameraPose current) {
        path.clear();
        keys.clear();
        if (samples != null) path.addAll(samples);
        if (keyframes != null) keys.addAll(keyframes);
        this.current = current;
        invalidate();
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int width = MeasureSpec.getSize(widthMeasureSpec);
        int height = Math.round(180f * getResources().getDisplayMetrics().density);
        setMeasuredDimension(width, resolveSize(height, heightMeasureSpec));
    }

    @Override
    protected void onDraw(@NonNull Canvas canvas) {
        super.onDraw(canvas);
        float pad = 18f * getResources().getDisplayMetrics().density;
        float width = getWidth() - pad * 2f;
        float height = getHeight() - pad * 2f;

        stroke.setStrokeWidth(1f);
        stroke.setColor(COLOR_GRID);
        for (int i = 0; i <= 4; i++) {
            float x = pad + width * i / 4f;
            canvas.drawLine(x, pad, x, pad + height, stroke);
            float y = pad + height * i / 4f;
            canvas.drawLine(pad, y, pad + width, y, stroke);
        }

        if (path.isEmpty() && keys.isEmpty() && current == null) {
            canvas.drawText("No camera keyframes yet", pad, pad + height / 2f, textPaint);
            return;
        }

        double minX = Double.MAX_VALUE, maxX = -Double.MAX_VALUE;
        double minZ = Double.MAX_VALUE, maxZ = -Double.MAX_VALUE;
        for (CameraPose pose : allPoses()) {
            minX = Math.min(minX, pose.getX());
            maxX = Math.max(maxX, pose.getX());
            minZ = Math.min(minZ, pose.getZ());
            maxZ = Math.max(maxZ, pose.getZ());
        }
        double spanX = Math.max(1.0, maxX - minX);
        double spanZ = Math.max(1.0, maxZ - minZ);
        double span = Math.max(spanX, spanZ);
        double centerX = (minX + maxX) / 2.0;
        double centerZ = (minZ + maxZ) / 2.0;
        float scale = (float) (Math.min(width, height) * 0.82 / span);

        if (path.size() >= 2) {
            Path line = new Path();
            for (int i = 0; i < path.size(); i++) {
                float px = screenX(path.get(i), centerX, scale, pad, width);
                float py = screenY(path.get(i), centerZ, scale, pad, height);
                if (i == 0) line.moveTo(px, py); else line.lineTo(px, py);
            }
            stroke.setColor(COLOR_PATH);
            stroke.setStrokeWidth(2.2f * getResources().getDisplayMetrics().density);
            stroke.setStrokeCap(Paint.Cap.ROUND);
            stroke.setStrokeJoin(Paint.Join.ROUND);
            canvas.drawPath(line, stroke);
        }

        fill.setColor(COLOR_KEY);
        for (CameraPose key : keys) {
            float px = screenX(key, centerX, scale, pad, width);
            float py = screenY(key, centerZ, scale, pad, height);
            canvas.drawCircle(px, py, 3.5f * getResources().getDisplayMetrics().density, fill);
        }

        if (current != null) {
            float px = screenX(current, centerX, scale, pad, width);
            float py = screenY(current, centerZ, scale, pad, height);
            fill.setColor(COLOR_POSE);
            canvas.drawCircle(px, py, 5f * getResources().getDisplayMetrics().density, fill);
            // Heading arrow from yaw (0 deg = +Z, clockwise like Minecraft).
            double yaw = Math.toRadians(current.getYawDegrees());
            float dirX = (float) -Math.sin(yaw);
            float dirY = (float) Math.cos(yaw);
            float len = 16f * getResources().getDisplayMetrics().density;
            stroke.setColor(COLOR_POSE);
            stroke.setStrokeWidth(2f * getResources().getDisplayMetrics().density);
            canvas.drawLine(px, py, px + dirX * len, py + dirY * len, stroke);
        }

        canvas.drawText(
                String.format(java.util.Locale.US, "X %.1f  Z %.1f  span %.1f blocks", centerX, centerZ, span),
                pad, pad + height + 12f * getResources().getDisplayMetrics().density, textPaint);
    }

    private List<CameraPose> allPoses() {
        List<CameraPose> all = new ArrayList<>();
        all.addAll(path);
        all.addAll(keys);
        if (current != null) all.add(current);
        return all;
    }

    private float screenX(CameraPose pose, double centerX, float scale, float pad, float width) {
        return pad + width / 2f + (float) ((pose.getX() - centerX) * scale);
    }

    private float screenY(CameraPose pose, double centerZ, float scale, float pad, float height) {
        return pad + height / 2f - (float) ((pose.getZ() - centerZ) * scale);
    }
}
