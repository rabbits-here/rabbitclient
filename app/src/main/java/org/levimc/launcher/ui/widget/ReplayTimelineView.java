package org.levimc.launcher.ui.widget;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.MotionEvent;
import android.view.View;

import androidx.annotation.NonNull;

import java.util.ArrayList;
import java.util.List;

/**
 * Replay timeline: event-density bars, keyframe markers and a draggable playhead.
 * It only draws data it is given and reports scrub positions through [OnScrubListener].
 */
public class ReplayTimelineView extends View {
    public interface OnScrubListener {
        void onScrub(long positionMs, boolean fromUser);
    }

    private static final int COLOR_TRACK = 0xFF1B1628;
    private static final int COLOR_EVENT = 0xFF8B5CF6;
    private static final int COLOR_EVENT_SOFT = 0x4D8B5CF6;
    private static final int COLOR_KEYFRAME = 0xFF22D3EE;
    private static final int COLOR_PLAYHEAD = 0xFFF8FAFC;
    private static final int COLOR_TEXT = 0x99FFFFFF;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private List<Long> eventTimesMs = new ArrayList<>();
    private List<Long> keyframeTimesMs = new ArrayList<>();
    private long durationMs = 0L;
    private long playheadMs = 0L;
    private OnScrubListener scrubListener;

    public ReplayTimelineView(Context context) {
        super(context);
        setLayerType(LAYER_TYPE_HARDWARE, null);
        setFocusable(false);
        textPaint.setColor(COLOR_TEXT);
        textPaint.setTextSize(10f * context.getResources().getDisplayMetrics().scaledDensity);
    }

    public void setData(long durationMs, List<Long> eventTimesMs, List<Long> keyframeTimesMs) {
        this.durationMs = Math.max(0L, durationMs);
        this.eventTimesMs = eventTimesMs == null ? new ArrayList<>() : new ArrayList<>(eventTimesMs);
        this.keyframeTimesMs = keyframeTimesMs == null ? new ArrayList<>() : new ArrayList<>(keyframeTimesMs);
        if (playheadMs > this.durationMs) playheadMs = this.durationMs;
        invalidate();
    }

    public void setKeyframes(List<Long> keyframeTimesMs) {
        this.keyframeTimesMs = keyframeTimesMs == null ? new ArrayList<>() : new ArrayList<>(keyframeTimesMs);
        invalidate();
    }

    public void setPlayheadMs(long playheadMs) {
        long clamped = Math.max(0L, Math.min(playheadMs, durationMs));
        if (clamped == this.playheadMs) return;
        this.playheadMs = clamped;
        invalidate();
    }

    public long getPlayheadMs() {
        return playheadMs;
    }

    public void setOnScrubListener(OnScrubListener listener) {
        this.scrubListener = listener;
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int width = MeasureSpec.getSize(widthMeasureSpec);
        int height = Math.round(72f * getResources().getDisplayMetrics().density);
        setMeasuredDimension(width, resolveSize(height, heightMeasureSpec));
    }

    @Override
    protected void onDraw(@NonNull Canvas canvas) {
        super.onDraw(canvas);
        float pad = 12f * getResources().getDisplayMetrics().density;
        float left = pad;
        float right = getWidth() - pad;
        float trackWidth = Math.max(1f, right - left);
        float top = pad;
        float bottom = getHeight() - pad;
        float trackHeight = Math.max(1f, bottom - top);

        paint.setStyle(Paint.Style.FILL);
        paint.setColor(COLOR_TRACK);
        canvas.drawRoundRect(left, top + trackHeight * 0.35f, right, top + trackHeight * 0.65f,
                8f, 8f, paint);

        // Event-density bars: group events into up to 96 buckets so the track reads like a waveform.
        int bucketCount = 96;
        int[] buckets = new int[bucketCount];
        if (durationMs > 0L) {
            for (Long time : eventTimesMs) {
                if (time == null) continue;
                int bucket = (int) (Math.max(0L, Math.min(durationMs, time)) * (bucketCount - 1) / durationMs);
                buckets[bucket]++;
            }
        }
        int maxBucket = 1;
        for (int count : buckets) maxBucket = Math.max(maxBucket, count);
        float barArea = trackHeight * 0.62f;
        for (int i = 0; i < bucketCount; i++) {
            if (buckets[i] == 0) continue;
            float x = left + (trackWidth * i) / (bucketCount - 1);
            float barHeight = barArea * Math.max(0.16f, (float) buckets[i] / maxBucket);
            paint.setColor(COLOR_EVENT_SOFT);
            canvas.drawRoundRect(x - 1.6f, bottom - barHeight, x + 1.6f, bottom, 1.6f, 1.6f, paint);
        }

        // Keyframe diamonds.
        if (durationMs > 0L) {
            float size = 5f * getResources().getDisplayMetrics().density;
            for (Long time : keyframeTimesMs) {
                if (time == null) continue;
                float x = left + trackWidth * Math.max(0L, Math.min(durationMs, time)) / durationMs;
                float y = top + trackHeight * 0.16f;
                Path diamond = new Path();
                diamond.moveTo(x, y - size);
                diamond.lineTo(x + size, y);
                diamond.lineTo(x, y + size);
                diamond.lineTo(x - size, y);
                diamond.close();
                paint.setColor(COLOR_KEYFRAME);
                canvas.drawPath(diamond, paint);
            }
        }

        // Playhead.
        float playheadX = left + (durationMs > 0L ? trackWidth * playheadMs / durationMs : 0f);
        paint.setColor(COLOR_PLAYHEAD);
        paint.setStrokeWidth(2f * getResources().getDisplayMetrics().density);
        canvas.drawLine(playheadX, top, playheadX, bottom, paint);
        paint.setStyle(Paint.Style.FILL);
        canvas.drawCircle(playheadX, top + 2f, 4f * getResources().getDisplayMetrics().density, paint);

        textPaint.setColor(COLOR_TEXT);
        canvas.drawText(formatTime(playheadMs), left, getHeight() - 2f, textPaint);
        String total = formatTime(durationMs);
        float textWidth = textPaint.measureText(total);
        canvas.drawText(total, right - textWidth, getHeight() - 2f, textPaint);
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        // Bar area sits behind the duration label row; keep the view tall enough.
        requestLayout();
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (durationMs <= 0L) return super.onTouchEvent(event);
        int action = event.getActionMasked();
        if (action != MotionEvent.ACTION_DOWN && action != MotionEvent.ACTION_MOVE && action != MotionEvent.ACTION_UP) {
            return super.onTouchEvent(event);
        }
        if (action == MotionEvent.ACTION_DOWN) getParent().requestDisallowInterceptTouchEvent(true);
        float pad = 12f * getResources().getDisplayMetrics().density;
        float left = pad;
        float right = getWidth() - pad;
        float ratio = (event.getX() - left) / Math.max(1f, right - left);
        ratio = Math.max(0f, Math.min(1f, ratio));
        long position = Math.round(durationMs * ratio);
        if (position != playheadMs) {
            playheadMs = position;
            invalidate();
            if (scrubListener != null) scrubListener.onScrub(position, true);
        }
        if (action == MotionEvent.ACTION_UP) {
            getParent().requestDisallowInterceptTouchEvent(false);
            performClick();
        }
        return true;
    }

    @Override
    public boolean performClick() {
        super.performClick();
        return true;
    }

    public static String formatTime(long ms) {
        long safe = Math.max(0L, ms);
        long totalSeconds = safe / 1000L;
        long minutes = totalSeconds / 60L;
        long seconds = totalSeconds % 60L;
        long tenths = (safe % 1000L) / 100L;
        return String.format(java.util.Locale.US, "%d:%02d.%d", minutes, seconds, tenths);
    }
}
