package com.windowsgames.firefight;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.InputType;
import android.util.LruCache;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;

import java.io.File;

/**
 * Material Design 1.x widget factory. Every manager view is built in code (no XML layout is
 * added to the game APK): rounded cards with a 1dp elevation, a 56dp coloured toolbar, flat
 * accent buttons with ripple, round FAB, pill chips and the circular icon badge of list rows.
 */
final class Ui {

    private Ui() {
    }

    static int dp(Context c, float v) {
        return (int) (v * c.getResources().getDisplayMetrics().density + 0.5f);
    }

    static Theme theme(Context c) {
        return Theme.of(c);
    }

    static GradientDrawable rounded(int color, float radiusPx) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.RECTANGLE);
        g.setCornerRadius(radiusPx);
        g.setColor(color);
        return g;
    }

    static GradientDrawable oval(int color) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(color);
        return g;
    }

    static GradientDrawable outline(int color, int strokeColor, float radiusPx) {
        GradientDrawable g = rounded(color, radiusPx);
        g.setStroke(Math.max(1, Math.round(radiusPx / 4f)), strokeColor);
        return g;
    }

    static Drawable ripple(Context c, Drawable content) {
        try {
            return new RippleDrawable(ColorStateList.valueOf(theme(c).ripple), content, null);
        } catch (Throwable t) {
            return content;
        }
    }

    /** Ripple bounded to an oval of the view bounds (icon buttons). */
    static Drawable ovalRipple(Context c, int color) {
        GradientDrawable bg = oval(color);
        try {
            GradientDrawable mask = oval(0xFFFFFFFF);
            return new RippleDrawable(ColorStateList.valueOf(theme(c).ripple), bg, mask);
        } catch (Throwable t) {
            return bg;
        }
    }

    static LinearLayout column(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    static LinearLayout row(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    /** Rounded card surface with 1dp elevation and ripple feedback. */
    static LinearLayout card(Context c) {
        Theme th = theme(c);
        LinearLayout l = column(c);
        l.setBackground(ripple(c, rounded(th.card, dp(c, 2))));
        l.setElevation(dp(c, 1));
        l.setClickable(true);
        return l;
    }

    /** Card without click feedback (static content). */
    static LinearLayout panel(Context c) {
        Theme th = theme(c);
        LinearLayout l = column(c);
        l.setBackground(rounded(th.card, dp(c, 2)));
        l.setElevation(dp(c, 1));
        return l;
    }

    /** Layout params for a card in the scrolling column: 8dp side margin, 4dp vertical gap. */
    static LinearLayout.LayoutParams cardLp(Context c) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        int h = dp(c, 8);
        int v = dp(c, 3);
        lp.setMargins(h, v, h, v);
        return lp;
    }

    static LinearLayout.LayoutParams fill() {
        return new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
    }

    static LinearLayout.LayoutParams weight(float w) {
        return new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, w);
    }

    static void pad(View v, Context c, float l, float t, float r, float b) {
        v.setPadding(dp(c, l), dp(c, t), dp(c, r), dp(c, b));
    }

    static TextView text(Context c, String s, float sp, int color, boolean bold) {
        TextView v = new TextView(c);
        v.setText(s == null ? "" : s);
        v.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        v.setTextColor(color);
        if (bold) {
            v.setTypeface(Typeface.DEFAULT_BOLD);
        }
        v.setLineSpacing(dp(c, 2), 1f);
        return v;
    }

    static TextView title(Context c, String s) {
        return text(c, s, 20f, theme(c).textPrimary, true);
    }

    static TextView strong(Context c, String s) {
        return text(c, s, 16f, theme(c).textPrimary, true);
    }

    static TextView body(Context c, String s) {
        return text(c, s, 15f, theme(c).textPrimary, false);
    }

    static TextView subtitle(Context c, String s) {
        return text(c, s, 13f, theme(c).textSecondary, false);
    }

    static TextView small(Context c, String s) {
        return text(c, s, 12f, theme(c).textSecondary, false);
    }

    /** Upper-case using the selected UI language, not the raw system locale (Turkish i). */
    static String caps(String s) {
        return s == null ? "" : s.toUpperCase(L10n.activeLocale());
    }

    /** Small orange section label above grouped cards (Material 1.x subheader). */
    static TextView sectionHeader(Context c, String s) {
        TextView v = text(c, caps(s), 12f, theme(c).primaryDark, true);
        v.setLetterSpacing(0.06f);
        v.setPadding(dp(c, 16), dp(c, 14), dp(c, 16), dp(c, 4));
        return v;
    }

    /** Flat accent text button (48dp tall, uppercase, ripple). */
    static TextView flatButton(Context c, String label) {
        Theme th = theme(c);
        TextView b = text(c, caps(label), 14f, th.accent, true);
        b.setGravity(Gravity.CENTER);
        b.setMinHeight(dp(c, 48));
        b.setPadding(dp(c, 16), dp(c, 12), dp(c, 16), dp(c, 12));
        b.setClickable(true);
        b.setFocusable(true);
        b.setBackground(ripple(c, rounded(0x00000000, dp(c, 2))));
        return b;
    }

    /** Toolbar surface: 56dp tall, primary-dark fill, 4dp elevation. */
    static LinearLayout toolbar(Context c) {
        Theme th = theme(c);
        LinearLayout bar = row(c);
        bar.setBackgroundColor(th.toolbar);
        bar.setElevation(dp(c, 4));
        bar.setPadding(dp(c, 4), 0, dp(c, 4), 0);
        return bar;
    }

    /** 48dp round touch target holding a 24dp glyph, for the toolbar. */
    static ImageButton iconButton(Context c, String icon, int color, float iconDp, int bgColor) {
        ImageButton b = new ImageButton(c);
        b.setImageDrawable(MdIcons.icon(c, icon, color, iconDp));
        b.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        b.setBackground(ovalRipple(c, bgColor));
        return b;
    }

    /** Toolbar icon: 48dp touch target, transparent background with oval ripple. */
    static ImageButton barIcon(Context c, String icon, String desc) {
        ImageButton b = new ImageButton(c);
        b.setImageDrawable(MdIcons.icon(c, icon, theme(c).toolbarText, 24f));
        b.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        b.setBackground(ovalRipple(c, 0x00000000));
        b.setContentDescription(desc);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(c, 48), dp(c, 48));
        b.setLayoutParams(lp);
        return b;
    }

    /** Round FAB with a 24dp glyph. */
    static ImageButton fab(Context c, String icon) {
        Theme th = theme(c);
        ImageButton f = new ImageButton(c);
        f.setImageDrawable(MdIcons.icon(c, icon, th.fabIcon, 24f));
        f.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        f.setBackground(ripple(c, oval(th.fab)));
        f.setElevation(dp(c, 6));
        return f;
    }

    /** 40dp circular icon badge shown at the start of a list row. */
    static ImageView badge(Context c, String icon) {
        Theme th = theme(c);
        ImageView v = new ImageView(c);
        v.setImageDrawable(MdIcons.icon(c, icon, th.iconFg, 22f));
        v.setBackground(oval(th.iconBg));
        v.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        return v;
    }

    /** Pill chip: okay (teal), attention (orange) or missing (red). */
    static TextView chip(Context c, String text, int kind) {
        Theme th = theme(c);
        int bg;
        int fg;
        if (kind == 0) {
            bg = th.chipOkBg;
            fg = th.chipOkText;
        } else if (kind == 2) {
            bg = th.chipMissingBg;
            fg = th.chipMissingText;
        } else {
            bg = th.chipBg;
            fg = th.chipText;
        }
        TextView v = text(c, text, 11f, fg, true);
        v.setBackground(rounded(bg, dp(c, 9)));
        v.setPadding(dp(c, 8), dp(c, 3), dp(c, 8), dp(c, 3));
        v.setSingleLine(true);
        return v;
    }

    /** Material switch tinted with the theme accent. */
    static Switch switchFor(Context c, boolean checked) {
        Theme th = theme(c);
        Switch sw = new Switch(c);
        sw.setChecked(checked);
        ColorStateList thumb = new ColorStateList(
                new int[][]{new int[]{android.R.attr.state_checked}, new int[]{}},
                new int[]{th.accent, th.switchThumbOff});
        ColorStateList track = new ColorStateList(
                new int[][]{new int[]{android.R.attr.state_checked}, new int[]{}},
                new int[]{th.switchTrackOn, th.switchTrackOff});
        try {
            sw.setThumbTintList(thumb);
            sw.setTrackTintList(track);
        } catch (Throwable ignored) {
        }
        return sw;
    }

    static View divider(Context c) {
        View v = new View(c);
        v.setBackgroundColor(theme(c).divider);
        v.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Math.max(1, dp(c, 1))));
        return v;
    }

    static View spacer(Context c, float h) {
        View v = new View(c);
        v.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(c, h)));
        return v;
    }

    /** Holder of the Material search field: leading glyph, underline-less input, clear button. */
    static final class SearchBar {
        LinearLayout view;
        EditText input;
        ImageButton clear;
    }

    static SearchBar searchBar(Context c, String hint) {
        Theme th = theme(c);
        SearchBar sb = new SearchBar();
        LinearLayout box = row(c);
        box.setBackground(rounded(th.card, dp(c, 2)));
        box.setElevation(dp(c, 1));
        int h = dp(c, 6);
        box.setPadding(dp(c, 12), h, dp(c, 4), h);

        ImageView lead = new ImageView(c);
        lead.setImageDrawable(MdIcons.icon(c, MdIcons.SEARCH, th.textSecondary, 20f));
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(dp(c, 20), dp(c, 20));
        llp.rightMargin = dp(c, 8);
        box.addView(lead, llp);

        EditText e = new EditText(c);
        e.setSingleLine(true);
        e.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        e.setHint(hint == null ? "" : hint);
        e.setHintTextColor(th.textSecondary);
        e.setTextColor(th.textPrimary);
        e.setInputType(InputType.TYPE_CLASS_TEXT);
        e.setBackground(null);
        e.setPadding(0, dp(c, 8), 0, dp(c, 8));
        box.addView(e, weight(1));

        ImageButton clear = new ImageButton(c);
        clear.setImageDrawable(MdIcons.icon(c, MdIcons.CLOSE, th.textSecondary, 18f));
        clear.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        clear.setBackground(ovalRipple(c, 0x00000000));
        clear.setVisibility(View.GONE);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(dp(c, 40), dp(c, 40));
        box.addView(clear, clp);

        sb.view = box;
        sb.input = e;
        sb.clear = clear;
        return sb;
    }

    /** Square preview of an image file; an empty frame when the file cannot be decoded. */
    static ImageView thumb(Context c, File f, float sizeDp) {
        Theme th = theme(c);
        ImageView v = new ImageView(c);
        int px = dp(c, sizeDp);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(px, px);
        lp.rightMargin = dp(c, 10);
        v.setLayoutParams(lp);
        v.setScaleType(ImageView.ScaleType.CENTER_CROP);
        v.setBackground(rounded(th.thumbBg, dp(c, 2)));
        v.setClipToOutline(true);
        if (f != null) {
            Bitmap bm = cached(f, px);
            if (bm != null) {
                v.setImageBitmap(bm);
            }
        }
        return v;
    }

    /**
     * Decoded previews by path, file stamp and size. The map list is rebuilt on every keystroke
     * and tab switch; without this each row decoded its image again on the UI thread.
     */
    private static final int THUMB_CACHE_BYTES = 4 * 1024 * 1024;
    private static LruCache<String, Bitmap> thumbCache;

    private static LruCache<String, Bitmap> thumbs() {
        if (thumbCache == null) {
            thumbCache = new LruCache<String, Bitmap>(THUMB_CACHE_BYTES) {
                protected int sizeOf(String key, Bitmap value) {
                    return value == null ? 0 : value.getByteCount();
                }
            };
        }
        return thumbCache;
    }

    private static Bitmap cached(File f, int px) {
        String key = null;
        try {
            key = f.getAbsolutePath() + "|" + f.lastModified() + "|" + f.length() + "|" + px;
            Bitmap hit = thumbs().get(key);
            if (hit != null) {
                return hit;
            }
        } catch (Throwable t) {
            key = null;
        }
        Bitmap bm = decode(f, px);
        if (bm != null && key != null) {
            try {
                thumbs().put(key, bm);
            } catch (Throwable ignored) {
            }
        }
        return bm;
    }

    private static Bitmap decode(File f, int want) {
        try {
            BitmapFactory.Options probe = new BitmapFactory.Options();
            probe.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(f.getAbsolutePath(), probe);
            int sample = 1;
            int longest = Math.max(probe.outWidth, probe.outHeight);
            while (longest > 0 && longest / sample > want * 2) {
                sample *= 2;
            }
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = sample;
            return BitmapFactory.decodeFile(f.getAbsolutePath(), opts);
        } catch (Throwable t) {
            return null;
        }
    }

    /** Sets margins on an existing layout params object. */
    static void margins(View v, Context c, float l, float t, float r, float b) {
        ViewGroup.LayoutParams p = v.getLayoutParams();
        if (p instanceof ViewGroup.MarginLayoutParams) {
            ((ViewGroup.MarginLayoutParams) p).setMargins(dp(c, l), dp(c, t), dp(c, r), dp(c, b));
        }
    }
}
