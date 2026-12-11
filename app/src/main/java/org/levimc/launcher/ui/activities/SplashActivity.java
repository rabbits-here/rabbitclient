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
import android.view.View;
import android.view.animation.AccelerateDecelerateInterpolator;
import android.view.animation.LinearInterpolator;

import androidx.interpolator.view.animation.LinearOutSlowInInterpolator;

import org.levimc.launcher.R;
import org.levimc.launcher.databinding.ActivitySplashBinding;
import org.levimc.launcher.preloader.PreloaderSignatureRulesManager;
import org.levimc.launcher.util.LauncherStorage;

import java.util.Locale;
import java.util.Random;

@SuppressLint("CustomSplashScreen")
public class SplashActivity extends BaseActivity {

    private static final long PROGRESS_DURATION_MS = 2400L;
    private static final int TIP_COUNT = 4;
    private static final int[] TIP_TITLES = {
            R.string.splash_tip_1,
            R.string.splash_tip_2,
            R.string.splash_tip_3,
            R.string.splash_tip_4
    };

    @Override
    protected boolean shouldSkipNavBar() { return true; }

    private ActivitySplashBinding binding;
    private boolean navigated = false;
    private ValueAnimator orbitAnimator;
    private ValueAnimator progressAnimator;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        syncSystemLocale();
        super.onCreate(savedInstanceState);
        binding = ActivitySplashBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        applyBuildLabels();
        applyTip();
        prepareInitialState();

        warmUpStorageAndVersions();

        binding.getRoot().post(this::startSplashSequence);
    }

    private void prepareInitialState() {
        binding.brandRow.setAlpha(0f);
        binding.avatarStack.setAlpha(0f);
        binding.avatarStack.setScaleX(0.92f);
        binding.avatarStack.setScaleY(0.92f);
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
        binding.imgHero.setScaleX(1.08f);
        binding.imgHero.setScaleY(1.08f);
        binding.orbitDot.setAlpha(0f);
        setProgress(0f);
    }

    private void applyBuildLabels() {
        String version = resolveVersionName();
        binding.tvVersion.setText(getString(R.string.splash_version_chip, version));
        binding.tvTagline.setText(getString(R.string.splash_tagline, version));
        binding.tvBuild.setText(getString(R.string.splash_build, version));
    }

    private String resolveVersionName() {
        try {
            PackageInfo info = getPackageManager().getPackageInfo(getPackageName(), 0);
            String name = info.versionName == null ? "" : info.versionName.trim();
            if (!name.isEmpty()) {
                return name.startsWith("v") || name.startsWith("V") ? name.substring(1) : name;
            }
        } catch (Exception ignored) {
        }
        return "dev";
    }

    private void applyTip() {
        int index = new Random().nextInt(TIP_COUNT);
        binding.tvTipBody.setText(TIP_TITLES[index]);
        binding.tvTipCounter.setText(getString(R.string.splash_tip_counter, index + 1, TIP_COUNT));
        View[] dots = {binding.tipDot1, binding.tipDot2, binding.tipDot3};
        for (int i = 0; i < dots.length; i++) {
            boolean active = i <= index % 3;
            dots[i].setBackgroundResource(active
                    ? R.drawable.bg_splash_dot_lilac
                    : R.drawable.bg_splash_dot_dim);
        }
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
        cancelAnimators();
    }

    private void cancelAnimators() {
        if (orbitAnimator != null) orbitAnimator.cancel();
        if (progressAnimator != null) progressAnimator.cancel();
    }

    private void startSplashSequence() {
        binding.imgHero.animate()
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(PROGRESS_DURATION_MS + 900L)
            .setInterpolator(new LinearOutSlowInInterpolator())
            .start();

        binding.brandRow.animate()
            .alpha(1f)
            .setDuration(320)
            .setStartDelay(100)
            .start();

        binding.avatarStack.animate()
            .alpha(1f)
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(520)
            .setStartDelay(180)
            .setInterpolator(new LinearOutSlowInInterpolator())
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
        startProgressAnimation();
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
        progressAnimator.setInterpolator(new AccelerateDecelerateInterpolator());
        progressAnimator.addUpdateListener(animation ->
                setProgress((float) animation.getAnimatedValue()));
        progressAnimator.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                navigateToMain();
            }
        });
        progressAnimator.start();
    }

    private void setProgress(float fraction) {
        float bounded = Math.max(0f, Math.min(fraction, 1f));
        int trackWidth = binding.barTrack.getWidth();
        int knobWidth = binding.barKnob.getWidth();
        if (trackWidth > 0) {
            int fillWidth = Math.max(dp(6), Math.round(trackWidth * bounded));
            binding.barFill.getLayoutParams().width = fillWidth;
            binding.barFill.requestLayout();
            int knobX = Math.max(0, Math.min(trackWidth - knobWidth, fillWidth - knobWidth / 2));
            binding.barKnob.setTranslationX(knobX);
        }
        binding.tvLoadPercent.setText(String.format(Locale.US, "%d%%", Math.round(bounded * 100)));
    }

    private void navigateToMain() {
        if (navigated) return;
        navigated = true;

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
