package io.github.venompool888.capsulesms;

import android.app.Activity;
import android.content.res.Configuration;
import android.view.WindowInsetsController;

/** Semantic colors shared by the programmatically-built screens (P2 Fluid Ribbon palette). */
public final class UiPalette {
    public final boolean dark;
    public final int background;
    public final int surface;
    public final int surfaceMuted;
    public final int surfaceSelected;
    public final int border;
    public final int borderFocus;
    public final int searchFill;
    public final int textPrimary;
    public final int textSecondary;
    public final int textMuted;
    public final int accent;
    public final int accentEnd;
    public final int accentText;
    public final int accentSurface;
    public final int violet;
    public final int violetText;
    public final int violetSurface;
    public final int success;
    public final int successSurface;
    public final int danger;
    public final int dangerSurface;
    public final int messageIncoming;
    public final int verificationText;
    public final int verificationSurface;
    public final int sim1Text;
    public final int sim1Surface;
    public final int sim2Text;
    public final int sim2Surface;
    public final int unreadDot;
    public final int ribbonStart;
    public final int ribbonMid;
    public final int ribbonEnd;
    public final int scrollThumb;
    public final int ripple;
    public final int rippleOnAccent = 0x33FFFFFF;

    private UiPalette(boolean dark) {
        this.dark = dark;
        background = color(dark, 0xFF091216, 0xFFF7FBFB);
        surface = color(dark, 0xFF111F24, 0xFFFFFFFF);
        surfaceMuted = color(dark, 0xFF172B31, 0xFFEBF5F6);
        surfaceSelected = color(dark, 0xFF16343E, 0xFFDFF3F5);
        border = color(dark, 0xFF1E353D, 0xFFDFEEEE);
        borderFocus = color(dark, 0xFF26B4F2, 0xFF007685);
        searchFill = color(dark, 0xDE14262C, 0xCCFFFFFF);
        textPrimary = color(dark, 0xFFE8F5F7, 0xFF0F272E);
        textSecondary = color(dark, 0xFFADC6CD, 0xFF416068);
        textMuted = color(dark, 0xFF7C9AA2, 0xFF6E8B92);
        accent = color(dark, 0xFF0E7B8C, 0xFF007685);
        accentEnd = color(dark, 0xFF229DD6, 0xFF1C9DD9);
        accentText = color(dark, 0xFF83EBF4, 0xFF007685);
        accentSurface = color(dark, 0xFF12323B, 0xFFE0F4F6);
        violet = color(dark, 0xFF6847BD, 0xFF6E50D6);
        violetText = color(dark, 0xFFC4B5FD, 0xFF5D3FD3);
        violetSurface = color(dark, 0xFF2B2245, 0xFFEDE6FF);
        success = color(dark, 0xFF34D399, 0xFF0F7E6A);
        successSurface = color(dark, 0xFF0E3A2C, 0xFFDCFCE7);
        danger = color(dark, 0xFFFF8791, 0xFFDC414C);
        dangerSurface = color(dark, 0xFF4A2229, 0xFFFFEBEE);
        messageIncoming = color(dark, 0xFF14242B, 0xFFFFFFFF);
        verificationText = color(dark, 0xFF83EBF4, 0xFF006675);
        verificationSurface = color(dark, 0xFF122E35, 0xFFE5F6F7);
        sim1Text = color(dark, 0xFF7DD3FC, 0xFF0369A1);
        sim1Surface = color(dark, 0xFF11344D, 0xFFE0F2FE);
        sim2Text = color(dark, 0xFF6EE7B7, 0xFF047857);
        sim2Surface = color(dark, 0xFF0E3A2C, 0xFFDCFCE7);
        unreadDot = 0xFF26B4F2;
        ribbonStart = 0xFF007685;
        ribbonMid = 0xFF26B4F2;
        ribbonEnd = 0xFF34D399;
        scrollThumb = color(dark, 0x88649BA6, 0x68007685);
        ripple = color(dark, 0x22E8F5F7, 0x1A0F272E);
    }

    public static UiPalette from(Activity activity) {
        int night = activity.getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK;
        return new UiPalette(night == Configuration.UI_MODE_NIGHT_YES);
    }

    public void applySystemBars(Activity activity) {
        activity.getWindow().setStatusBarColor(background);
        activity.getWindow().setNavigationBarColor(background);
        // Ensure the decor exists before requesting its insets controller on a cold launch.
        WindowInsetsController controller = activity.getWindow().getDecorView()
                .getWindowInsetsController();
        if (controller == null) return;
        int lightBars = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
        controller.setSystemBarsAppearance(dark ? 0 : lightBars, lightBars);
    }

    private static int color(boolean dark, int darkColor, int lightColor) {
        return dark ? darkColor : lightColor;
    }

    public int avatar(int index) {
        int[] light = {
                0xFF007685, 0xFF1C9DD9, 0xFF20B89C, 0xFF3253FF,
                0xFF6C5CE7, 0xFF0EA5E9, 0xFFE67E22
        };
        int[] darkColors = {
                0xFF0E7B8C, 0xFF1D86BA, 0xFF19917C, 0xFF4262D6,
                0xFF6454C4, 0xFF1B86B8, 0xFFB8663F
        };
        int[] colors = dark ? darkColors : light;
        return colors[(index & 0x7fffffff) % colors.length];
    }
}
