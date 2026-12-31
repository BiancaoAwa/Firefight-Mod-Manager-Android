package com.windowsgames.firefight;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.LayerDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.StrictMode;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.MenuItem;
import android.view.MotionEvent;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Firefight Mod Manager 0.2.0 — Material Design 1.x (2015-2016 Android) shell.
 *
 * Single list order model: the order of the mod list and of the map list is the load order.
 * Enabled mods are stacked into Mod/ by ModImporter (a later mod overrides files of an earlier
 * one); the prerequisite closure, cycle check and dependent handling live in ModDeps /
 * ModImporter. The map code table is only a projection of the map list order.
 */
public class ModManagerActivity extends Activity {

    public static final String VERSION = "0.2.0";
    public static final String BUILD = "ffm-0.2.0";

    private static final String URL_SITE = "http://www.windowsgames.co.uk/ff.html";
    private static final String URL_AUTHOR = "https://github.com/BiancaoAwa";
    private static final String URL_REPO = "https://github.com/BiancaoAwa/Firefight-Mod-Manager-Android";
    private static final String URL_LICENSE = URL_REPO + "/blob/main/LICENSE";
    private static final String URL_BILI = "https://space.bilibili.com/1499437543";
    private static final String URL_AFDIAN = "https://afdian.com/a/bc_awa";
    private static final String URL_MAIL = "BC_awa@163.com";

    /** Text shown on the licence page; the standard MIT wording, kept verbatim. */
    private static final String MIT_TEXT =
            "MIT License\n\n"
            + "Copyright (c) 2026 BiancaoAwa\n\n"
            + "Permission is hereby granted, free of charge, to any person obtaining a copy\n"
            + "of this software and associated documentation files (the \"Software\"), to deal\n"
            + "in the Software without restriction, including without limitation the rights\n"
            + "to use, copy, modify, merge, publish, distribute, sublicense, and/or sell\n"
            + "copies of the Software, and to permit persons to whom the Software is\n"
            + "furnished to do so, subject to the following conditions:\n\n"
            + "The above copyright notice and this permission notice shall be included in all\n"
            + "copies or substantial portions of the Software.\n\n"
            + "THE SOFTWARE IS PROVIDED \"AS IS\", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR\n"
            + "IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,\n"
            + "FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE\n"
            + "AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER\n"
            + "LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,\n"
            + "OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE\n"
            + "SOFTWARE.";

    private static final int TAB_MODS = 0;
    private static final int TAB_MAPS = 1;
    private static final int TAB_ABOUT = 2;

    private static final int PAGE_MODS = 0;
    private static final int PAGE_MAPS = 1;
    private static final int PAGE_ABOUT = 2;
    private static final int PAGE_MOD_DETAIL = 3;
    private static final int PAGE_MOD_DOC = 4;
    private static final int PAGE_META = 5;
    private static final int PAGE_HELP = 6;
    private static final int PAGE_AUTHOR = 7;
    private static final int PAGE_LICENSE = 8;

    private static final int REQ_PICK_MOD = 0x61;
    private static final int REQ_PICK_MAP = 0x62;

    private static final String[] HELP_KEYS = {
        "mm_help_1", "mm_help_order", "mm_help_stack", "mm_help_req",
        "mm_help_map", "mm_help_5", "mm_help_6", "mm_help_7",
    };

    // ---- chrome
    private FrameLayout rootFrame;
    private LinearLayout toolbar;
    private TextView titleView;
    private ImageButton backBtn;
    private ImageButton langBtn;
    private ImageButton overflowBtn;
    private LinearLayout tabBar;
    private final TextView[] tabLabels = new TextView[3];
    private final View[] tabIndicators = new View[3];
    private ScrollView scroller;
    private LinearLayout listBox;
    private ImageButton fab;
    private FrameLayout snackHost;

    // ---- state
    private int page = PAGE_MODS;
    private String modQuery = "";
    private String mapQuery = "";
    private String detailKey = "";
    private String docRel = "";
    private String docTitle = "";
    private boolean dirty = false;
    private boolean resumed = false;

    private List<ModImporter.Slot> slots = new ArrayList<ModImporter.Slot>();
    private List<MapImporter.MapEntry> maps = new ArrayList<MapImporter.MapEntry>();
    private LinearLayout rowsBox;
    private final List<View> rowViews = new ArrayList<View>();
    private final List<String> rowKeys = new ArrayList<String>();
    private boolean updatingSwitch = false;

    // ---- drag state (rows are direct children of rowsBox)
    private boolean dragActive = false;
    private int dragFrom = -1;
    private int dragTo = -1;
    private float dragStartRaw = 0f;
    private int dragStride = 1;
    private View dragView;

    private int snackSeq = 0;
    /** Pending debounced search render (0.2.1: 150 ms after the last keystroke). */
    private Runnable pendingSearch;
    /** Last status-bar inset height; the root background paints that band toolbar-coloured. */
    private int insetTop = 0;

    private final Handler ui = new Handler(Looper.getMainLooper());

    // =====================================================================================
    // lifecycle
    // =====================================================================================

    protected void onCreate(Bundle savedInstanceState) {
        long t0 = System.currentTimeMillis();
        try {
            super.onCreate(savedInstanceState);
        } catch (Throwable t) {
        }
        try {
            StrictMode.setVmPolicy(new StrictMode.VmPolicy.Builder().build());
        } catch (Throwable t) {
        }
        try {
            L10n.init(this);
            LogStore.init(this);
            LogStore.event(this, "== manager " + VERSION + " open ==");
        } catch (Throwable t) {
        }
        try {
            setContentView(buildRoot());
            showPage(PAGE_MODS);
            applySystemBars();
        } catch (Throwable t) {
            // The manager runs before the game's .so is loaded: failing here must not strand the
            // player, so start the game directly instead.
            log("manager UI failed, starting the game directly: " + Takeover.describe(t));
            toast(String.valueOf(t));
            ModGateActivity.startGame(this, "manager-ui-failed");
            finish();
            return;
        }
        File dir = stateDir();
        Takeover.managerReady(dir);
        log("manager ready in " + (System.currentTimeMillis() - t0) + " ms; takeover committed (stateDir="
                + (dir == null ? "none" : dir.getAbsolutePath()) + ")");
        try {
            if (!Perms.has(this)) {
                Perms.request(this);
            }
        } catch (Throwable t) {
            log("permission request failed: " + Takeover.describe(t));
        }
    }

    protected void onResume() {
        try {
            super.onResume();
        } catch (Throwable t) {
        }
        Takeover.managerForeground(stateDir());
        log("manager resumed" + (resumed ? "" : " (first)"));
        if (!resumed) {
            resumed = true;
            return;
        }
        try {
            refreshCurrent();
        } catch (Throwable t) {
            log("refresh after resume failed: " + Takeover.describe(t));
        }
    }

    protected void onPause() {
        Takeover.managerBackground(stateDir());
        log("manager paused");
        try {
            super.onPause();
        } catch (Throwable t) {
        }
    }

    public void onBackPressed() {
        if (page == PAGE_MOD_DOC) {
            showPage(PAGE_MOD_DETAIL);
            return;
        }
        if (page == PAGE_MOD_DETAIL) {
            showPage(PAGE_MODS);
            return;
        }
        if (page >= PAGE_META) {
            showPage(PAGE_ABOUT);
            return;
        }
        if (page == PAGE_MAPS || page == PAGE_ABOUT) {
            showPage(PAGE_MODS);
            return;
        }
        askExit();
    }

    /** Rebuilds the list of the page on screen after returning from another activity. */
    private void refreshCurrent() {
        if (page == PAGE_MODS || page == PAGE_MOD_DETAIL || page == PAGE_MOD_DOC) {
            if (page == PAGE_MOD_DETAIL || page == PAGE_MOD_DOC) {
                showPage(page);
            } else {
                reloadMods();
            }
        } else if (page == PAGE_MAPS) {
            reloadMaps();
        } else {
            showPage(page);
        }
    }

    // =====================================================================================
    // root layout
    // =====================================================================================

    /**
     * Root background = toolbar colour in the status-bar band (insetTop px) and the window
     * background everywhere else. Works on Android 15+ where setStatusBarColor is ignored.
     */
    private void updateRootBackground() {
        if (rootFrame == null) {
            return;
        }
        try {
            Theme th = Ui.theme(this);
            if (insetTop <= 0) {
                rootFrame.setBackgroundColor(th.background);
                return;
            }
            LayerDrawable ld = new LayerDrawable(new Drawable[]{
                    new ColorDrawable(th.toolbar), new ColorDrawable(th.background)});
            ld.setLayerInset(1, 0, insetTop, 0, 0);
            rootFrame.setBackground(ld);
        } catch (Throwable t) {
            try {
                rootFrame.setBackgroundColor(Ui.theme(this).background);
            } catch (Throwable ignored) {
            }
        }
    }

    /**
     * Status bar = toolbar colour (orange, white icons), navigation bar = window background
     * (dark icons only on the light theme). Without this the transparent status bar showed the
     * light page background under white clock/battery icons (0.2.0 walkthrough issue).
     */
    private void applySystemBars() {
        try {
            Theme th = Ui.theme(this);
            Window w = getWindow();
            w.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
            w.clearFlags(WindowManager.LayoutParams.FLAG_TRANSLUCENT_STATUS
                    | WindowManager.LayoutParams.FLAG_TRANSLUCENT_NAVIGATION);
            w.setStatusBarColor(th.toolbar);
            w.setNavigationBarColor(th.background);
            View d = w.getDecorView();
            int flags = d.getSystemUiVisibility();
            flags &= ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            if (th.dark) {
                flags &= ~View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            } else {
                flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            }
            d.setSystemUiVisibility(flags);
            updateRootBackground();
        } catch (Throwable t) {
            log("system bars failed: " + Takeover.describe(t));
        }
    }

    private View buildRoot() {
        final Theme th = Ui.theme(this);
        FrameLayout frame = new FrameLayout(this);
        frame.setBackgroundColor(th.background);
        rootFrame = frame;
        frame.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
            public WindowInsets onApplyWindowInsets(View v, WindowInsets ins) {
                insetTop = ins.getSystemWindowInsetTop();
                v.setPadding(ins.getSystemWindowInsetLeft(), insetTop,
                        ins.getSystemWindowInsetRight(), ins.getSystemWindowInsetBottom());
                updateRootBackground();
                return ins;
            }
        });

        LinearLayout col = Ui.column(this);

        toolbar = Ui.toolbar(this);
        backBtn = Ui.barIcon(this, MdIcons.BACK, "back");
        backBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                onBackPressed();
            }
        });
        titleView = Ui.text(this, "", 20f, th.toolbarText, true);
        titleView.setSingleLine(true);
        titleView.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        tlp.leftMargin = Ui.dp(this, 12);
        langBtn = Ui.barIcon(this, MdIcons.LANGUAGE, t("mm_lang"));
        langBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                chooseLanguage();
            }
        });
        overflowBtn = Ui.barIcon(this, MdIcons.MORE, "menu");
        overflowBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                showToolbarMenu(v);
            }
        });
        toolbar.addView(backBtn);
        toolbar.addView(titleView, tlp);
        toolbar.addView(langBtn);
        toolbar.addView(overflowBtn);
        toolbar.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(this, 56)));
        col.addView(toolbar);

        tabBar = Ui.row(this);
        tabBar.setBackgroundColor(th.card);
        tabBar.setElevation(Ui.dp(this, 2));
        String[] tabNames = {t("mm_tab_mods"), t("mm_tab_maps"), t("mm_tab_about")};
        for (int i = 0; i < 3; i++) {
            final int which = i;
            LinearLayout cell = Ui.column(this);
            cell.setGravity(Gravity.CENTER);
            cell.setClickable(true);
            cell.setBackground(Ui.ripple(this, Ui.rounded(0x00000000, 0)));
            TextView label = Ui.text(this, Ui.caps(tabNames[i]), 13f, th.textSecondary, true);
            label.setLetterSpacing(0.04f);
            label.setSingleLine(true);
            label.setGravity(Gravity.CENTER);
            label.setPadding(Ui.dp(this, 2), 0, Ui.dp(this, 2), 0);
            cell.addView(label, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
            View ind = new View(this);
            ind.setBackgroundColor(th.primaryDark);
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(Ui.dp(this, 40), Ui.dp(this, 2));
            ilp.topMargin = Ui.dp(this, 6);
            cell.addView(ind, ilp);
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f);
            tabBar.addView(cell, clp);
            tabLabels[i] = label;
            tabIndicators[i] = ind;
            cell.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    selectTab(which);
                }
            });
        }
        tabBar.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(this, 48)));
        col.addView(tabBar);

        scroller = new ScrollView(this);
        scroller.setClipToPadding(false);
        scroller.setFillViewport(true);
        scroller.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 88));
        listBox = Ui.column(this);
        scroller.addView(listBox, new ScrollView.LayoutParams(
                ScrollView.LayoutParams.MATCH_PARENT, ScrollView.LayoutParams.WRAP_CONTENT));
        col.addView(scroller, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        frame.addView(col, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        fab = Ui.fab(this, MdIcons.ADD);
        FrameLayout.LayoutParams flp = new FrameLayout.LayoutParams(Ui.dp(this, 56), Ui.dp(this, 56),
                Gravity.BOTTOM | Gravity.END);
        flp.rightMargin = Ui.dp(this, 16);
        flp.bottomMargin = Ui.dp(this, 16);
        fab.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (page == PAGE_MODS) {
                    pick(REQ_PICK_MOD);
                } else if (page == PAGE_MAPS) {
                    pick(REQ_PICK_MAP);
                }
            }
        });
        frame.addView(fab, flp);

        snackHost = new FrameLayout(this);
        FrameLayout.LayoutParams slp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
        // sits above the FAB so the action label (Undo) is never covered
        slp.leftMargin = Ui.dp(this, 16);
        slp.rightMargin = Ui.dp(this, 16);
        slp.bottomMargin = Ui.dp(this, 88);
        frame.addView(snackHost, slp);
        return frame;
    }

    private void selectTab(int which) {
        if (which == TAB_MODS) {
            showPage(PAGE_MODS);
        } else if (which == TAB_MAPS) {
            showPage(PAGE_MAPS);
        } else {
            showPage(PAGE_ABOUT);
        }
    }

    private void setToolbarTitle(String s) {
        if (titleView != null) {
            titleView.setText(s == null ? "" : s);
        }
    }

    private void updateChrome() {
        Theme th = Ui.theme(this);
        boolean sub = page >= PAGE_MOD_DETAIL;
        backBtn.setVisibility(sub ? View.VISIBLE : View.GONE);
        langBtn.setVisibility(sub ? View.GONE : View.VISIBLE);
        overflowBtn.setVisibility(sub ? View.GONE : View.VISIBLE);
        tabBar.setVisibility(page <= PAGE_ABOUT ? View.VISIBLE : View.GONE);
        boolean showFab = page == PAGE_MODS || page == PAGE_MAPS;
        fab.setVisibility(showFab ? View.VISIBLE : View.GONE);
        int tab = page <= PAGE_ABOUT ? page : (page == PAGE_MOD_DETAIL || page == PAGE_MOD_DOC ? TAB_MODS : TAB_ABOUT);
        if (tabBar.getVisibility() == View.VISIBLE) {
            for (int i = 0; i < 3; i++) {
                boolean on = i == tab;
                tabLabels[i].setTextColor(on ? th.primaryDark : th.textSecondary);
                tabIndicators[i].setVisibility(on ? View.VISIBLE : View.INVISIBLE);
            }
        }
    }

    private void showPage(int p) {
        cancelDrag();
        removeSnack();
        page = p;
        listBox.removeAllViews();
        rowsBox = null;
        rowViews.clear();
        rowKeys.clear();
        updateChrome();
        if (p == PAGE_MODS) {
            showMods();
        } else if (p == PAGE_MAPS) {
            showMaps();
        } else if (p == PAGE_MOD_DETAIL || p == PAGE_MOD_DOC) {
            showModDetail();
        } else if (p == PAGE_META || p == PAGE_HELP || p == PAGE_AUTHOR || p == PAGE_LICENSE) {
            showAboutSub();
        } else {
            showAboutMain();
        }
        if (scroller != null) {
            scroller.scrollTo(0, 0);
        }
    }

    private void showToolbarMenu(View anchor) {
        PopupMenu pm = new PopupMenu(this, anchor);
        pm.getMenu().add(0, 0, 0, t("mm_start_game"));
        pm.getMenu().add(0, 1, 1, t("mm_tab_about"));
        pm.setOnMenuItemClickListener(new PopupMenu.OnMenuItemClickListener() {
            public boolean onMenuItemClick(MenuItem item) {
                if (item.getItemId() == 0) {
                    askExit();
                } else {
                    showPage(PAGE_ABOUT);
                }
                return true;
            }
        });
        pm.show();
    }

    private void showRowMenu(View anchor, String[] labels, boolean[] enabled, final RowAction action) {
        PopupMenu pm = new PopupMenu(this, anchor);
        for (int i = 0; i < labels.length; i++) {
            MenuItem mi = pm.getMenu().add(0, i, i, labels[i]);
            if (enabled != null && i < enabled.length) {
                mi.setEnabled(enabled[i]);
            }
        }
        pm.setOnMenuItemClickListener(new PopupMenu.OnMenuItemClickListener() {
            public boolean onMenuItemClick(MenuItem item) {
                action.run(item.getItemId());
                return true;
            }
        });
        pm.show();
    }

    private interface RowAction {
        void run(int which);
    }

    // =====================================================================================
    // mods page
    // =====================================================================================

    private void reloadMods() {
        if (page == PAGE_MODS) {
            showPage(PAGE_MODS);
        }
    }

    /** Debounces the search filter: re-renders the rows 150 ms after the last keystroke. */
    private void scheduleSearch(final boolean mapsPage) {
        if (pendingSearch != null) {
            ui.removeCallbacks(pendingSearch);
        }
        pendingSearch = new Runnable() {
            public void run() {
                if (isFinishing()) {
                    return;
                }
                if (mapsPage) {
                    if (page == PAGE_MAPS) {
                        renderMapRows();
                    }
                } else if (page == PAGE_MODS) {
                    renderModRows();
                }
            }
        };
        ui.postDelayed(pendingSearch, 150);
    }

    private void showMods() {
        setToolbarTitle(t("mm_title"));
        slots = ModImporter.listSlots(this);
        listBox.removeAllViews();
        Theme th = Ui.theme(this);

        int enabled = 0;
        long total = 0;
        for (int i = 0; i < slots.size(); i++) {
            if (slots.get(i).enabled) {
                enabled++;
            }
            total += slots.get(i).bytes;
        }

        LinearLayout head = Ui.column(this);
        head.setPadding(Ui.dp(this, 12), Ui.dp(this, 8), Ui.dp(this, 12), 0);

        LinearLayout stats = Ui.row(this);
        TextView s1 = Ui.text(this, t("mm_mods_count") + slots.size(), 12f, th.textSecondary, false);
        TextView s2 = Ui.text(this, "   " + tf("mm_mods_enabled", Integer.valueOf(enabled)), 12f, th.textSecondary, false);
        TextView s3 = Ui.text(this, "   " + t("mm_mods_total") + ModImporter.mb(total), 12f, th.textSecondary, false);
        stats.addView(s1);
        stats.addView(s2);
        stats.addView(s3);
        head.addView(stats);

        final Ui.SearchBar sb = Ui.searchBar(this, t("mm_search_hint"));
        LinearLayout.LayoutParams sblp = Ui.fill();
        sblp.topMargin = Ui.dp(this, 8);
        sb.input.setText(modQuery);
        sb.clear.setVisibility(modQuery.length() > 0 ? View.VISIBLE : View.GONE);
        sb.input.addTextChangedListener(new SimpleWatcher() {
            protected void changed(String s) {
                modQuery = s;
                sb.clear.setVisibility(s.length() > 0 ? View.VISIBLE : View.GONE);
                scheduleSearch(false);
            }
        });
        sb.clear.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                sb.input.setText("");
            }
        });
        head.addView(sb.view, sblp);

        TextView note = Ui.small(this, t("mm_mods_order_note"));
        LinearLayout.LayoutParams nlp = Ui.fill();
        nlp.topMargin = Ui.dp(this, 8);
        nlp.bottomMargin = Ui.dp(this, 4);
        head.addView(note, nlp);
        listBox.addView(head, Ui.fill());

        rowsBox = Ui.column(this);
        listBox.addView(rowsBox, Ui.fill());
        renderModRows();

        TextView open = Ui.flatButton(this, t("mm_btn_open_mods"));
        open.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                openFolder(ModImporter.disabledRoot(ModManagerActivity.this));
            }
        });
        LinearLayout.LayoutParams olp = Ui.fill();
        olp.topMargin = Ui.dp(this, 4);
        olp.bottomMargin = Ui.dp(this, 4);
        listBox.addView(open, olp);
    }

    /** Filtered slot indices for the mods page, in list order. */
    private List<Integer> matchedSlots() {
        List<Integer> out = new ArrayList<Integer>();
        String q = modQuery == null ? "" : modQuery.trim().toLowerCase(Locale.ROOT);
        for (int i = 0; i < slots.size(); i++) {
            ModImporter.Slot s = slots.get(i);
            if (q.length() == 0) {
                out.add(Integer.valueOf(i));
                continue;
            }
            if ((s.display(this) + " " + s.id + " " + (i + 1)).toLowerCase(Locale.ROOT).contains(q)) {
                out.add(Integer.valueOf(i));
            }
        }
        return out;
    }

    private void renderModRows() {
        if (rowsBox == null) {
            return;
        }
        cancelDrag();
        rowsBox.removeAllViews();
        rowViews.clear();
        rowKeys.clear();
        Theme th = Ui.theme(this);
        if (slots.isEmpty()) {
            rowsBox.addView(emptyState(MdIcons.EXTENSION, t("mm_no_mods")), Ui.fill());
            return;
        }
        List<Integer> shown = matchedSlots();
        if (shown.isEmpty()) {
            rowsBox.addView(emptyState(MdIcons.SEARCH, t("mm_no_result")), Ui.fill());
            return;
        }
        // Metadata and id->slot resolution once per render (used for subtitles and req chips).
        final List<ModImporter.ModEntry> metas = new ArrayList<ModImporter.ModEntry>();
        Map<String, ModImporter.Slot> byToken = new HashMap<String, ModImporter.Slot>();
        for (int i = 0; i < slots.size(); i++) {
            ModImporter.Slot s = slots.get(i);
            byToken.put(s.id, s);
            metas.add(ModImporter.readMeta(s.dir));
        }
        for (int i = 0; i < slots.size(); i++) {
            ModImporter.ModEntry me = metas.get(i);
            if (me.idAccepted && me.id != null && me.id.length() > 0 && !byToken.containsKey(me.id)) {
                byToken.put(me.id, slots.get(i));
            }
        }
        // 0.2.1: per-file override counts of the current overlay (reported by rebuildOverlayLocked).
        Map<String, int[]> ovCounts = overlayCountsByKey();
        boolean dragOk = modQuery == null || modQuery.length() == 0;
        for (int k = 0; k < shown.size(); k++) {
            final int idx = shown.get(k).intValue();
            final ModImporter.Slot s = slots.get(idx);
            View row = buildModRow(idx, s, metas.get(idx), byToken, dragOk, ovCounts.get(s.id));
            LinearLayout.LayoutParams lp = Ui.cardLp(this);
            rowsBox.addView(row, lp);
            rowViews.add(row);
            rowKeys.add(s.id);
        }
    }

    private View emptyState(String icon, String text) {
        Theme th = Ui.theme(this);
        LinearLayout box = Ui.column(this);
        box.setGravity(Gravity.CENTER);
        box.setPadding(0, Ui.dp(this, 48), 0, Ui.dp(this, 32));
        ImageView iv = new ImageView(this);
        iv.setImageDrawable(MdIcons.icon(this, icon, th.divider, 56f));
        box.addView(iv, new LinearLayout.LayoutParams(Ui.dp(this, 56), Ui.dp(this, 56)));
        TextView tv = Ui.text(this, text, 14f, th.textSecondary, false);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        tlp.topMargin = Ui.dp(this, 12);
        box.addView(tv, tlp);
        return box;
    }

    /** 0 enabled, 1 installed (disabled), 2 missing. */
    private int reqStatus(String token, Map<String, ModImporter.Slot> byToken) {
        ModImporter.Slot s = byToken.get(token);
        if (s == null) {
            return 2;
        }
        return s.enabled ? 0 : 1;
    }

    private String reqStatusText(int status) {
        if (status == 0) {
            return t("mm_req_status_enabled");
        }
        if (status == 1) {
            return t("mm_req_status_installed");
        }
        return t("mm_req_status_missing");
    }

    /** key -> {files of earlier mods it overrides, its files overridden by later mods}. */
    private Map<String, int[]> overlayCountsByKey() {
        Map<String, int[]> out = new HashMap<String, int[]>();
        List<String[]> list = ModImporter.overlayOverrides(ModImporter.disabledRoot(this));
        for (int i = 0; i < list.size(); i++) {
            String[] o = list.get(i);
            int[] win = out.get(o[1]);
            if (win == null) {
                win = new int[2];
                out.put(o[1], win);
            }
            win[0]++;
            int[] lose = out.get(o[0]);
            if (lose == null) {
                lose = new int[2];
                out.put(o[0], lose);
            }
            lose[1]++;
        }
        return out;
    }

    private View buildModRow(final int idx, final ModImporter.Slot s, ModImporter.ModEntry me,
            Map<String, ModImporter.Slot> byToken, boolean dragOk, int[] ov) {
        Theme th = Ui.theme(this);
        LinearLayout card = Ui.card(this);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setMinimumHeight(Ui.dp(this, 72));
        card.setPadding(Ui.dp(this, 2), Ui.dp(this, 10), Ui.dp(this, 2), Ui.dp(this, 10));
        card.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                openDetail(s.id);
            }
        });

        ImageView handle = new ImageView(this);
        handle.setImageDrawable(MdIcons.icon(this, MdIcons.DRAG, dragOk ? th.textSecondary : th.divider, 22f));
        handle.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        handle.setLayoutParams(new LinearLayout.LayoutParams(Ui.dp(this, 26), Ui.dp(this, 44)));
        if (dragOk) {
            attachDrag(handle, idx, false);
        }
        card.addView(handle);

        TextView num = Ui.text(this, "#" + (idx + 1), 12f, th.textSecondary, false);
        num.setGravity(Gravity.CENTER);
        card.addView(num, new LinearLayout.LayoutParams(Ui.dp(this, 24), LinearLayout.LayoutParams.WRAP_CONTENT));

        ImageView badge = Ui.badge(this, MdIcons.EXTENSION);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(Ui.dp(this, 40), Ui.dp(this, 40));
        blp.leftMargin = Ui.dp(this, 2);
        blp.rightMargin = Ui.dp(this, 10);
        card.addView(badge, blp);

        LinearLayout mid = Ui.column(this);
        TextView title = Ui.text(this, s.display(this), 16f, th.textPrimary, true);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        mid.addView(title, Ui.fill());

        StringBuilder sub = new StringBuilder();
        sub.append(s.enabled ? t("mm_state_enabled") : t("mm_state_disabled"));
        if (me.version != null && me.version.length() > 0) {
            sub.append("  \u00b7  ").append(ModImporter.cleanDisplay(me.version));
        }
        sub.append("  \u00b7  ").append(s.sizeText());
        sub.append("  \u00b7  ").append(ModImporter.cleanDisplay(s.id));
        TextView subTv = Ui.small(this, sub.toString());
        subTv.setSingleLine(true);
        subTv.setEllipsize(TextUtils.TruncateAt.END);
        mid.addView(subTv, Ui.fill());

        if (s.requires != null && !s.requires.isEmpty()) {
            LinearLayout chips = Ui.row(this);
            LinearLayout.LayoutParams chlp = Ui.fill();
            chlp.topMargin = Ui.dp(this, 4);
            for (int i = 0; i < s.requires.size(); i++) {
                String tok = s.requires.get(i);
                int st = reqStatus(tok, byToken);
                TextView ch = Ui.chip(this, ModImporter.cleanDisplay(tok) + " \u00b7 " + reqStatusText(st), st);
                LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                p.rightMargin = Ui.dp(this, 4);
                chips.addView(ch, p);
            }
            mid.addView(chips, chlp);
        }
        if (ov != null && (ov[0] > 0 || ov[1] > 0)) {
            LinearLayout ochips = Ui.row(this);
            LinearLayout.LayoutParams olp = Ui.fill();
            olp.topMargin = Ui.dp(this, 4);
            if (ov[0] > 0) {
                TextView ch = Ui.chip(this, tf("mm_overlay_overrides", Integer.valueOf(ov[0])), 1);
                LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                p.rightMargin = Ui.dp(this, 4);
                ochips.addView(ch, p);
            }
            if (ov[1] > 0) {
                TextView ch = Ui.chip(this, tf("mm_overlay_overridden", Integer.valueOf(ov[1])), 2);
                ochips.addView(ch, new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
            }
            mid.addView(ochips, olp);
        }
        card.addView(mid, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        final Switch sw = Ui.switchFor(this, s.enabled);
        sw.setOnCheckedChangeListener(new android.widget.CompoundButton.OnCheckedChangeListener() {
            public void onCheckedChanged(android.widget.CompoundButton b, boolean on) {
                if (updatingSwitch) {
                    return;
                }
                if (on != s.enabled) {
                    toggleMod(s, on);
                }
            }
        });
        card.addView(sw, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        ImageButton more = Ui.iconButton(this, MdIcons.MORE, th.textSecondary, 22f, 0);
        more.setLayoutParams(new LinearLayout.LayoutParams(Ui.dp(this, 40), Ui.dp(this, 40)));
        more.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                modRowMenu(v, idx, s);
            }
        });
        card.addView(more);
        return card;
    }

    private void modRowMenu(View anchor, final int idx, final ModImporter.Slot s) {
        String[] labels = {t("mm_menu_details"), t("mm_menu_move_up"), t("mm_menu_move_down"), t("mm_menu_delete")};
        boolean[] enabled = {true, idx > 0, idx < slots.size() - 1, true};
        showRowMenu(anchor, labels, enabled, new RowAction() {
            public void run(int which) {
                if (which == 0) {
                    openDetail(s.id);
                } else if (which == 1) {
                    moveMod(s.id, idx, idx - 1);
                } else if (which == 2) {
                    moveMod(s.id, idx, idx + 1);
                } else if (which == 3) {
                    askDeleteMod(s);
                }
            }
        });
    }

    private String slotName(String key) {
        for (int i = 0; i < slots.size(); i++) {
            if (slots.get(i).id.equals(key)) {
                return slots.get(i).display(this);
            }
        }
        return key == null ? "" : ModImporter.cleanDisplay(key);
    }

    private String joinNames(List<String> keys) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < keys.size(); i++) {
            if (i > 0) {
                sb.append(", ");
            }
            sb.append(slotName(keys.get(i)));
        }
        return sb.toString();
    }

    private String joinSlots(List<ModImporter.Slot> list) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < list.size(); i++) {
            if (i > 0) {
                sb.append(", ");
            }
            sb.append(list.get(i).display(this));
        }
        return sb.toString();
    }

    private void toggleMod(final ModImporter.Slot s, boolean on) {
        if (on) {
            final List<String> snapEn = new ArrayList<String>(ModImporter.enabledIds(this));
            final List<String> snapOrd = new ArrayList<String>(ModImporter.orderIds(this));
            final ModDeps.Enable r = ModImporter.enable(this, s.id);
            if (ModDeps.OK.equals(r.status)) {
                markDirty();
                reloadMods();
                if (!r.newlyEnabled.isEmpty()) {
                    final List<String> newly = new ArrayList<String>(r.newlyEnabled);
                    snack(tf("mm_enable_with_req", s.display(this), joinNames(newly)), t("mm_undo"), new Runnable() {
                        public void run() {
                            ModImporter.restoreState(ModManagerActivity.this, snapEn, snapOrd);
                            reloadMods();
                        }
                    }, 4500);
                } else {
                    snack(tf("mm_enable_snack", s.display(this)), null, null, 3000);
                }
            } else if (ModDeps.MISSING.equals(r.status)) {
                reloadMods();
                StringBuilder sb = new StringBuilder(t("mm_cannot_enable_missing"));
                for (int i = 0; i < r.missing.size(); i++) {
                    sb.append("\n  \u2022 ").append(r.missing.get(i));
                }
                alert(t("mm_cannot_enable_title"), sb.toString());
            } else {
                reloadMods();
                alert(t("mm_cannot_enable_title"), t("mm_cannot_enable_cycle") + "\n  " + r.cycle);
            }
            return;
        }
        List<ModImporter.Slot> dep = ModImporter.dependents(this, s.id);
        if (dep.isEmpty()) {
            boolean ok = ModImporter.disable(this, s.id);
            if (ok) {
                markDirty();
                reloadMods();
                snack(tf("mm_disable_one", s.display(this)), null, null, 3000);
            } else {
                reloadMods();
            }
            return;
        }
        final List<ModImporter.Slot> deps = dep;
        try {
            new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                    .setTitle(t("mm_disable_dep_title"))
                    .setMessage(tf("mm_disable_dep_msg", s.display(this), joinSlots(deps)))
                    .setPositiveButton(t("mm_btn_disable_all"), new DialogInterface.OnClickListener() {
                        public void onClick(DialogInterface d, int w) {
                            List<String> off = ModImporter.disableWithDependents(ModManagerActivity.this, s.id);
                            if (!off.isEmpty()) {
                                markDirty();
                            }
                            reloadMods();
                            snack(tf("mm_disable_many", Integer.valueOf(off.size())), null, null, 3000);
                        }
                    })
                    .setNegativeButton(t("mm_cancel"), new DialogInterface.OnClickListener() {
                        public void onClick(DialogInterface d, int w) {
                            reloadMods();
                        }
                    })
                    .show();
        } catch (Throwable t) {
            reloadMods();
        }
    }

    private void moveMod(final String key, int from, int to) {
        final List<String> snapEn = new ArrayList<String>(ModImporter.enabledIds(this));
        final List<String> snapOrd = new ArrayList<String>(ModImporter.orderIds(this));
        boolean ok = ModImporter.moveSlotTo(this, key, to);
        List<String[]> adj = new ArrayList<String[]>(ModImporter.lastAdjusted);
        if (!ok && adj.isEmpty()) {
            reloadMods();
            return;
        }
        markDirty();
        reloadMods();
        if (!adj.isEmpty()) {
            String[] a = adj.get(0);
            String msg = tf("mm_adjusted", slotName(a[0]), slotName(a[1]));
            snack(msg, t("mm_undo"), new Runnable() {
                public void run() {
                    ModImporter.restoreState(ModManagerActivity.this, snapEn, snapOrd);
                    reloadMods();
                }
            }, 4500);
        }
    }

    private void askDeleteMod(final ModImporter.Slot s) {
        final List<ModImporter.Slot> deps = s.enabled ? ModImporter.dependents(this, s.id)
                : new ArrayList<ModImporter.Slot>();
        if (deps.isEmpty()) {
            confirm(t("mm_del_title"), t("mm_del_mod") + "\n" + s.display(this) + "  (" + ModImporter.cleanDisplay(s.id) + ")", new Runnable() {
                public void run() {
                    boolean ok = ModImporter.deleteSlot(ModManagerActivity.this, s);
                    if (ok) {
                        markDirty();
                    }
                    reloadMods();
                    snack(ok ? t("mm_deleted") : t("mm_del_failed"), null, null, 3000);
                }
            });
            return;
        }
        try {
            new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                    .setTitle(t("mm_delete_dep_title"))
                    .setMessage(tf("mm_delete_dep_msg", s.display(this), joinSlots(deps)))
                    .setPositiveButton(t("mm_btn_delete_all"), new DialogInterface.OnClickListener() {
                        public void onClick(DialogInterface d, int w) {
                            List<String> keys = new ArrayList<String>();
                            keys.add(s.id);
                            for (int i = 0; i < deps.size(); i++) {
                                keys.add(deps.get(i).id);
                            }
                            boolean ok = ModImporter.deleteSlots(ModManagerActivity.this, keys);
                            if (ok) {
                                markDirty();
                            }
                            reloadMods();
                            snack(ok ? t("mm_deleted") : t("mm_del_failed"), null, null, 3000);
                        }
                    })
                    .setNegativeButton(t("mm_cancel"), null)
                    .show();
        } catch (Throwable t) {
            reloadMods();
        }
    }

    private void openDetail(String key) {
        detailKey = key == null ? "" : key;
        docRel = "";
        docTitle = "";
        showPage(PAGE_MOD_DETAIL);
    }

    // =====================================================================================
    // mod detail / doc pages
    // =====================================================================================

    private ModImporter.Slot slotByKey(String key) {
        List<ModImporter.Slot> all = ModImporter.listSlots(this);
        for (int i = 0; i < all.size(); i++) {
            if (all.get(i).id.equals(key)) {
                return all.get(i);
            }
        }
        return null;
    }

    private void showModDetail() {
        ModImporter.Slot s = slotByKey(detailKey);
        if (s == null) {
            showPage(PAGE_MODS);
            return;
        }
        File lib = s.dir;
        File pack = ModImporter.packDir(this, s.id);
        if (page == PAGE_MOD_DOC) {
            setToolbarTitle(docTitle);
            LinearLayout card = Ui.panel(this);
            card.setPadding(Ui.dp(this, 16), Ui.dp(this, 14), Ui.dp(this, 16), Ui.dp(this, 14));
            TextView body = Ui.body(this, ModPack.readDoc(pack, docRel));
            body.setTextIsSelectable(true);
            card.addView(body, Ui.fill());
            listBox.addView(card, Ui.cardLp(this));
            return;
        }
        setToolbarTitle(s.display(this));
        Theme th = Ui.theme(this);
        ModImporter.ModEntry e = lib == null ? new ModImporter.ModEntry() : ModImporter.readMeta(lib);

        LinearLayout head = Ui.panel(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(Ui.dp(this, 16), Ui.dp(this, 14), Ui.dp(this, 16), Ui.dp(this, 14));
        ImageView badge = Ui.badge(this, MdIcons.EXTENSION);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(Ui.dp(this, 48), Ui.dp(this, 48));
        blp.rightMargin = Ui.dp(this, 14);
        head.addView(badge, blp);
        LinearLayout hcol = Ui.column(this);
        hcol.addView(Ui.text(this, s.display(this), 19f, th.textPrimary, true), Ui.fill());
        hcol.addView(Ui.small(this, (s.enabled ? t("mm_state_enabled") : t("mm_state_disabled"))
                + "  \u00b7  " + s.sizeText() + "  \u00b7  " + ModImporter.cleanDisplay(s.id)), Ui.fill());
        head.addView(hcol, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        listBox.addView(head, Ui.cardLp(this));

        // 0.2.1: running game version vs the package game_version bounds (spec 6.3 SHOULD);
        // 0.2.2: only declared min/max are bounds, a package with neither never warns.
        String curGame = gameVersionName();
        String compat = ModPack.gameCompatibility(e.gameVersion, e.gameMin, e.gameMax, curGame);
        if (compat.length() > 0) {
            LinearLayout gv = Ui.panel(this);
            gv.setBackground(Ui.rounded(th.chipMissingBg, Ui.dp(this, 2)));
            String range = ModPack.gameCompatRange(e.gameMin, e.gameMax);
            String text = t("mm_gamever_title") + ": " + tf(ModPack.GAMEVER_LOW.equals(compat)
                    ? "mm_gamever_low" : "mm_gamever_high", curGame, range);
            TextView gvt = Ui.text(this, text, 13f, th.chipMissingText, true);
            gvt.setPadding(Ui.dp(this, 16), Ui.dp(this, 12), Ui.dp(this, 16), Ui.dp(this, 12));
            gv.addView(gvt, Ui.fill());
            listBox.addView(gv, Ui.cardLp(this));
        }

        if (s.requires != null && !s.requires.isEmpty()) {
            listBox.addView(Ui.sectionHeader(this, t("mm_detail_requires")), Ui.fill());
            List<ModImporter.Slot> all = ModImporter.listSlots(this);
            Map<String, ModImporter.Slot> byToken = new HashMap<String, ModImporter.Slot>();
            for (int i = 0; i < all.size(); i++) {
                ModImporter.Slot x = all.get(i);
                byToken.put(x.id, x);
                ModImporter.ModEntry xe = ModImporter.readMeta(x.dir);
                if (xe.idAccepted && xe.id.length() > 0 && !byToken.containsKey(xe.id)) {
                    byToken.put(xe.id, x);
                }
            }
            LinearLayout chipBox = Ui.panel(this);
            chipBox.setOrientation(LinearLayout.HORIZONTAL);
            chipBox.setPadding(Ui.dp(this, 12), Ui.dp(this, 10), Ui.dp(this, 12), Ui.dp(this, 10));
            for (int i = 0; i < s.requires.size(); i++) {
                String tok = s.requires.get(i);
                int st = reqStatus(tok, byToken);
                TextView ch = Ui.chip(this, ModImporter.cleanDisplay(tok) + " \u00b7 " + reqStatusText(st), st);
                LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                p.rightMargin = Ui.dp(this, 6);
                chipBox.addView(ch, p);
            }
            listBox.addView(chipBox, Ui.cardLp(this));
        }

        // 0.2.1: per-file overlay override report (only enabled mods are stacked into Mod/).
        if (s.enabled) {
            List<String[]> ovs = ModImporter.overlayOverrides(ModImporter.disabledRoot(this));
            List<String[]> mineOver = new ArrayList<String[]>();
            List<String[]> mineUnder = new ArrayList<String[]>();
            for (int i = 0; i < ovs.size(); i++) {
                String[] o = ovs.get(i);
                if (s.id.equals(o[1])) {
                    mineOver.add(o);
                }
                if (s.id.equals(o[0])) {
                    mineUnder.add(o);
                }
            }
            if (!mineOver.isEmpty() || !mineUnder.isEmpty()) {
                listBox.addView(Ui.sectionHeader(this, t("mm_overlay_title")), Ui.fill());
                LinearLayout oc = Ui.panel(this);
                oc.setPadding(Ui.dp(this, 16), Ui.dp(this, 12), Ui.dp(this, 16), Ui.dp(this, 12));
                addOverlayLines(oc, mineOver, true, th);
                addOverlayLines(oc, mineUnder, false, th);
                listBox.addView(oc, Ui.cardLp(this));
            } else {
                listBox.addView(Ui.sectionHeader(this, t("mm_overlay_title")), Ui.fill());
                LinearLayout oc = Ui.panel(this);
                oc.setPadding(Ui.dp(this, 16), Ui.dp(this, 12), Ui.dp(this, 16), Ui.dp(this, 12));
                oc.addView(Ui.small(this, t("mm_overlay_none")), Ui.fill());
                listBox.addView(oc, Ui.cardLp(this));
            }
        }

        LinearLayout info = Ui.panel(this);
        info.setPadding(Ui.dp(this, 16), Ui.dp(this, 6), Ui.dp(this, 16), Ui.dp(this, 10));
        boolean any = false;
        if (e.idAccepted) {
            any |= addKv(info, "id", e.id);
        }
        any |= addKv(info, "name", e.name);
        any |= addKv(info, "archive", e.archive);
        any |= addKv(info, "version_name", e.version);
        if (e.versionCode >= 0) {
            any |= addKv(info, "version_code", String.valueOf(e.versionCode));
        }
        any |= addKv(info, "spec_version", e.specVersion);
        any |= addKv(info, "game_version", e.gameVersion);
        any |= addKv(info, "game_version.min", e.gameMin);
        any |= addKv(info, "game_version.max", e.gameMax);
        any |= addKv(info, "game_version.dev", e.gameDev);
        any |= addKv(info, "authors", e.authors);
        any |= addKv(info, "license", e.license);
        any |= addKv(info, "description", e.description);
        if (e.requires != null && !e.requires.isEmpty()) {
            any |= addKv(info, "requires", join(s.requires, ", "));
        }
        any |= addKv(info, "bundle", e.bundle);
        any |= addKv(info, "bundle_member", e.bundleMember);
        ModPack.View pv = ModPack.view(pack);
        List<ModPack.Link> links = pv.links;
        for (int i = 0; i < links.size(); i++) {
            ModPack.Link l = links.get(i);
            String linkTitle = ModImporter.cleanDisplay(l.title);
            any |= addKv(info, "links", linkTitle.length() > 0 ? (linkTitle + "  " + l.url) : l.url);
        }
        any |= addKv(info, "type", e.type);
        any |= addKv(info, "source", e.source);
        any |= addKv(info, "installed", e.installedTime);
        if (e.files > 0) {
            any |= addKv(info, "files", String.valueOf(e.files));
        }
        any |= addKv(info, "path", pathOf(s.dir));
        if (any) {
            listBox.addView(info, Ui.cardLp(this));
        }

        List<String> warns = ModImporter.warningList(e.warnings);
        if (!warns.isEmpty()) {
            listBox.addView(Ui.sectionHeader(this, t("mm_warnings")), Ui.fill());
            LinearLayout wc = Ui.panel(this);
            wc.setPadding(Ui.dp(this, 16), Ui.dp(this, 10), Ui.dp(this, 16), Ui.dp(this, 10));
            for (int i = 0; i < warns.size(); i++) {
                String w = warns.get(i);
                LinearLayout line = Ui.row(this);
                ImageView wi = new ImageView(this);
                wi.setImageDrawable(MdIcons.icon(this, MdIcons.WARNING, th.iconFg, 18f));
                LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(Ui.dp(this, 18), Ui.dp(this, 18));
                wlp.rightMargin = Ui.dp(this, 10);
                line.addView(wi, wlp);
                line.addView(Ui.body(this, warnText(w)), Ui.weight(1));
                LinearLayout.LayoutParams llp = Ui.fill();
                llp.topMargin = Ui.dp(this, 6);
                llp.bottomMargin = Ui.dp(this, 6);
                wc.addView(line, llp);
            }
            listBox.addView(wc, Ui.cardLp(this));
        }

        List<ModPack.Doc> docs = pv.docs;
        if (!docs.isEmpty()) {
            listBox.addView(Ui.sectionHeader(this, "DOCS"), Ui.fill());
            for (int i = 0; i < docs.size(); i++) {
                final ModPack.Doc d = docs.get(i);
                final String docTitleSafe = ModImporter.cleanDisplay(d.title);
                LinearLayout row = Ui.card(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(Ui.dp(this, 16), Ui.dp(this, 12), Ui.dp(this, 16), Ui.dp(this, 12));
                ImageView di = new ImageView(this);
                di.setImageDrawable(MdIcons.icon(this, MdIcons.DESCRIPTION, th.textSecondary, 22f));
                LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(Ui.dp(this, 22), Ui.dp(this, 22));
                dlp.rightMargin = Ui.dp(this, 14);
                row.addView(di, dlp);
                LinearLayout dc = Ui.column(this);
                dc.addView(Ui.strong(this, docTitleSafe), Ui.fill());
                String sub = ModImporter.cleanDisplay(d.file);
                if (d.lang != null && d.lang.length() > 0) {
                    sub = ModImporter.cleanDisplay(d.lang) + "  \u00b7  " + sub;
                }
                dc.addView(Ui.small(this, sub), Ui.fill());
                row.addView(dc, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
                row.setOnClickListener(new View.OnClickListener() {
                    public void onClick(View v) {
                        docRel = d.file;
                        docTitle = docTitleSafe;
                        showPage(PAGE_MOD_DOC);
                    }
                });
                listBox.addView(row, Ui.cardLp(this));
            }
        }
    }

    /** Version name of the running game package (the manager runs inside it), or "". */
    private String gameVersionName() {
        try {
            String v = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
            return v == null ? "" : v.trim();
        } catch (Throwable t) {
            return "";
        }
    }

    /** Name of another library key for the overlay report; falls back to the key itself. */
    private String keyDisplay(String key) {
        try {
            File lib = ModImporter.disabledRoot(this);
            if (lib != null && key != null && ModImporter.isSafeKey(key)) {
                File d = new File(lib, key);
                if (d.isDirectory()) {
                    ModImporter.ModEntry me = ModImporter.readMeta(d);
                    String n = (me.name != null && me.name.length() > 0) ? me.name : me.id;
                    if (me.version != null && me.version.length() > 0) {
                        n = n + " (v" + ModImporter.cleanDisplay(me.version) + ")";
                    }
                    return ModImporter.cleanDisplay(n);
                }
            }
        } catch (Throwable ignored) {
        }
        return key == null ? "" : ModImporter.cleanDisplay(key);
    }

    private void addOverlayLines(LinearLayout card, List<String[]> rows, boolean overrides, Theme th) {
        if (rows.isEmpty()) {
            return;
        }
        card.addView(Ui.text(this, tf(overrides ? "mm_overlay_overrides" : "mm_overlay_overridden",
                Integer.valueOf(rows.size())), 13f, th.textPrimary, true), Ui.fill());
        int max = Math.min(rows.size(), 8);
        for (int i = 0; i < max; i++) {
            String[] o = rows.get(i);
            String other = overrides ? o[0] : o[1];
            String line = "  \u2022 " + ModImporter.cleanDisplay(o[2]) + "  "
                    + (overrides ? "\u2190 " + t("mm_overlay_from") : "\u2192 " + t("mm_overlay_by"))
                    + " " + keyDisplay(other);
            LinearLayout.LayoutParams lp = Ui.fill();
            lp.topMargin = Ui.dp(this, 4);
            card.addView(Ui.small(this, line), lp);
        }
        if (rows.size() > max) {
            card.addView(Ui.small(this, "  \u2026 +" + (rows.size() - max)), Ui.fill());
        }
        if (!overrides || !rows.isEmpty()) {
            View sp = new View(this);
            card.addView(sp, new LinearLayout.LayoutParams(1, Ui.dp(this, 6)));
        }
    }

    private boolean addKv(LinearLayout box, String label, String value) {
        value = ModImporter.cleanDisplay(value);
        if (value.length() == 0) {
            return false;
        }
        LinearLayout one = Ui.column(this);
        one.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 4));
        one.addView(Ui.small(this, label), Ui.fill());
        TextView v = Ui.body(this, value);
        v.setTextIsSelectable(true);
        one.addView(v, Ui.fill());
        box.addView(one, Ui.fill());
        return true;
    }

    private static String join(List<String> items, String sep) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < items.size(); i++) {
            if (i > 0) {
                sb.append(sep);
            }
            sb.append(items.get(i));
        }
        return sb.toString();
    }

    // =====================================================================================
    // maps page
    // =====================================================================================

    private void reloadMaps() {
        if (page == PAGE_MAPS) {
            showPage(PAGE_MAPS);
        }
    }

    private void showMaps() {
        setToolbarTitle(t("mm_tab_maps"));
        Theme th = Ui.theme(this);
        maps = new ArrayList<MapImporter.MapEntry>();
        List<MapImporter.MapEntry> all = MapImporter.listMaps(this);
        for (int i = 0; i < all.size(); i++) {
            if (all.get(i).present) {
                maps.add(all.get(i));
            }
        }
        int enabled = MapImporter.loadCount(this);
        listBox.removeAllViews();

        LinearLayout head = Ui.column(this);
        head.setPadding(Ui.dp(this, 12), Ui.dp(this, 8), Ui.dp(this, 12), 0);
        long total = 0;
        for (int i = 0; i < maps.size(); i++) {
            total += maps.get(i).bytes;
        }
        TextView stats = Ui.text(this, t("mm_maps_count") + maps.size()
                + "   " + tf("mm_maps_enabled", Integer.valueOf(enabled), Integer.valueOf(MapImporter.MAX_LOAD))
                + "   " + t("mm_maps_total") + MapImporter.human(total), 12f, th.textSecondary, false);
        head.addView(stats);

        final Ui.SearchBar sb = Ui.searchBar(this, t("mm_search_hint"));
        LinearLayout.LayoutParams sblp = Ui.fill();
        sblp.topMargin = Ui.dp(this, 8);
        sb.input.setText(mapQuery);
        sb.clear.setVisibility(mapQuery.length() > 0 ? View.VISIBLE : View.GONE);
        sb.input.addTextChangedListener(new SimpleWatcher() {
            protected void changed(String s) {
                mapQuery = s;
                sb.clear.setVisibility(s.length() > 0 ? View.VISIBLE : View.GONE);
                scheduleSearch(true);
            }
        });
        sb.clear.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                sb.input.setText("");
            }
        });
        head.addView(sb.view, sblp);

        TextView note = Ui.small(this, t("mm_map_single_note"));
        LinearLayout.LayoutParams nlp = Ui.fill();
        nlp.topMargin = Ui.dp(this, 8);
        nlp.bottomMargin = Ui.dp(this, 4);
        head.addView(note, nlp);
        listBox.addView(head, Ui.fill());

        rowsBox = Ui.column(this);
        listBox.addView(rowsBox, Ui.fill());
        renderMapRows();

        TextView open = Ui.flatButton(this, t("mm_btn_open_maps"));
        open.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                openFolder(MapImporter.mapsRoot(ModManagerActivity.this));
            }
        });
        LinearLayout.LayoutParams olp = Ui.fill();
        olp.topMargin = Ui.dp(this, 4);
        olp.bottomMargin = Ui.dp(this, 4);
        listBox.addView(open, olp);
    }

    private List<Integer> matchedMaps() {
        List<Integer> out = new ArrayList<Integer>();
        String q = mapQuery == null ? "" : mapQuery.trim().toLowerCase(Locale.ROOT);
        for (int i = 0; i < maps.size(); i++) {
            MapImporter.MapEntry e = maps.get(i);
            if (q.length() == 0) {
                out.add(Integer.valueOf(i));
                continue;
            }
            String hay = (e.display(this) + " " + e.code + " " + (i + 1)).toLowerCase(Locale.ROOT);
            if (hay.contains(q)) {
                out.add(Integer.valueOf(i));
            }
        }
        return out;
    }

    private void renderMapRows() {
        if (rowsBox == null) {
            return;
        }
        cancelDrag();
        rowsBox.removeAllViews();
        rowViews.clear();
        rowKeys.clear();
        if (maps.isEmpty()) {
            rowsBox.addView(emptyState(MdIcons.MAP, t("mm_no_maps")), Ui.fill());
            return;
        }
        List<Integer> shown = matchedMaps();
        if (shown.isEmpty()) {
            rowsBox.addView(emptyState(MdIcons.SEARCH, t("mm_no_result")), Ui.fill());
            return;
        }
        Map<String, Integer> loadPos = new HashMap<String, Integer>();
        List<String> listed = MapImporter.listedPresent(this);
        for (int i = 0; i < listed.size(); i++) {
            loadPos.put(listed.get(i), Integer.valueOf(i + 1));
        }
        boolean dragOk = mapQuery == null || mapQuery.length() == 0;
        for (int k = 0; k < shown.size(); k++) {
            int idx = shown.get(k).intValue();
            MapImporter.MapEntry e = maps.get(idx);
            Integer lp = e.listed ? loadPos.get(e.code.toUpperCase(Locale.US)) : null;
            View row = buildMapRow(idx, e, lp == null ? -1 : lp.intValue(), dragOk);
            rowsBox.addView(row, Ui.cardLp(this));
            rowViews.add(row);
            rowKeys.add(e.code);
        }
    }

    private View buildMapRow(final int idx, final MapImporter.MapEntry e, int loadNo, boolean dragOk) {
        Theme th = Ui.theme(this);
        LinearLayout card = Ui.card(this);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setMinimumHeight(Ui.dp(this, 76));
        card.setPadding(Ui.dp(this, 2), Ui.dp(this, 8), Ui.dp(this, 2), Ui.dp(this, 8));
        card.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                mapDetails(e);
            }
        });

        ImageView handle = new ImageView(this);
        handle.setImageDrawable(MdIcons.icon(this, MdIcons.DRAG, dragOk ? th.textSecondary : th.divider, 22f));
        handle.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        handle.setLayoutParams(new LinearLayout.LayoutParams(Ui.dp(this, 26), Ui.dp(this, 44)));
        if (dragOk) {
            attachDrag(handle, idx, true);
        }
        card.addView(handle);

        TextView num = Ui.text(this, "#" + (idx + 1), 12f, th.textSecondary, false);
        num.setGravity(Gravity.CENTER);
        card.addView(num, new LinearLayout.LayoutParams(Ui.dp(this, 22), LinearLayout.LayoutParams.WRAP_CONTENT));

        ImageView thumb = Ui.thumb(this, MapImporter.mapImage(e.dir, e.code), 56f);
        card.addView(thumb);

        LinearLayout mid = Ui.column(this);
        TextView title = Ui.text(this, e.display(this), 16f, th.textPrimary, true);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        mid.addView(title, Ui.fill());
        StringBuilder sub = new StringBuilder();
        sub.append(ModImporter.cleanDisplay(e.code)).append("  \u00b7  ").append(e.sizeText());
        sub.append("  \u00b7  ").append(e.listed ? t("mm_state_enabled") : t("mm_state_disabled"));
        if (e.listed && loadNo > 0) {
            sub.append("  \u00b7  ").append(t("mm_load_no")).append(" ").append(loadNo);
        }
        TextView subTv = Ui.small(this, sub.toString());
        subTv.setSingleLine(true);
        subTv.setEllipsize(TextUtils.TruncateAt.END);
        mid.addView(subTv, Ui.fill());
        card.addView(mid, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        final Switch sw = Ui.switchFor(this, e.listed);
        sw.setOnCheckedChangeListener(new android.widget.CompoundButton.OnCheckedChangeListener() {
            public void onCheckedChanged(android.widget.CompoundButton b, boolean on) {
                if (updatingSwitch) {
                    return;
                }
                if (on != e.listed) {
                    toggleMap(e, on);
                }
            }
        });
        card.addView(sw, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        ImageButton more = Ui.iconButton(this, MdIcons.MORE, th.textSecondary, 22f, 0);
        more.setLayoutParams(new LinearLayout.LayoutParams(Ui.dp(this, 40), Ui.dp(this, 40)));
        more.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                mapRowMenu(v, idx, e);
            }
        });
        card.addView(more);
        return card;
    }

    private void mapRowMenu(View anchor, final int idx, final MapImporter.MapEntry e) {
        String[] labels = {t("mm_map_details"), t("mm_map_copy"), t("mm_menu_move_up"),
                t("mm_menu_move_down"), t("mm_menu_delete")};
        boolean[] enabled = {true, true, idx > 0, idx < maps.size() - 1, true};
        showRowMenu(anchor, labels, enabled, new RowAction() {
            public void run(int which) {
                if (which == 0) {
                    mapDetails(e);
                } else if (which == 1) {
                    copy("map", pathOf(e.dir));
                    snack(t("mm_copied"), null, null, 2000);
                } else if (which == 2) {
                    moveMapTo(e.code, idx - 1);
                } else if (which == 3) {
                    moveMapTo(e.code, idx + 1);
                } else if (which == 4) {
                    askDeleteMap(e);
                }
            }
        });
    }

    private void toggleMap(final MapImporter.MapEntry e, boolean on) {
        if (on) {
            if (MapImporter.loadCount(this) >= MapImporter.MAX_LOAD) {
                toast(t("mm_map_limit"));
                reloadMaps();
                return;
            }
            boolean ok = MapImporter.setEnabled(this, e.code, true);
            if (ok) {
                markDirty();
                reloadMaps();
                snack(tf("mm_map_enabled_snack", e.display(this)), null, null, 3000);
            } else {
                toast(t("mm_op_failed"));
                reloadMaps();
            }
        } else {
            boolean ok = MapImporter.setEnabled(this, e.code, false);
            if (ok) {
                markDirty();
                reloadMaps();
                snack(tf("mm_map_disabled_snack", e.display(this)), null, null, 3000);
            } else {
                reloadMaps();
            }
        }
    }

    private void moveMapTo(String code, int to) {
        boolean ok = MapImporter.moveMapTo(this, code, to);
        if (ok) {
            markDirty();
        }
        reloadMaps();
    }

    private void askDeleteMap(final MapImporter.MapEntry e) {
        confirm(t("mm_del_title"), t("mm_del_map") + "\n" + e.display(this) + "  ("
                + ModImporter.cleanDisplay(e.code) + ")", new Runnable() {
            public void run() {
                boolean ok = "ok".equals(MapImporter.remove(ModManagerActivity.this, e.code));
                if (ok) {
                    markDirty();
                }
                reloadMaps();
                snack(ok ? t("mm_deleted") : t("mm_del_failed"), null, null, 3000);
            }
        });
    }

    private void mapDetails(final MapImporter.MapEntry e) {
        try {
            new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                    .setTitle(e.display(this))
                    .setMessage(MapImporter.describe(this, e))
                    .setPositiveButton(t("mm_ok"), null)
                    .setNeutralButton(t("mm_map_copy"), new DialogInterface.OnClickListener() {
                        public void onClick(DialogInterface d, int w) {
                            copy("map", pathOf(e.dir));
                            snack(t("mm_copied"), null, null, 2000);
                        }
                    })
                    .show();
        } catch (Throwable t) {
            toast(String.valueOf(t));
        }
    }

    // =====================================================================================
    // drag reorder (rows are direct children of rowsBox)
    // =====================================================================================

    private void attachDrag(final View handle, final int index, final boolean isMap) {
        handle.setOnTouchListener(new View.OnTouchListener() {
            public boolean onTouch(View v, MotionEvent ev) {
                int act = ev.getActionMasked();
                if (act == MotionEvent.ACTION_DOWN) {
                    beginDrag(index, ev.getRawY());
                    return true;
                }
                if (act == MotionEvent.ACTION_MOVE) {
                    dragMove(ev.getRawY());
                    return true;
                }
                if (act == MotionEvent.ACTION_UP) {
                    endDrag(index, isMap);
                    return true;
                }
                if (act == MotionEvent.ACTION_CANCEL) {
                    abortDrag();
                    return true;
                }
                return false;
            }
        });
    }

    private void beginDrag(int index, float rawY) {
        if (rowsBox == null || index < 0 || index >= rowsBox.getChildCount()) {
            return;
        }
        dragActive = true;
        dragFrom = index;
        dragTo = index;
        dragStartRaw = rawY;
        dragView = rowsBox.getChildAt(index);
        dragStride = Math.max(1, dragView.getHeight() + Ui.dp(this, 6));
        dragView.setElevation(Ui.dp(this, 8));
        dragView.setAlpha(0.92f);
    }

    private void dragMove(float rawY) {
        if (!dragActive || dragView == null || rowsBox == null) {
            return;
        }
        float dy = rawY - dragStartRaw;
        dragView.setTranslationY(dy);
        int n = rowsBox.getChildCount();
        int target = dragFrom + Math.round(dy / dragStride);
        if (target < 0) {
            target = 0;
        }
        if (target > n - 1) {
            target = n - 1;
        }
        if (target != dragTo) {
            dragTo = target;
            for (int i = 0; i < n; i++) {
                View c = rowsBox.getChildAt(i);
                if (c == dragView) {
                    continue;
                }
                float ty = 0f;
                if (dragFrom < dragTo && i > dragFrom && i <= dragTo) {
                    ty = -dragStride;
                } else if (dragFrom > dragTo && i >= dragTo && i < dragFrom) {
                    ty = dragStride;
                }
                c.setTranslationY(ty);
            }
        }
    }

    private void resetRowVisuals() {
        if (rowsBox == null) {
            return;
        }
        for (int i = 0; i < rowsBox.getChildCount(); i++) {
            View c = rowsBox.getChildAt(i);
            c.setTranslationY(0f);
            c.setAlpha(1f);
            c.setElevation(Ui.dp(this, 1));
        }
    }

    private void endDrag(int index, boolean isMap) {
        if (!dragActive) {
            return;
        }
        dragActive = false;
        int from = dragFrom;
        int to = dragTo;
        View moved = dragView;
        dragView = null;
        dragFrom = -1;
        dragTo = -1;
        resetRowVisuals();
        if (moved == null || from == to || from < 0 || from >= rowKeys.size()) {
            return;
        }
        String key = rowKeys.get(from);
        if (key == null || key.length() == 0) {
            return;
        }
        if (isMap) {
            moveMapTo(key, to);
        } else {
            moveMod(key, from, to);
        }
    }

    /** Cancels an in-flight drag without reordering and restores the row visuals. */
    private void abortDrag() {
        dragActive = false;
        dragView = null;
        dragFrom = -1;
        dragTo = -1;
        resetRowVisuals();
    }

    private void cancelDrag() {
        dragActive = false;
        dragView = null;
        dragFrom = -1;
        dragTo = -1;
        resetRowVisuals();
    }

    // =====================================================================================
    // about pages
    // =====================================================================================

    private View aboutRow(String icon, String title, String sub, Runnable onClick) {
        Theme th = Ui.theme(this);
        LinearLayout card = Ui.card(this);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(Ui.dp(this, 16), Ui.dp(this, 14), Ui.dp(this, 16), Ui.dp(this, 14));
        ImageView ic = new ImageView(this);
        ic.setImageDrawable(MdIcons.icon(this, icon, th.iconFg, 24f));
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(Ui.dp(this, 24), Ui.dp(this, 24));
        ilp.rightMargin = Ui.dp(this, 18);
        card.addView(ic, ilp);
        LinearLayout col = Ui.column(this);
        col.addView(Ui.strong(this, title), Ui.fill());
        if (sub != null && sub.length() > 0) {
            TextView sv = Ui.small(this, sub);
            sv.setSingleLine(true);
            sv.setEllipsize(TextUtils.TruncateAt.MIDDLE);
            col.addView(sv, Ui.fill());
        }
        card.addView(col, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        ImageView chev = new ImageView(this);
        chev.setImageDrawable(MdIcons.icon(this, MdIcons.CHEVRON, th.textSecondary, 20f));
        card.addView(chev, new LinearLayout.LayoutParams(Ui.dp(this, 20), Ui.dp(this, 20)));
        if (onClick != null) {
            card.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    onClick.run();
                }
            });
        } else {
            card.setClickable(false);
        }
        return card;
    }

    private void showAboutMain() {
        setToolbarTitle(t("mm_tab_about"));
        listBox.addView(aboutRow(MdIcons.HELP, t("mm_about_help"), t("mm_help_1"), new Runnable() {
            public void run() {
                showPage(PAGE_HELP);
            }
        }), Ui.cardLp(this));
        listBox.addView(aboutRow(MdIcons.INFO, t("mm_about_meta"), VERSION + " / " + BUILD, new Runnable() {
            public void run() {
                showPage(PAGE_META);
            }
        }), Ui.cardLp(this));
        listBox.addView(aboutRow(MdIcons.PUBLIC, t("mm_about_site"), URL_SITE, new Runnable() {
            public void run() {
                openUrl(URL_SITE);
            }
        }), Ui.cardLp(this));
        listBox.addView(aboutRow(MdIcons.CODE, t("mm_about_repo"), URL_REPO, new Runnable() {
            public void run() {
                openUrl(URL_REPO);
            }
        }), Ui.cardLp(this));
        listBox.addView(aboutRow(MdIcons.PERSON, t("mm_about_author_page"), URL_AUTHOR, new Runnable() {
            public void run() {
                showPage(PAGE_AUTHOR);
            }
        }), Ui.cardLp(this));
        listBox.addView(aboutRow(MdIcons.DESCRIPTION, t("mm_about_license"), "MIT", new Runnable() {
            public void run() {
                showPage(PAGE_LICENSE);
            }
        }), Ui.cardLp(this));
    }

    private void showAboutSub() {
        Theme th = Ui.theme(this);
        if (page == PAGE_META) {
            setToolbarTitle(t("mm_meta_title"));
            LinearLayout info = Ui.panel(this);
            info.setPadding(Ui.dp(this, 16), Ui.dp(this, 6), Ui.dp(this, 16), Ui.dp(this, 10));
            addKv(info, t("mm_meta_version"), VERSION);
            addKv(info, t("mm_meta_build"), BUILD);
            addKv(info, t("mm_meta_pkg"), getPackageName());
            addKv(info, t("mm_meta_moddir"), pathOf(ModImporter.disabledRoot(this)));
            addKv(info, t("mm_meta_mapdir"), pathOf(MapImporter.mapsRoot(this)));
            addKv(info, t("mm_meta_logdir"), safeLogPath());
            addKv(info, t("mm_meta_lang"), L10n.tag() == null || L10n.tag().length() == 0
                    ? t("mm_meta_lang_follow") : L10n.tag());
            listBox.addView(info, Ui.cardLp(this));
            listBox.addView(Ui.small(this, t("mm_lang_hint")), padded());

            TextView cp = Ui.flatButton(this, t("mm_meta_copy"));
            cp.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    copy("firefight", diag());
                    snack(t("mm_copied"), null, null, 2000);
                }
            });
            listBox.addView(cp, Ui.fill());
            if (!Perms.has(this)) {
                TextView perm = Ui.flatButton(this, t("mm_root_unavailable"));
                perm.setOnClickListener(new View.OnClickListener() {
                    public void onClick(View v) {
                        Perms.request(ModManagerActivity.this);
                    }
                });
                listBox.addView(perm, Ui.fill());
            }
            listBox.addView(Ui.sectionHeader(this, t("mm_meta_diag")), Ui.fill());
            LinearLayout dbox = Ui.panel(this);
            dbox.setPadding(Ui.dp(this, 16), Ui.dp(this, 12), Ui.dp(this, 16), Ui.dp(this, 12));
            TextView d = Ui.small(this, diag());
            d.setTextIsSelectable(true);
            dbox.addView(d, Ui.fill());
            listBox.addView(dbox, Ui.cardLp(this));
            return;
        }
        if (page == PAGE_HELP) {
            setToolbarTitle(t("mm_about_help"));
            for (int i = 0; i < HELP_KEYS.length; i++) {
                LinearLayout card = Ui.panel(this);
                card.setOrientation(LinearLayout.HORIZONTAL);
                card.setPadding(Ui.dp(this, 14), Ui.dp(this, 12), Ui.dp(this, 16), Ui.dp(this, 12));
                TextView n = Ui.text(this, String.valueOf(i + 1), 14f, th.accent, true);
                LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(Ui.dp(this, 26), LinearLayout.LayoutParams.WRAP_CONTENT);
                nlp.rightMargin = Ui.dp(this, 6);
                card.addView(n, nlp);
                card.addView(Ui.body(this, t(HELP_KEYS[i])), new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
                listBox.addView(card, Ui.cardLp(this));
            }
            return;
        }
        if (page == PAGE_AUTHOR) {
            setToolbarTitle(t("mm_about_author_page"));
            listBox.addView(aboutRow(MdIcons.CODE, t("mm_about_author"), URL_AUTHOR, new Runnable() {
                public void run() {
                    openUrl(URL_AUTHOR);
                }
            }), Ui.cardLp(this));
            listBox.addView(aboutRow(MdIcons.PUBLIC, t("mm_about_bili"), URL_BILI, new Runnable() {
                public void run() {
                    openUrl(URL_BILI);
                }
            }), Ui.cardLp(this));
            listBox.addView(aboutRow(MdIcons.LINK, t("mm_about_afdian"), URL_AFDIAN, new Runnable() {
                public void run() {
                    openUrl(URL_AFDIAN);
                }
            }), Ui.cardLp(this));
            listBox.addView(Ui.small(this, t("mm_author_note")), padded());
            listBox.addView(aboutRow(MdIcons.PERSON, t("mm_about_mail"), URL_MAIL, new Runnable() {
                public void run() {
                    openUrl("mailto:" + URL_MAIL);
                }
            }), Ui.cardLp(this));
            return;
        }
        setToolbarTitle(t("mm_about_license"));
        LinearLayout card = Ui.panel(this);
        card.setPadding(Ui.dp(this, 16), Ui.dp(this, 14), Ui.dp(this, 16), Ui.dp(this, 14));
        TextView body = Ui.small(this, MIT_TEXT);
        body.setTextIsSelectable(true);
        card.addView(body, Ui.fill());
        listBox.addView(card, Ui.cardLp(this));
        listBox.addView(aboutRow(MdIcons.LINK, URL_LICENSE, "MIT", new Runnable() {
            public void run() {
                openUrl(URL_LICENSE);
            }
        }), Ui.cardLp(this));
    }

    private LinearLayout.LayoutParams padded() {
        LinearLayout.LayoutParams lp = Ui.fill();
        lp.setMargins(Ui.dp(this, 16), Ui.dp(this, 10), Ui.dp(this, 16), Ui.dp(this, 6));
        return lp;
    }

    // =====================================================================================
    // language / import / pickers
    // =====================================================================================

    private void chooseLanguage() {
        final String[] tags = L10n.TAGS;
        final String[] labels = L10n.LABELS;
        if (tags == null || labels == null) {
            return;
        }
        int cur = 0;
        String now = L10n.tag();
        for (int i = 0; i < tags.length; i++) {
            if (tags[i].equals(now)) {
                cur = i;
                break;
            }
        }
        String[] shown = new String[labels.length];
        for (int i = 0; i < labels.length; i++) {
            shown[i] = labels[i];
        }
        try {
            new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                    .setTitle(t("mm_meta_lang"))
                    .setSingleChoiceItems(shown, cur, new DialogInterface.OnClickListener() {
                        public void onClick(DialogInterface d, int which) {
                            L10n.set(ModManagerActivity.this, tags[which]);
                            try {
                                d.dismiss();
                            } catch (Throwable t) {
                            }
                            rebuildUi();
                        }
                    })
                    .setNegativeButton(t("mm_cancel"), null)
                    .show();
        } catch (Throwable t) {
            toast(String.valueOf(t));
        }
    }

    /** Rebuilds the whole screen after a language change and stays on the same tab. */
    private void rebuildUi() {
        int keep = page;
        int target;
        if (keep <= PAGE_ABOUT) {
            target = keep;
        } else if (keep == PAGE_MOD_DETAIL || keep == PAGE_MOD_DOC) {
            target = PAGE_MODS;
        } else {
            target = PAGE_ABOUT;
        }
        removeSnack();
        try {
            setContentView(buildRoot());
            showPage(target);
            applySystemBars();
        } catch (Throwable t) {
            log("rebuild UI failed: " + Takeover.describe(t));
        }
    }

    private void pick(int req) {
        // 0.2.1: mod imports may pick several archives at once; maps stay single-file.
        boolean multi = req == REQ_PICK_MOD;
        try {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("*/*");
            if (multi) {
                i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
            }
            startActivityForResult(i, req);
            return;
        } catch (Throwable t) {
        }
        try {
            Intent i = new Intent(Intent.ACTION_GET_CONTENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("*/*");
            if (multi) {
                i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
            }
            startActivityForResult(i, req);
        } catch (Throwable t) {
            toast(t("mm_import_fail"));
        }
    }

    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        try {
            super.onActivityResult(requestCode, resultCode, data);
        } catch (Throwable t) {
        }
        if (requestCode != REQ_PICK_MOD && requestCode != REQ_PICK_MAP) {
            return;
        }
        final boolean isMap = requestCode == REQ_PICK_MAP;
        List<Uri> pickList = new ArrayList<Uri>();
        if (resultCode == RESULT_OK && data != null) {
            if (!isMap) {
                try {
                    ClipData cd = data.getClipData();
                    if (cd != null) {
                        for (int i = 0; i < cd.getItemCount() && pickList.size() < 20; i++) {
                            Uri u = cd.getItemAt(i).getUri();
                            if (u != null) {
                                pickList.add(u);
                            }
                        }
                    }
                } catch (Throwable ignored) {
                }
            }
            if (pickList.isEmpty() && data.getData() != null) {
                pickList.add(data.getData());
            }
        }
        if (pickList.isEmpty()) {
            snack(t("mm_import_cancel"), null, null, 2500);
            return;
        }
        if (isMap) {
            final Uri uri = pickList.get(0);
            final String name = displayName(uri);
            InputStream in = null;
            try {
                in = getContentResolver().openInputStream(uri);
            } catch (Throwable t) {
            }
            if (in == null) {
                snack(t("mm_import_fail"), null, null, 3000);
                return;
            }
            snack(t("msg_importing"), null, null, 8000);
            final InputStream fin = in;
            new Thread(new Runnable() {
                public void run() {
                    String r = "fail";
                    try {
                        r = MapImporter.importZip(getApplicationContext(), fin, name);
                    } catch (Throwable t) {
                    } finally {
                        try {
                            fin.close();
                        } catch (Throwable t) {
                        }
                    }
                    final String rr = r;
                    ui.post(new Runnable() {
                        public void run() {
                            afterMapImport(rr);
                        }
                    });
                }
            }).start();
            return;
        }
        final List<String> names = new ArrayList<String>();
        for (int i = 0; i < pickList.size(); i++) {
            names.add(displayName(pickList.get(i)));
        }
        snack(t("msg_importing"), null, null, 8000);
        new Thread(new Runnable() {
            public void run() {
                final List<ModImporter.ImportOutcome> outs = new ArrayList<ModImporter.ImportOutcome>();
                for (int i = 0; i < pickList.size(); i++) {
                    ModImporter.ImportOutcome out = new ModImporter.ImportOutcome();
                    InputStream fin = null;
                    try {
                        fin = getContentResolver().openInputStream(pickList.get(i));
                        if (fin != null) {
                            out = ModImporter.importArchive(getApplicationContext(), fin, names.get(i));
                        } else {
                            out.kind = "fail";
                            out.error = ModPack.ERR_BADZIP;
                        }
                    } catch (Throwable t) {
                        out = new ModImporter.ImportOutcome();
                        out.kind = "fail";
                        out.error = ModPack.ERR_SAVE;
                    } finally {
                        if (fin != null) {
                            try {
                                fin.close();
                            } catch (Throwable t) {
                            }
                        }
                    }
                    outs.add(out);
                }
                final List<ModImporter.ImportOutcome> fo = outs;
                ui.post(new Runnable() {
                    public void run() {
                        if (fo.size() == 1) {
                            afterModImport(fo.get(0));
                        } else {
                            afterModImportBatch(names, fo);
                        }
                    }
                });
            }
        }).start();
    }

    /** Localized text for a ModPack.ERR_* code, or "" when the code is unknown. */
    private String errorText(String code) {
        if (code == null || code.length() == 0) {
            return "";
        }
        if (code.startsWith("fail:")) {
            code = code.substring(5);
        }
        String s = L10n.t(this, "mm_err_" + code, "");
        return s == null ? "" : s;
    }

    private String warnText(String code) {
        if (code == null || code.length() == 0) {
            return "";
        }
        String s = L10n.t(this, "mm_warn_" + code, code);
        return ModImporter.cleanDisplay(s == null ? code : s);
    }

    private void showErrorDialog(String title, String errorCode, String detail) {
        String why = errorText(errorCode);
        if (why.length() == 0) {
            why = t("mm_import_fail");
        }
        String msg = why;
        if (detail != null && detail.length() > 0) {
            String d = ModImporter.cleanDisplay(detail);
            if (d.length() > 0) {
                msg = msg + "\n[" + d + "]";
            }
        }
        alert(title, msg);
    }

    private void showWarnListDialog(List<String> warns) {
        showWarnListDialog(warns, "");
    }

    private void showWarnListDialog(List<String> warns, String head) {
        StringBuilder sb = new StringBuilder();
        if (head != null && head.length() > 0) {
            sb.append(head).append("\n\n");
        }
        for (int i = 0; i < warns.size(); i++) {
            if (i > 0) {
                sb.append('\n');
            }
            sb.append("\u2022  ").append(warnText(warns.get(i)));
        }
        alert(t("mm_warnings"), sb.toString());
    }

    /** "1.0.0 → 1.1.0"; "" when both sides are empty or identical (re-install of the same version). */
    private String updateLabel(String oldV, String newV) {
        String a = ModImporter.cleanDisplay(oldV == null ? "" : oldV).trim();
        String b = ModImporter.cleanDisplay(newV == null ? "" : newV).trim();
        if (a.length() == 0 && b.length() == 0) {
            return "";
        }
        if (a.equals(b)) {
            return "";
        }
        return (a.length() == 0 ? "?" : a) + " \u2192 " + (b.length() == 0 ? "?" : b);
    }

    /** Head line for a single-package import: upgrade text when an old install was replaced. */
    private String singleImportHead(ModImporter.ImportOutcome o) {
        if (o.replaced) {
            String upd = updateLabel(o.oldVersion, o.newVersion);
            return t("mm_import_updated") + " " + ModImporter.cleanDisplay(o.key)
                    + (upd.length() > 0 ? "  (" + upd + ")" : "");
        }
        return t("mm_import_ok") + " " + ModImporter.cleanDisplay(o.key);
    }

    private boolean anyReplaced(ModImporter.ImportOutcome o) {
        if (o.replaced) {
            return true;
        }
        for (int i = 0; i < o.members.size(); i++) {
            if (o.members.get(i).replaced) {
                return true;
            }
        }
        return false;
    }

    private void showReportDialog(ModImporter.ImportOutcome o) {
        StringBuilder sb = new StringBuilder();
        sb.append(tf("mm_report_summary", Integer.valueOf(o.okCount), Integer.valueOf(o.warnCount),
                Integer.valueOf(o.rejectCount)));
        for (int i = 0; i < o.members.size(); i++) {
            ModImporter.MemberReport m = o.members.get(i);
            sb.append("\n\n");
            sb.append(ModImporter.cleanDisplay(m.key.length() > 0 ? m.key : m.dir));
            if ("ok".equals(m.status)) {
                sb.append("  \u2014  ").append(t("mm_report_ok"));
                if (m.replaced && updateLabel(m.oldVersion, m.newVersion).length() > 0) {
                    sb.append("  \u00b7  ").append(t("mm_import_updated")).append(' ')
                            .append(updateLabel(m.oldVersion, m.newVersion));
                }
            } else if ("warn".equals(m.status)) {
                sb.append("  \u2014  ").append(t("mm_report_warn"));
                if (m.replaced && updateLabel(m.oldVersion, m.newVersion).length() > 0) {
                    sb.append("  \u00b7  ").append(t("mm_import_updated")).append(' ')
                            .append(updateLabel(m.oldVersion, m.newVersion));
                }
                if (m.warnings.length() > 0) {
                    String[] ws = m.warnings.split(",");
                    for (int j = 0; j < ws.length; j++) {
                        String wc = ws[j].trim();
                        if (wc.length() > 0) {
                            sb.append("\n    \u2022 ").append(warnText(wc));
                        }
                    }
                }
            } else {
                sb.append("  \u2014  ").append(t("mm_report_rejected"));
                String why = errorText(m.code);
                if (why.length() > 0) {
                    sb.append(": ").append(why);
                }
                if (m.detail != null && m.detail.length() > 0) {
                    sb.append("\n    [").append(ModImporter.cleanDisplay(m.detail)).append("]");
                }
            }
        }
        alert(t("mm_report_title"), sb.toString());
    }

    private void afterModImport(ModImporter.ImportOutcome o) {
        try {
            LogStore.event(this, "manager import mod -> kind=" + o.kind + " ok=" + o.ok + " key=" + o.key
                    + " err=" + o.error + " okCnt=" + o.okCount + " warn=" + o.warnCount + " rej=" + o.rejectCount
                    + " replaced=" + o.replaced + " old=" + o.oldVersion + " new=" + o.newVersion);
        } catch (Throwable t) {
        }
        String kind = o.kind == null ? "fail" : o.kind;
        if ("single".equals(kind)) {
            if (o.ok) {
                markDirty();
                showPage(PAGE_MODS);
                String head = singleImportHead(o);
                if (!o.warnings.isEmpty()) {
                    showWarnListDialog(o.warnings, head);
                } else {
                    snack(head, null, null, o.replaced ? 4000 : 3000);
                }
            } else {
                showPage(PAGE_MODS);
                showErrorDialog(t("mm_import_fail"), o.error, o.detail);
            }
            return;
        }
        if ("bundle".equals(kind)) {
            if (o.okCount + o.warnCount > 0) {
                markDirty();
            }
            showPage(PAGE_MODS);
            if (o.rejectCount > 0 || o.warnCount > 0 || anyReplaced(o)) {
                showReportDialog(o);
            } else {
                snack(t("mm_import_ok") + " " + (o.okCount + o.warnCount), null, null, 3000);
            }
            return;
        }
        showPage(PAGE_MODS);
        showErrorDialog(t("mm_import_fail"), o.error, o.detail);
    }

    /** 0.2.1: result of a multi-file pick (several archives imported one after another). */
    private void afterModImportBatch(List<String> names, List<ModImporter.ImportOutcome> outs) {
        int installed = 0;
        int okC = 0;
        int warnC = 0;
        int rejC = 0;
        for (int i = 0; i < outs.size(); i++) {
            ModImporter.ImportOutcome o = outs.get(i);
            String kind = o.kind == null ? "fail" : o.kind;
            if ("single".equals(kind)) {
                if (o.ok) {
                    installed++;
                    if (o.warnings.isEmpty()) {
                        okC++;
                    } else {
                        warnC++;
                    }
                } else {
                    rejC++;
                }
            } else if ("bundle".equals(kind)) {
                okC += o.okCount;
                warnC += o.warnCount;
                rejC += o.rejectCount;
                if (o.ok) {
                    installed++;
                }
            } else {
                rejC++;
            }
        }
        try {
            LogStore.event(this, "manager batch import -> archives=" + outs.size() + " installed=" + installed
                    + " ok=" + okC + " warn=" + warnC + " rejected=" + rejC);
        } catch (Throwable t) {
        }
        if (installed > 0) {
            markDirty();
        }
        showPage(PAGE_MODS);
        boolean anyProblem = false;
        for (int i = 0; i < outs.size(); i++) {
            ModImporter.ImportOutcome o = outs.get(i);
            String kind = o.kind == null ? "fail" : o.kind;
            boolean ok = "single".equals(kind) ? o.ok : ("bundle".equals(kind) && o.okCount + o.warnCount > 0);
            if (!ok || o.rejectCount > 0 || o.warnCount > 0 || !o.warnings.isEmpty() || anyReplaced(o)) {
                anyProblem = true;
            }
        }
        if (!anyProblem) {
            snack(tf("mm_import_batch_ok", Integer.valueOf(outs.size())), null, null, 3000);
            return;
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < outs.size(); i++) {
            ModImporter.ImportOutcome o = outs.get(i);
            String kind = o.kind == null ? "fail" : o.kind;
            String nm = i < names.size() ? ModImporter.cleanDisplay(names.get(i)) : "";
            if (i > 0) {
                sb.append("\n\n");
            }
            if ("single".equals(kind) && o.ok) {
                sb.append(singleImportHead(o));
                for (int j = 0; j < o.warnings.size(); j++) {
                    sb.append("\n    \u2022 ").append(warnText(o.warnings.get(j)));
                }
            } else if ("bundle".equals(kind) && o.okCount + o.warnCount > 0) {
                sb.append(nm).append("  \u2014  ");
                sb.append(tf("mm_report_summary", Integer.valueOf(o.okCount + o.warnCount),
                        Integer.valueOf(o.warnCount), Integer.valueOf(o.rejectCount)));
                for (int j = 0; j < o.members.size(); j++) {
                    ModImporter.MemberReport m = o.members.get(j);
                    String upd = updateLabel(m.oldVersion, m.newVersion);
                    if (m.replaced && upd.length() > 0 && ("ok".equals(m.status) || "warn".equals(m.status))) {
                        sb.append("\n    \u2022 ").append(ModImporter.cleanDisplay(m.key)).append("  \u2014  ")
                                .append(t("mm_import_updated")).append(' ').append(upd);
                    }
                }
            } else {
                String why = errorText(o.error);
                if (why.length() == 0) {
                    why = t("mm_import_fail");
                }
                sb.append(tf("mm_import_batch_fail", nm, why));
                if (o.detail != null && o.detail.length() > 0) {
                    sb.append("\n    [").append(ModImporter.cleanDisplay(o.detail)).append("]");
                }
            }
        }
        alert(t("mm_report_title"), sb.toString());
    }

    private void afterMapImport(String r) {
        try {
            LogStore.event(this, "manager import map -> " + r);
        } catch (Throwable t) {
        }
        boolean ok = r != null && r.startsWith("ok:");
        showPage(PAGE_MAPS);
        if (ok) {
            markDirty();
            snack(t("mm_map_imported") + " " + ModImporter.cleanDisplay(r.substring(3)), null, null, 3000);
        } else if ("nocode".equals(r)) {
            alert(t("mm_import_fail"), t("msg_map_nocode"));
        } else {
            alert(t("mm_import_fail"), t("mm_import_fail"));
        }
    }

    private String displayName(Uri uri) {
        // 0.2.1: DocumentsUI returns document ids as the last path segment (e.g. "msf:40" or
        // "document/123"): ask the provider for the real display name first.
        try {
            android.database.Cursor c = getContentResolver().query(uri, null, null, null, null);
            if (c != null) {
                try {
                    if (c.moveToFirst()) {
                        int idx = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME);
                        if (idx >= 0) {
                            String n = c.getString(idx);
                            if (n != null && n.length() > 0) {
                                return n;
                            }
                        }
                    }
                } finally {
                    c.close();
                }
            }
        } catch (Throwable ignored) {
        }
        try {
            String p = uri.getLastPathSegment();
            if (p != null) {
                int i = p.lastIndexOf('/');
                return i >= 0 ? p.substring(i + 1) : p;
            }
        } catch (Throwable t) {
        }
        return "mod.zip";
    }

    // =====================================================================================
    // start game (the manager is the launch gate: the .so has not been loaded yet)
    // =====================================================================================

    private void markDirty() {
        dirty = true;
    }

    /**
     * "Start game": the manager runs before the game's native libraries are loaded, so this is a
     * plain start of the game's own SDL activity - the first (and only) SDL load in this process.
     * No process kill, no restart marker and no confirmation dialog: the mod files already
     * written to disk are exactly what libmain.so reads when it starts.
     */
    private void askExit() {
        log("== manager " + VERSION + " start game (dirty=" + dirty + ") ==");
        if (ModGateActivity.startGame(this, "manager-start-game")) {
            finish();
        } else {
            log("game launch failed; staying in the manager");
        }
    }

    private File stateDir() {
        try {
            return Sandbox.rootOf(this);
        } catch (Throwable t) {
            return null;
        }
    }

    private void log(String msg) {
        try {
            LogStore.event(this, msg);
        } catch (Throwable ignored) {
        }
        try {
            android.util.Log.i("FFM", msg);
        } catch (Throwable ignored) {
        }
    }

    // =====================================================================================
    // small helpers
    // =====================================================================================

    private abstract class SimpleWatcher implements TextWatcher {
        public void beforeTextChanged(CharSequence s, int a, int b, int c) {
        }

        public void onTextChanged(CharSequence s, int a, int b, int c) {
        }

        public void afterTextChanged(Editable s) {
            changed(s == null ? "" : s.toString());
        }

        protected abstract void changed(String s);
    }

    private String t(String key) {
        return L10n.t(this, key, key);
    }

    private String tf(String key, Object... args) {
        String pat = t(key);
        try {
            return String.format(Locale.US, pat, args);
        } catch (Throwable t) {
            return pat;
        }
    }

    private void confirm(String title, String msg, final Runnable yes) {
        try {
            new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                    .setTitle(title)
                    .setMessage(msg)
                    .setPositiveButton(t("mm_ok"), new DialogInterface.OnClickListener() {
                        public void onClick(DialogInterface d, int w) {
                            try {
                                yes.run();
                            } catch (Throwable t) {
                                toast(t("mm_del_failed"));
                            }
                        }
                    })
                    .setNegativeButton(t("mm_cancel"), null)
                    .show();
        } catch (Throwable t) {
            yes.run();
        }
    }

    private void alert(String title, String msg) {
        try {
            new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                    .setTitle(title)
                    .setMessage(msg)
                    .setPositiveButton(t("mm_ok"), null)
                    .show();
        } catch (Throwable t) {
            toast(msg);
        }
    }

    private void toast(String msg) {
        try {
            Toast.makeText(this, ModImporter.cleanDisplay(msg), Toast.LENGTH_LONG).show();
        } catch (Throwable t) {
        }
    }

    private void copy(String label, String text) {
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            cm.setPrimaryClip(ClipData.newPlainText(label, text == null ? "" : text));
        } catch (Throwable t) {
        }
    }

    private void openUrl(String url) {
        try {
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        } catch (Throwable t) {
            toast(url);
        }
    }

    private void openFolder(File dir) {
        if (dir == null || !dir.isDirectory()) {
            toast(t("mm_root_unavailable"));
            return;
        }
        try {
            Intent i = new Intent(Intent.ACTION_VIEW);
            i.setDataAndType(Uri.fromFile(dir), "resource/folder");
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        } catch (Throwable t) {
            toast(dir.getAbsolutePath());
        }
    }

    private String pathOf(File f) {
        return f == null ? "-" : f.getAbsolutePath();
    }

    private String safeLogPath() {
        try {
            String p = LogStore.path(this);
            return p == null ? "-" : p;
        } catch (Throwable t) {
            return "-";
        }
    }

    private String diag() {
        StringBuilder b = new StringBuilder();
        b.append("version: ").append(VERSION).append(" (").append(BUILD).append(")\n");
        b.append("package: ").append(getPackageName()).append('\n');
        b.append("sdk: ").append(Build.VERSION.SDK_INT).append('\n');
        b.append("locale: ").append(Locale.getDefault().toString())
                .append("  ui: ").append(L10n.tag()).append('\n');
        b.append("all-files: ").append(Perms.has(this)).append('\n');
        b.append("root: ").append(pathOf(Sandbox.rootOf(this))).append('\n');
        b.append("mod lib: ").append(pathOf(ModImporter.disabledRoot(this))).append('\n');
        b.append("mod overlay: ").append(pathOf(new File(String.valueOf(Sandbox.rootOf(this)), "Mod"))).append('\n');
        b.append("map dir: ").append(pathOf(MapImporter.mapsRoot(this))).append('\n');
        b.append("mods: ").append(slots == null ? 0 : slots.size())
                .append(" enabled: ").append(ModImporter.enabledIds(this)).append('\n');
        b.append("maps: ").append(maps == null ? 0 : maps.size())
                .append(" enabled: ").append(MapImporter.listedPresent(this)).append('\n');
        b.append("log: ").append(safeLogPath()).append('\n');
        b.append(L10n.probe(this));
        return b.toString();
    }

    // =====================================================================================
    // snackbar
    // =====================================================================================

    private void snack(String msg, String actionLabel, final Runnable action, long ms) {
        if (snackHost == null) {
            return;
        }
        removeSnack();
        Theme th = Ui.theme(this);
        LinearLayout bar = Ui.row(this);
        bar.setBackground(Ui.rounded(th.snackbar, Ui.dp(this, 2)));
        bar.setElevation(Ui.dp(this, 6));
        bar.setPadding(Ui.dp(this, 16), Ui.dp(this, 12), actionLabel != null ? 0 : Ui.dp(this, 16), Ui.dp(this, 12));
        TextView tx = Ui.text(this, msg == null ? "" : msg, 14f, 0xFFEEEEEE, false);
        tx.setMaxLines(4);
        bar.addView(tx, Ui.weight(1));
        if (actionLabel != null) {
            TextView act = Ui.text(this, actionLabel.toUpperCase(L10n.activeLocale()), 14f, th.snackbarAction, true);
            act.setPadding(Ui.dp(this, 18), Ui.dp(this, 6), Ui.dp(this, 18), Ui.dp(this, 6));
            act.setClickable(true);
            act.setBackground(Ui.ripple(this, Ui.rounded(0x00000000, 0)));
            act.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    removeSnack();
                    if (action != null) {
                        action.run();
                    }
                }
            });
            bar.addView(act);
        }
        final int token = ++snackSeq;
        snackHost.removeAllViews();
        snackHost.addView(bar, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT));
        bar.setAlpha(0f);
        bar.setTranslationY(Ui.dp(this, 16));
        bar.animate().alpha(1f).translationY(0f).setDuration(160).start();
        snackHost.postDelayed(new Runnable() {
            public void run() {
                if (token == snackSeq) {
                    removeSnack();
                }
            }
        }, Math.max(1000L, ms));
    }

    private void removeSnack() {
        snackSeq++;
        if (snackHost != null) {
            snackHost.removeAllViews();
        }
    }
}
