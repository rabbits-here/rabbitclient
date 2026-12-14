package org.levimc.launcher.ui.activities;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.annotation.SuppressLint;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.animation.AccelerateDecelerateInterpolator;
import android.view.animation.LinearInterpolator;
import android.view.animation.OvershootInterpolator;

import androidx.interpolator.view.animation.LinearOutSlowInInterpolator;

import org.levimc.launcher.BuildConfig;
import org.levimc.launcher.R;
import org.levimc.launcher.databinding.ActivitySplashBinding;
import org.levimc.launcher.preloader.PreloaderSignatureRulesManager;
import org.levimc.launcher.util.LauncherStorage;

import java.util.Locale;
import java.util.Random;

@SuppressLint("CustomSplashScreen")
public class SplashActivity extends BaseActivity {

    private static final long PROGRESS_DURATION_MS = 2900L;
    /** Two tips only, swapped once: quick to read and done well before the splash ends. */
    private static final long TIP_FIRST_DELAY_MS = 900L;
    private static final long TIP_INTERVAL_MS = 1200L;
    private static final int TIP_COUNT = 2;
    private static final int[] TIP_TITLES = {
            R.string.splash_tip_1,
            R.string.splash_tip_2
    };

    /** Status line changes, in ms from the start of the sequence. */
    private static final long[] STAGE_DELAYS_MS = {0L, 950L, 1900L};
    private static final int[] STAGE_LABELS = {
            R.string.splash_meta_left,
            R.string.splash_stage_mods,
            R.string.splash_stage_shaders
    };

    /** Loading paces unevenly in real life, so the bar does too. */
    private static final float[] LOAD_FRACTIONS = {0f, 0.18f, 0.40f, 0.62f, 0.80f, 1f};
    private static final float[] LOAD_VALUES = {0f, 0.24f, 0.43f, 0.61f, 0.86f, 1f};

    @Override
    protected boolean shouldSkipNavBar() { return true; }

    private ActivitySplashBinding binding;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Random random = new Random();

    private boolean navigated = false;
    private int tipIndex = 0;

    private ValueAnimator orbitAnimator;
    private ValueAnimator progressAnimator;
    private ValueAnimator sheenAnimator;
    private ValueAnimator glowAnimator;

    private final Runnable tipTick = new Runnable() {
        @Override
        public void run() {
            tipIndex = (tipIndex + 1) % TIP_COUNT;
            swapTip(tipIndex);
            handler.postDelayed(this, TIP_INTERVAL_MS);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        syncSystemLocale();
        super.onCreate(savedInstanceState);
        binding = ActivitySplashBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        applyBuildLabels();
        applyTip(0);
        prepareInitialState();

        warmUpStorageAndVersions();

        binding.getRoot().post(this::startSplashSequence);
    }

    private void prepareInitialState() {
        binding.brandRow.setAlpha(0f);
        binding.avatarStack.setAlpha(0f);
        binding.avatarStack.setScaleX(0.86f);
        binding.avatarStack.setScaleY(0.86f);
        binding.avatarGlow.setAlpha(0f);
        binding.tvAppName.setAlpha(0f);
        binding.tvAppName.setTranslationY(14f);
        binding.tvTagline.setAlpha(0f);
        binding.tvTagline.setTranslationY(14f);
        binding.loadingBlock.setAlpha(0f);
        binding.loadingBlock.setTranslationY(14f);
        binding.tipCard.setAlpha(0f);
        binding.tipCard.setTranslationY(14f);
        binding.tvFooter.setAlpha(0f);
        binding.tvBuild.setAlpha(0f);
        binding.imgHero.setScaleX(1.12f);
        binding.imgHero.setScaleY(1.12f);
        binding.orbitDot.setAlpha(0f);
        binding.barSheen.setAlpha(0f);
        binding.tvMetaLeft.setAlpha(0f);
        setProgress(0f);
    }

    private void applyBuildLabels() {
        String version = resolveVersionName();
        if (version == null) {
            binding.tvVersion.setText(R.string.splash_status_preview);
            binding.tvTagline.setText(R.string.splash_tagline_plain);
            binding.tvBuild.setText(R.string.splash_build_plain);
            return;
        }
        binding.tvVersion.setText(getString(R.string.splash_version_chip, version));
        binding.tvTagline.setText(getString(R.string.splash_tagline, version));
        binding.tvBuild.setText(getString(R.string.splash_build, version));
    }

    /**
     * The version name comes from the latest git tag. Builds without a tag report
     * "unknown", so fall back to a preview label instead of showing "vunknown".
     */
    private String resolveVersionName() {
        try {
            PackageInfo info = getPackageManager().getPackageInfo(getPackageName(), 0);
            String name = info.versionName == null ? "" : info.versionName.trim();
            if (!name.isEmpty()
                    && !"unknown".equalsIgnoreCase(name)
                    && !"dev".equalsIgnoreCase(name)
                    && !"null".equalsIgnoreCase(name)) {
                return name.startsWith("v") || name.startsWith("V") ? name.substring(1) : name;
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    private void applyTip(int index) {
        binding.tvTipBody.setText(TIP_TITLES[index]);
        binding.tvTipCounter.setText(getString(R.string.splash_tip_counter, index + 1, TIP_COUNT));
        applyTipDots(index);
    }

    private void applyTipDots(int index) {
        View[] dots = {binding.tipDot1, binding.tipDot2, binding.tipDot3, binding.tipDot4};
        for (int i = 0; i < dots.length; i++) {
            dots[i].setVisibility(i < TIP_COUNT ? View.VISIBLE : View.GONE);
            dots[i].setBackgroundResource(i == index
                    ? R.drawable.bg_splash_dot_lilac
                    : R.drawable.bg_splash_dot_dim);
        }
    }

    private void swapTip(int index) {
        binding.tvTipBody.animate().cancel();
        binding.tvTipBody.animate()
                .alpha(0f)
                .translationY(-4f)
                .setDuration(160)
                .withEndAction(() -> {
                    if (isFinishing() || isDestroyed() || binding == null) return;
                    applyTip(index);
                    binding.tvTipBody.setTranslationY(6f);
                    binding.tvTipBody.animate()
                            .alpha(1f)
                            .translationY(0f)
                            .setDuration(240)
                            .start();
                })
                .start();
    }

    private void warmUpStorageAndVersions() {
        Context appContext = getApplicationContext();
        new Thread(() -> {
            LauncherStorage.ensureNoMedia(appContext);
            runOnUiThread(() -> {
                if (binding != null) {
                    binding.tvLoadMeta.setText(R.string.splash_meta_ready);
                }
            });
        }, "launcher-storage-warmup").start();
        PreloaderSignatureRulesManager.refreshOnLauncherStart(appContext);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        handler.removeCallbacksAndMessages(null);
        cancelAnimators();
    }

    private void cancelAnimators() {
        if (orbitAnimator != null) orbitAnimator.cancel();
        if (progressAnimator != null) progressAnimator.cancel();
        if (sheenAnimator != null) sheenAnimator.cancel();
        if (glowAnimator != null) glowAnimator.cancel();
    }

    private void startSplashSequence() {
        binding.imgHero.animate()
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(PROGRESS_DURATION_MS + 1400L)
            .setInterpolator(new LinearOutSlowInInterpolator())
            .start();
        handler.postDelayed(this::startHeroDrift, 400);

        binding.brandRow.animate()
            .alpha(1f)
            .setDuration(320)
            .setStartDelay(100)
            .start();

        binding.avatarStack.animate()
            .alpha(1f)
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(680)
            .setStartDelay(180)
            .setInterpolator(new OvershootInterpolator(0.85f))
            .start();

        binding.avatarGlow.animate()
            .alpha(1f)
            .setDuration(600)
            .setStartDelay(320)
            .withEndAction(this::startGlowPulse)
            .start();

        binding.tvAppName.animate()
            .alpha(1f)
            .translationY(0f)
            .setDuration(400)
            .setStartDelay(340)
            .setInterpolator(new LinearOutSlowInInterpolator())
            .start();

        binding.tvTagline.animate()
            .alpha(1f)
            .translationY(0f)
            .setDuration(400)
            .setStartDelay(400)
            .setInterpolator(new LinearOutSlowInInterpolator())
            .start();

        binding.loadingBlock.animate()
            .alpha(1f)
            .translationY(0f)
            .setDuration(400)
            .setStartDelay(480)
            .setInterpolator(new LinearOutSlowInInterpolator())
            .start();

        binding.tipCard.animate()
            .alpha(1f)
            .translationY(0f)
            .setDuration(420)
            .setStartDelay(600)
            .setInterpolator(new LinearOutSlowInInterpolator())
            .start();

        binding.tvFooter.animate()
            .alpha(1f)
            .setDuration(400)
            .setStartDelay(720)
            .start();

        binding.tvBuild.animate()
            .alpha(1f)
            .setDuration(400)
            .setStartDelay(780)
            .start();

        binding.avatarStack.postDelayed(this::startOrbitAnimation, 260);
        startSheenAnimation();
        startStages();
        startProgressAnimation();
        handler.postDelayed(tipTick, TIP_FIRST_DELAY_MS);
    }

    private void startStages() {
        for (int i = 0; i < STAGE_LABELS.length; i++) {
            int label = STAGE_LABELS[i];
            handler.postDelayed(() -> showStage(label), STAGE_DELAYS_MS[i]);
        }
    }

    private void showStage(int label) {
        if (binding == null || isFinishing() || isDestroyed()) return;
        binding.tvMetaLeft.setText(label);
        binding.tvMetaLeft.animate().cancel();
        binding.tvMetaLeft.setAlpha(0f);
        binding.tvMetaLeft.animate().alpha(1f).setDuration(220).start();
    }

    private void startHeroDrift() {
        if (binding == null) return;
        int drift = dp(10);
        binding.imgHero.animate()
                .translationX(drift)
                .setDuration(3200)
                .setInterpolator(new AccelerateDecelerateInterpolator())
                .withEndAction(() -> {
                    if (binding == null) return;
                    binding.imgHero.animate()
                            .translationX(-drift)
                            .setDuration(6400)
                            .setInterpolator(new AccelerateDecelerateInterpolator())
                            .withEndAction(this::startHeroDrift)
                            .start();
                })
                .start();
    }

    private void startGlowPulse() {
        if (binding == null) return;
        glowAnimator = ValueAnimator.ofFloat(0f, 1f);
        glowAnimator.setDuration(1700);
        glowAnimator.setRepeatCount(ValueAnimator.INFINITE);
        glowAnimator.setRepeatMode(ValueAnimator.REVERSE);
        glowAnimator.setInterpolator(new AccelerateDecelerateInterpolator());
        glowAnimator.addUpdateListener(animation -> {
            float value = (float) animation.getAnimatedValue();
            binding.avatarGlow.setAlpha(0.55f + 0.35f * value);
            float scale = 0.96f + 0.08f * value;
            binding.avatarGlow.setScaleX(scale);
            binding.avatarGlow.setScaleY(scale);
        });
        glowAnimator.start();
    }

    /**
     * The sweep runs inside barClip, which is as wide as the filled part of the bar.
     * There is no track behind the bar, so a sweep that left the fill would glow over
     * empty space.
     */
    private void startSheenAnimation() {
        if (binding.barSheen.getWidth() == 0) {
            binding.barSheen.post(this::startSheenAnimation);
            return;
        }
        binding.barSheen.setAlpha(1f);
        sheenAnimator = ValueAnimator.ofFloat(0f, 1f);
        sheenAnimator.setDuration(1800);
        sheenAnimator.setRepeatCount(ValueAnimator.INFINITE);
        sheenAnimator.setInterpolator(new LinearInterpolator());
        sheenAnimator.addUpdateListener(animation -> {
            int clipWidth = binding.barClip.getWidth();
            int sheenWidth = binding.barSheen.getWidth();
            if (clipWidth <= 0) return;
            float value = (float) animation.getAnimatedValue();
            binding.barSheen.setTranslationX(-sheenWidth + (clipWidth + sheenWidth) * value);
        });
        sheenAnimator.start();
    }

    private void startOrbitAnimation() {
        View dot = binding.orbitDot;
        View ring = binding.orbitRing;
        if (ring.getWidth() == 0) return;

        float centerX = ring.getX() + ring.getWidth() / 2f;
        float centerY = ring.getY() + ring.getHeight() / 2f;
        float radius = ring.getWidth() / 2f - dot.getWidth() / 2f;

        dot.setAlpha(1f);
        orbitAnimator = ValueAnimator.ofFloat(0f, 360f);
        orbitAnimator.setDuration(4200);
        orbitAnimator.setRepeatCount(ValueAnimator.INFINITE);
        orbitAnimator.setInterpolator(new LinearInterpolator());
        orbitAnimator.addUpdateListener(animation -> {
            float angle = (float) animation.getAnimatedValue();
            double radians = Math.toRadians(angle - 90);
            dot.setX((float) (centerX + radius * Math.cos(radians) - dot.getWidth() / 2f));
            dot.setY((float) (centerY + radius * Math.sin(radians) - dot.getHeight() / 2f));
        });
        orbitAnimator.start();
    }

    private void startProgressAnimation() {
        progressAnimator = ValueAnimator.ofFloat(0f, 1f);
        progressAnimator.setDuration(PROGRESS_DURATION_MS);
        progressAnimator.setInterpolator(new LinearInterpolator());
        progressAnimator.addUpdateListener(animation ->
                setProgress(easeLoading((float) animation.getAnimatedValue())));
        progressAnimator.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                navigateToMain();
            }
        });
        progressAnimator.start();
    }

    /** Walks the load table in small smooth steps, so the bar speeds up and rests. */
    private float easeLoading(float raw) {
        float t = Math.max(0f, Math.min(raw, 1f));
        for (int i = 1; i < LOAD_FRACTIONS.length; i++) {
            if (t <= LOAD_FRACTIONS[i]) {
                float from = LOAD_FRACTIONS[i - 1];
                float span = LOAD_FRACTIONS[i] - from;
                float local = span <= 0f ? 1f : (t - from) / span;
                float smooth = local * local * (3f - 2f * local);
                return LOAD_VALUES[i - 1] + (LOAD_VALUES[i] - LOAD_VALUES[i - 1]) * smooth;
            }
        }
        return 1f;
    }

    private void setProgress(float fraction) {
        float bounded = Math.max(0f, Math.min(fraction, 1f));
        int trackWidth = binding.barTrack.getWidth();
        int knobWidth = binding.barKnob.getWidth();
        if (trackWidth > 0) {
            int fillWidth = Math.max(dp(6), Math.round(trackWidth * bounded));
            binding.barFill.getLayoutParams().width = fillWidth;
            binding.barFill.requestLayout();
            binding.barClip.getLayoutParams().width = fillWidth;
            binding.barClip.requestLayout();
            int knobX = Math.max(0, Math.min(trackWidth - knobWidth, fillWidth - knobWidth / 2));
            binding.barKnob.setTranslationX(knobX);
        }
        binding.tvLoadPercent.setText(String.format(Locale.US, "%d%%", Math.round(bounded * 100)));
    }

    private void navigateToMain() {
        if (navigated) return;
        navigated = true;
        handler.removeCallbacks(tipTick);

        binding.getRoot().animate()
            .alpha(0f)
            .setDuration(300)
            .withEndAction(() -> {
                Intent intent = new Intent(SplashActivity.this, MainActivity.class);
                startActivity(intent);
                finish();
                overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out);
            })
            .start();
    }

    private int dp(float value) {
        return Math.max(1, Math.round(value * getResources().getDisplayMetrics().density));
    }

    private void syncSystemLocale() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            try {
                android.app.LocaleManager localeManager = getSystemService(android.app.LocaleManager.class);
                if (localeManager != null) {
                    android.os.LocaleList appLocales = localeManager.getApplicationLocales();
                    android.os.LocaleList systemLocales = localeManager.getSystemLocales();
                    if (!appLocales.isEmpty()) {
                        localeManager.setApplicationLocales(android.os.LocaleList.getEmptyLocaleList());
                    }
                    if (!systemLocales.isEmpty()) {
                        Locale.setDefault(systemLocales.get(0));
                    }
                }
            } catch (Exception ignored) {}
        }
    }
}
