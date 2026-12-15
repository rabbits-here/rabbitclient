package org.levimc.launcher.ui.activities;

import android.content.Intent;
import android.content.res.ColorStateList;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.widget.ImageView;
import android.widget.TextView;

import com.google.android.material.button.MaterialButton;

import org.levimc.launcher.R;
import org.levimc.launcher.ui.animation.DynamicAnim;
import org.levimc.launcher.ui.widget.UiKit;

public class AboutActivity extends BaseActivity {

    private static final String URL_AFDIAN = "https://afdian.com/a/DreamGuXiang";
    private static final String URL_PATREON = "https://www.patreon.com/c/DreamGuXiang";
    private static final String URL_REPO = "https://github.com/rabbits-here/rabbitclient";
    private static final String URL_ORG = "https://github.com/rabbits-here";
    private static final String URL_ISSUES = "https://github.com/rabbits-here/rabbitclient/issues";
    private static final String URL_LICENSE = "https://github.com/rabbits-here/rabbitclient/blob/HEAD/LICENSE";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_about);
        setupNavBar();

        setupLinks();
        styleBadges();

        DynamicAnim.applyPressScaleRecursively(findViewById(android.R.id.content));
    }

    private void styleBadges() {
        TextView authorBadge = findViewById(R.id.author_badge);
        if (authorBadge != null) UiKit.tintSoftAccent(authorBadge, 7);

        tintChip(R.id.about_authors_chip, R.id.about_authors_icon, UiKit.accent(this));
        tintChip(R.id.about_thanks_chip, R.id.about_thanks_icon, UiKit.AMBER);
        tintChip(R.id.about_sponsors_chip, R.id.about_sponsors_icon, UiKit.ROSE);
        tintChip(R.id.about_source_chip, R.id.about_source_icon, UiKit.BLUE);

        // Brand icons keep their own colors.
        clearIconTint(R.id.btn_afdian);
        clearIconTint(R.id.btn_patreon);

        MaterialButton starFork = findViewById(R.id.btn_star_fork);
        if (starFork != null) UiKit.applyPrimary(starFork);
    }

    private void tintChip(int chipId, int iconId, int color) {
        View chip = findViewById(chipId);
        ImageView icon = findViewById(iconId);
        if (chip != null) UiKit.tintIconChip(chip, icon, color);
    }

    private void clearIconTint(int buttonId) {
        MaterialButton button = findViewById(buttonId);
        if (button != null) button.setIconTint((ColorStateList) null);
    }

    private void setupNavBar() {
        setActiveNavTab(R.id.nav_tab_about);
    }

    private void setupLinks() {
        setupLinkButton(R.id.btn_afdian, URL_AFDIAN);
        setupLinkButton(R.id.btn_patreon, URL_PATREON);
        setupLinkButton(R.id.btn_github_repo, URL_REPO);
        setupLinkButton(R.id.btn_github_org, URL_ORG);
        setupLinkButton(R.id.btn_issues, URL_ISSUES);
        setupLinkButton(R.id.btn_star_fork, URL_REPO);
        setupLinkButton(R.id.btn_license, URL_LICENSE);
    }

    private void setupLinkButton(int viewId, String url) {
        TextView btn = findViewById(viewId);
        if (btn == null) return;
        btn.setOnClickListener(v -> {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
            } catch (Exception ignored) {}
        });
        DynamicAnim.applyPressScale(btn);
    }
}
