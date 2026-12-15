package io.github.venompool888.capsulesms;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

import io.github.venompool888.capsulesms.ui.motion.Motion;
import io.github.venompool888.capsulesms.ui.motion.RollingNumberView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.IntConsumer;
import java.util.function.IntFunction;

public final class TypographySettingsActivity extends Activity {
    private static final String STATE_INBOX_TAB = "selected_inbox_tab";
    private UiPalette palette;
    private LayoutProfile layoutProfile;
    private TypographyPreferences typography;
    private ScrollView settingsScroll;
    private LinearLayout pageContent;
    private TextView inboxTab;
    private TextView conversationTab;
    private boolean tabsInitialized;
    private boolean selectedInboxTab = true;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        palette = UiPalette.from(this);
        layoutProfile = LayoutProfile.from(this);
        palette.applySystemBars(this);
        typography = new TypographyPreferences(this);

        ScrollView scroll = new ScrollView(this);
        settingsScroll = scroll;
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setBackgroundColor(palette.background);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(16), dp(20), dp(28));
        root.setBackgroundColor(palette.background);
        scroll.addView(root, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        scroll.setOnApplyWindowInsetsListener((view, insets) -> {
            android.graphics.Insets bars = insets.getInsets(
                    WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars());
            root.setPadding(dp(20) + bars.left, dp(16) + bars.top,
                    dp(20) + bars.right, dp(28) + bars.bottom);
            return insets;
        });

        TextView back = text(
                getString(R.string.header_back_format, getString(R.string.typography_title)),
                25, palette.textPrimary);
        back.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        back.setGravity(Gravity.CENTER_VERTICAL);
        back.setMinHeight(dp(56));
        back.setPadding(dp(4), 0, dp(8), 0);
        back.setBackground(FluidRibbonDrawables.rippleWrap(
                rounded(Color.TRANSPARENT, 14), dp(14), palette.ripple));
        Motion.attachPressScale(back);
        back.setOnClickListener(v -> {
            Motion.performTick(v);
            finish();
        });
        root.addView(back);

        TextView description = text(getString(R.string.typography_desc), 14,
                palette.textMuted);
        description.setLineSpacing(0, 1.25f);
        description.setPadding(dp(4), 0, dp(4), dp(16));
        root.addView(description);

        LinearLayout tabs = row();
        tabs.setPadding(dp(4), dp(4), dp(4), dp(4));
        tabs.setBackground(rounded(palette.surfaceMuted, 20));
        inboxTab = tab(getString(R.string.typography_tab_inbox));
        conversationTab = tab(getString(R.string.typography_tab_conversation));
        tabs.addView(inboxTab, new LinearLayout.LayoutParams(0, dp(44), 1));
        tabs.addView(conversationTab, new LinearLayout.LayoutParams(0, dp(44), 1));
        root.addView(tabs, matchWrap());

        pageContent = new LinearLayout(this);
        pageContent.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams pageParams = matchWrap();
        pageParams.setMargins(0, dp(18), 0, 0);
        root.addView(pageContent, pageParams);

        Motion.attachPressScale(inboxTab);
        Motion.attachPressScale(conversationTab);
        inboxTab.setOnClickListener(v -> {
            Motion.performTick(v);
            showPage(true);
        });
        conversationTab.setOnClickListener(v -> {
            Motion.performTick(v);
            showPage(false);
        });
        if (state != null) {
            selectedInboxTab = state.getBoolean(STATE_INBOX_TAB, true);
        }
        showPage(selectedInboxTab);
        tabsInitialized = true;
        setContentView(scroll);
        scroll.requestApplyInsets();
    }

    @Override protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putBoolean(STATE_INBOX_TAB, selectedInboxTab);
    }

    private void showPage(boolean inbox) {
        boolean animateTabChange = tabsInitialized && selectedInboxTab != inbox;
        selectedInboxTab = inbox;
        styleTab(inboxTab, inbox, animateTabChange);
        styleTab(conversationTab, !inbox, animateTabChange);
        pageContent.removeAllViews();
        if (inbox) buildInboxPage(); else buildConversationPage();
        Motion.cancelAll(pageContent);
        if (Motion.isEnabled(this)) {
            pageContent.setAlpha(0.86f);
            pageContent.setTranslationY(dp(6));
            Motion.springAlpha(pageContent, 1f, Motion.Tier.SMOOTH, null);
            Motion.springTranslationY(pageContent, 0f, Motion.Tier.SMOOTH, 0f, null);
        } else {
            pageContent.setAlpha(1f);
            pageContent.setTranslationY(0f);
        }
        if (settingsScroll != null) settingsScroll.post(() -> settingsScroll.smoothScrollTo(0, 0));
    }

    private void buildInboxPage() {
        pageContent.addView(sectionTitle(getString(R.string.typography_inbox_preview_title)));
        LinearLayout preview = previewCard();
        List<InboxPreviewRow> rows = new ArrayList<>();
        rows.add(inboxPreviewRow(
                getString(R.string.typography_inbox_sample_1_sender),
                getString(R.string.typography_inbox_sample_1_body),
                "12:25"));
        rows.add(inboxPreviewRow(
                getString(R.string.typography_inbox_sample_2_sender),
                getString(R.string.typography_inbox_sample_2_body),
                getString(R.string.typography_sample_day)));
        rows.add(inboxPreviewRow(
                getString(R.string.typography_inbox_sample_3_sender),
                getString(R.string.typography_inbox_sample_3_body),
                getString(R.string.typography_sample_day)));
        for (InboxPreviewRow value : rows) preview.addView(value.root);
        pageContent.addView(preview, previewParams());

        Runnable render = () -> {
            int verticalPadding = layoutProfile.inboxVerticalPaddingDp(
                    typography.inboxItemVerticalPaddingDp());
            for (InboxPreviewRow value : rows) {
                setInboxTextSize(value.title, 18);
                setInboxTextSize(value.preview, 15);
                setInboxTextSize(value.time, 13);
                value.preview.setLineSpacing(0, typography.inboxLineSpacingMultiplier());
                value.root.setPadding(dp(2), dp(verticalPadding), dp(2), dp(verticalPadding));
            }
        };
        render.run();

        addSlider(getString(R.string.typography_slider_inbox_font),
                TypographyPreferences.FONT_STEP_MIN, TypographyPreferences.FONT_STEP_MAX,
                typography.inboxFontStep(), typography::setInboxFontStep,
                step -> percent(TypographyPreferences.fontScaleForStep(step)), render);
        addSlider(getString(R.string.typography_slider_inbox_line),
                TypographyPreferences.LINE_STEP_MIN, TypographyPreferences.LINE_STEP_MAX,
                typography.inboxLineStep(), typography::setInboxLineStep,
                step -> multiplier(TypographyPreferences.lineSpacingForStep(step)), render);
        addSlider(getString(R.string.typography_slider_inbox_spacing),
                TypographyPreferences.ITEM_SPACING_STEP_MIN,
                TypographyPreferences.ITEM_SPACING_STEP_MAX,
                typography.inboxSpacingStep(), typography::setInboxSpacingStep,
                step -> densityLabel(step, 3), render);
        addResetButton(getString(R.string.typography_reset_inbox), () -> {
            typography.resetInbox();
            showPage(true);
        });
    }

    private void buildConversationPage() {
        pageContent.addView(sectionTitle(getString(R.string.typography_conv_preview_title)));
        LinearLayout preview = previewCard();
        TextView header = text(getString(R.string.typography_inbox_sample_1_sender), 16, palette.textPrimary);
        header.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        header.setPadding(dp(6), 0, dp(6), dp(10));
        preview.addView(header);

        List<BubblePreview> bubbles = new ArrayList<>();
        bubbles.add(bubblePreview(getString(R.string.typography_conv_sample_1), false));
        bubbles.add(bubblePreview(getString(R.string.typography_conv_sample_2), true));
        bubbles.add(bubblePreview(getString(R.string.typography_conv_sample_3), false));
        bubbles.add(bubblePreview(getString(R.string.typography_conv_sample_4), true));
        for (BubblePreview value : bubbles) preview.addView(value.line);
        pageContent.addView(preview, previewParams());

        Runnable render = () -> {
            setConversationTextSize(header, 16);
            int margin = typography.bubbleVerticalMarginDp();
            for (BubblePreview value : bubbles) {
                setConversationTextSize(value.bubble, 15);
                value.bubble.setLineSpacing(0, typography.conversationLineSpacingMultiplier());
                LinearLayout.LayoutParams params = (LinearLayout.LayoutParams)
                        value.bubble.getLayoutParams();
                params.setMargins(0, dp(margin), 0, dp(margin));
                value.bubble.setLayoutParams(params);
            }
        };
        render.run();

        addSlider(getString(R.string.typography_slider_conv_font),
                TypographyPreferences.FONT_STEP_MIN, TypographyPreferences.FONT_STEP_MAX,
                typography.conversationFontStep(), typography::setConversationFontStep,
                step -> percent(TypographyPreferences.fontScaleForStep(step)), render);
        addSlider(getString(R.string.typography_slider_conv_line),
                TypographyPreferences.LINE_STEP_MIN, TypographyPreferences.LINE_STEP_MAX,
                typography.conversationLineStep(), typography::setConversationLineStep,
                step -> multiplier(TypographyPreferences.lineSpacingForStep(step)), render);
        addSlider(getString(R.string.typography_slider_conv_spacing),
                TypographyPreferences.BUBBLE_SPACING_STEP_MIN,
                TypographyPreferences.BUBBLE_SPACING_STEP_MAX,
                typography.bubbleSpacingStep(), typography::setBubbleSpacingStep,
                step -> densityLabel(step, 2), render);
        addResetButton(getString(R.string.typography_reset_conv), () -> {
            typography.resetConversation();
            showPage(false);
        });
    }

    private InboxPreviewRow inboxPreviewRow(String titleValue, String previewValue, String timeValue) {
        LinearLayout root = row();
        root.setGravity(Gravity.TOP);
        TextView avatar = text(titleValue.substring(0, 1),
                layoutProfile.avatarTextSp, Color.WHITE);
        avatar.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        avatar.setGravity(Gravity.CENTER);
        avatar.setBackground(rounded(palette.avatar(titleValue.hashCode()),
                layoutProfile.avatarSizeDp / 2));
        root.addView(avatar, new LinearLayout.LayoutParams(
                dp(layoutProfile.avatarSizeDp), dp(layoutProfile.avatarSizeDp)));

        LinearLayout copy = new LinearLayout(this);
        copy.setOrientation(LinearLayout.VERTICAL);
        copy.setPadding(dp(layoutProfile.copyStartPaddingDp), 0,
                dp(layoutProfile.copyEndPaddingDp), 0);
        TextView title = text(titleValue, 18, palette.textPrimary);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        title.setSingleLine(true);
        TextView message = text(previewValue, 15, palette.textMuted);
        message.setMaxLines(2);
        message.setEllipsize(android.text.TextUtils.TruncateAt.END);
        copy.addView(title);
        copy.addView(message);
        root.addView(copy, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView time = text(timeValue, 13, palette.textMuted);
        time.setFontFeatureSettings("tnum");
        time.setGravity(Gravity.END);
        root.addView(time, new LinearLayout.LayoutParams(dp(layoutProfile.metaWidthDp),
                ViewGroup.LayoutParams.WRAP_CONTENT));
        return new InboxPreviewRow(root, title, message, time);
    }

    private BubblePreview bubblePreview(String value, boolean outgoing) {
        LinearLayout line = row();
        line.setGravity(outgoing ? Gravity.END : Gravity.START);
        TextView bubble = text(value, 15, outgoing ? Color.WHITE : palette.textPrimary);
        bubble.setPadding(dp(14), dp(9), dp(14), dp(9));
        bubble.setMaxWidth(Math.round(getResources().getDisplayMetrics().widthPixels * 0.72f));
        float[] radii = outgoing
                ? new float[] {dp(18), dp(18), dp(18), dp(18), dp(6), dp(6), dp(18), dp(18)}
                : new float[] {dp(18), dp(18), dp(18), dp(18), dp(18), dp(18), dp(6), dp(6)};
        bubble.setBackground(outgoing
                ? FluidRibbonDrawables.gradientBubble(palette.accent, palette.accentEnd, radii)
                : FluidRibbonDrawables.borderedBubble(
                        palette.messageIncoming, palette.border, radii, dp(1)));
        line.addView(bubble, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return new BubblePreview(line, bubble);
    }

    private void addSlider(String label, int minimum, int maximum, int current,
            IntConsumer consumer, IntFunction<String> formatter, Runnable render) {
        LinearLayout header = row();
        TextView title = text(label, 16, palette.textPrimary);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        RollingNumberView value = new RollingNumberView(this);
        value.setTextSizeSp(14);
        value.setTextColor(palette.accentText);
        value.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        value.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        value.setInitialValue(current, formatter.apply(current));
        header.addView(title, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        header.addView(value);
        LinearLayout.LayoutParams headerParams = matchWrap();
        headerParams.setMargins(0, pageContent.getChildCount() > 2 ? dp(18) : 0, 0, 0);
        pageContent.addView(header, headerParams);

        SeekBar seek = new SeekBar(this);
        seek.setMax(maximum - minimum);
        seek.setProgress(current - minimum);
        seek.setMinHeight(dp(44));
        seek.setContentDescription(label);
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            private int lastStep = current;

            @Override public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                int setting = progress + minimum;
                if (fromUser && setting != lastStep) {
                    lastStep = setting;
                    Motion.performTick(bar);
                }
                consumer.accept(setting);
                value.setValue(setting, formatter.apply(setting), fromUser);
                render.run();
            }
            @Override public void onStartTrackingTouch(SeekBar bar) {}
            @Override public void onStopTrackingTouch(SeekBar bar) {}
        });
        pageContent.addView(seek, matchWrap());
    }

    private void addResetButton(String label, Runnable reset) {
        Button button = new Button(this);
        button.setText(label);
        button.setTextSize(14);
        button.setTextColor(palette.accentText);
        button.setAllCaps(false);
        button.setBackground(FluidRibbonDrawables.rippleWrap(
                FluidRibbonDrawables.borderedCard(palette.accentSurface, palette.border, dp(18), dp(1)),
                dp(18), palette.ripple));
        Motion.attachPressScale(button);
        button.setOnClickListener(v -> {
            Motion.performTick(v);
            reset.run();
        });
        LinearLayout.LayoutParams params = matchWrap();
        params.setMargins(0, dp(20), 0, 0);
        pageContent.addView(button, params);
    }

    private LinearLayout previewCard() {
        LinearLayout preview = new LinearLayout(this);
        preview.setOrientation(LinearLayout.VERTICAL);
        preview.setPadding(dp(12), dp(12), dp(12), dp(12));
        preview.setBackground(FluidRibbonDrawables.borderedCard(
                palette.surface, palette.border, dp(22), dp(1)));
        return preview;
    }

    private LinearLayout.LayoutParams previewParams() {
        LinearLayout.LayoutParams params = matchWrap();
        params.setMargins(0, dp(8), 0, dp(22));
        return params;
    }

    private TextView tab(String label) {
        TextView tab = text(label, 15, palette.textSecondary);
        tab.setGravity(Gravity.CENTER);
        tab.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        tab.setContentDescription(getString(R.string.typography_tab_cd, label));
        return tab;
    }

    private void styleTab(TextView tab, boolean selected, boolean animate) {
        int targetText = selected ? Color.WHITE : palette.textSecondary;
        int targetBg = selected ? palette.accent : Color.TRANSPARENT;
        GradientDrawable fill;
        if (tab.getTag() instanceof GradientDrawable) {
            fill = (GradientDrawable) tab.getTag();
        } else {
            fill = rounded(targetBg, 17);
            tab.setTag(fill);
        }
        tab.setBackground(FluidRibbonDrawables.rippleWrap(
                fill, dp(17), selected ? palette.rippleOnAccent : palette.ripple));
        if (animate && Motion.isEnabled(this)) {
            int fromText = tab.getCurrentTextColor();
            int fromBg = selected ? Color.TRANSPARENT : palette.accent;
            Motion.animateColor(tab, "tab_text", fromText, targetText, tab::setTextColor);
            Motion.animateColor(tab, "tab_bg", fromBg, targetBg, fill::setColor);
        } else {
            tab.setTextColor(targetText);
            fill.setColor(targetBg);
        }
        tab.setSelected(selected);
    }

    private TextView sectionTitle(String value) {
        TextView title = text(value, 15, palette.textSecondary);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return title;
    }

    private void setInboxTextSize(TextView view, float baseSp) {
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, typography.inboxScaledSp(baseSp));
    }

    private void setConversationTextSize(TextView view, float baseSp) {
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP,
                typography.conversationScaledSp(baseSp));
    }

    private String percent(float value) {
        return Math.round(value * 100) + "%";
    }

    private String multiplier(float value) {
        return String.format(Locale.getDefault(), "%.2f×", value);
    }

    private String densityLabel(int step, int normal) {
        if (step == normal) return getString(R.string.typography_density_standard);
        return step < normal
                ? getString(R.string.typography_density_compact, normal - step)
                : getString(R.string.typography_density_spacious, step - normal);
    }

    private TextView text(String value, float sp, int color) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        view.setTextColor(color);
        return view;
    }

    private LinearLayout row() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        return row;
    }

    private LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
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

    private static final class InboxPreviewRow {
        final LinearLayout root;
        final TextView title;
        final TextView preview;
        final TextView time;

        InboxPreviewRow(LinearLayout root, TextView title, TextView preview, TextView time) {
            this.root = root;
            this.title = title;
            this.preview = preview;
            this.time = time;
        }
    }

    private static final class BubblePreview {
        final LinearLayout line;
        final TextView bubble;

        BubblePreview(LinearLayout line, TextView bubble) {
            this.line = line;
            this.bubble = bubble;
        }
    }
}
