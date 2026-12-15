package io.github.venompool888.capsulesms;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.LocaleManager;
import android.content.Context;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.os.Handler;
import android.os.LocaleList;
import android.os.Looper;

import java.util.Locale;

/** Per-app language preference backed by Android's LocaleManager. */
public enum AppLanguage {
    SYSTEM(null, R.string.language_system),
    EN("en", R.string.language_english),
    ZH("zh-CN", R.string.language_chinese),
    RU("ru", R.string.language_russian);

    public final String languageTag;
    public final int labelRes;

    AppLanguage(String languageTag, int labelRes) {
        this.languageTag = languageTag;
        this.labelRes = labelRes;
    }

    public String label(Context context) {
        return context.getString(labelRes);
    }

    public static AppLanguage fromLanguageTag(String tag) {
        if (tag == null) return SYSTEM;
        String normalized = tag.trim().toLowerCase(Locale.ROOT);
        if (normalized.isEmpty()) return SYSTEM;
        if (normalized.equals("zh") || normalized.startsWith("zh-")) return ZH;
        if (normalized.equals("ru") || normalized.startsWith("ru-")) return RU;
        return EN;
    }

    public static AppLanguage current(Context context) {
        LocaleManager localeManager = context.getSystemService(LocaleManager.class);
        if (localeManager == null) return SYSTEM;
        LocaleList locales = localeManager.getApplicationLocales();
        if (locales == null || locales.isEmpty()) return SYSTEM;
        Locale first = locales.get(0);
        return fromLanguageTag(first == null ? null : first.toLanguageTag());
    }

    public static void apply(Context context, AppLanguage language) {
        if (language == null) language = SYSTEM;
        LocaleManager localeManager = context.getSystemService(LocaleManager.class);
        if (localeManager == null) return;
        LocaleList targetLocales = language.languageTag == null
                ? LocaleList.getEmptyLocaleList()
                : LocaleList.forLanguageTags(language.languageTag);
        if (!targetLocales.equals(localeManager.getApplicationLocales())) {
            localeManager.setApplicationLocales(targetLocales);
        }
        Context appContext = context.getApplicationContext();
        if (appContext == null) appContext = context;
        final Context targetAppContext = appContext;
        final AppLanguage targetLanguage = language;
        // Refresh channels immediately with an explicitly localized configuration context,
        // and again on the next main-looper turn after LocaleManager's async update settles.
        NotificationChannels.ensureAll(createLocalizedContext(targetAppContext, targetLanguage));
        new Handler(Looper.getMainLooper()).post(() ->
                NotificationChannels.ensureAll(createLocalizedContext(targetAppContext, targetLanguage)));
    }

    /** Shows a single-choice language dialog and applies the selected language immediately. */
    public static void showPickerDialog(Activity activity, Runnable onChanged) {
        AppLanguage[] values = values();
        AppLanguage current = current(activity);
        String[] labels = new String[values.length];
        int checked = 0;
        for (int i = 0; i < values.length; i++) {
            labels[i] = values[i].label(activity);
            if (values[i] == current) checked = i;
        }
        new AlertDialog.Builder(activity)
                .setTitle(R.string.language_picker_title)
                .setSingleChoiceItems(labels, checked, (dialog, which) -> {
                    dialog.dismiss();
                    AppLanguage chosen = values[which];
                    if (chosen != current) {
                        apply(activity, chosen);
                        if (onChanged != null) onChanged.run();
                    }
                })
                .setNegativeButton(R.string.action_cancel, null)
                .show();
    }

    static String resolveChannelLocaleTag(AppLanguage language, String systemLocaleTag) {
        if (language != null && language.languageTag != null) return language.languageTag;
        if (systemLocaleTag == null) return null;
        String trimmed = systemLocaleTag.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static Context createLocalizedContext(Context context, AppLanguage language) {
        LocaleList systemLocales = Resources.getSystem().getConfiguration().getLocales();
        LocaleList targetLocales;
        if (language.languageTag != null) {
            targetLocales = LocaleList.forLanguageTags(language.languageTag);
        } else if (!systemLocales.isEmpty()) {
            targetLocales = systemLocales;
        } else {
            targetLocales = new LocaleList(Locale.getDefault());
        }
        Configuration overrideConfig = new Configuration(context.getResources().getConfiguration());
        overrideConfig.setLocales(targetLocales);
        return context.createConfigurationContext(overrideConfig);
    }
}
