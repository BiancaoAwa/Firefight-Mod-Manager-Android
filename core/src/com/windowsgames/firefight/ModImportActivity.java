package com.windowsgames.firefight;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.DialogInterface;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Activity that receives mod packages shared into the app or opened from a file manager and
 * imports them into the mod library through the same ModImporter.importArchive path as the
 * manager (0.1.x text hard-coded English and bypassed the bundle report).
 * 0.2.1: localized prompt / result dialogs, upgrade notice, warnings and bundle report summary,
 * and several URIs from ACTION_SEND_MULTIPLE / a document picker.
 */
public class ModImportActivity extends Activity implements DialogInterface.OnClickListener {

    private final List<Uri> uris = new ArrayList<Uri>();
    private final List<String> names = new ArrayList<String>();
    private AlertDialog dialog;
    private final Handler ui = new Handler(Looper.getMainLooper());

    protected void onCreate(Bundle b) {
        super.onCreate(b);
        try {
            L10n.init(this);
            LogStore.init(this);
        } catch (Throwable ignored) {
        }
        try {
            collect(getIntent());
        } catch (Throwable ignored) {
        }
        if (uris.isEmpty()) {
            toast(L10n.t(this, "mm_import_received", "No mod package received"));
            finish();
            return;
        }
        try {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < names.size(); i++) {
                if (i > 0) {
                    sb.append('\n');
                }
                sb.append(names.get(i));
            }
            LogStore.event(this, "ModImportActivity: " + sb);
            AlertDialog.Builder bld = new AlertDialog.Builder(this,
                    android.R.style.Theme_DeviceDefault_Dialog_Alert);
            bld.setTitle(L10n.t(this, "mm_title", "Firefight Mod Manager"));
            bld.setMessage(L10n.t(this, "mm_import_confirm", "Import this mod package?") + "\n" + sb);
            bld.setPositiveButton(L10n.t(this, "mm_ok", "OK"), this);
            bld.setNegativeButton(L10n.t(this, "mm_cancel", "Cancel"), this);
            dialog = bld.create();
            dialog.setCancelable(false);
            dialog.show();
        } catch (Throwable t) {
            doImport();
        }
    }

    private void collect(Intent it) {
        if (it == null) {
            return;
        }
        List<Uri> raw = new ArrayList<Uri>();
        if (it.getData() != null) {
            raw.add(it.getData());
        }
        ClipData cd = it.getClipData();
        if (cd != null) {
            for (int i = 0; i < cd.getItemCount(); i++) {
                Uri u = cd.getItemAt(i).getUri();
                if (u != null) {
                    raw.add(u);
                }
            }
        }
        try {
            ArrayList<Uri> extra = it.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
            if (extra != null) {
                raw.addAll(extra);
            }
        } catch (Throwable ignored) {
        }
        try {
            Uri one = it.getParcelableExtra(Intent.EXTRA_STREAM);
            if (one != null) {
                raw.add(one);
            }
        } catch (Throwable ignored) {
        }
        for (int i = 0; i < raw.size() && i < 32; i++) {
            Uri u = raw.get(i);
            if (u == null) {
                continue;
            }
            boolean dup = false;
            for (int j = 0; j < uris.size(); j++) {
                if (uris.get(j).equals(u)) {
                    dup = true;
                    break;
                }
            }
            if (dup) {
                continue;
            }
            uris.add(u);
            names.add(fileName(u, i));
        }
    }

    private String fileName(Uri u, int index) {
        String n = "";
        // content:// URIs from DocumentsUI / the picker often end in a document id, not a name.
        try {
            android.database.Cursor c = getContentResolver().query(u, null, null, null, null);
            if (c != null) {
                try {
                    if (c.moveToFirst()) {
                        int idx = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME);
                        if (idx >= 0) {
                            String s = c.getString(idx);
                            if (s != null && s.length() > 0) {
                                n = s;
                            }
                        }
                    }
                } finally {
                    c.close();
                }
            }
        } catch (Throwable ignored) {
        }
        if (n.length() == 0) {
            try {
                String s = u.getLastPathSegment();
                if (s != null) {
                    int slash = s.lastIndexOf('/');
                    n = slash >= 0 ? s.substring(slash + 1) : s;
                }
            } catch (Throwable ignored) {
            }
        }
        if (n.length() == 0) {
            n = "mod.zip";
        }
        if (index > 0 && !n.contains(".")) {
            n = n + "_" + index + ".zip";
        }
        return n;
    }

    public void onClick(DialogInterface d, int which) {
        if (which == DialogInterface.BUTTON_POSITIVE) {
            doImport();
        } else {
            finish();
        }
    }

    private String t(String key, String fallback) {
        return L10n.t(this, key, fallback);
    }

    private String tf(String key, String fallback, Object... args) {
        String pat = t(key, fallback);
        try {
            return String.format(Locale.US, pat, args);
        } catch (Throwable x) {
            return pat;
        }
    }

    private String errText(String code) {
        if (code == null || code.length() == 0) {
            return "";
        }
        String c = code.startsWith("fail:") ? code.substring(5) : code;
        String s = L10n.t(this, "mm_err_" + c, "");
        return s == null ? "" : s;
    }

    private String warnText(String code) {
        String s = L10n.t(this, "mm_warn_" + code, code);
        return ModImporter.cleanDisplay(s == null ? code : s);
    }

    private void doImport() {
        toast(t("msg_importing", "Importing..."));
        new Thread(new Runnable() {
            public void run() {
                final List<ModImporter.ImportOutcome> outs = new ArrayList<ModImporter.ImportOutcome>();
                for (int i = 0; i < uris.size(); i++) {
                    ModImporter.ImportOutcome o;
                    InputStream in = null;
                    try {
                        in = getContentResolver().openInputStream(uris.get(i));
                        if (in == null) {
                            o = new ModImporter.ImportOutcome();
                            o.error = ModPack.ERR_BADZIP;
                        } else {
                            o = ModImporter.importArchive(getApplicationContext(), in, names.get(i));
                        }
                    } catch (Throwable x) {
                        o = new ModImporter.ImportOutcome();
                        o.error = ModPack.ERR_BADZIP;
                    } finally {
                        if (in != null) {
                            try {
                                in.close();
                            } catch (Throwable ignored) {
                            }
                        }
                    }
                    outs.add(o);
                }
                ui.post(new Runnable() {
                    public void run() {
                        showResult(outs);
                    }
                });
            }
        }).start();
    }

    private String updateLabel(String oldV, String newV) {
        String a = ModImporter.cleanDisplay(oldV == null ? "" : oldV).trim();
        String b = ModImporter.cleanDisplay(newV == null ? "" : newV).trim();
        if ((a.length() == 0 && b.length() == 0) || a.equals(b)) {
            return "";
        }
        return (a.length() == 0 ? "?" : a) + " \u2192 " + (b.length() == 0 ? "?" : b);
    }

    private String describe(String name, ModImporter.ImportOutcome o) {
        String kind = o.kind == null ? "fail" : o.kind;
        StringBuilder sb = new StringBuilder();
        if (uris.size() > 1) {
            sb.append(ModImporter.cleanDisplay(name)).append('\n');
        }
        if ("single".equals(kind)) {
            if (o.ok) {
                String upd = updateLabel(o.oldVersion, o.newVersion);
                sb.append(t("mm_import_ok", "Imported")).append(' ').append(ModImporter.cleanDisplay(o.key));
                if (o.replaced && upd.length() > 0) {
                    sb.append("  (").append(t("mm_import_updated", "Updated:")).append(' ').append(upd).append(')');
                }
                for (int i = 0; i < o.warnings.size(); i++) {
                    sb.append("\n  \u2022 ").append(warnText(o.warnings.get(i)));
                }            } else {
                sb.append(t("mm_import_fail", "Import failed"));
                String why = errText(o.error);
                if (why.length() > 0) {
                    sb.append(": ").append(why);
                }
                if (o.detail != null && o.detail.length() > 0) {
                    sb.append("\n[").append(ModImporter.cleanDisplay(o.detail)).append(']');
                }
            }
            return sb.toString();
        }
        if ("bundle".equals(kind)) {
            sb.append(tf("mm_import_batch_line", "%1$s  \u2014  installed %2$d  \u00b7  warnings %3$d  \u00b7  rejected %4$d",
                    ModImporter.cleanDisplay(name), Integer.valueOf(o.okCount), Integer.valueOf(o.warnCount),
                    Integer.valueOf(o.rejectCount)));
            for (int i = 0; i < o.members.size(); i++) {
                ModImporter.MemberReport m = o.members.get(i);
                sb.append("\n  \u2022 ").append(ModImporter.cleanDisplay(m.key.length() > 0 ? m.key : m.dir))
                        .append(" \u2014 ");
                if ("ok".equals(m.status)) {
                    sb.append(t("mm_report_ok", "Installed"));
                } else if ("warn".equals(m.status)) {
                    sb.append(t("mm_report_warn", "Warning"));
                } else {
                    sb.append(t("mm_report_rejected", "Rejected"));
                    String why = errText(m.code);
                    if (why.length() > 0) {
                        sb.append(": ").append(why);
                    }
                }
                if (m.replaced) {
                    String upd = updateLabel(m.oldVersion, m.newVersion);
                    if (upd.length() > 0) {
                        sb.append("  (").append(t("mm_import_updated", "Updated:")).append(' ')
                                .append(upd).append(')');
                    }
                }
            }
            return sb.toString();
        }
        sb.append(t("mm_import_fail", "Import failed"));
        String why = errText(o.error);
        if (why.length() > 0) {
            sb.append(": ").append(why);
        }
        if (o.detail != null && o.detail.length() > 0) {
            sb.append("\n[").append(ModImporter.cleanDisplay(o.detail)).append(']');
        }
        return sb.toString();
    }

    private void showResult(List<ModImporter.ImportOutcome> outs) {
        StringBuilder sb = new StringBuilder();
        boolean anyOk = false;
        boolean anyWarn = false;
        for (int i = 0; i < outs.size(); i++) {
            ModImporter.ImportOutcome o = outs.get(i);
            if (i > 0) {
                sb.append("\n\n");
            }
            sb.append(describe(names.get(i), o));
            boolean ok = o.ok || (!"fail".equals(o.kind) && o.okCount + o.warnCount > 0);
            anyOk |= ok;
            anyWarn |= ok && (o.rejectCount > 0 || o.warnCount > 0 || !o.warnings.isEmpty());
        }
        try {
            LogStore.event(this, "import done -> " + (anyOk ? "ok" : "fail") + " (" + outs.size() + ")");
        } catch (Throwable ignored) {
        }
        try {
            if (dialog != null && dialog.isShowing()) {
                dialog.dismiss();
            }
        } catch (Throwable ignored) {
        }
        String title;
        if (!anyOk) {
            title = t("mm_import_fail", "Import failed");
        } else if (anyWarn || outs.size() > 1 || !"single".equals(outs.get(0).kind)) {
            title = t("mm_report_title", "Import report");
        } else {
            title = t("mm_import_ok", "Imported");
        }
        try {
            new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                    .setTitle(title)
                    .setMessage(sb.toString())
                    .setPositiveButton(t("mm_ok", "OK"), new DialogInterface.OnClickListener() {
                        public void onClick(DialogInterface d, int w) {
                            finish();
                        }
                    })
                    .show();
        } catch (Throwable x) {
            toast(sb.toString());
            finish();
        }
    }

    private void toast(String s) {
        try {
            Toast.makeText(this, ModImporter.cleanDisplay(s), Toast.LENGTH_LONG).show();
        } catch (Throwable ignored) {
        }
    }
}
