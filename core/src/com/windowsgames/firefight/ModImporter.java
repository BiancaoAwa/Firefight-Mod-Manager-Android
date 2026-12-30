package com.windowsgames.firefight;

import android.content.Context;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Mod library and the flat Mod/ folder the game reads.
 *
 * Layout under <external files>/:
 *   Mod/                              raw files of the one active mod, no sub-folder
 *   Mod-disabled/<id>/                installed mods that are not active (payload only)
 *   Mod-disabled/.ffm-pack/<id>/      package files of a spec package: metadata, README, LICENSE, DOCS
 *   Mod-disabled/.ffm-enabled         id of the active mod (kept out of Mod/)
 *   Mod-disabled/.ffm-order           display order of the library, one id per line
 *   Mod-disabled/.backup/<id>/<timestamp>/
 *   Mod-disabled/installed.json
 *
 * Archives are read as mod packages per the package specification (see ModPack): one payload
 * root, validated metadata, package files kept in the library folder. An archive without a
 * metadata file is a legacy package: it is accepted with the warning meta_missing, and its
 * identity is the archive file name. Multiple mods in one archive (bundles) are rejected.
 *
 * Not implemented: rollback to a backup, duplicate detection between mods, dependency checks.
 */

public final class ModImporter {

    public static final String META = ".ffm-meta";
    public static final String BACKUP_DIR = ".backup";
    public static final String INDEX = "installed.json";
    public static final String ORDER = ".ffm-order";
    public static final String PACK_DIR = ".ffm-pack";

    public static class ModEntry {
        public String id = "";
        public String name = "";
        public String version = "";
        public String gameVersion = "";
        public String type = "";
        public String description = "";
        public String source = "";
        public int files = 0;
        public String installedTime = "";
        public boolean installed = false;
        /** version_code of a spec package; -1 when the mod has no package metadata. */
        public int versionCode = -1;
        /** spec_version of a spec package, e.g. "0.1.0"; "" when the mod is a legacy package. */
        public String specVersion = "";
        public String gameMin = "";
        public String gameMax = "";
        public String gameDev = "";
        /** File name of the archive the mod was installed from. */
        public String archive = "";
        /** True when the metadata id was accepted as the library key. */
        public boolean idAccepted = false;
        public String authors = "";
        public String license = "";
        /** Warning codes of the last import, comma separated (see ModPack.WARN_*). */
        public String warnings = "";

        public String label() {
            String n = (name == null || name.length() == 0) ? id : name;
            if (version != null && version.length() > 0) {
                return n + "  (v" + version + ")";
            }
            return n;
        }
    }

    private ModImporter() {
    }

    public static String now() {
        return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date());
    }

    private static String ts() {
        return new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date());
    }

    public static String safeName(String s) {
        if (s == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch == '/' || ch == '\\' || ch == ':' || ch == '*' || ch == '?' || ch == '"'
                    || ch == '<' || ch == '>' || ch == '|' || ch < ' ') {
                sb.append('_');
            } else {
                sb.append(ch);
            }
        }
        String out = sb.toString().trim();
        while (out.startsWith(".")) {
            out = out.substring(1);
        }
        return out;
    }

    public static String jsonGet(String text, String key) {
        if (text == null || key == null) {
            return "";
        }
        int p = text.indexOf("\"" + key + "\"");
        if (p < 0) {
            return "";
        }
        int c = text.indexOf(':', p);
        if (c < 0) {
            return "";
        }
        int i = c + 1;
        while (i < text.length() && Character.isWhitespace(text.charAt(i))) {
            i++;
        }
        if (i >= text.length()) {
            return "";
        }
        if (text.charAt(i) == '"') {
            int j = text.indexOf('"', i + 1);
            if (j < 0) {
                return "";
            }
            return text.substring(i + 1, j);
        }
        int j = i;
        while (j < text.length() && ",}\n\r".indexOf(text.charAt(j)) < 0) {
            j++;
        }
        return text.substring(i, j).trim();
    }

    private static String readText(InputStream in) {
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                bos.write(buf, 0, n);
            }
            in.close();
            return new String(bos.toByteArray(), "UTF-8");
        } catch (Throwable t) {
            return "";
        }
    }

    private static void copy(InputStream in, OutputStream out) throws IOException {
        byte[] buf = new byte[65536];
        int n;
        while ((n = in.read(buf)) > 0) {
            out.write(buf, 0, n);
        }
    }

    private static void copyFile(File src, File dst) throws IOException {
        FileInputStream in = new FileInputStream(src);
        try {
            FileOutputStream out = new FileOutputStream(dst);
            try {
                copy(in, out);
            } finally {
                out.close();
            }
        } finally {
            in.close();
        }
    }

    private static boolean deleteTree(File f) {
        if (f == null || !f.exists()) {
            return false;
        }
        if (f.isDirectory()) {
            File[] kids = f.listFiles();
            if (kids != null) {
                for (int i = 0; i < kids.length; i++) {
                    deleteTree(kids[i]);
                }
            }
        }
        return f.delete();
    }

    private static int countFiles(File dir) {
        if (dir == null || !dir.isDirectory()) {
            return 0;
        }
        int n = 0;
        File[] kids = dir.listFiles();
        if (kids == null) {
            return 0;
        }
        for (int i = 0; i < kids.length; i++) {
            n += kids[i].isDirectory() ? countFiles(kids[i]) : 1;
        }
        return n;
    }

    public static ModEntry readMeta(File modDir) {
        ModEntry e = new ModEntry();
        e.id = modDir.getName();
        e.name = "";
        e.installed = true;
        File m = new File(modDir, META);
        if (m.isFile()) {
            try {
                FileInputStream in = new FileInputStream(m);
                String text = readText(in);
                String[] lines = text.split("\n");
                for (int i = 0; i < lines.length; i++) {
                    String line = lines[i].trim();
                    int eq = line.indexOf('=');
                    if (eq <= 0) {
                        continue;
                    }
                    String k = line.substring(0, eq);
                    String v = line.substring(eq + 1);
                    if ("id".equals(k)) {
                        e.id = v;
                    } else if ("name".equals(k)) {
                        e.name = v;
                    } else if ("version".equals(k)) {
                        e.version = v;
                    } else if ("versionCode".equals(k)) {
                        e.versionCode = intOf(v, -1);
                    } else if ("specVersion".equals(k)) {
                        e.specVersion = v;
                    } else if ("gameVersion".equals(k)) {
                        e.gameVersion = v;
                    } else if ("gameMin".equals(k)) {
                        e.gameMin = v;
                    } else if ("gameMax".equals(k)) {
                        e.gameMax = v;
                    } else if ("gameDev".equals(k)) {
                        e.gameDev = v;
                    } else if ("archive".equals(k)) {
                        e.archive = v;
                    } else if ("idAccepted".equals(k)) {
                        e.idAccepted = "1".equals(v);
                    } else if ("type".equals(k)) {
                        e.type = v;
                    } else if ("description".equals(k)) {
                        e.description = v;
                    } else if ("authors".equals(k)) {
                        e.authors = v;
                    } else if ("license".equals(k)) {
                        e.license = v;
                    } else if ("warnings".equals(k)) {
                        e.warnings = v;
                    } else if ("source".equals(k)) {
                        e.source = v;
                    } else if ("time".equals(k)) {
                        e.installedTime = v;
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        if (e.name.length() == 0) {
            e.name = e.id;
        }
        e.files = countFiles(modDir);
        return e;
    }

    private static int intOf(String v, int fallback) {
        try {
            return Integer.parseInt(v.trim());
        } catch (Throwable t) {
            return fallback;
        }
    }

    /** Warning codes stored in the library metadata, as a list. */
    public static List<String> warningList(String csv) {
        List<String> out = new ArrayList<String>();
        if (csv == null) {
            return out;
        }
        String[] parts = csv.split(",");
        for (int i = 0; i < parts.length; i++) {
            String s = parts[i].trim();
            if (s.length() > 0) {
                out.add(s);
            }
        }
        return out;
    }

    /** Name stored in the library metadata file, or "" when there is none. */
    public static String metaName(File libDir) {
        if (libDir == null) {
            return "";
        }
        File m = new File(libDir, META);
        if (!m.isFile()) {
            return "";
        }
        try {
            String text = readText(new FileInputStream(m));
            String[] lines = text.split("\n");
            for (int i = 0; i < lines.length; i++) {
                String line = lines[i].trim();
                if (line.startsWith("name=")) {
                    return line.substring(5);
                }
            }
        } catch (Throwable ignored) {
        }
        return "";
    }

    private static String oneLine(String s) {
        return s == null ? "" : s.replace('\n', ' ').replace('\r', ' ');
    }

    private static void writeMeta(File modDir, ModEntry e) {
        try {
            StringBuilder sb = new StringBuilder();
            sb.append("id=").append(oneLine(e.id)).append('\n');
            sb.append("name=").append(oneLine(e.name)).append('\n');
            sb.append("version=").append(oneLine(e.version)).append('\n');
            sb.append("versionCode=").append(e.versionCode).append('\n');
            sb.append("specVersion=").append(oneLine(e.specVersion)).append('\n');
            sb.append("gameVersion=").append(oneLine(e.gameVersion)).append('\n');
            sb.append("gameMin=").append(oneLine(e.gameMin)).append('\n');
            sb.append("gameMax=").append(oneLine(e.gameMax)).append('\n');
            sb.append("gameDev=").append(oneLine(e.gameDev)).append('\n');
            sb.append("archive=").append(oneLine(e.archive)).append('\n');
            sb.append("idAccepted=").append(e.idAccepted ? "1" : "0").append('\n');
            sb.append("type=").append(oneLine(e.type)).append('\n');
            sb.append("description=").append(oneLine(e.description)).append('\n');
            sb.append("authors=").append(oneLine(e.authors)).append('\n');
            sb.append("license=").append(oneLine(e.license)).append('\n');
            sb.append("warnings=").append(oneLine(e.warnings)).append('\n');
            sb.append("source=").append(oneLine(e.source)).append('\n');
            sb.append("time=").append(oneLine(e.installedTime)).append('\n');
            sb.append("files=").append(e.files).append('\n');
            FileOutputStream out = new FileOutputStream(new File(modDir, META), false);
            out.write(sb.toString().getBytes("UTF-8"));
            out.close();
        } catch (Throwable ignored) {
        }
    }

    public static File modRoot(Context c) {
        File base = MyGame.rootOfStatic(c);
        if (base == null) {
            return null;
        }
        File root = new File(base, "Mod");
        if (!root.isDirectory() && !root.mkdirs()) {
            return null;
        }
        return root;
    }

    public static List<ModEntry> listInstalled(File modRoot) {
        List<ModEntry> out = new ArrayList<ModEntry>();
        if (modRoot == null || !modRoot.isDirectory()) {
            return out;
        }
        File[] kids = modRoot.listFiles();
        if (kids == null) {
            return out;
        }
        Arrays.sort(kids, new Comparator<File>() {
            public int compare(File a, File b) {
                return a.getName().compareToIgnoreCase(b.getName());
            }
        });
        for (int i = 0; i < kids.length; i++) {
            File f = kids[i];
            if (f.isDirectory() && !f.getName().startsWith(".")) {
                out.add(readMeta(f));
            }
        }
        return out;
    }

    public static final String DISABLED_DIR = "Mod-disabled";

    private static final String STATE = ".ffm-enabled";

    public static String lastInstalledId = "";

    /** Ids installed by the most recent installZip call, in archive order. */
    public static final List<String> lastInstalledIds = new ArrayList<String>();

    public static File disabledRoot(Context c) {
        File base = MyGame.rootOfStatic(c);
        if (base == null) {
            return null;
        }
        File root = new File(base, DISABLED_DIR);
        if (!root.isDirectory() && !root.mkdirs()) {
            return null;
        }
        return root;
    }

    public static String enabledId(Context c) {
        File root = disabledRoot(c);
        if (root == null) {
            return "";
        }
        File f = new File(root, STATE);
        if (!f.isFile()) {
            return "";
        }
        try {
            return readText(new FileInputStream(f)).trim();
        } catch (Throwable t) {
            return "";
        }
    }

    private static void setEnabledId(Context c, String id) {
        File root = disabledRoot(c);
        if (root == null) {
            return;
        }
        File f = new File(root, STATE);
        if (id == null || id.length() == 0) {
            f.delete();
            return;
        }
        try {
            OutputStream out = new FileOutputStream(f);
            out.write(id.getBytes("UTF-8"));
            out.close();
        } catch (Throwable ignored) {
        }
    }

    private static boolean hasData(File dir) {
        if (dir == null || !dir.isDirectory()) {
            return false;
        }
        File[] kids = dir.listFiles();
        if (kids == null) {
            return false;
        }
        for (int i = 0; i < kids.length; i++) {
            if (!kids[i].getName().startsWith(".")) {
                return true;
            }
        }
        return false;
    }

    private static boolean moveData(File src, File dst) {
        if (src == null || !src.isDirectory()) {
            return false;
        }
        if (!dst.isDirectory() && !dst.mkdirs()) {
            return false;
        }
        File[] kids = src.listFiles();
        if (kids == null) {
            return true;
        }
        for (int i = 0; i < kids.length; i++) {
            File k = kids[i];
            if (k.getName().startsWith(".")) {
                continue;
            }
            File d = new File(dst, k.getName());
            if (d.exists()) {
                deleteTree(d);
            }
            if (k.renameTo(d)) {
                continue;
            }
            try {
                if (k.isDirectory()) {
                    if (!d.mkdirs() && !d.isDirectory()) {
                        return false;
                    }
                    copyTree(k, d);
                } else {
                    copyFile(k, d);
                }
            } catch (Throwable t) {
                return false;
            }
            deleteTree(k);
        }
        return true;
    }

    public static class Slot {
        public File dir;

        public boolean enabled;
        public String id = "";

        public String name = "";
        public long bytes = 0;
        public int files = 0;

        public String display(Context c) {
            if (name != null && name.length() > 0) {
                return name;
            }
            return L10n.t(c, "mm_name_na", "NA");
        }

        public String sizeText() {
            return ModImporter.mb(bytes);
        }
    }

    /**
     * Library in display order: the active mod and every installed mod, sorted by
     * .ffm-order first and by id afterwards. Ids missing from the order file keep
     * the alphabetical position they were read in.
     */
    public static List<Slot> listSlots(Context c) {
        List<Slot> pool = new ArrayList<Slot>();
        File active = modRoot(c);
        Slot on = null;
        if (hasData(active)) {
            on = new Slot();
            on.dir = active;
            on.enabled = true;
            on.id = enabledId(c);
            if (on.id.length() == 0) {
                on.id = "Mod";
            }
            on.name = readName(active);
            if (on.name.length() == 0) {
                File lib = disabledRoot(c);
                if (lib != null) {
                    on.name = metaName(new File(lib, on.id));
                }
            }
            on.files = countFiles(active);
            on.bytes = dirSize(active);
        }
        addSlots(pool, disabledRoot(c), false);
        if (on != null) {
            pool.add(on);
        }
        return applyOrder(pool, readOrder(c));
    }

    /**
     * Removes the ids named by order from pool in that order; entries order does not
     * mention follow, keeping the order they were read in. pool is modified.
     */
    public static List<Slot> applyOrder(List<Slot> pool, List<String> order) {
        List<Slot> out = new ArrayList<Slot>();
        for (int i = 0; i < order.size(); i++) {
            int at = indexOfId(pool, order.get(i));
            if (at >= 0) {
                out.add(pool.remove(at));
            }
        }
        out.addAll(pool);
        return out;
    }

    /** Moves one element inside a list; false when the move is a no-op or out of range. */
    public static boolean moveList(List<String> list, int from, int to) {
        if (list == null || from < 0 || to < 0 || from >= list.size() || to >= list.size() || from == to) {
            return false;
        }
        list.add(to, list.remove(from));
        return true;
    }

    public static int indexOfId(List<Slot> list, String id) {
        if (list == null || id == null) {
            return -1;
        }
        for (int i = 0; i < list.size(); i++) {
            if (id.equals(list.get(i).id)) {
                return i;
            }
        }
        return -1;
    }

    public static List<String> idsOf(List<Slot> list) {
        List<String> ids = new ArrayList<String>();
        for (int i = 0; i < list.size(); i++) {
            ids.add(list.get(i).id);
        }
        return ids;
    }

    /** Ids recorded in .ffm-order, one per line; empty when the file is absent. */
    public static List<String> readOrder(Context c) {
        List<String> out = new ArrayList<String>();
        File root = disabledRoot(c);
        if (root == null) {
            return out;
        }
        File f = new File(root, ORDER);
        if (!f.isFile()) {
            return out;
        }
        try {
            String text = readText(new FileInputStream(f));
            String[] lines = text.split("\n");
            for (int i = 0; i < lines.length; i++) {
                String line = lines[i].trim();
                if (line.length() > 0) {
                    out.add(line);
                }
            }
        } catch (Throwable ignored) {
        }
        return out;
    }

    private static void writeOrder(Context c, List<String> ids) {
        File root = disabledRoot(c);
        if (root == null) {
            return;
        }
        try {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < ids.size(); i++) {
                sb.append(ids.get(i)).append('\n');
            }
            FileOutputStream out = new FileOutputStream(new File(root, ORDER), false);
            out.write(sb.toString().getBytes("UTF-8"));
            out.close();
        } catch (Throwable ignored) {
        }
    }

    /** Moves one library entry delta places (negative is up) and stores the new order. */
    public static boolean moveSlot(Context c, Slot s, int delta) {
        if (s == null || delta == 0) {
            return false;
        }
        List<Slot> list = listSlots(c);
        int at = indexOfId(list, s.id);
        int to = at + delta;
        if (at < 0 || to < 0 || to >= list.size()) {
            return false;
        }
        List<String> ids = idsOf(list);
        if (!moveList(ids, at, to)) {
            return false;
        }
        writeOrder(c, ids);
        return true;
    }

    /** Moves one library entry to a 1-based position and stores the new order. */
    public static boolean setSlotIndex(Context c, Slot s, int oneBased) {
        if (s == null) {
            return false;
        }
        List<Slot> list = listSlots(c);
        int at = indexOfId(list, s.id);
        if (at < 0) {
            return false;
        }
        int to = oneBased - 1;
        if (to < 0) {
            to = 0;
        }
        if (to >= list.size()) {
            to = list.size() - 1;
        }
        if (to == at) {
            return false;
        }
        List<String> ids = idsOf(list);
        if (!moveList(ids, at, to)) {
            return false;
        }
        writeOrder(c, ids);
        return true;
    }

    private static void addSlots(List<Slot> out, File root, final boolean enabled) {
        if (root == null || !root.isDirectory()) {
            return;
        }
        File[] kids = root.listFiles();
        if (kids == null) {
            return;
        }
        Arrays.sort(kids, new Comparator<File>() {
            public int compare(File a, File b) {
                return a.getName().compareToIgnoreCase(b.getName());
            }
        });
        for (int i = 0; i < kids.length; i++) {
            File f = kids[i];
            if (f.getName().startsWith(".") || !hasData(f)) {
                continue;
            }
            Slot s = new Slot();
            s.dir = f;
            s.enabled = enabled;
            s.id = f.getName();
            s.name = readName(f);
            if (s.name.length() == 0) {
                s.name = metaName(f);
            }
            s.files = countFiles(f);
            s.bytes = dirSize(f);
            out.add(s);
        }
    }

    public static String readName(File dir) {
        if (dir == null || !dir.isDirectory()) {
            return "";
        }
        File mt = findFile(dir, "mod.txt", 2);
        if (mt != null) {
            try {
                String n = tagGet(readText(new FileInputStream(mt)), "name");
                if (n != null && n.length() > 0) {
                    return n;
                }
            } catch (Throwable ignored) {
            }
        }
        File mj = findFile(dir, "mod.json", 2);
        if (mj != null) {
            try {
                String n = jsonGet(readText(new FileInputStream(mj)), "name");
                if (n != null && n.length() > 0) {
                    return n;
                }
            } catch (Throwable ignored) {
            }
        }
        return "";
    }

    private static File findFile(File dir, String name, int depth) {
        File f = new File(dir, name);
        if (f.isFile()) {
            return f;
        }
        if (depth <= 0) {
            return null;
        }
        File[] kids = dir.listFiles();
        if (kids == null) {
            return null;
        }
        for (int i = 0; i < kids.length; i++) {
            File k = kids[i];
            if (k.isDirectory() && !k.getName().startsWith(".")) {
                File r = findFile(k, name, depth - 1);
                if (r != null) {
                    return r;
                }
            }
        }
        return null;
    }

    public static long dirSize(File f) {
        if (f == null) {
            return 0;
        }
        if (f.isFile()) {
            return f.length();
        }
        long n = 0;
        File[] kids = f.listFiles();
        if (kids != null) {
            for (int i = 0; i < kids.length; i++) {
                n += dirSize(kids[i]);
            }
        }
        return n;
    }

    public static String mb(long bytes) {
        return String.format(Locale.US, "%.1f MB", Double.valueOf(bytes / 1048576.0));
    }

    public static boolean setEnabled(Context c, Slot s, boolean on) {
        if (s == null || s.enabled == on) {
            return s != null;
        }
        File lib = disabledRoot(c);
        File active = modRoot(c);
        if (lib == null || active == null) {
            return false;
        }
        try {
            String id = s.id == null || s.id.length() == 0 ? "mod" : s.id;
            if (on) {
                String cur = enabledId(c);
                if (cur.length() > 0 && !cur.equals(id)) {
                    moveData(active, new File(lib, cur));
                }
                if (!moveData(s.dir, active)) {
                    return false;
                }
                setEnabledId(c, id);
                s.dir = active;
                s.enabled = true;
                return true;
            }
            if (!moveData(active, new File(lib, id))) {
                return false;
            }
            setEnabledId(c, "");
            s.dir = new File(lib, id);
            s.enabled = false;
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    public static String importMod(Context c, InputStream in, String suggestedName) {
        File root = disabledRoot(c);
        if (root == null) {
            return "fail";
        }
        String r = installZip(in, root, suggestedName);
        if ("ok".equals(r)) {
            LogStore.event(c, "import mod -> " + DISABLED_DIR + "/" + lastInstalledId);
        }
        return r;
    }

    public static boolean deleteSlot(Context c, Slot s) {
        if (s == null || s.dir == null) {
            return false;
        }
        boolean ok = deleteTree(s.dir);
        if (s.enabled) {
            setEnabledId(c, "");
            // The library folder of the active mod only holds its metadata at this point.
            File lib = disabledRoot(c);
            if (lib != null && s.id != null && s.id.length() > 0) {
                deleteTree(new File(lib, s.id));
            }
        }
        File pack = packDir(c, s.id);
        if (pack != null) {
            deleteTree(pack);
        }
        LogStore.event(c, "delete mod " + (s.id == null ? "?" : s.id) + " -> " + ok);
        return ok;
    }

    public static File backupRoot(File modRoot, String id) {
        return new File(new File(modRoot, BACKUP_DIR), id);
    }

    private static boolean backup(File modRoot, String id) {
        File cur = new File(modRoot, id);
        if (!cur.isDirectory()) {
            return true;
        }
        File dst = new File(backupRoot(modRoot, id), ts() + "_" + System.currentTimeMillis() % 1000);
        if (!dst.mkdirs()) {
            return false;
        }
        try {
            copyTree(cur, dst);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    private static void copyTree(File src, File dst) throws IOException {
        File[] kids = src.listFiles();
        if (kids == null) {
            return;
        }
        for (int i = 0; i < kids.length; i++) {
            File k = kids[i];
            File d = new File(dst, k.getName());
            if (k.isDirectory()) {
                if (!d.mkdirs() && !d.isDirectory()) {
                    throw new IOException("mkdir " + d);
                }
                copyTree(k, d);
            } else {
                copyFile(k, d);
            }
        }
    }

    /** Warning codes recorded by the most recent installZip call (see ModPack.WARN_*). */
    public static final List<String> lastWarnings = new ArrayList<String>();

    /** Detail of the last rejected package (field, entry or archive path), or "". */
    public static String lastErrorDetail = "";

    /**
     * Installs one archive as a mod package (spec 0.1.0, section 9): the archive is inspected
     * first; a rule violation rejects the whole archive and leaves the library untouched.
     * An archive without Mod_Information.toml is a legacy package, imported with the warning
     * meta_missing under its archive file name as identity.
     * Returns "ok" or "fail:<code>" (code is one of ModPack.ERR_*).
     */
    public static String installZip(InputStream in, File modRoot, String suggestedName) {
        lastInstalledIds.clear();
        lastInstalledId = "";
        lastWarnings.clear();
        lastErrorDetail = "";
        if (modRoot == null) {
            return "fail:" + ModPack.ERR_SAVE;
        }
        byte[] all;
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            copy(in, bos);
            in.close();
            all = bos.toByteArray();
        } catch (Throwable t) {
            return "fail:" + ModPack.ERR_BADZIP;
        }
        ModPack.Package pk = ModPack.inspect(all);
        lastWarnings.addAll(pk.warnings);
        if (pk.error.length() > 0) {
            lastErrorDetail = pk.detail;
            return "fail:" + pk.error;
        }
        return installPackage(all, pk, modRoot, suggestedName);
    }

    /** File name part of a source name: no folders, kept with its extension for display. */
    private static String archiveFileName(String suggestedName) {
        String base = suggestedName == null ? "" : suggestedName.trim();
        int slash = Math.max(base.lastIndexOf('/'), base.lastIndexOf('\\'));
        if (slash >= 0) {
            base = base.substring(slash + 1);
        }
        return safeName(base);
    }

    private static String baseName(String suggestedName) {
        String base = suggestedName == null ? "" : suggestedName.trim();
        int slash = Math.max(base.lastIndexOf('/'), base.lastIndexOf('\\'));
        if (slash >= 0) {
            base = base.substring(slash + 1);
        }
        int dot = base.lastIndexOf('.');
        if (dot > 0) {
            base = base.substring(0, dot);
        }
        return safeName(base);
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

    private static File packRoot(File modRoot) {
        File dir = new File(modRoot, PACK_DIR);
        if (!dir.isDirectory() && !dir.mkdirs()) {
            return null;
        }
        return dir;
    }

    /** Library folder holding the package files (metadata, docs) of one mod, or null. */
    public static File packDir(Context c, String id) {
        File root = disabledRoot(c);
        if (root == null || id == null || id.length() == 0) {
            return null;
        }
        return new File(new File(root, PACK_DIR), id);
    }

    /**
     * Library folder that holds the metadata of a slot. For the active mod the payload sits in
     * Mod/ while its metadata stays in the library folder named by its id.
     */
    public static File libDir(Context c, Slot s) {
        if (s == null) {
            return null;
        }
        if (!s.enabled) {
            return s.dir;
        }
        File root = disabledRoot(c);
        if (root == null || s.id == null || s.id.length() == 0) {
            return null;
        }
        return new File(root, s.id);
    }

    /**
     * Writes the payload to payloadTmp (relative names, root files directly inside it) and the
     * package files to packTmp (archive-relative names, same layout as in the archive).
     * Junk entries and files outside the payload root are skipped. Returns true only when the
     * payload root holds mod.txt.
     */
    private static boolean extractSpec(byte[] all, ModPack.Package pk, File payloadTmp, File packTmp) {
        String root = pk.payloadRoot == null ? "" : pk.payloadRoot;
        List<String> keep = pk.keep;
        List<String> junk = new ArrayList<String>();
        for (int i = 0; i < pk.entries.size(); i++) {
            ModPack.Entry en = pk.entries.get(i);
            if (en.junk && !en.dir) {
                junk.add(en.name);
            }
        }
        try {
            ZipInputStream zin = new ZipInputStream(new ByteArrayInputStream(all));
            try {
                ZipEntry ze;
                while ((ze = zin.getNextEntry()) != null) {
                    String norm = ModPack.normEntry(ze.getName());
                    if (norm == null || ze.isDirectory() || norm.endsWith("/") || junk.contains(norm)) {
                        zin.closeEntry();
                        continue;
                    }
                    File out = null;
                    if (keep.contains(norm)) {
                        out = new File(packTmp, norm);
                    } else if (root.length() == 0) {
                        out = new File(payloadTmp, norm);
                    } else if (norm.startsWith(root)) {
                        String rel = norm.substring(root.length());
                        if (rel.length() > 0) {
                            out = new File(payloadTmp, rel);
                        }
                    }
                    if (out != null) {
                        File parent = out.getParentFile();
                        if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
                            zin.closeEntry();
                            return false;
                        }
                        FileOutputStream fos = new FileOutputStream(out);
                        try {
                            copy(zin, fos);
                        } finally {
                            fos.close();
                        }
                    }
                    zin.closeEntry();
                }
            } finally {
                zin.close();
            }
            return pk.modTxt.length() > 0 && hasModTxt(payloadTmp);
        } catch (Throwable t) {
            return false;
        }
    }

    /** True when dir directly holds a mod.txt (ASCII case-insensitive). */
    private static boolean hasModTxt(File dir) {
        File[] kids = dir == null ? null : dir.listFiles();
        if (kids == null) {
            return false;
        }
        for (int i = 0; i < kids.length; i++) {
            if (kids[i].isFile() && "mod.txt".equalsIgnoreCase(kids[i].getName())) {
                return true;
            }
        }
        return false;
    }

    private static boolean moveDir(File src, File dst) {
        if (dst.exists()) {
            deleteTree(dst);
        }
        if (src.renameTo(dst)) {
            return true;
        }
        if (!dst.mkdirs() && !dst.isDirectory()) {
            return false;
        }
        try {
            copyTree(src, dst);
            return true;
        } catch (Throwable t) {
            deleteTree(dst);
            return false;
        }
    }

    /** Identity of a package when the metadata id is absent or not accepted: name + archive file name. */
    private static String pairKey(String name, String archiveBase) {
        String n = safeName(name);
        if (n.length() > 48) {
            n = n.substring(0, 48);
        }
        String b = safeName(archiveBase);
        if (b.length() > 48) {
            b = b.substring(0, 48);
        }
        String key = n;
        if (b.length() > 0) {
            key = key.length() > 0 ? n + "_" + b : b;
        }
        return key;
    }

    /** Fields of a legacy mod.json that are useful for display only (never the identity). */
    private static void fillLegacyDisplay(ModEntry e, File dst) {
        File j = new File(dst, "mod.json");
        if (!j.isFile()) {
            return;
        }
        try {
            String text = readText(new FileInputStream(j));
            String d = jsonGet(text, "description");
            if (d.length() > 0) {
                e.description = d;
            }
        } catch (Throwable ignored) {
        }
    }

    /**
     * Installs an inspected package (spec or legacy). The payload goes to <modRoot>/<key>/,
     * the package files (metadata, README.md, LICENSE, DOCS) to <packRoot>/<key>/.
     */
    private static String installPackage(byte[] all, ModPack.Package pk, File modRoot, String suggestedName) {
        File tmp = new File(modRoot, ".tmp_" + System.currentTimeMillis());
        try {
            File payloadTmp = new File(tmp, "payload");
            File packTmp = new File(tmp, "pack");
            if (!payloadTmp.mkdirs() || !packTmp.mkdirs()) {
                deleteTree(tmp);
                return "fail:" + ModPack.ERR_SAVE;
            }
            if (!extractSpec(all, pk, payloadTmp, packTmp)) {
                deleteTree(tmp);
                return "fail:" + ModPack.ERR_SAVE;
            }
            String base = baseName(suggestedName);
            String archive = archiveFileName(suggestedName);
            String key = "";
            if (pk.idAccepted) {
                key = pk.id;
            } else if (pk.spec) {
                key = pairKey(pk.name, base);
            } else {
                key = base;
            }
            if (key.length() == 0) {
                key = "mod";
            }
            if (key.length() > 100) {
                key = key.substring(0, 100);
            }
            File packRootDir = packRoot(modRoot);
            if (packRootDir == null) {
                deleteTree(tmp);
                return "fail:" + ModPack.ERR_SAVE;
            }
            File packDst = new File(packRootDir, key);
            if (pk.keep.size() > 0) {
                if (!moveDir(packTmp, packDst)) {
                    deleteTree(tmp);
                    return "fail:" + ModPack.ERR_SAVE;
                }
            } else {
                deleteTree(packDst);
            }
            backup(modRoot, key);
            if (!moveDir(payloadTmp, new File(modRoot, key))) {
                deleteTree(tmp);
                return "fail:" + ModPack.ERR_SAVE;
            }
            deleteTree(tmp);
            File dst = new File(modRoot, key);
            ModEntry e = new ModEntry();
            e.id = key;
            e.archive = archive;
            e.idAccepted = pk.idAccepted;
            String nm = readName(dst);
            if (nm.length() == 0) {
                nm = pk.spec ? pk.name : base;
            }
            if (nm.length() == 0) {
                nm = key;
            }
            e.name = nm;
            e.version = pk.spec ? pk.versionName : "";
            e.versionCode = pk.spec ? pk.versionCode : -1;
            e.specVersion = pk.specVersion;
            e.gameVersion = pk.spec ? pk.gvTarget : "";
            e.gameMin = pk.gvMin;
            e.gameMax = pk.gvMax;
            e.gameDev = pk.gvDev;
            e.authors = join(pk.authors, ", ");
            e.license = pk.license;
            e.description = pk.description;
            e.type = pk.spec ? "modpack" : "legacy";
            if (!pk.spec) {
                fillLegacyDisplay(e, dst);
            }
            e.warnings = join(pk.warnings, ",");
            finishInstall(e, dst, modRoot, "file:" + suggestedName);
            lastInstalledIds.add(key);
            lastInstalledId = key;
            writeIndex(modRoot);
            return "ok";
        } catch (Throwable t) {
            deleteTree(tmp);
            return "fail:" + ModPack.ERR_SAVE;
        }
    }

    /**
     * Folders that directly contain mod.txt, at most four levels below tree.
     * The search does not descend into a folder it already accepted; a folder that
     * contains another accepted folder is dropped in favour of the outer one.
     */
    public static List<File> findModRoots(File tree) {
        final List<File> found = new ArrayList<File>();
        collectModRoots(tree, 4, found);
        List<File> out = new ArrayList<File>();
        for (int i = 0; i < found.size(); i++) {
            File f = found.get(i);
            boolean nested = false;
            for (int j = 0; j < found.size(); j++) {
                if (i != j && isInside(f, found.get(j))) {
                    nested = true;
                    break;
                }
            }
            if (!nested) {
                out.add(f);
            }
        }
        return out;
    }

    private static void collectModRoots(File dir, int depth, List<File> out) {
        if (dir == null || !dir.isDirectory() || depth < 0) {
            return;
        }
        if (new File(dir, "mod.txt").isFile()) {
            out.add(dir);
            return;
        }
        File[] kids = dir.listFiles();
        if (kids == null) {
            return;
        }
        Arrays.sort(kids, new Comparator<File>() {
            public int compare(File a, File b) {
                return a.getName().compareToIgnoreCase(b.getName());
            }
        });
        for (int i = 0; i < kids.length; i++) {
            File k = kids[i];
            if (k.isDirectory() && !k.getName().startsWith(".") && !isJunkName(k.getName())) {
                collectModRoots(k, depth - 1, out);
            }
        }
    }

    private static boolean isInside(File child, File parent) {
        File p = child;
        while (p != null) {
            if (p.equals(parent)) {
                return true;
            }
            p = p.getParentFile();
        }
        return false;
    }

    /** Appends _2, _3 ... until the id is free among ids used by the same archive. */
    private static String uniqueId(File modRoot, String id, List<String> used) {
        String candidate = id;
        int n = 2;
        while (used.contains(candidate)) {
            candidate = id + "_" + n;
            n++;
        }
        return candidate;
    }

    private static boolean isJunkName(String name) {
        if (name == null) {
            return false;
        }
        return "__MACOSX".equals(name) || ".DS_Store".equals(name) || "Thumbs.db".equals(name)
                || "desktop.ini".equals(name) || name.equalsIgnoreCase("__MACOSX");
    }

    private static boolean isJunkPath(String name) {
        if (name == null) {
            return false;
        }
        String[] parts = name.split("/");
        for (int i = 0; i < parts.length; i++) {
            if (isJunkName(parts[i])) {
                return true;
            }
        }
        return false;
    }

    private static ModEntry readModJson(File dir) {
        ModEntry e = new ModEntry();
        File j = new File(dir, "mod.json");
        if (j.isFile()) {
            try {
                FileInputStream in = new FileInputStream(j);
                String text = readText(in);
                e.id = safeName(jsonGet(text, "id"));
                e.name = jsonGet(text, "name");
                e.version = jsonGet(text, "version");
                e.gameVersion = jsonGet(text, "gameVersion");
                e.type = jsonGet(text, "type");
                e.description = jsonGet(text, "description");
            } catch (Throwable ignored) {
            }
        }

        if (e.id == null || e.id.length() == 0 || e.name == null || e.name.length() == 0) {
            File mt = new File(dir, "mod.txt");
            if (mt.isFile()) {
                try {
                    String txt = readText(new FileInputStream(mt));
                    String nm = tagGet(txt, "name");
                    String au = tagGet(txt, "author");
                    if (e.name == null || e.name.length() == 0) {
                        e.name = nm;
                    }
                    if (e.id == null || e.id.length() == 0) {
                        e.id = safeName(nm);
                    }
                    if (e.description == null || e.description.length() == 0) {
                        e.description = au == null || au.length() == 0 ? "" : ("by " + au);
                    }
                    if (e.type == null || e.type.length() == 0) {
                        e.type = "mod.txt";
                    }
                } catch (Throwable ignored) {
                }
            }
        }
        if (e.name == null || e.name.length() == 0) {
            e.name = e.id;
        }
        return e;
    }

    public static String tagGet(String text, String tag) {
        if (text == null || tag == null) {
            return "";
        }
        try {
            java.util.regex.Matcher m = java.util.regex.Pattern.compile(
                    "<" + tag + "\\s*>\\s*([^<]*)", java.util.regex.Pattern.CASE_INSENSITIVE).matcher(text);
            if (m.find()) {
                return m.group(1).trim();
            }
        } catch (Throwable ignored) {
        }
        return "";
    }

    private static void finishInstall(ModEntry e, File dst, File modRoot, String source) {
        e.source = source;
        e.installedTime = now();
        e.installed = true;
        e.files = countFiles(dst);
        writeMeta(dst, e);
        writeIndex(modRoot);
    }

    public static int extractZip(InputStream raw, File dst, boolean stripRoot) {
        int count = 0;
        try {
            byte[] all = null;
            if (stripRoot) {
                ByteArrayOutputStream bos = new ByteArrayOutputStream();
                copy(raw, bos);
                raw.close();
                all = bos.toByteArray();
                String root = commonRoot(all);
                if (root != null) {
                    all = stripPrefix(all, root);
                }
            }
            ZipInputStream zin = new ZipInputStream(
                    all != null ? new java.io.ByteArrayInputStream(all) : raw);
            ZipEntry ze;
            while ((ze = zin.getNextEntry()) != null) {
                String name = ze.getName().replace('\\', '/');
                if (name.startsWith("/")) {
                    name = name.substring(1);
                }
                if (name.length() == 0 || name.contains("..") || isJunkPath(name)) {
                    zin.closeEntry();
                    continue;
                }
                File out = new File(dst, name);
                String canDst = dst.getCanonicalPath();
                String canOut = out.getCanonicalPath();
                if (!canOut.startsWith(canDst)) {
                    zin.closeEntry();
                    continue;
                }
                if (ze.isDirectory()) {
                    out.mkdirs();
                } else {
                    File parent = out.getParentFile();
                    if (parent != null && !parent.isDirectory()) {
                        parent.mkdirs();
                    }
                    FileOutputStream fos = new FileOutputStream(out);
                    try {
                        copy(zin, fos);
                    } finally {
                        fos.close();
                    }
                    count++;
                }
                zin.closeEntry();
            }
            zin.close();
        } catch (Throwable ignored) {
        }
        return count;
    }

    private static String commonRoot(byte[] zip) {
        try {
            java.util.zip.ZipInputStream zin =
                    new java.util.zip.ZipInputStream(new java.io.ByteArrayInputStream(zip));
            String root = null;
            ZipEntry ze;
            while ((ze = zin.getNextEntry()) != null) {
                String n = ze.getName().replace('\\', '/');
                int slash = n.indexOf('/');
                zin.closeEntry();
                if (slash <= 0) {
                    return null;
                }
                String head = n.substring(0, slash);
                if (root == null) {
                    root = head;
                } else if (!root.equals(head)) {
                    return null;
                }
            }
            zin.close();
            return root;
        } catch (Throwable t) {
            return null;
        }
    }

    private static byte[] stripPrefix(byte[] zip, String prefix) throws IOException {
        File tmpIn = File.createTempFile("ffm", ".zip");
        FileOutputStream fos = new FileOutputStream(tmpIn);
        fos.write(zip);
        fos.close();
        File tmpOut = File.createTempFile("ffm", ".out");
        java.util.zip.ZipInputStream zin =
                new java.util.zip.ZipInputStream(new FileInputStream(tmpIn));
        java.util.zip.ZipOutputStream zos = new java.util.zip.ZipOutputStream(new FileOutputStream(tmpOut));
        byte[] buf = new byte[65536];
        ZipEntry ze;
        try {
            while ((ze = zin.getNextEntry()) != null) {
                String n = ze.getName().replace('\\', '/');
                if (!n.startsWith(prefix + "/")) {
                    zin.closeEntry();
                    continue;
                }
                String nn = n.substring(prefix.length() + 1);
                if (nn.length() == 0) {
                    zin.closeEntry();
                    continue;
                }
                ZipEntry out = new ZipEntry(nn);
                zos.putNextEntry(out);
                int k;
                while ((k = zin.read(buf)) > 0) {
                    zos.write(buf, 0, k);
                }
                zos.closeEntry();
                zin.closeEntry();
            }
        } finally {
            zos.close();
            zin.close();
            tmpIn.delete();
        }
        FileInputStream in = new FileInputStream(tmpOut);
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        copy(in, bos);
        in.close();
        tmpOut.delete();
        return bos.toByteArray();
    }

    public static void writeIndex(File modRoot) {
        if (modRoot == null) {
            return;
        }
        try {
            List<ModEntry> list = listInstalled(modRoot);
            StringBuilder sb = new StringBuilder();
            sb.append("{\n  \"manager\": \"Firefight Mod Manager\",\n  \"root\": \"")
                    .append(esc(modRoot.getAbsolutePath())).append("\",\n  \"updated\": \"")
                    .append(now()).append("\",\n  \"mods\": [\n");
            for (int i = 0; i < list.size(); i++) {
                ModEntry e = list.get(i);
                sb.append("    {\"id\": \"").append(esc(e.id)).append("\", \"name\": \"").append(esc(e.name))
                        .append("\", \"version\": \"").append(esc(e.version)).append("\", \"gameVersion\": \"")
                        .append(esc(e.gameVersion)).append("\", \"type\": \"").append(esc(e.type))
                        .append("\", \"files\": ").append(e.files).append(", \"source\": \"").append(esc(e.source))
                        .append("\", \"installed\": \"").append(esc(e.installedTime)).append("\"}");
                if (i + 1 < list.size()) {
                    sb.append(',');
                }
                sb.append('\n');
            }
            sb.append("  ]\n}\n");
            FileOutputStream out = new FileOutputStream(new File(modRoot, INDEX), false);
            out.write(sb.toString().getBytes("UTF-8"));
            out.close();
        } catch (Throwable ignored) {
        }
    }

    private static String esc(String s) {
        if (s == null) {
            return "";
        }
        return s.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    public static String describe(ModEntry e) {
        StringBuilder sb = new StringBuilder();
        sb.append("id: ").append(e.id).append('\n');
        sb.append("name: ").append(e.name).append('\n');
        sb.append("version: ").append(e.version.length() == 0 ? "-" : e.version).append('\n');
        sb.append("gameVersion: ").append(e.gameVersion.length() == 0 ? "-" : e.gameVersion).append('\n');
        sb.append("type: ").append(e.type.length() == 0 ? "-" : e.type).append('\n');
        sb.append("files: ").append(e.files).append('\n');
        sb.append("source: ").append(e.source).append('\n');
        if (e.installedTime.length() > 0) {
            sb.append("installed: ").append(e.installedTime).append('\n');
        }
        if (e.description.length() > 0) {
            sb.append("description: ").append(e.description).append('\n');
        }
        return sb.toString();
    }
}
