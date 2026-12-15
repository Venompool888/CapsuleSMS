package io.github.venompool888.capsulesms;

import android.content.ComponentName;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;

final class LauncherIconManager {
    private static final String PREFS = "launcher_icon";
    private static final String KEY_STYLE = "style";

    enum Style {
        MATERIAL_FLUID(
                "material_fluid", ".LauncherMaterialFluid",
                R.mipmap.ic_launcher_material_fluid,
                R.string.icon_material_fluid_title, R.string.icon_material_fluid_desc),
        PRISMATIC_RIM(
                "prismatic_rim", ".LauncherPrismaticRim",
                R.mipmap.ic_launcher_prismatic_rim,
                R.string.icon_prismatic_rim_title, R.string.icon_prismatic_rim_desc),
        MESSAGE_CURRENT(
                "message_current", ".LauncherMessageCurrent",
                R.mipmap.ic_launcher_message_current,
                R.string.icon_message_current_title, R.string.icon_message_current_desc),
        LIQUID_ELLIPSIS(
                "liquid_ellipsis", ".LauncherLiquidEllipsis",
                R.mipmap.ic_launcher_liquid_ellipsis,
                R.string.icon_liquid_ellipsis_title, R.string.icon_liquid_ellipsis_desc);

        final String key;
        final String componentSuffix;
        final int previewResource;
        final int titleRes;
        final int descriptionRes;

        Style(String key, String componentSuffix, int previewResource,
                int titleRes, int descriptionRes) {
            this.key = key;
            this.componentSuffix = componentSuffix;
            this.previewResource = previewResource;
            this.titleRes = titleRes;
            this.descriptionRes = descriptionRes;
        }

        String title(Context context) {
            return context.getString(titleRes);
        }

        String description(Context context) {
            return context.getString(descriptionRes);
        }

        static Style fromKey(String key) {
            for (Style style : values()) if (style.key.equals(key)) return style;
            return MATERIAL_FLUID;
        }
    }

    private LauncherIconManager() {}

    static Style selected(Context context) {
        return Style.fromKey(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(KEY_STYLE, Style.MATERIAL_FLUID.key));
    }

    static void select(Context context, Style selected) {
        SharedPreferences preferences =
                context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        preferences.edit().putString(KEY_STYLE, selected.key).commit();

        PackageManager packages = context.getPackageManager();
        ComponentName selectedComponent = component(context, selected);
        setState(packages, selectedComponent, PackageManager.COMPONENT_ENABLED_STATE_ENABLED);
        for (Style style : Style.values()) {
            if (style != selected) {
                setState(packages, component(context, style),
                        PackageManager.COMPONENT_ENABLED_STATE_DISABLED);
            }
        }
    }

    private static ComponentName component(Context context, Style style) {
        return new ComponentName(context.getPackageName(),
                context.getPackageName() + style.componentSuffix);
    }

    private static void setState(
            PackageManager packages, ComponentName component, int state) {
        if (packages.getComponentEnabledSetting(component) == state) return;
        packages.setComponentEnabledSetting(
                component, state, PackageManager.DONT_KILL_APP);
    }
}
