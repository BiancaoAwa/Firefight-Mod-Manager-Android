package com.windowsgames.firefight;

import android.content.Context;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Custom map folder and the single list order (0.2.0 list model).
 *
 * A map lives in <external files>/Custom Maps/<CODE>/. The manager keeps ONE order for all
 * maps in Custom Maps/.ffm-map-order (one code per line). The game reads
 * CustomMapCodeNames.txt, which is only a projection of that order:
 *   - an enabled map = its code is present in the code table;
 *   - the code lines are the enabled maps in list order;
 *   - comment / blank lines keep their text and relative position (writeCodes).
 * Reordering the list therefore reorders the load order in the same step; enabling a map adds
 * it to the projection, disabling removes it (the folder stays). At most MAX_LOAD maps can be
 * enabled at once.
 */

public final class MapImporter {

    public static final String DIR = "Custom Maps";
    public static final String CODES = "CustomMapCodeNames.txt";
    /** The list order = load order, one code per line; the code table is its projection. */
    public static final String ORDER = ".ffm-map-order";
    /** The game loads at most this many listed maps. */
    public static final int MAX_LOAD = 27;
    /** Limits for one map zip: enough for real maps, small enough against zip bombs. */
    public static final int MAX_ZIP_ENTRIES = 4096;
    public static final long MAX_ZIP_ENTRY_BYTES = 256L * 1024 * 1024;
    public static final long MAX_ZIP_TOTAL_BYTES = 512L * 1024 * 1024;

    private static final Pattern CODE = Pattern.compile("^[A-Za-z0-9]{4}$");

    private MapImporter() {
    }

    public static class MapEntry {
        public String code = "";
        public File dir;
        public int files;
        public long bytes;

        public boolean present;

        public boolean listed;

        public String name = "";

        public String label() {
            return code;
        }

        public String display(Context c) {
            if (name != null && name.length() > 0) {
                String s = ModImporter.cleanDisplay(name);
                if (s.length() > 0) {
                    return s;
                }
            }
            return ModImporter.cleanDisplay(code);
        }

        public String sizeText() {
            return human(bytes);
        }

        public String state(Context c) {
            if (present && listed) {
                return L10n.t(c, "mm_state_enabled", "enabled");
            }
            if (present) {
                return L10n.t(c, "mm_state_disabled", "disabled");
            }
            return L10n.t(c, "map_state_missing", "folder missing");
        }
    }

    public static String mapName(File dir, String code) {
        if (dir == null || code == null || code.length() == 0) {
            return "";
        }
        File f = scenariosFile(dir, code);
        if (f == null || !f.isFile()) {
            return "";
        }
        try {
            String t = readText(new FileInputStream(f));
            // Shared <name> reader: skips XML comments, accepts CDATA / attributes / entities,
            // rejects prefix matches such as <names>, and cleans display controls.
            String s = ModImporter.tagGet(t, "name");
            if (s.length() > 0) {
                return s;
            }
        } catch (Throwable ignored) {
        }
        return "";
    }

    public static File scenariosFile(File dir, String code) {
        if (dir == null || code == null) {
            return null;
        }
        String[] exts = {".txt", ".dat"};
        for (int i = 0; i < exts.length; i++) {
            File f = new File(dir, code + "-scenarios" + exts[i]);
            if (f.isFile()) {
                return f;
            }
        }
        File[] kids = dir.listFiles();
        if (kids != null) {
            String want = (code + "-scenarios").toLowerCase(Locale.US);
            for (int i = 0; i < kids.length; i++) {
                String n = kids[i].getName().toLowerCase(Locale.US);
                if (kids[i].isFile() && n.startsWith(want)) {
                    return kids[i];
                }
            }
        }
        return null;
    }

    public static File mapsRoot(Context c) {
        File base = Sandbox.rootOf(c);
        if (base == null) {
            return null;
        }
        File r = new File(base, DIR);
        if (!r.isDirectory() && !r.mkdirs()) {
            return null;
        }
        return r;
    }

    private static File codesFile(Context c) {
        File r = mapsRoot(c);
        return r == null ? null : new File(r, CODES);
    }

    /**
     * All maps: every map folder, in list order (.ffm-map-order, then the code table, then
     * the alphabetical folder order). listed is true when the code is in the code table.
     */
    public static List<MapEntry> listMaps(Context c) {
        Map<String, MapEntry> byCode = new LinkedHashMap<String, MapEntry>();
        File root = mapsRoot(c);
        if (root != null) {
            File[] kids = root.listFiles();
            if (kids != null) {
                Arrays.sort(kids, new Comparator<File>() {
                    public int compare(File a, File b) {
                        return a.getName().compareToIgnoreCase(b.getName());
                    }
                });
                for (int i = 0; i < kids.length; i++) {
                    File f = kids[i];
                    if (!f.isDirectory() || f.getName().startsWith(".")) {
                        continue;
                    }
                    MapEntry e = new MapEntry();
                    e.code = f.getName();
                    e.dir = f;
                    e.present = true;
                    e.files = countFiles(f);
                    e.bytes = sizeOf(f);
                    e.name = mapName(f, e.code);
                    byCode.put(e.code.toUpperCase(Locale.US), e);
                }
            }
        }
        List<String> codes = readCodes(c);
        List<String> order = mergeOrder(readOrder(c), codes, new ArrayList<String>(byCode.keySet()));
        List<MapEntry> out = new ArrayList<MapEntry>();
        for (int i = 0; i < order.size(); i++) {
            MapEntry e = byCode.remove(order.get(i));
            if (e == null) {
                continue;
            }
            e.code = upper(e.code);
            e.listed = codes.contains(e.code);
            out.add(e);
        }
        return out;
    }

    /**
     * Codes of folders that exist, in list order: saved order first, then the code table,
     * then the remaining folder order. Duplicates and absent folders drop out.
     */
    public static List<String> mergeOrder(List<String> saved, List<String> listed, List<String> present) {
        List<String> out = new ArrayList<String>();
        addPresent(saved, present, out);
        addPresent(listed, present, out);
        addPresent(present, present, out);
        return out;
    }

    private static void addPresent(List<String> src, List<String> present, List<String> out) {
        for (int i = 0; i < src.size(); i++) {
            String s = src.get(i);
            if (present.contains(s) && !out.contains(s)) {
                out.add(s);
            }
        }
    }

    /** Codes of folders that exist, in list order (the single order). */
    public static List<String> presentOrder(Context c) {
        List<MapEntry> all = listMaps(c);
        List<String> out = new ArrayList<String>();
        for (int i = 0; i < all.size(); i++) {
            if (all.get(i).present) {
                out.add(all.get(i).code.toUpperCase(Locale.US));
            }
        }
        return out;
    }

    public static List<String> readOrder(Context c) {
        List<String> out = new ArrayList<String>();
        File root = mapsRoot(c);
        if (root == null) {
            return out;
        }
        File f = new File(root, ORDER);
        if (!f.isFile()) {
            return out;
        }
        try {
            return parseOrder(readText(new FileInputStream(f)));
        } catch (Throwable ignored) {
        }
        return out;
    }

    /** Upper-case map codes from a saved-order text, valid and de-duplicated, in file order. */
    static List<String> parseOrder(String text) {
        List<String> out = new ArrayList<String>();
        String s = ModImporter.stripBom(text);
        if (s == null || s.length() == 0) {
            return out;
        }
        String[] lines = s.split("\n");
        for (int i = 0; i < lines.length; i++) {
            String code = lines[i].replace("\r", "").trim().toUpperCase(Locale.US);
            if (CODE.matcher(code).matches() && !out.contains(code)) {
                out.add(code);
            }
        }
        return out;
    }

    private static void writeOrder(Context c, List<String> codes) {
        File root = mapsRoot(c);
        if (root == null) {
            return;
        }
        try {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < codes.size(); i++) {
                sb.append(codes.get(i)).append('\n');
            }
            writeText(new File(root, ORDER), sb.toString());
        } catch (Throwable ignored) {
        }
    }

    /** Enabled maps in list order: codes from the code table that have a folder. */
    public static List<String> listedPresent(Context c) {
        Set<String> codes = new HashSet<String>(readCodes(c));
        List<String> order = presentOrder(c);
        List<String> out = new ArrayList<String>();
        for (int i = 0; i < order.size(); i++) {
            if (codes.contains(order.get(i))) {
                out.add(order.get(i));
            }
        }
        return out;
    }

    /** Number of enabled maps that have a folder. */
    public static int loadCount(Context c) {
        return listedPresent(c).size();
    }

    /** 1-based load position of a map among the enabled maps (list order), -1 when disabled. */
    public static int loadIndexOf(Context c, String code) {
        int at = listedPresent(c).indexOf(upper(code));
        return at < 0 ? -1 : at + 1;
    }

    /**
     * Writes the single order and its projection: the code table receives the enabled codes
     * (enabledSet) in list order, comment and blank lines keep their place.
     */
    private static boolean writeProjection(Context c, List<String> presentOrder, Set<String> enabledSet) {
        writeOrder(c, presentOrder);
        List<String> want = new ArrayList<String>();
        for (int i = 0; i < presentOrder.size(); i++) {
            String code = presentOrder.get(i);
            if (enabledSet.contains(code)) {
                want.add(code);
            }
        }
        return writeCodes(c, want);
    }

    /** Stores a new list order and immediately projects it onto the code table. */
    private static boolean applyOrder(Context c, List<String> order) {
        Set<String> en = new HashSet<String>(readCodes(c));
        return writeProjection(c, order, en);
    }

    /** Moves one element inside a list; false when the move is a no-op or out of range. */
    public static boolean moveIn(List<String> list, int from, int to) {
        if (list == null || from < 0 || to < 0 || from >= list.size() || to >= list.size() || from == to) {
            return false;
        }
        list.add(to, list.remove(from));
        return true;
    }

    /** Moves one map delta places in the list order (negative is up); load order follows. */
    public static boolean moveMap(Context c, String code, int delta) {
        List<String> order = presentOrder(c);
        int at = order.indexOf(upper(code));
        if (!moveIn(order, at, at + delta)) {
            return false;
        }
        return applyOrder(c, order);
    }

    /** Moves one map to a 1-based list position; load order follows. */
    public static boolean setMapIndex(Context c, String code, int oneBased) {
        return moveMapTo(c, code, oneBased - 1);
    }

    /** Moves one map to a 0-based list position; load order follows. */
    public static boolean moveMapTo(Context c, String code, int toIndex) {
        List<String> order = presentOrder(c);
        int at = order.indexOf(upper(code));
        if (at < 0) {
            return false;
        }
        int to = toIndex;
        if (to < 0) {
            to = 0;
        }
        if (to >= order.size()) {
            to = order.size() - 1;
        }
        if (!moveIn(order, at, to)) {
            return false;
        }
        return applyOrder(c, order);
    }

    /**
     * Enables or disables a map: the code is added to / removed from the code-table
     * projection (keeping list order). Enabling past MAX_LOAD returns false.
     */
    public static boolean setEnabled(Context c, String code, boolean on) {
        code = upper(code);
        List<String> order = presentOrder(c);
        if (code.length() != 4 || !order.contains(code)) {
            return false;
        }
        Set<String> en = new HashSet<String>(readCodes(c));
        if (on) {
            if (!en.contains(code)) {
                int count = 0;
                for (int i = 0; i < order.size(); i++) {
                    if (en.contains(order.get(i))) {
                        count++;
                    }
                }
                if (count >= MAX_LOAD) {
                    return false;
                }
                en.add(code);
            }
        } else {
            en.remove(code);
        }
        return writeProjection(c, order, en);
    }

    /** Compatibility: registers a code by enabling it. */
    public static boolean registerCode(Context c, String code) {
        return setEnabled(c, code, true);
    }

    /** Compatibility: removes a code by disabling it (the folder stays). */
    public static boolean unregisterCode(Context c, String code) {
        if (code == null || code.length() != 4) {
            return false;
        }
        return setEnabled(c, code, false);
    }

    private static String upper(String code) {
        return code == null ? "" : code.toUpperCase(Locale.US);
    }

    /**
     * Rewrites the code table with its code lines in the given order. Lines that carry no
     * code keep their text and their relative position, and a code line keeps its original
     * text. The order of these lines is the load order inside the game.
     */
    public static boolean writeCodes(Context c, List<String> want) {
        File f = codesFile(c);
        if (f == null) {
            return false;
        }
        try {
            String text = f.isFile() ? readText(new FileInputStream(f)) : "";
            writeText(f, rewriteCodes(text, want));
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * New code-table text: code lines follow `want` (keeping their original spelling), all other
     * lines (comments, blanks) keep their text and relative position. A BOM is dropped and a
     * trailing newline is a terminator, not an extra blank line, so rewriting is idempotent.
     */
    static String rewriteCodes(String text, List<String> want) {
        String s = ModImporter.stripBom(text == null ? "" : text);
        String[] lines;
        if (s.length() == 0) {
            lines = new String[0];
        } else {
            int end = s.endsWith("\n") ? s.length() - 1 : s.length();
            lines = s.substring(0, end).split("\n", -1);
        }
        List<String> others = new ArrayList<String>();
        Map<String, String> codeLine = new LinkedHashMap<String, String>();
        for (int i = 0; i < lines.length; i++) {
            String raw = lines[i].replace("\r", "");
            String code = firstCode(raw);
            if (code == null) {
                others.add(raw);
            } else if (!codeLine.containsKey(code)) {
                codeLine.put(code, raw);
            }
        }
        List<String> out = new ArrayList<String>();
        int oi = 0;
        List<String> w = want == null ? new ArrayList<String>() : want;
        Set<String> seen = new HashSet<String>();
        for (int i = 0; i < w.size(); i++) {
            String code = upper(w.get(i));
            if (code.length() == 0 || !seen.add(code)) {
                continue;
            }
            String raw = codeLine.remove(code);
            out.add(raw == null ? code : raw);
            if (oi < others.size()) {
                out.add(others.get(oi));
                oi++;
            }
        }
        while (oi < others.size()) {
            out.add(others.get(oi));
            oi++;
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < out.size(); i++) {
            sb.append(out.get(i)).append('\n');
        }
        return sb.toString();
    }

    public static List<String> readCodes(Context c) {
        List<String> out = new ArrayList<String>();
        File f = codesFile(c);
        if (f == null || !f.isFile()) {
            return out;
        }
        try {
            return parseCodes(readText(new FileInputStream(f)));
        } catch (Throwable ignored) {
        }
        return out;
    }

    /** Codes found in a code-table text, upper case and de-duplicated, in file order. */
    static List<String> parseCodes(String text) {
        List<String> out = new ArrayList<String>();
        String s = ModImporter.stripBom(text);
        if (s == null || s.length() == 0) {
            return out;
        }
        String[] lines = s.split("\n");
        for (int i = 0; i < lines.length; i++) {
            String code = firstCode(lines[i]);
            if (code != null && !out.contains(code)) {
                out.add(code);
            }
        }
        return out;
    }

    private static int enabledCount(List<String> order, Set<String> en) {
        int count = 0;
        for (int i = 0; i < order.size(); i++) {
            if (en.contains(order.get(i))) {
                count++;
            }
        }
        return count;
    }

    /** Code of one code-table line, or null when the line carries none. */
    public static String firstCode(String line) {
        if (line == null) {
            return null;
        }
        String s = line.replace("\r", "").trim();
        if (s.length() == 0 || s.startsWith("//") || s.startsWith("#") || s.startsWith(";")) {
            return null;
        }
        String[] tok = s.split("[\\s,;\\t]+");
        if (tok.length == 0) {
            return null;
        }
        String t = tok[0];
        int cut = -1;
        for (int i = 0; i < t.length(); i++) {
            char ch = t.charAt(i);
            if (ch == '=' || ch == ':' || ch == '|') {
                cut = i;
                break;
            }
        }
        if (cut > 0) {
            t = t.substring(0, cut);
        }
        if (!CODE.matcher(t).matches()) {
            return null;
        }
        return t.toUpperCase(Locale.US);
    }

    private static boolean containsToken(String text, String code) {
        Matcher m = Pattern.compile("(?<![A-Za-z0-9])" + Pattern.quote(code) + "(?![A-Za-z0-9])",
                Pattern.CASE_INSENSITIVE).matcher(text);
        return m.find();
    }

    /**
     * Preview image of a map folder: <CODE>-map.jpg first, then any image whose name
     * contains "map", then any image. Null when the folder has no image.
     */
    public static File mapImage(File dir, String code) {
        if (dir == null || !dir.isDirectory()) {
            return null;
        }
        String up = upper(code);
        if (up.length() > 0) {
            File f = new File(dir, up + "-map.jpg");
            if (f.isFile()) {
                return f;
            }
        }
        File[] kids = dir.listFiles();
        if (kids == null) {
            return null;
        }
        Arrays.sort(kids, new Comparator<File>() {
            public int compare(File a, File b) {
                return a.getName().compareToIgnoreCase(b.getName());
            }
        });
        File any = null;
        File named = null;
        File prefixed = null;
        for (int i = 0; i < kids.length; i++) {
            File k = kids[i];
            if (!k.isFile()) {
                continue;
            }
            String n = k.getName().toLowerCase(Locale.US);
            if (n.endsWith(".jpg") || n.endsWith(".jpeg") || n.endsWith(".png")) {
                if (any == null) {
                    any = k;
                }
                if (n.contains("map")) {
                    if (named == null) {
                        named = k;
                    }
                    if (up.length() > 0 && n.startsWith(up.toLowerCase(Locale.US))) {
                        prefixed = k;
                        break;
                    }
                }
            }
        }
        if (prefixed != null) {
            return prefixed;
        }
        return named != null ? named : any;
    }

    public static String importZip(Context c, InputStream in, String zipName) {
        File root = mapsRoot(c);
        if (root == null) {
            return "fail";
        }
        File tmp = new File(root, ".tmp_" + System.currentTimeMillis() + "_" + (System.nanoTime() & 0xFFFF));
        try {
            if (!tmp.mkdirs() && !tmp.isDirectory()) {
                return "fail";
            }
            if (extractZip(in, tmp) <= 0) {
                deleteTree(tmp);
                return "fail";
            }
            String code = detectCode(tmp, zipName);
            if (code == null) {
                deleteTree(tmp);
                return "nocode";
            }
            File content = unwrap(tmp, code);
            if (!replaceMapFolder(root, code, content)) {
                deleteTree(tmp);
                return "fail";
            }
            deleteTree(tmp);
            List<String> order = presentOrder(c);
            if (!order.contains(code)) {
                order.add(code);
                writeOrder(c, order);
            }
            Set<String> en = new HashSet<String>(readCodes(c));
            boolean on = en.contains(code);
            if (!on && enabledCount(order, en) < MAX_LOAD) {
                int at = order.indexOf(code);
                if (at >= 0) {
                    if (en.add(code)) {
                        on = true;
                    }
                }
            }
            writeProjection(c, order, en);
            LogStore.event(c, "map import " + zipName + " -> " + code + (on ? "" : " (load list full)"));
            return "ok:" + code;
        } catch (Throwable t) {
            deleteTree(tmp);
            return "fail";
        }
    }

    /** True for a single real folder name: no separators, no hidden/internal name, no controls. */
    static boolean safeMapSegment(String code) {
        if (code == null || code.length() == 0 || code.startsWith(".")) {
            return false;
        }
        for (int i = 0; i < code.length(); i++) {
            char ch = code.charAt(i);
            if (ch == '/' || ch == '\\' || ch < 0x20 || ch == 0x7f) {
                return false;
            }
        }
        return true;
    }

    /** Finds the map folder for a code, also when only a different letter case matches on disk. */
    static File findMapDir(File root, String code) {
        if (root == null || !safeMapSegment(code)) {
            return null;
        }
        File exact = new File(root, code);
        if (exact.isDirectory()) {
            return exact;
        }
        File[] kids = root.listFiles();
        if (kids == null) {
            return null;
        }
        for (int i = 0; i < kids.length; i++) {
            File k = kids[i];
            if (k.isDirectory() && !k.getName().startsWith(".") && k.getName().equalsIgnoreCase(code)) {
                return k;
            }
        }
        return null;
    }

    public static String remove(Context c, String code) {
        if (!safeMapSegment(code)) {
            return "fail";
        }
        File root = mapsRoot(c);
        if (root == null) {
            return "fail";
        }
        code = upper(code);
        boolean ok = true;
        File dir = findMapDir(root, code);
        if (dir != null && !deleteTree(dir)) {
            // Keep the order/code projection in sync with the folder that is still on disk.
            LogStore.event(c, "map remove " + code + " -> fail");
            return "fail";
        }
        List<String> order = mergeOrder(readOrder(c), readCodes(c), presentOrder(c));
        order.remove(code);
        Set<String> en = new HashSet<String>(readCodes(c));
        en.remove(code);
        writeProjection(c, order, en);
        LogStore.event(c, "map remove " + code + " -> " + (ok ? "ok" : "fail"));
        return ok ? "ok" : "fail";
    }

    /**
     * Moves the extracted content into root/code, replacing an existing folder regardless of its
     * letter case. The old folder is renamed aside first and restored when placing the new one
     * fails, so a failed replace never leaves the map missing; the aside copy is removed only
     * after the new folder is in place.
     */
    static boolean replaceMapFolder(File root, String code, File content) {
        if (root == null || content == null || !safeMapSegment(code)) {
            return false;
        }
        File existing = findMapDir(root, code);
        File dst = new File(root, code);
        File old = null;
        if (existing != null) {
            File oldDir = new File(root, ".old");
            if (!oldDir.isDirectory() && !oldDir.mkdirs()) {
                return false;
            }
            old = new File(oldDir, code + "-" + System.currentTimeMillis() + "-" + (System.nanoTime() & 0xFFFF));
            if (!existing.renameTo(old)) {
                return false;
            }
        }
        boolean placed = false;
        try {
            if (content.renameTo(dst)) {
                placed = true;
            } else {
                if (!dst.mkdirs() && !dst.isDirectory()) {
                    throw new java.io.IOException("mkdir " + dst);
                }
                copyTree(content, dst);
                placed = true;
            }
        } catch (Throwable t) {
            deleteTree(dst);
            if (existing != null && old != null) {
                if (!old.renameTo(existing)) {
                    try {
                        if (!existing.mkdirs() && !existing.isDirectory()) {
                            return false;
                        }
                        copyTree(old, existing);
                    } catch (Throwable ignored) {
                    }
                }
            }
            return false;
        }
        if (!placed) {
            return false;
        }
        if (old != null) {
            deleteTree(old);
            File oldDir = old.getParentFile();
            if (oldDir != null) {
                String[] rest = oldDir.list();
                if (rest != null && rest.length == 0) {
                    oldDir.delete();
                }
            }
        }
        return true;
    }

    private static File unwrap(File tmp, String code) {
        File[] kids = tmp.listFiles();
        if (kids != null && kids.length == 1 && kids[0].isDirectory()) {
            String n = kids[0].getName();
            if (n.equalsIgnoreCase(code) || !CODE.matcher(n).matches()) {
                return kids[0];
            }
        }
        return tmp;
    }

    public static String detectCode(File dir, String zipName) {
        String fromZip = fromName(zipName);
        String hit = scanForCode(dir, 0);
        if (hit != null) {
            return hit;
        }
        if (fromZip != null && looksLikeMap(dir, 3)) {
            return fromZip;
        }
        return null;
    }

    private static String fromName(String zipName) {
        if (zipName == null) {
            return null;
        }
        String s = zipName;
        int slash = Math.max(s.lastIndexOf('/'), s.lastIndexOf('\\'));
        if (slash >= 0) {
            s = s.substring(slash + 1);
        }
        int dot = s.lastIndexOf('.');
        if (dot > 0) {
            s = s.substring(0, dot);
        }
        s = s.trim();
        if (CODE.matcher(s).matches()) {
            return s.toUpperCase(Locale.US);
        }
        return null;
    }

    private static String scanForCode(File dir, int depth) {
        if (depth > 3) {
            return null;
        }
        File[] kids = dir.listFiles();
        if (kids == null) {
            return null;
        }
        Arrays.sort(kids, new Comparator<File>() {
            public int compare(File a, File b) {
                return a.getName().compareToIgnoreCase(b.getName());
            }
        });

        String own = codeFromContent(kids);
        if (own != null) {
            return own;
        }
        for (int i = 0; i < kids.length; i++) {
            File f = kids[i];
            if (f.isDirectory() && !f.getName().startsWith(".") && !f.getName().equals("__MACOSX")) {
                String name = f.getName();
                if (CODE.matcher(name).matches() && hasPrefixedFile(f, name)) {
                    return name.toUpperCase(Locale.US);
                }
                String inner = scanForCode(f, depth + 1);
                if (inner != null) {
                    return inner;
                }
            }
        }
        return null;
    }

    private static String codeFromContent(File[] kids) {
        for (int i = 0; i < kids.length; i++) {
            String n = kids[i].getName();
            if (n.endsWith("-world.dat") && n.length() > "-world.dat".length()) {
                String code = n.substring(0, n.length() - "-world.dat".length());
                if (CODE.matcher(code).matches()) {
                    return code.toUpperCase(Locale.US);
                }
            }
        }
        return null;
    }

    private static boolean hasPrefixedFile(File dir, String code) {
        File[] kids = dir.listFiles();
        if (kids == null) {
            return false;
        }
        for (int i = 0; i < kids.length; i++) {
            if (kids[i].getName().startsWith(code + "-")) {
                return true;
            }
        }
        return false;
    }

    private static boolean looksLikeMap(File dir, int depth) {
        if (dir == null || !dir.isDirectory() || depth < 0) {
            return false;
        }
        File[] kids = dir.listFiles();
        if (kids == null) {
            return false;
        }
        for (int i = 0; i < kids.length; i++) {
            String n = kids[i].getName();
            if (n.endsWith("-world.dat") || n.endsWith("-map.jpg") || n.endsWith("-contours.png")
                    || n.endsWith(".dat") || n.endsWith(".png") || n.endsWith(".jpg")) {
                return true;
            }
            if (kids[i].isDirectory() && !n.startsWith(".")
                    && !"__MACOSX".equalsIgnoreCase(n) && looksLikeMap(kids[i], depth - 1)) {
                return true;
            }
        }
        return false;
    }

    public static int extractZip(InputStream raw, File dst) throws Exception {
        ZipInputStream zin = new ZipInputStream(raw);
        try {
            int seen = 0;
            int n = 0;
            long total = 0;
            byte[] buf = new byte[8192];
            ZipEntry e;
            while ((e = zin.getNextEntry()) != null) {
                try {
                    seen++;
                    if (seen > MAX_ZIP_ENTRIES) {
                        throw new java.io.IOException("too many map zip entries");
                    }
                    String rawName = e.getName();
                    if (rawName == null || hasZipNameControl(rawName)) {
                        continue;
                    }
                    String typ = rawName.replace('\\', '/');
                    String name = ModPack.normEntry(typ);
                    if (name == null) {
                        // Traversal, absolute paths, drive letters and broken segment names are
                        // dropped instead of being written anywhere outside dst.
                        continue;
                    }
                    if (name.startsWith("__MACOSX/") || name.endsWith(".DS_Store") || name.endsWith("/.DS_Store")) {
                        continue;
                    }
                    File out = new File(dst, name);
                    if (e.isDirectory() || typ.endsWith("/")) {
                        out.mkdirs();
                        continue;
                    }
                    File parent = out.getParentFile();
                    if (parent != null) {
                        parent.mkdirs();
                    }
                    FileOutputStream fos = new FileOutputStream(out);
                    long one = 0;
                    try {
                        int r;
                        while ((r = zin.read(buf)) > 0) {
                            one += r;
                            total += r;
                            if (one > MAX_ZIP_ENTRY_BYTES || total > MAX_ZIP_TOTAL_BYTES) {
                                throw new java.io.IOException("map zip unpacked size limit exceeded");
                            }
                            fos.write(buf, 0, r);
                        }
                    } finally {
                        fos.close();
                    }
                    n++;
                } finally {
                    zin.closeEntry();
                }
            }
            return n;
        } finally {
            try {
                zin.close();
            } catch (Throwable ignored) {
            }
        }
    }

    private static boolean hasZipNameControl(String s) {
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch < 0x20 || ch == 0x7f) {
                return true;
            }
        }
        return false;
    }

    private static String readText(InputStream in) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try {
            byte[] buf = new byte[8192];
            int r;
            while ((r = in.read(buf)) > 0) {
                bos.write(buf, 0, r);
            }
        } finally {
            try {
                in.close();
            } catch (Throwable ignored) {
            }
        }
        return ModImporter.stripBom(new String(bos.toByteArray(), "UTF-8"));
    }

    private static void writeText(File f, String s) throws Exception {
        FileOutputStream out = new FileOutputStream(f, false);
        try {
            out.write(s.getBytes("UTF-8"));
        } finally {
            out.close();
        }
    }

    private static void copyTree(File src, File dst) throws Exception {
        if (src.isDirectory()) {
            dst.mkdirs();
            File[] kids = src.listFiles();
            if (kids != null) {
                for (int i = 0; i < kids.length; i++) {
                    copyTree(kids[i], new File(dst, kids[i].getName()));
                }
            }
        } else {
            File parent = dst.getParentFile();
            if (parent != null) {
                parent.mkdirs();
            }
            FileInputStream in = new FileInputStream(src);
            OutputStream out = new FileOutputStream(dst);
            try {
                byte[] buf = new byte[8192];
                int r;
                while ((r = in.read(buf)) > 0) {
                    out.write(buf, 0, r);
                }
            } finally {
                try {
                    in.close();
                } catch (Throwable ignored) {
                }
                try {
                    out.close();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    public static boolean deleteTree(File f) {
        if (f == null || !f.exists()) {
            return true;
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

    private static long sizeOf(File dir) {
        long n = 0;
        File[] kids = dir.listFiles();
        if (kids == null) {
            return 0;
        }
        for (int i = 0; i < kids.length; i++) {
            n += kids[i].isDirectory() ? sizeOf(kids[i]) : kids[i].length();
        }
        return n;
    }

    public static String human(long bytes) {
        if (bytes < 1024) {
            return bytes + " B";
        }
        if (bytes < 1024L * 1024L) {
            return (bytes / 1024) + " KB";
        }
        return String.format(Locale.US, "%.1f MB", bytes / 1048576.0);
    }

    public static String describe(Context c, MapEntry e) {
        if (e == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        sb.append(L10n.t(c, "map_code", "Map code")).append(": ")
                .append(ModImporter.cleanDisplay(e.code)).append('\n');
        sb.append(L10n.t(c, "map_dir", "Folder")).append(": ")
                .append(e.dir == null ? "-" : ModImporter.cleanDisplay(e.dir.getAbsolutePath())).append('\n');
        sb.append(L10n.t(c, "map_files", "Files")).append(": ").append(e.files)
                .append("  ").append(human(e.bytes)).append('\n');
        sb.append(L10n.t(c, "map_state", "State")).append(": ").append(e.state(c)).append('\n');
        sb.append(L10n.t(c, "map_codesfile", "Code list")).append(": ").append(CODES).append('\n');
        return sb.toString();
    }
}
