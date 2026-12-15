package io.github.venompool888.capsulesms.sync;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;

import io.github.venompool888.capsulesms.AppLanguage;
import io.github.venompool888.capsulesms.FluidRibbonDrawables;
import io.github.venompool888.capsulesms.R;
import io.github.venompool888.capsulesms.TypographySettingsActivity;
import io.github.venompool888.capsulesms.UiPalette;
import io.github.venompool888.capsulesms.sms.SmsSender;
import io.github.venompool888.capsulesms.ui.motion.Motion;

public final class AdvancedSettingsActivity extends Activity {
    private UiPalette palette;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        palette = UiPalette.from(this);
        palette.applySystemBars(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(28), dp(20), dp(24));
        root.setBackgroundColor(palette.background);
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            Insets bars = insets.getInsets(
                    WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars());
            view.setPadding(dp(20) + bars.left, dp(20) + bars.top,
                    dp(20) + bars.right, dp(24) + bars.bottom);
            return insets;
        });

        TextView back = text(
                getString(R.string.header_back_format, getString(R.string.advanced_settings_title)),
                25, palette.textPrimary);
        back.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        back.setGravity(Gravity.CENTER_VERTICAL);
        back.setPadding(dp(4), 0, dp(8), 0);
        back.setBackground(FluidRibbonDrawables.rippleWrap(
                rounded(Color.TRANSPARENT, 14), dp(14), palette.ripple));
        Motion.attachPressScale(back);
        back.setOnClickListener(v -> {
            Motion.performTick(v);
            finish();
        });
        root.addView(back, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(64)));

        TextView description = text(getString(R.string.advanced_settings_desc), 14,
                palette.textMuted);
        description.setPadding(dp(4), 0, dp(4), dp(18));
        root.addView(description);

        LinearLayout cloud = new LinearLayout(this);
        cloud.setOrientation(LinearLayout.VERTICAL);
        cloud.setPadding(dp(18), dp(16), dp(18), dp(16));
        cloud.setBackground(FluidRibbonDrawables.rippleWrap(
                FluidRibbonDrawables.borderedCard(palette.surface, palette.border, dp(22), dp(1)),
                dp(22), palette.ripple));
        Motion.attachPressScale(cloud);
        TextView title = text(getString(R.string.cloud_sync_title), 18, palette.textPrimary);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        TextView subtitle = text(getString(R.string.advanced_cloud_subtitle), 13,
                palette.textSecondary);
        subtitle.setPadding(0, dp(6), 0, 0);
        cloud.addView(title);
        cloud.addView(subtitle);
        cloud.setOnClickListener(v -> {
            Motion.performTick(v);
            startActivity(new Intent(this, CloudSyncActivity.class));
        });
        root.addView(cloud, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout typography = new LinearLayout(this);
        typography.setOrientation(LinearLayout.VERTICAL);
        typography.setPadding(dp(18), dp(16), dp(18), dp(16));
        typography.setBackground(FluidRibbonDrawables.rippleWrap(
                FluidRibbonDrawables.borderedCard(palette.surface, palette.border, dp(22), dp(1)),
                dp(22), palette.ripple));
        Motion.attachPressScale(typography);
        TextView typographyTitle = text(getString(R.string.typography_title), 18, palette.textPrimary);
        typographyTitle.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        TextView typographySubtitle = text(getString(R.string.advanced_typography_subtitle), 13,
                palette.textSecondary);
        typographySubtitle.setPadding(0, dp(6), 0, 0);
        typography.addView(typographyTitle);
        typography.addView(typographySubtitle);
        typography.setOnClickListener(v -> {
            Motion.performTick(v);
            startActivity(new Intent(this, TypographySettingsActivity.class));
        });
        LinearLayout.LayoutParams typographyParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        typographyParams.setMargins(0, dp(12), 0, 0);
        root.addView(typography, typographyParams);

        LinearLayout languageCard = new LinearLayout(this);
        languageCard.setOrientation(LinearLayout.VERTICAL);
        languageCard.setPadding(dp(18), dp(16), dp(18), dp(16));
        languageCard.setBackground(FluidRibbonDrawables.rippleWrap(
                FluidRibbonDrawables.borderedCard(palette.surface, palette.border, dp(22), dp(1)),
                dp(22), palette.ripple));
        Motion.attachPressScale(languageCard);
        TextView languageTitle = text(getString(R.string.settings_language_title), 18, palette.textPrimary);
        languageTitle.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        TextView languageSubtitle = text(
                getString(R.string.settings_language_subtitle, AppLanguage.current(this).label(this)),
                13, palette.textSecondary);
        languageSubtitle.setPadding(0, dp(6), 0, 0);
        languageCard.addView(languageTitle);
        languageCard.addView(languageSubtitle);
        languageCard.setOnClickListener(v -> {
            Motion.performTick(v);
            AppLanguage.showPickerDialog(this, () ->
                    languageSubtitle.setText(getString(
                            R.string.settings_language_subtitle,
                            AppLanguage.current(this).label(this))));
        });
        LinearLayout.LayoutParams languageParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        languageParams.setMargins(0, dp(12), 0, 0);
        root.addView(languageCard, languageParams);

        LinearLayout deliveryCard = new LinearLayout(this);
        deliveryCard.setOrientation(LinearLayout.HORIZONTAL);
        deliveryCard.setGravity(Gravity.CENTER_VERTICAL);
        deliveryCard.setPadding(dp(18), dp(16), dp(18), dp(16));
        deliveryCard.setBackground(FluidRibbonDrawables.borderedCard(
                palette.surface, palette.border, dp(22), dp(1)));
        LinearLayout deliveryCopy = new LinearLayout(this);
        deliveryCopy.setOrientation(LinearLayout.VERTICAL);
        TextView deliveryTitle = text(getString(R.string.advanced_delivery_report_title), 18, palette.textPrimary);
        deliveryTitle.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        TextView deliverySubtitle = text(getString(R.string.advanced_delivery_report_subtitle), 13,
                palette.textSecondary);
        deliverySubtitle.setPadding(0, dp(6), 0, 0);
        deliveryCopy.addView(deliveryTitle);
        deliveryCopy.addView(deliverySubtitle);
        deliveryCard.addView(deliveryCopy, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        Switch deliverySwitch = new Switch(this);
        deliverySwitch.setShowText(false);
        deliverySwitch.setChecked(SmsSender.isDeliveryReportEnabled(this));
        deliverySwitch.setContentDescription(getString(R.string.advanced_delivery_report_title));
        deliverySwitch.setOnCheckedChangeListener((button, checked) -> {
            Motion.performTick(button);
            SmsSender.setDeliveryReportEnabled(this, checked);
        });
        LinearLayout.LayoutParams switchParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        switchParams.setMargins(dp(12), 0, 0, 0);
        deliveryCard.addView(deliverySwitch, switchParams);
        LinearLayout.LayoutParams deliveryParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        deliveryParams.setMargins(0, dp(12), 0, 0);
        root.addView(deliveryCard, deliveryParams);

        setContentView(root);
        root.requestApplyInsets();
        if (Motion.isEnabled(this)) {
            root.setAlpha(0.86f);
            root.setTranslationY(dp(8));
            Motion.springAlpha(root, 1f, Motion.Tier.SMOOTH, null);
            Motion.springTranslationY(root, 0f, Motion.Tier.SMOOTH, 0f, null);
        }
    }

    private TextView text(String value, int sp, int color) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(sp);
        view.setTextColor(color);
        return view;
    }

    private GradientDrawable rounded(int color, int radiusDp) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(dp(radiusDp));
        return drawable;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
