package ua.volyn.svitlo;

import android.app.Activity;
import android.content.Context;
import android.graphics.Color;
import android.os.Build;
import android.view.View;
import android.view.Window;

final class Palette {
    static final String KEY = "light_theme";
    final boolean light;
    final int BACKGROUND, SURFACE, SURFACE_RAISED, BORDER, TEXT, MUTED, AMBER, AMBER_DARK,
            TILE_POWER, ON_AMBER, GOLD, GOOD, ALERT, RIPPLE;

    Palette(Context context) {
        light = new Store(context).preferences.getBoolean(KEY, false);
        BACKGROUND = light ? 0xfff7f7f6 : 0xff0c0d10;
        SURFACE = light ? Color.WHITE : 0xff16171a;
        SURFACE_RAISED = light ? 0xffefefed : 0xff212226;
        BORDER = light ? 0xffdededb : 0xff2b2c30;
        TEXT = light ? 0xff191919 : 0xfff7f4ef;
        MUTED = light ? 0xff626266 : 0xffaaa9ab;
        AMBER = light ? 0xffa45400 : 0xffffb02e;
        GOLD = light ? 0xffef9512 : 0xffffb12f;
        AMBER_DARK = light ? 0xfffff2d9 : 0xff2b2116;
        ON_AMBER = light ? Color.WHITE : 0xff211608;
        TILE_POWER = light ? 0xffdedee0 : 0xff292a2e;
        GOOD = light ? 0xff098945 : 0xff21db5b;
        ALERT = light ? 0xffac3224 : 0xffff8266;
        RIPPLE = light ? 0x17000000 : 0x24ffffff;
    }

    void bars(Activity activity) {
        Window window = activity.getWindow();
        window.setStatusBarColor(BACKGROUND);
        window.setNavigationBarColor(BACKGROUND);
        View decor = window.getDecorView();
        int mask = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
        int flags = decor.getSystemUiVisibility() & ~mask;
        decor.setSystemUiVisibility(light ? flags | mask : flags);
        if (Build.VERSION.SDK_INT >= 29) {
            window.setNavigationBarContrastEnforced(false);
            window.setStatusBarContrastEnforced(false);
        }
    }
}
