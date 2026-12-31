package com.windowsgames.firefight;

import android.content.Context;
import android.content.res.Configuration;

/**
 * Material Design 1.x (2015-2016 Android) colour tokens of the manager, light and dark.
 * 0.2.2: the palette is built around the drab olive-grey primary #858177 (the old orange + teal
 * pair read as garish): the light theme uses #858177 for toolbar / primary / FAB with a darker
 * #625E54 for text, tab indicator and switch thumb; the dark theme uses a dark drab toolbar and
 * lifts primary / accent to #B5B1A4. Semantic chips keep a muted olive / sage / brick trio.
 */
final class Theme {

    final boolean dark;

    final int primary;
    final int primaryDark;
    final int accent;
    final int background;
    final int card;
    final int textPrimary;
    final int textSecondary;
    final int divider;
    final int snackbar;
    final int snackbarAction;
    final int ripple;
    final int iconBg;
    final int iconFg;
    final int fab;
    final int fabIcon;
    final int toolbar;
    final int toolbarText;
    final int chipBg;
    final int chipText;
    final int chipMissingBg;
    final int chipMissingText;
    final int chipOkBg;
    final int chipOkText;
    final int switchThumbOff;
    final int switchTrackOff;
    final int switchTrackOn;
    final int selectedBg;
    final int thumbBg;

    private Theme(boolean dark) {
        this.dark = dark;
        if (!dark) {
            toolbar = 0xFF858177;
            toolbarText = 0xFFFFFFFF;
            primary = 0xFF858177;
            primaryDark = 0xFF625E54;
            accent = 0xFF625E54;
            background = 0xFFFAFAFA;
            card = 0xFFFFFFFF;
            textPrimary = 0xFF212121;
            textSecondary = 0xFF757575;
            divider = 0xFFE0E0E0;
            snackbar = 0xFF323232;
            snackbarAction = 0xFFD6D2C5;
            ripple = 0x1F000000;
            iconBg = 0xFFE5E3DA;
            iconFg = 0xFF625E54;
            fab = 0xFF858177;
            fabIcon = 0xFFFFFFFF;
            chipBg = 0xFFEDEBE2;
            chipText = 0xFF5A5646;
            chipMissingBg = 0xFFF3E6E1;
            chipMissingText = 0xFF8A4B3A;
            chipOkBg = 0xFFE6EADF;
            chipOkText = 0xFF4C5940;
            switchThumbOff = 0xFFFAFAFA;
            switchTrackOff = 0xFFBDBDBD;
            switchTrackOn = 0x80858177;
            selectedBg = 0xFFEDEBE2;
            thumbBg = 0xFFEEEEEE;
        } else {
            toolbar = 0xFF514E46;
            toolbarText = 0xFFFFFFFF;
            primary = 0xFFB5B1A4;
            primaryDark = 0xFFB5B1A4;
            accent = 0xFFB5B1A4;
            background = 0xFF121212;
            card = 0xFF1E1E1E;
            textPrimary = 0xFFECEFF1;
            textSecondary = 0xFF9E9E9E;
            divider = 0xFF333333;
            snackbar = 0xFF424242;
            snackbarAction = 0xFFD6D2C5;
            ripple = 0x33FFFFFF;
            iconBg = 0xFF3A3833;
            iconFg = 0xFFC7C3B6;
            fab = 0xFFB5B1A4;
            fabIcon = 0xFF1B1A17;
            chipBg = 0xFF3B3934;
            chipText = 0xFFDAD6C9;
            chipMissingBg = 0xFF4B3531;
            chipMissingText = 0xFFE8B4A5;
            chipOkBg = 0xFF343C2F;
            chipOkText = 0xFFBBC8AB;
            switchThumbOff = 0xFFBDBDBD;
            switchTrackOff = 0xFF555555;
            switchTrackOn = 0x80B5B1A4;
            selectedBg = 0xFF3B3934;
            thumbBg = 0xFF2A2A2A;
        }
    }

    static boolean isNight(Context c) {
        try {
            int mode = c.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
            return mode == Configuration.UI_MODE_NIGHT_YES;
        } catch (Throwable t) {
            return false;
        }
    }

    static Theme of(Context c) {
        return hold(isNight(c));
    }

    /** Two cached instances so widget builders do not allocate a token set per view. */
    private static volatile Theme light;
    private static volatile Theme darkTheme;

    private static Theme hold(boolean dark) {
        if (dark) {
            if (darkTheme == null) {
                darkTheme = new Theme(true);
            }
            return darkTheme;
        }
        if (light == null) {
            light = new Theme(false);
        }
        return light;
    }
}
