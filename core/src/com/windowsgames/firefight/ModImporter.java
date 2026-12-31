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
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Mod library and the derived Mod/ folder the game reads (spec 0.2.0, list model).
 *
 * Layout under <external files>/:
 *   Mod/                              derived overlay: the payloads of all enabled mods copied
 *                                     in list order (later ones overwrite earlier files)
 *   Mod-disabled/<key>/               payload + .ffm-meta of every installed mod (enabled or not)
 *   Mod-disabled/.ffm-pack/<key>/     package files: metadata, README, LICENSE, DOCS
 *   Mod-disabled/.ffm-pack/.bundle/<bundleKey>/   bundle-level README.md / LICENSE
 *   Mod-disabled/.ffm-enabled         enabled library keys, one per line (list model)
 *   Mod-disabled/.ffm-order           the list order = load order, one key per line
 *   Mod-disabled/.backup/<key>/<timestamp>/
 *   Mod-disabled/installed.json
 *
 * Archives are read per package specification 0.2.0 (ModPack, ArchiveSource, BundleReader):
 * a single package, a legacy package or a bundle (up to 32 members, installed member by member).
 * Prerequisite handling (requires) lives in ModDeps.
 */

public final class ModImporter {

    public static final String META = ".ffm-meta";
    public static final String BACKUP_DIR = ".backup";
    public static final String INDEX = "installed.json";
    public static final String ORDER = ".ffm-order";
    public static final String PACK_DIR = ".ffm-pack";
    public static final String BUNDLE_DOCS = ".bundle";
    public static final String TMP_IMPORT = ".tmp_import";
    /** Hidden file in the library root: overlay signature (line 1) and per-file override list. */
    public static final String OVERLAY_REPORT = ".ffm-overlay";
    private static final Object LOCK = new Object();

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
        /** Total payload bytes; -1 until known (0.2.1: cached in .ffm-meta as bytes=). */
        public long bytes = -1;
        /** True when files/bytes came from the .ffm-meta cache instead of a directory walk. */
        public boolean statsCached = false;
        /** True when the metadata id was accepted as the library key. */
        public boolean idAccepted = false;
        public String authors = "";
        public String license = "";
        /** Warning codes of the last import, comma separated (see ModPack.WARN_*). */
        public String warnings = "";
        /** Archive file name of the bundle the mod came from; "" for a single package. */
        public String bundle = "";
        /** Member directory inside that bundle; "" for a single package. */
        public String bundleMember = "";
        /** Prerequisite tokens from the metadata requires array. */
        public List<String> requires = new ArrayList<String>();

        public String label() {
            String n = (name == null || name.length() == 0) ? cleanDisplay(id) : cleanDisplay(name);
            if (version != null && version.length() > 0) {
                return n + "  (v" + cleanDisplay(version) + ")";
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
            if (Character.isHighSurrogate(ch) && i + 1 < s.length()
                    && Character.isLowSurrogate(s.charAt(i + 1))) {
                int cp = Character.toCodePoint(ch, s.charAt(i + 1));
                if (cp >= 0xE0000 && cp <= 0xE007F) {
                    // Unicode tag characters: invisible payload, never part of a file key.
                    sb.append("__");
                    i++;
                    continue;
                }
            }
            if (ch == '/' || ch == '\\' || ch == ':' || ch == '*' || ch == '?' || ch == '"'
                    || ch == '<' || ch == '>' || ch == '|' || ch < ' '
                    || (ch >= 0x7F && ch <= 0x9F) || isBidiControl(ch) || isInvisibleFormat(ch)
                    || ch == '\u2028' || ch == '\u2029') {
                sb.append('_');
            } else {
                sb.append(ch);
            }
        }
        String out = sb.toString().trim();
        while (out.startsWith(".")) {
            out = out.substring(1);
        }
        while (out.endsWith(".")) {
            out = out.substring(0, out.length() - 1);
        }
        return out;
    }

    /** Bidi embedding / override and invisible direction marks: never wanted in names or UI. */
    static boolean isBidiControl(char c) {
        return c == '\u061C' || c == '\u200E' || c == '\u200F'
                || (c >= '\u202A' && c <= '\u202E') || (c >= '\u2066' && c <= '\u2069');
    }

    /** Other invisible BMP format marks that could hide text or break single-line labels. */
    static boolean isInvisibleFormat(char c) {
        return c == '\uFEFF' || c == '\u200B' || c == '\u2060' || c == '\u180E'
                || (c >= '\u2061' && c <= '\u2064') || (c >= '\u206A' && c <= '\u206F')
                || (c >= '\uFFF9' && c <= '\uFFFB');
    }

    /**
     * Text shown in the UI: control characters become spaces, bidi overrides and zero-width
     * no-break marks are dropped, and lone surrogates become U+FFFD, so a crafted metadata
     * name cannot visually reverse or hide the row it is rendered in.
     */
    public static String cleanDisplay(String s) {
        if (s == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder(s.length());
        int n = s.length();
        for (int i = 0; i < n; i++) {
            char c = s.charAt(i);
            if (c == '\n' || c == '\r' || c == '\t' || c == '\u2028' || c == '\u2029') {
                sb.append(' ');
                continue;
            }
            if (c < ' ' || (c >= 0x7F && c <= 0x9F) || isBidiControl(c) || isInvisibleFormat(c)) {
                continue;
            }
            if (Character.isHighSurrogate(c)) {
                if (i + 1 < n && Character.isLowSurrogate(s.charAt(i + 1))) {
                    int cp = Character.toCodePoint(c, s.charAt(i + 1));
                    if (cp >= 0xE0000 && cp <= 0xE007F) {
                        // Unicode tag characters (invisible aside from the characters they encode).
                        i++;
                        continue;
                    }
                    sb.append(c).append(s.charAt(i + 1));
                    i++;
                } else {
                    sb.append('\uFFFD');
                }
                continue;
            }
            if (Character.isLowSurrogate(c)) {
                sb.append('\uFFFD');
                continue;
            }
            sb.append(c);
        }
        return sb.toString();
    }

    /** Truncates to at most max chars without splitting a surrogate pair. */
    static String cut(String s, int max) {
        if (s == null) {
            return "";
        }
        if (s.length() <= max) {
            return s;
        }
        int end = max < 0 ? 0 : max;
        if (end > 0 && Character.isHighSurrogate(s.charAt(end - 1))) {
            end--;
        }
        return s.substring(0, end);
    }

    /**
     * Scans a JSON text and returns the decoded string value of the first "key" member found
     * outside strings; a non-string scalar is returned trimmed as before. Escapes (\" \\ \/
     * \\b \\f \\n \\r \\t \\uXXXX) are decoded and a key name appearing inside another string value
     * is ignored, so a description quoting "name": ... cannot spoof the legacy mod name.
     */
    public static String jsonGet(String text, String key) {
        if (text == null || key == null || key.length() == 0) {
            return "";
        }
        int n = text.length();
        int i = 0;
        while (i < n) {
            char c = text.charAt(i);
            if (c != '"') {
                i++;
                continue;
            }
            StringBuilder name = new StringBuilder();
            int after = jsonString(text, i, name);
            if (after < 0) {
                return "";
            }
            if (!key.equals(name.toString())) {
                i = after;
                continue;
            }
            int j = after;
            while (j < n && Character.isWhitespace(text.charAt(j))) {
                j++;
            }
            if (j >= n || text.charAt(j) != ':') {
                i = after;
                continue;
            }
            j++;
            while (j < n && Character.isWhitespace(text.charAt(j))) {
                j++;
            }
            if (j >= n) {
                return "";
            }
            if (text.charAt(j) == '"') {
                StringBuilder value = new StringBuilder();
                return jsonString(text, j, value) < 0 ? "" : value.toString();
            }
            int k = j;
            while (k < n && ",}\n\r]".indexOf(text.charAt(k)) < 0) {
                k++;
            }
            return text.substring(j, k).trim();
        }
        return "";
    }

    /** Parses a JSON string starting at the quote s[start]; returns the index after it, or -1. */
    private static int jsonString(String s, int start, StringBuilder out) {
        int n = s.length();
        int i = start + 1;
        while (i < n) {
            char c = s.charAt(i++);
            if (c == '"') {
                return i;
            }
            if (c != '\\') {
                if (out != null) {
                    out.append(c);
                }
                continue;
            }
            if (i >= n) {
                return -1;
            }
            char e = s.charAt(i++);
            char decoded;
            if (e == '"') {
                decoded = '"';
            } else if (e == '\\') {
                decoded = '\\';
            } else if (e == '/') {
                decoded = '/';
            } else if (e == 'b') {
                decoded = '\b';
            } else if (e == 'f') {
                decoded = '\f';
            } else if (e == 'n') {
                decoded = '\n';
            } else if (e == 'r') {
                decoded = '\r';
            } else if (e == 't') {
                decoded = '\t';
            } else if (e == 'u') {
                if (i + 4 > n) {
                    return -1;
                }
                int cp = 0;
                for (int k = 0; k < 4; k++) {
                    int d = Character.digit(s.charAt(i + k), 16);
                    if (d < 0) {
                        return -1;
                    }
                    cp = (cp << 4) | d;
                }
                i += 4;
                if (out != null) {
                    out.append((char) cp);
                }
                continue;
            } else {
                decoded = e;
            }
            if (out != null) {
                out.append(decoded);
            }
        }
        return -1;
    }

    /** Drops a leading UTF-8 BOM (U+FEFF) from decoded text; null-safe. */
    static String stripBom(String s) {
        if (s != null && s.length() > 0 && s.charAt(0) == '\uFEFF') {
            return s.substring(1);
        }
        return s;
    }

    /** Cap for tiny manager text files (metadata, mod.txt/json, order tables): 1 MiB. */
    static final int MAX_TEXT_BYTES = 1024 * 1024;

    private static String readText(InputStream in) {
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream(1024);
            byte[] buf = new byte[8192];
            int total = 0;
            int n;
            while (total < MAX_TEXT_BYTES
                    && (n = in.read(buf, 0, Math.min(buf.length, MAX_TEXT_BYTES - total))) > 0) {
                bos.write(buf, 0, n);
                total += n;
            }
            return stripBom(new String(bos.toByteArray(), "UTF-8"));
        } catch (Throwable t) {
            return "";
        } finally {
            try {
                in.close();
            } catch (Throwable ignored) {
            }
        }
    }

    /** True for a single library key segment: never a hidden/internal folder and never a path. */
    static boolean isSafeKey(String id) {
        if (id == null || id.length() == 0 || id.startsWith(".")) {
            return false;
        }
        for (int i = 0; i < id.length(); i++) {
            char ch = id.charAt(i);
            if (ch == '/' || ch == '\\' || ch < 0x20 || ch == 0x7f) {
                return false;
            }
        }
        return true;
    }

    /** Writes text as UTF-8, replacing any existing file; the stream is closed on every path. */
    private static void writeText(File f, String text) throws IOException {
        FileOutputStream out = new FileOutputStream(f, false);
        try {
            out.write(text.getBytes("UTF-8"));
        } finally {
            out.close();
        }
    }

    private static void copy(InputStream in, OutputStream out) throws IOException {
        byte[] buf = new byte[65536];
        int n;
        while ((n = in.read(buf)) > 0) {
            out.write(buf, 0, n);
        }
    }

    /** Upper bound for an incoming mod archive stream (the raw zip, before unpacking). */
    static final long MAX_ARCHIVE_BYTES = 1024L * 1024 * 1024;

    private static final class TooBigException extends IOException {
        TooBigException() {
            super("archive too big");
        }
    }

    private static void copyCapped(InputStream in, OutputStream out, long max) throws IOException {
        byte[] buf = new byte[65536];
        long total = 0;
        int n;
        while ((n = in.read(buf)) > 0) {
            total += n;
            if (total > max) {
                throw new TooBigException();
            }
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

    /** File count ([0]) and total bytes ([1]) below f, collected in one walk. */
    private static long[] stats(File f) {
        long[] r = new long[2];
        statsInto(f, r);
        return r;
    }

    private static void statsInto(File f, long[] r) {
        if (f == null) {
            return;
        }
        if (f.isDirectory()) {
            File[] kids = f.listFiles();
            if (kids != null) {
                for (int i = 0; i < kids.length; i++) {
                    statsInto(kids[i], r);
                }
            }
            return;
        }
        if (f.isFile()) {
            r[0]++;
            r[1] += f.length();
        }
    }

    public static ModEntry readMeta(File modDir) {
        ModEntry e = new ModEntry();
        e.id = modDir.getName();
        e.name = "";
        e.installed = true;
        int filesCached = -1;
        long bytesCached = -1;
        boolean idMismatch = false;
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
                        // The directory name is the library key; a metadata id may only confirm it.
                        if (v.equals(modDir.getName())) {
                            e.id = v;
                        } else {
                            idMismatch = true;
                        }
                    } else if ("name".equals(k)) {
                        e.name = cleanDisplay(v);
                    } else if ("version".equals(k)) {
                        e.version = cleanDisplay(v);
                    } else if ("versionCode".equals(k)) {
                        e.versionCode = intOf(v, -1);
                    } else if ("specVersion".equals(k)) {
                        e.specVersion = cleanDisplay(v);
                    } else if ("gameVersion".equals(k)) {
                        e.gameVersion = cleanDisplay(v);
                    } else if ("gameMin".equals(k)) {
                        e.gameMin = cleanDisplay(v);
                    } else if ("gameMax".equals(k)) {
                        e.gameMax = cleanDisplay(v);
                    } else if ("gameDev".equals(k)) {
                        e.gameDev = cleanDisplay(v);
                    } else if ("archive".equals(k)) {
                        e.archive = cleanDisplay(v);
                    } else if ("idAccepted".equals(k)) {
                        e.idAccepted = "1".equals(v);
                    } else if ("type".equals(k)) {
                        e.type = cleanDisplay(v);
                    } else if ("description".equals(k)) {
                        e.description = cleanDisplay(v);
                    } else if ("authors".equals(k)) {
                        e.authors = cleanDisplay(v);
                    } else if ("license".equals(k)) {
                        e.license = cleanDisplay(v);
                    } else if ("warnings".equals(k)) {
                        e.warnings = cleanDisplay(v);
                    } else if ("source".equals(k)) {
                        e.source = cleanDisplay(v);
                    } else if ("time".equals(k)) {
                        e.installedTime = cleanDisplay(v);
                    } else if ("bundle".equals(k)) {
                        e.bundle = cleanDisplay(v);
                    } else if ("bundleMember".equals(k)) {
                        e.bundleMember = cleanDisplay(v);
                    } else if ("requires".equals(k)) {
                        List<String> rawReq = warningList(v);
                        e.requires = new ArrayList<String>();
                        for (int j = 0; j < rawReq.size(); j++) {
                            String tok = cleanDisplay(rawReq.get(j)).trim();
                            if (tok.length() > 0) {
                                e.requires.add(tok);
                            }
                        }
                    } else if ("files".equals(k)) {
                        filesCached = intOf(v, -1);
                    } else if ("bytes".equals(k)) {
                        bytesCached = longOf(v, -1);
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        if (idMismatch) {
            // A crafted meta file cannot rename the slot to another library key.
            e.id = modDir.getName();
            e.idAccepted = false;
        }
        if (e.name.length() == 0) {
            e.name = cleanDisplay(e.id);
        }
        if (filesCached >= 0 && bytesCached >= 0) {
            // 0.2.1: trust the size cache written at install time; no directory walk per row.
            e.files = filesCached;
            e.bytes = bytesCached;
            e.statsCached = true;
        } else {
            long[] st = stats(modDir);
            e.files = (int) st[0];
            e.bytes = st[1];
        }
        return e;
    }

    private static int intOf(String v, int fallback) {
        try {
            return Integer.parseInt(v.trim());
        } catch (Throwable t) {
            return fallback;
        }
    }

    private static long longOf(String v, long fallback) {
        try {
            return Long.parseLong(v.trim());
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
                    return cleanDisplay(line.substring(5)).trim();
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
            sb.append("bundle=").append(oneLine(e.bundle)).append('\n');
            sb.append("bundleMember=").append(oneLine(e.bundleMember)).append('\n');
            sb.append("requires=").append(oneLine(join(e.requires, ","))).append('\n');
            sb.append("warnings=").append(oneLine(e.warnings)).append('\n');
            sb.append("source=").append(oneLine(e.source)).append('\n');
            sb.append("time=").append(oneLine(e.installedTime)).append('\n');
            sb.append("files=").append(e.files).append('\n');
            sb.append("bytes=").append(e.bytes).append('\n');
            writeText(new File(modDir, META), sb.toString());
        } catch (Throwable ignored) {
        }
    }

    public static File modRoot(Context c) {
        File base = Sandbox.rootOf(c);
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
        File base = Sandbox.rootOf(c);
        if (base == null) {
            return null;
        }
        File root = new File(base, DISABLED_DIR);
        if (!root.isDirectory() && !root.mkdirs()) {
            return null;
        }
        return root;
    }

    /** Enabled library keys, one per line; a 0.1.4 single-line file reads as a one-key list. */
    public static List<String> enabledIds(Context c) {
        List<String> out = new ArrayList<String>();
        File root = disabledRoot(c);
        if (root == null) {
            return out;
        }
        File f = new File(root, STATE);
        if (!f.isFile()) {
            return out;
        }
        try {
            String text = readText(new FileInputStream(f));
            String[] lines = text.split("\n");
            for (int i = 0; i < lines.length; i++) {
                String line = lines[i].trim();
                if (line.length() > 0 && isSafeKey(line) && !out.contains(line)) {
                    out.add(line);
                }
            }
        } catch (Throwable ignored) {
        }
        return out;
    }

    private static void writeEnabled(Context c, List<String> ids) {
        File root = disabledRoot(c);
        if (root == null) {
            return;
        }
        File f = new File(root, STATE);
        try {
            if (ids == null || ids.isEmpty()) {
                f.delete();
                return;
            }
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < ids.size(); i++) {
                sb.append(ids.get(i)).append('\n');
            }
            writeText(f, sb.toString());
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
        public List<String> requires = new ArrayList<String>();
        public String bundle = "";
        public String bundleMember = "";

        public String name = "";
        public long bytes = 0;
        public int files = 0;

        public String display(Context c) {
            if (name != null && name.length() > 0) {
                String s = cleanDisplay(name);
                if (s.length() > 0) {
                    return s;
                }
            }
            return L10n.t(c, "mm_name_na", "NA");
        }

        public String sizeText() {
            return ModImporter.mb(bytes);
        }
    }

    /**
     * Library in list order: every installed mod (payloads live in Mod-disabled/<key>/, the
     * enabled ones are marked) sorted by .ffm-order first and by key afterwards. A 0.1.4
     * library (active payload in Mod/) is migrated to the list model first.
     */
    public static List<Slot> listSlots(Context c) {
        synchronized (LOCK) {
            migrateLocked(c);
            return slotsLocked(c);
        }
    }

    private static List<Slot> slotsLocked(Context c) {
        List<Slot> pool = new ArrayList<Slot>();
        Set<String> en = new HashSet<String>(enabledIds(c));
        addSlots(pool, disabledRoot(c), en);
        return applyOrder(pool, readOrder(c));
    }

    /** List of library keys in list order. */
    public static List<String> orderIds(Context c) {
        synchronized (LOCK) {
            migrateLocked(c);
            return idsOf(slotsLocked(c));
        }
    }

    /**
     * Moves a 0.1.4 library to the list model: the payload of the one active mod sitting in
     * Mod/ returns to Mod-disabled/<key>/ and the overlay is rebuilt from the enabled list.
     */
    private static boolean migrateLocked(Context c) {
        File lib = disabledRoot(c);
        File active = modRoot(c);
        if (lib == null || active == null || !hasData(active)) {
            return false;
        }
        List<String> en = enabledIds(c);
        for (int i = 0; i < en.size(); i++) {
            if (hasData(new File(lib, en.get(i)))) {
                return false; // already the 0.2.0 layout: Mod/ is the overlay
            }
        }
        String id = en.isEmpty() ? "Mod" : en.get(0);
        if (!isSafeKey(id)) {
            return false;
        }
        File target = new File(lib, id);
        if (hasData(target)) {
            // Never overwrite an existing library payload during legacy migration.
            return false;
        }
        if (!moveData(active, target)) {
            return false;
        }
        writeEnabled(c, java.util.Collections.singletonList(id));
        List<String> order = readOrder(c);
        if (!order.contains(id)) {
            order.add(id);
            writeOrder(c, order);
        }
        rebuildOverlayLocked(c);
        return true;
    }

    /**
     * Removes the ids named by order from pool in that order; entries order does not
     * mention follow, keeping the order they were read in. pool is modified.
     */
    public static List<Slot> applyOrder(List<Slot> pool, List<String> order) {
        List<Slot> out = new ArrayList<Slot>();
        if (pool == null) {
            return out;
        }
        if (order == null || order.isEmpty()) {
            out.addAll(pool);
            return out;
        }
        // One pass over pool instead of searching and shifting the list per order entry; the
        // first not yet placed entry with the id is the one the old pool.remove(at) took.
        Map<String, Integer> firstAt = new HashMap<String, Integer>();
        for (int i = 0; i < pool.size(); i++) {
            Slot s = pool.get(i);
            if (s != null && s.id != null && !firstAt.containsKey(s.id)) {
                firstAt.put(s.id, Integer.valueOf(i));
            }
        }
        boolean[] taken = new boolean[pool.size()];
        for (int i = 0; i < order.size(); i++) {
            String id = order.get(i);
            Integer at = id == null ? null : firstAt.get(id);
            if (at == null || taken[at.intValue()]) {
                continue;
            }
            taken[at.intValue()] = true;
            out.add(pool.get(at.intValue()));
        }
        for (int i = 0; i < pool.size(); i++) {
            if (!taken[i]) {
                out.add(pool.get(i));
            }
        }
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
                if (line.length() > 0 && isSafeKey(line)) {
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
            writeText(new File(root, ORDER), sb.toString());
        } catch (Throwable ignored) {
        }
    }

    /** Prerequisite tokens of every slot by library key. */
    private static Map<String, List<String>> requiresMap(List<Slot> slots) {
        Map<String, List<String>> m = new HashMap<String, List<String>>();
        for (int i = 0; i < slots.size(); i++) {
            Slot s = slots.get(i);
            m.put(s.id, s.requires == null ? new ArrayList<String>() : s.requires);
        }
        return m;
    }

    /** Accepted package ids of the installed mods (only when idAccepted was true). */
    private static Map<String, String> idMap(File lib) {
        Map<String, String> m = new HashMap<String, String>();
        if (lib == null || !lib.isDirectory()) {
            return m;
        }
        File[] kids = lib.listFiles();
        if (kids == null) {
            return m;
        }
        for (int i = 0; i < kids.length; i++) {
            File f = kids[i];
            if (!f.isDirectory() || f.getName().startsWith(".") || !hasData(f)) {
                continue;
            }
            ModEntry e = readMeta(f);
            if (e.idAccepted && e.id != null && e.id.length() > 0 && !e.id.equals(f.getName())) {
                m.put(f.getName(), e.id);
            }
        }
        return m;
    }

    /** Pairs {prerequisite, dependent} that the last reorder moved to satisfy requires. */
    public static final List<String[]> lastAdjusted = new ArrayList<String[]>();

    /** Moves one library entry delta places (negative is up), normalises and stores the order. */
    public static boolean moveSlot(Context c, Slot s, int delta) {
        if (s == null || delta == 0) {
            return false;
        }
        return moveSlotTo(c, s.id, indexOfId(listSlots(c), s.id) + delta);
    }

    /** Moves one library entry to a 1-based position, normalises and stores the order. */
    public static boolean setSlotIndex(Context c, Slot s, int oneBased) {
        if (s == null) {
            return false;
        }
        return moveSlotTo(c, s.id, oneBased - 1);
    }

    /**
     * Moves a key to a 0-based list position and stores the order. Enabled mods are then
     * normalised: a prerequisite that sits below its dependent moves right above it.
     */
    public static boolean moveSlotTo(Context c, String key, int toIndex) {
        synchronized (LOCK) {
            migrateLocked(c);
            lastAdjusted.clear();
            List<Slot> slots = slotsLocked(c);
            List<String> order = idsOf(slots);
            int at = order.indexOf(key);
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
            boolean moved = moveList(order, at, to);
            Set<String> en = new HashSet<String>(enabledIds(c));
            List<String[]> adj = new ArrayList<String[]>();
            ModDeps.normalize(order, requiresMap(slots), idMap(disabledRoot(c)), en, adj);
            lastAdjusted.addAll(adj);
            if (!moved && adj.isEmpty()) {
                return false;
            }
            writeOrder(c, order);
            rebuildOverlayLocked(c);
            return true;
        }
    }

    private static void addSlots(List<Slot> out, File root, Set<String> enabled) {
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
            ModEntry e = readMeta(f);
            Slot s = new Slot();
            s.dir = f;
            s.id = f.getName();
            s.enabled = enabled.contains(s.id);
            s.name = readName(f);
            if (s.name.length() == 0) {
                s.name = metaName(f);
            }
            if (s.name.length() == 0 && e.name.length() > 0) {
                s.name = e.name;
            }
            s.requires = e.requires;
            s.bundle = e.bundle;
            s.bundleMember = e.bundleMember;
            // readMeta fills files/bytes from the .ffm-meta cache when present, else from stats().
            s.files = e.files;
            s.bytes = e.bytes;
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
                String n = cleanDisplay(jsonGet(readText(new FileInputStream(mj)), "name")).trim();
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

    /**
     * Human readable byte size: "334 B", "1.5 KB", "4.0 MB". 0.2.2: the 0.2.x helper always
     * printed one decimal of MB, so every small mod read "0.0 MB".
     */
    public static String mb(long bytes) {
        if (bytes < 0) {
            bytes = 0;
        }
        if (bytes < 1024L) {
            return bytes + " B";
        }
        if (bytes < 1024L * 1024L) {
            return String.format(Locale.US, "%.1f KB", Double.valueOf(bytes / 1024.0));
        }
        if (bytes < 1024L * 1024L * 1024L) {
            return String.format(Locale.US, "%.1f MB", Double.valueOf(bytes / 1048576.0));
        }
        return String.format(Locale.US, "%.2f GB", Double.valueOf(bytes / 1073741824.0));
    }

    /** Compatibility wrapper: enabling goes through the requires closure, disabling is plain. */
    public static boolean setEnabled(Context c, Slot s, boolean on) {
        if (s == null) {
            return false;
        }
        if (on) {
            return "ok".equals(enable(c, s.id).status);
        }
        return disable(c, s.id);
    }

    /** Enables a mod together with the closure of its prerequisites (ModDeps.resolveEnable). */
    public static ModDeps.Enable enable(Context c, String key) {
        synchronized (LOCK) {
            migrateLocked(c);
            ModDeps.Enable r = new ModDeps.Enable();
            File lib = disabledRoot(c);
            if (lib == null || key == null || key.length() == 0) {
                r.status = ModDeps.MISSING;
                r.missing.add(String.valueOf(key));
                return r;
            }
            List<Slot> slots = slotsLocked(c);
            List<String> order = idsOf(slots);
            List<String> en = enabledIds(c);
            r = ModDeps.resolveEnable(order, requiresMap(slots), idMap(lib), en, key);
            if (ModDeps.OK.equals(r.status)) {
                writeEnabled(c, r.enabled);
                writeOrder(c, r.order);
                rebuildOverlayLocked(c);
                LogStore.event(c, "enable mod " + key + " enabled=" + r.enabled + " newly=" + r.newlyEnabled);
            }
            return r;
        }
    }

    /** Enabled mods (in list order) that need key, directly or transitively; excludes key itself. */
    public static List<Slot> dependents(Context c, String key) {
        synchronized (LOCK) {
            migrateLocked(c);
            List<Slot> slots = slotsLocked(c);
            List<String> order = idsOf(slots);
            Set<String> en = new HashSet<String>(enabledIds(c));
            List<String> keys = ModDeps.dependentsOf(order, requiresMap(slots), idMap(disabledRoot(c)), en, key);
            List<Slot> out = new ArrayList<Slot>();
            for (int i = 0; i < keys.size(); i++) {
                int at = indexOfId(slots, keys.get(i));
                if (at >= 0) {
                    out.add(slots.get(at));
                }
            }
            return out;
        }
    }

    /** Disables one mod without touching anything else (caller checked dependents). */
    public static boolean disable(Context c, String key) {
        synchronized (LOCK) {
            migrateLocked(c);
            List<String> en = enabledIds(c);
            boolean changed = en.remove(key);
            if (changed) {
                writeEnabled(c, en);
                rebuildOverlayLocked(c);
                LogStore.event(c, "disable mod " + key);
            }
            return changed;
        }
    }

    /** Disables key and every enabled mod that needs it; returns the ids that were disabled. */
    public static List<String> disableWithDependents(Context c, String key) {
        synchronized (LOCK) {
            migrateLocked(c);
            List<Slot> depSlots = dependents(c, key);
            List<String> en = enabledIds(c);
            List<String> off = new ArrayList<String>();
            if (en.remove(key)) {
                off.add(key);
            }
            for (int i = 0; i < depSlots.size(); i++) {
                if (en.remove(depSlots.get(i).id)) {
                    off.add(depSlots.get(i).id);
                }
            }
            writeEnabled(c, en);
            rebuildOverlayLocked(c);
            LogStore.event(c, "disable mods " + off);
            return off;
        }
    }

    /** Restores an enabled list and order snapshot (used by the Undo action). */
    public static boolean restoreState(Context c, List<String> enabled, List<String> order) {
        synchronized (LOCK) {
            if (disabledRoot(c) == null) {
                return false;
            }
            if (order != null) {
                writeOrder(c, order);
            }
            if (enabled != null) {
                writeEnabled(c, enabled);
            }
            rebuildOverlayLocked(c);
            return true;
        }
    }

    /** Copies payload files (top-level dot entries skipped) into dst, overwriting earlier copies. */
    static void copyPayload(File src, File dst, boolean top) throws IOException {
        copyPayload(src, dst, top, null, null, null, "");
    }

    /**
     * Same as copyPayload but records which earlier mod owned every file that gets overwritten:
     * owners maps the relative path to the current owner key, overrides collects {loser, winner, path}.
     */
    private static void copyPayload(File src, File dst, boolean top, String owner, Map<String, String> owners,
            List<String[]> overrides, String prefix) throws IOException {
        File[] kids = src.listFiles();
        if (kids == null) {
            return;
        }
        Arrays.sort(kids, new Comparator<File>() {
            public int compare(File a, File b) {
                return a.getName().compareTo(b.getName());
            }
        });
        for (int i = 0; i < kids.length; i++) {
            File k = kids[i];
            if (top && k.getName().startsWith(".")) {
                continue;
            }
            String rel = prefix.length() == 0 ? k.getName() : prefix + "/" + k.getName();
            File d = new File(dst, k.getName());
            if (k.isDirectory()) {
                if (d.exists() && !d.isDirectory()) {
                    // A later mod's folder replaces an earlier mod's file with the same name.
                    deleteTree(d);
                    if (owners != null) {
                        String prev = owners.remove(rel);
                        if (prev != null && owner != null && !prev.equals(owner) && overrides != null) {
                            overrides.add(new String[]{prev, owner, rel});
                        }
                    }
                }
                if (!d.isDirectory() && !d.mkdirs()) {
                    throw new IOException("mkdir " + d);
                }
                copyPayload(k, d, false, owner, owners, overrides, rel);
            } else if (k.isFile()) {
                if (d.isDirectory()) {
                    // A later mod's file replaces an earlier mod's folder with the same name.
                    deleteTree(d);
                    if (owners != null) {
                        String prefixSlash = rel + "/";
                        List<String> stale = new ArrayList<String>();
                        for (String ownKey : owners.keySet()) {
                            if (ownKey.startsWith(prefixSlash)) {
                                stale.add(ownKey);
                            }
                        }
                        for (int si = 0; si < stale.size(); si++) {
                            owners.remove(stale.get(si));
                        }
                    }
                }
                copyFile(k, d);
                if (owners != null && owner != null) {
                    String prev = owners.put(rel, owner);
                    if (prev != null && !prev.equals(owner) && overrides != null) {
                        overrides.add(new String[]{prev, owner, rel});
                    }
                }
            }
        }
    }

    /** Signature of the enabled mods: keys in list order plus a fingerprint of each payload/meta. */
    private static String overlaySig(List<Slot> slots) {
        StringBuilder sb = new StringBuilder();
        if (slots == null) {
            return "";
        }
        for (int i = 0; i < slots.size(); i++) {
            Slot s = slots.get(i);
            if (!s.enabled) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append(';');
            }
            long metaTime = 0;
            long metaLen = 0;
            if (s.dir != null) {
                File m = new File(s.dir, META);
                metaTime = m.lastModified();
                metaLen = m.length();
            }
            sb.append(s.id).append(':').append(s.files).append(':').append(s.bytes).append(':')
                    .append(metaTime).append(':').append(metaLen);
        }
        return sb.toString();
    }

    private static String firstLine(File f) {
        if (f == null || !f.isFile()) {
            return "";
        }
        try {
            String text = readText(new FileInputStream(f));
            int nl = text.indexOf('\n');
            String line = nl >= 0 ? text.substring(0, nl) : text;
            return line.trim();
        } catch (Throwable t) {
            return "";
        }
    }

    private static String overlayReportText(String sig, List<String[]> overrides) {
        StringBuilder sb = new StringBuilder();
        sb.append("sig=").append(sig).append('\n');
        for (int i = 0; overrides != null && i < overrides.size(); i++) {
            String[] o = overrides.get(i);
            sb.append("O\t").append(o[0]).append('\t').append(o[1]).append('\t')
                    .append(oneLine(o[2])).append('\n');
        }
        return sb.toString();
    }

    /**
     * Per-file overrides of the current overlay: rows of {loserKey, winnerKey, relPath} in the
     * order the winning mods were copied. Empty when no enabled mod overrides another one.
     */
    public static List<String[]> overlayOverrides(File libRoot) {
        List<String[]> out = new ArrayList<String[]>();
        if (libRoot == null) {
            return out;
        }
        File r = new File(libRoot, OVERLAY_REPORT);
        if (!r.isFile()) {
            return out;
        }
        try {
            String text = readText(new FileInputStream(r));
            String[] lines = text.split("\n");
            for (int i = 0; i < lines.length; i++) {
                String line = lines[i];
                if (line.length() > 0 && line.charAt(line.length() - 1) == '\r') {
                    line = line.substring(0, line.length() - 1);
                }
                if (!line.startsWith("O\t")) {
                    continue;
                }
                // Limit 4: a tab inside the relative path stays part of the path column.
                String[] p = line.split("\t", 4);
                if (p.length >= 4) {
                    out.add(new String[]{p[1], p[2], p[3]});
                }
            }
        } catch (Throwable ignored) {
        }
        return out;
    }

    /** {files of earlier mods that key overrides, files of key overridden by later mods}. */
    public static int[] overlayCounts(File libRoot, String key) {
        int[] c = new int[2];
        if (key == null || key.length() == 0) {
            return c;
        }
        List<String[]> list = overlayOverrides(libRoot);
        for (int i = 0; i < list.size(); i++) {
            String[] o = list.get(i);
            if (key.equals(o[1])) {
                c[0]++;
            }
            if (key.equals(o[0])) {
                c[1]++;
            }
        }
        return c;
    }

    /**
     * Rebuilds Mod/ as the overlay of the enabled mods: payloads are copied in list order so a
     * later mod overrides the files of an earlier one. The new tree is built aside and swapped in.
     * Skipped when the enabled mods and their payload fingerprints did not change since the last
     * build (.ffm-overlay holds the signature plus the per-file override list).
     */
    private static boolean rebuildOverlayLocked(Context c, boolean force) {
        File lib = disabledRoot(c);
        File base = Sandbox.rootOf(c);
        if (lib == null || base == null) {
            return false;
        }
        File mod = new File(base, "Mod");
        List<Slot> slots = slotsLocked(c);
        String sig = overlaySig(slots);
        boolean anyEnabled = false;
        for (int i = 0; i < slots.size(); i++) {
            if (slots.get(i).enabled) {
                anyEnabled = true;
                break;
            }
        }
        File report = new File(lib, OVERLAY_REPORT);
        if (!force && mod.isDirectory() && report.isFile() && ("sig=" + sig).equals(firstLine(report))
                && (!anyEnabled || hasData(mod))) {
            return true;
        }
        File tmp = new File(base, "Mod.tmp_" + System.currentTimeMillis());
        deleteTree(tmp);
        if (!tmp.mkdirs()) {
            return false;
        }
        Map<String, String> owners = new HashMap<String, String>();
        List<String[]> overrides = new ArrayList<String[]>();
        try {
            for (int i = 0; i < slots.size(); i++) {
                Slot s = slots.get(i);
                if (!s.enabled) {
                    continue;
                }
                File payload = new File(lib, s.id);
                if (payload.isDirectory()) {
                    copyPayload(payload, tmp, true, s.id, owners, overrides, "");
                }
            }
        } catch (Throwable t) {
            deleteTree(tmp);
            return false;
        }
        File old = new File(base, "Mod.old_" + System.currentTimeMillis());
        boolean had = mod.exists();
        if (had && !mod.renameTo(old)) {
            deleteTree(tmp);
            return false;
        }
        if (!tmp.renameTo(mod)) {
            if (had) {
                old.renameTo(mod);
            }
            deleteTree(tmp);
            return false;
        }
        if (had) {
            deleteTree(old);
        }
        try {
            writeText(report, overlayReportText(sig, overrides));
        } catch (Throwable ignored) {
        }
        return true;
    }

    private static boolean rebuildOverlayLocked(Context c) {
        return rebuildOverlayLocked(c, false);
    }

    /** Result of one member of a bundle import (also used for display). */
    public static final class MemberReport {
        public String dir = "";
        /** "ok", "warn" or "rejected". */
        public String status = "ok";
        /** Reject code, or first warning code; "" for a clean ok. */
        public String code = "";
        /** Location / detail of the reject or warning. */
        public String detail = "";
        public String key = "";
        public String warnings = "";
        /** True when an installed mod with the same library key was replaced (upgrade/reinstall). */
        public boolean replaced = false;
        public String oldVersion = "";
        public String newVersion = "";
    }

    /** Result of importing one archive: one package or a bundle of members. */
    public static final class ImportOutcome {
        /** "single", "bundle" or "fail" (archive level reject). */
        public String kind = "fail";
        public boolean ok = false;
        /** For a single package: "ok" or "fail:<code>". */
        public String singleResult = "";
        /** Archive-level or single-package reject code; "" when accepted. */
        public String error = "";
        public String detail = "";
        public String key = "";
        public List<String> warnings = new ArrayList<String>();
        public List<MemberReport> members = new ArrayList<MemberReport>();
        public int okCount = 0;
        public int warnCount = 0;
        public int rejectCount = 0;
        /** Single package: an installed mod with the same library key was replaced. */
        public boolean replaced = false;
        public String oldVersion = "";
        public String newVersion = "";
    }

    public static String importMod(Context c, InputStream in, String suggestedName) {
        ImportOutcome o = importArchive(c, in, suggestedName);
        if ("single".equals(o.kind)) {
            return o.singleResult;
        }
        if ("bundle".equals(o.kind)) {
            return o.ok ? "ok" : "fail:" + o.error;
        }
        return "fail:" + (o.error.length() > 0 ? o.error : ModPack.ERR_SAVE);
    }

    /**
     * Imports an archive from a stream: the bytes are materialised in a temporary file inside
     * the library so big archives are validated and streamed without loading them twice.
     */
    public static ImportOutcome importArchive(Context c, InputStream in, String archiveName) {
        File root = disabledRoot(c);
        ImportOutcome fail = new ImportOutcome();
        if (root == null) {
            fail.error = ModPack.ERR_SAVE;
            return fail;
        }
        File tmpDir = new File(root, TMP_IMPORT);
        if (!tmpDir.isDirectory() && !tmpDir.mkdirs()) {
            fail.error = ModPack.ERR_SAVE;
            fail.kind = "fail";
            return fail;
        }
        File tmp = new File(tmpDir, "import_" + System.currentTimeMillis() + "_" + (System.nanoTime() % 100000) + ".zip");
        boolean tooBig = false;
        try {
            FileOutputStream fos = new FileOutputStream(tmp);
            try {
                copyCapped(in, fos, MAX_ARCHIVE_BYTES);
            } catch (TooBigException te) {
                tooBig = true;
            } finally {
                fos.close();
            }
        } catch (Throwable t) {
            deleteTree(tmp);
            fail.error = ModPack.ERR_BADZIP;
            return fail;
        } finally {
            try {
                in.close();
            } catch (Throwable ignored) {
            }
        }
        if (tooBig) {
            deleteTree(tmp);
            fail.error = ModPack.ERR_TOOBIG;
            return fail;
        }
        try {
            return importFile(c, tmp, archiveName);
        } finally {
            deleteTree(tmp);
            File[] rest = tmpDir.listFiles();
            if (rest == null || rest.length == 0) {
                tmpDir.delete();
            }
        }
    }

    /** Imports a zip already on disk; archiveName is the user facing file name (identity fallback). */
    public static ImportOutcome importFile(Context c, File file, String archiveName) {
        synchronized (LOCK) {
            migrateLocked(c);
            ImportOutcome o = new ImportOutcome();
            ArchiveSource src = ArchiveSource.of(file);
            try {
                o = installArchive(src, disabledRoot(c), archiveName);
            } finally {
                src.close();
            }
            if (o.ok || "bundle".equals(o.kind)) {
                if (o.ok) {
                    // A reinstall can keep the same cached meta signature (same size/same ms):
                    // always rebuild the overlay after an archive install.
                    rebuildOverlayLocked(c, true);
                }
                if ("bundle".equals(o.kind)) {
                    int upd = 0;
                    for (int i = 0; i < o.members.size(); i++) {
                        if (o.members.get(i).replaced) {
                            upd++;
                        }
                    }
                    LogStore.event(c, "import bundle " + archiveName + " ok=" + o.okCount + " warn=" + o.warnCount
                            + " rejected=" + o.rejectCount + " updated=" + upd);
                } else {
                    LogStore.event(c, "import mod -> " + DISABLED_DIR + "/" + o.key
                            + (o.replaced ? " (update " + o.oldVersion + " -> " + o.newVersion + ")" : ""));
                }
            }
            return o;
        }
    }

    /** Deletes one slot from the library (payload, package files, enabled flag, order). */
    public static boolean deleteSlot(Context c, Slot s) {
        if (s == null) {
            return false;
        }
        return deleteSlots(c, java.util.Collections.singletonList(s.id));
    }

    /** Deletes several mods: payload dirs, package dirs, enabled flags and order entries. */
    public static boolean deleteSlots(Context c, List<String> keys) {
        synchronized (LOCK) {
            migrateLocked(c);
            List<String> en = enabledIds(c);
            List<String> order = readOrder(c);
            boolean ok = true;
            Set<String> seen = new HashSet<String>();
            for (int i = 0; keys != null && i < keys.size(); i++) {
                String id = keys.get(i);
                if (id == null || id.length() == 0) {
                    continue;
                }
                if (!isSafeKey(id)) {
                    ok = false;
                    LogStore.event(c, "delete mod rejected unsafe key " + id);
                    continue;
                }
                if (!seen.add(id)) {
                    continue;
                }
                File lib = disabledRoot(c);
                boolean one = false;
                if (lib != null) {
                    one |= deleteTree(new File(lib, id));
                    File pack = new File(new File(lib, PACK_DIR), id);
                    one |= deleteTree(pack);
                    deleteTree(backupRoot(lib, id));
                }
                en.remove(id);
                order.remove(id);
                LogStore.event(c, "delete mod " + id + " -> " + one);
                ok &= one;
            }
            writeEnabled(c, en);
            writeOrder(c, order);
            rebuildOverlayLocked(c, true);
            return ok;
        }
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
            deleteTree(dst);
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

    /** Set by installPackage for the package that was just installed (0.2.1 upgrade info). */
    public static boolean lastReplaced = false;
    public static String lastOldVersion = "";
    public static String lastNewVersion = "";

    private static void resetLast() {
        lastInstalledIds.clear();
        lastInstalledId = "";
        lastWarnings.clear();
        lastErrorDetail = "";
        lastReplaced = false;
        lastOldVersion = "";
        lastNewVersion = "";
    }

    /**
     * Installs one archive (spec 0.2.0, section 9) into libRoot: a single package, a legacy
     * package or a bundle (installed member by member). Returns "ok" or "fail:<code>".
     * Legacy API kept for callers that only need a verdict.
     */
    public static String installZip(InputStream in, File libRoot, String suggestedName) {
        resetLast();
        if (libRoot == null) {
            return "fail:" + ModPack.ERR_SAVE;
        }
        byte[] all;
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream(65536);
            try {
                copyCapped(in, bos, MAX_ARCHIVE_BYTES);
            } finally {
                try {
                    in.close();
                } catch (Throwable ignored) {
                }
            }
            all = bos.toByteArray();
        } catch (TooBigException te) {
            return "fail:" + ModPack.ERR_TOOBIG;
        } catch (Throwable t) {
            return "fail:" + ModPack.ERR_BADZIP;
        }
        ArchiveSource src = ArchiveSource.of(all);
        try {
            ImportOutcome o = installArchive(src, libRoot, suggestedName);
            if ("single".equals(o.kind)) {
                return o.singleResult;
            }
            if ("bundle".equals(o.kind)) {
                if (o.ok) {
                    return "ok";
                }
                return "fail:" + (o.error.length() > 0 ? o.error : ModPack.ERR_SAVE);
            }
            return "fail:" + (o.error.length() > 0 ? o.error : ModPack.ERR_BADZIP);
        } finally {
            src.close();
        }
    }

    private static void outcomeFail(ImportOutcome out, String code, String detail) {
        out.kind = "fail";
        out.ok = false;
        out.error = code == null ? "" : code;
        out.detail = detail == null ? "" : detail;
        out.singleResult = "fail:" + out.error;
    }

    /**
     * Installs every accepted member / the single package of a validated archive into libRoot.
     * Fills lastInstalledIds, lastInstalledId, lastWarnings, lastErrorDetail.
     */
    public static ImportOutcome installArchive(ArchiveSource src, File libRoot, String archiveName) {
        resetLast();
        ImportOutcome out = new ImportOutcome();
        if (libRoot == null) {
            outcomeFail(out, ModPack.ERR_SAVE, "");
            return out;
        }
        ArchiveSource.Listing lst = src.listing();
        if (!lst.ok()) {
            outcomeFail(out, lst.error, lst.detail);
            lastErrorDetail = lst.detail;
            return out;
        }
        ModPack.Classification cl = ModPack.classify(lst.entries);
        if (ModPack.KIND_REJECT.equals(cl.kind)) {
            outcomeFail(out, cl.error, cl.detail);
            lastErrorDetail = cl.detail;
            return out;
        }
        String archive = archiveFileName(archiveName);
        if (ModPack.KIND_PACKAGE.equals(cl.kind)) {
            out.kind = "single";
            ModPack.Package pk = newPackageShell(lst.entries);
            ModPack.inspectPackage(src, lst.entries, cl.root, cl.payloadRoot, cl.modTxt, cl.legacy, pk);
            lastWarnings.addAll(pk.warnings);
            if (pk.error.length() > 0) {
                out.ok = false;
                out.error = pk.error;
                out.detail = pk.detail;
                out.singleResult = "fail:" + pk.error;
                lastErrorDetail = pk.detail;
                out.warnings.addAll(pk.warnings);
                return out;
            }
            String r = installPackage(src, pk, libRoot, archive, baseName(archiveName), "", 1);
            out.singleResult = r;
            out.warnings.addAll(pk.warnings);
            if ("ok".equals(r)) {
                out.ok = true;
                out.key = lastInstalledId;
                out.replaced = lastReplaced;
                out.oldVersion = lastOldVersion;
                out.newVersion = lastNewVersion;
            } else {
                out.ok = false;
                out.error = r.startsWith("fail:") ? r.substring(5) : r;
            }
            return out;
        }
        // bundle
        out.kind = "bundle";
        if (cl.members.size() > ArchiveSource.MAX_MEMBERS) {
            outcomeFail(out, ModPack.ERR_TOOMANY, "");
            return out;
        }
        BundleReader.Bundle br = BundleReader.read(src);
        if (br.archiveError.length() > 0) {
            outcomeFail(out, br.archiveError, br.archiveDetail);
            lastErrorDetail = br.archiveDetail;
            return out;
        }
        String base = baseName(archiveName);
        for (int i = 0; i < br.members.size(); i++) {
            BundleReader.MemberResult mr = br.members.get(i);
            MemberReport rep = new MemberReport();
            rep.dir = mr.member == null ? "" : mr.member.dir;
            if (mr.error.length() > 0) {
                rep.status = "rejected";
                rep.code = mr.error;
                rep.detail = mr.detail == null ? "" : mr.detail;
                out.rejectCount++;
                out.members.add(rep);
                continue;
            }
            String r = installPackage(src, mr.pkg, libRoot, archive, base, rep.dir, cl.members.size());
            if ("ok".equals(r)) {
                rep.key = lastInstalledId;
                rep.warnings = join(mr.pkg.warnings, ",");
                rep.replaced = lastReplaced;
                rep.oldVersion = lastOldVersion;
                rep.newVersion = lastNewVersion;
                if (mr.pkg.warnings.isEmpty()) {
                    rep.status = "ok";
                    out.okCount++;
                } else {
                    rep.status = "warn";
                    rep.code = mr.pkg.warnings.get(0);
                    out.warnCount++;
                }
            } else {
                rep.status = "rejected";
                rep.code = r.startsWith("fail:") ? r.substring(5) : r;
                rep.detail = r.startsWith("fail:") ? "" : r;
                out.rejectCount++;
            }
            out.members.add(rep);
        }
        out.ok = out.okCount + out.warnCount > 0;
        if (!out.ok) {
            for (int i = 0; i < out.members.size(); i++) {
                if ("rejected".equals(out.members.get(i).status)) {
                    out.error = out.members.get(i).code;
                    out.detail = out.members.get(i).detail;
                    break;
                }
            }
            lastErrorDetail = out.detail;
        } else if (out.members.size() > 0) {
            // lastWarnings mirrors the first accepted member for callers of the old API
            for (int i = 0; i < out.members.size(); i++) {
                MemberReport rep = out.members.get(i);
                if ("ok".equals(rep.status) || "warn".equals(rep.status)) {
                    lastWarnings.addAll(warningList(rep.warnings));
                    break;
                }
            }
        }
        installBundleDocs(src, lst.entries, libRoot, archive);
        return out;
    }

    private static ModPack.Package newPackageShell(List<ModPack.Entry> entries) {
        ModPack.Package p = new ModPack.Package();
        p.entries = entries;
        p.entryCount = entries.size();
        return p;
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
        if (!isSafeKey(id)) {
            return null;
        }
        File root = disabledRoot(c);
        if (root == null) {
            return null;
        }
        return new File(new File(root, PACK_DIR), id);
    }

    /** Library folder that holds the payload and metadata of a slot (always Mod-disabled/<key>). */
    public static File libDir(Context c, Slot s) {
        if (s == null || !isSafeKey(s.id)) {
            return null;
        }
        File root = disabledRoot(c);
        if (root == null) {
            return null;
        }
        return new File(root, s.id);
    }

    /**
     * Writes the payload to payloadTmp (relative names below the payload root) and the package
     * files to packTmp (relative to the package root). Junk entries and files outside the
     * package are skipped. Returns true only when the payload root holds mod.txt.
     */
    private static boolean extractSpec(ArchiveSource src, ModPack.Package pk, File payloadTmp, File packTmp) {
        String root = pk.payloadRoot == null ? "" : pk.payloadRoot;
        String pkgRoot = pk.root == null ? "" : pk.root;
        Set<String> keep = new HashSet<String>(pk.keep);
        ArchiveSource.Listing lst = src.listing();
        try {
            for (int i = 0; i < lst.entries.size(); i++) {
                ModPack.Entry en = lst.entries.get(i);
                if (en.dir || en.junk) {
                    continue;
                }
                File out = null;
                if (keep.contains(en.name)) {
                    String rel = en.name.startsWith(pkgRoot) ? en.name.substring(pkgRoot.length()) : en.name;
                    if (rel.length() > 0) {
                        out = new File(packTmp, rel);
                    }
                } else if (root.length() == 0) {
                    out = new File(payloadTmp, en.name);
                } else if (en.name.startsWith(root)) {
                    String rel = en.name.substring(root.length());
                    if (rel.length() > 0) {
                        out = new File(payloadTmp, rel);
                    }
                }
                if (out == null) {
                    continue;
                }
                File parent = out.getParentFile();
                if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
                    return false;
                }
                InputStream zin = src.open(en);
                if (zin == null) {
                    return false;
                }
                try {
                    FileOutputStream fos = new FileOutputStream(out);
                    try {
                        copy(zin, fos);
                    } finally {
                        fos.close();
                    }
                } finally {
                    zin.close();
                }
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
        if (src == null || dst == null || !src.isDirectory()) {
            return false;
        }
        File old = null;
        if (dst.exists()) {
            File parent = dst.getParentFile();
            old = new File(parent == null ? new File(".") : parent,
                    "." + dst.getName() + ".old_" + System.nanoTime());
            if (!dst.renameTo(old)) {
                old = null;
            }
        }
        if (src.renameTo(dst)) {
            if (old != null) {
                deleteTree(old);
            }
            return true;
        }
        if (!dst.mkdirs() && !dst.isDirectory()) {
            restoreMoved(old, dst);
            return false;
        }
        try {
            copyTree(src, dst);
            if (old != null) {
                deleteTree(old);
            }
            return true;
        } catch (Throwable t) {
            deleteTree(dst);
            restoreMoved(old, dst);
            return false;
        }
    }

    private static void restoreMoved(File old, File dst) {
        if (old == null || !old.exists()) {
            return;
        }
        deleteTree(dst);
        if (old.renameTo(dst)) {
            return;
        }
        try {
            if (!dst.mkdirs() && !dst.isDirectory()) {
                return;
            }
            copyTree(old, dst);
            deleteTree(old);
        } catch (Throwable ignored) {
        }
    }

    /** Identity of a package when the metadata id is absent or not accepted: name + archive file name. */
    private static String pairKey(String name, String archiveBase) {
        String n = cut(safeName(name), 48);
        String b = cut(safeName(archiveBase), 48);
        String key = n;
        if (b.length() > 0) {
            key = key.length() > 0 ? n + "_" + b : b;
        }
        return key;
    }

    /**
     * Member segment of a library key (spec 0.2.0 section 3.3): UTF-8 bytes outside
     * [A-Za-z0-9._-] become %XX (two uppercase hex digits; non-ASCII takes one escape per
     * UTF-8 byte), at most 64 characters and never splitting an escape.
     */
    static String escapeMember(String dir) {
        StringBuilder sb = new StringBuilder();
        String s = dir == null ? "" : dir;
        byte[] raw;
        try {
            raw = s.getBytes("UTF-8");
        } catch (Throwable t) {
            raw = s.getBytes();
        }
        for (int i = 0; i < raw.length && sb.length() < 64; i++) {
            int v = raw[i] & 0xFF;
            boolean ok = (v >= 'a' && v <= 'z') || (v >= 'A' && v <= 'Z') || (v >= '0' && v <= '9')
                    || v == '.' || v == '_' || v == '-';
            if (ok) {
                sb.append((char) v);
            } else {
                if (sb.length() + 3 > 64) {
                    break;
                }
                sb.append('%').append(Character.toUpperCase(Character.forDigit((v >> 4) & 0xF, 16)))
                        .append(Character.toUpperCase(Character.forDigit(v & 0xF, 16)));
            }
        }
        return sb.toString();
    }

    /** Library key of a member: baseKey for a single-member bundle, baseKey@member otherwise (max 100). */
    static String memberKey(String baseKey, String memberDir, int memberCount) {
        String base = baseKey == null ? "" : baseKey;
        if (memberCount <= 1) {
            if (base.length() == 0) {
                base = "mod";
            }
            return cut(base, 100);
        }
        String seg = escapeMember(memberDir);
        if (seg.length() == 0) {
            seg = "m";
        }
        int room = 100 - 1 - seg.length();
        if (room < 1) {
            room = 1;
            seg = cut(seg, 99);
        }
        if (base.length() > room) {
            base = cut(base, room);
        }
        if (base.length() == 0) {
            base = "mod";
        }
        return base + "@" + seg;
    }

    /** Fields of a legacy mod.json that are useful for display only (never the identity). */
    private static void fillLegacyDisplay(ModEntry e, File dst) {
        File j = new File(dst, "mod.json");
        if (!j.isFile()) {
            return;
        }
        try {
            String text = readText(new FileInputStream(j));
            String d = cleanDisplay(jsonGet(text, "description"));
            if (d.length() > 0) {
                e.description = d;
            }
        } catch (Throwable ignored) {
        }
    }

    /**
     * Installs an inspected package (spec or legacy, optionally a bundle member). The payload
     * goes to <libRoot>/<key>/, the package files to <libRoot>/.ffm-pack/<key>/.
     * memberDir is "" for a single package, archiveBase is the archive name without extension
     * (or the member directory for a legacy member).
     */
    private static String installPackage(ArchiveSource src, ModPack.Package pk, File libRoot, String archive,
            String archiveBase, String memberDir, int memberCount) {
        lastReplaced = false;
        lastOldVersion = "";
        lastNewVersion = "";
        File tmp = new File(libRoot, ".tmp_" + System.nanoTime());
        try {
            File payloadTmp = new File(tmp, "payload");
            File packTmp = new File(tmp, "pack");
            if (!payloadTmp.mkdirs() || !packTmp.mkdirs()) {
                deleteTree(tmp);
                return "fail:" + ModPack.ERR_SAVE;
            }
            if (!extractSpec(src, pk, payloadTmp, packTmp)) {
                deleteTree(tmp);
                return "fail:" + ModPack.ERR_SAVE;
            }
            boolean inBundle = memberDir.length() > 0;
            String base;
            if (pk.idAccepted) {
                base = pk.id;
            } else if (pk.spec) {
                base = pairKey(pk.name, archiveBase);
            } else {
                // legacy payload: the archive base name (with @member appended for bundles)
                base = archiveBase;
            }
            String key = memberKey(base, memberDir, memberCount);
            if (key.length() == 0) {
                key = "mod";
            }
            File packRootDir = packRoot(libRoot);
            if (packRootDir == null) {
                deleteTree(tmp);
                return "fail:" + ModPack.ERR_SAVE;
            }
            File packDst = new File(packRootDir, key);
            // Back up (and inspect) the previous version before touching its package files, so
            // a failed backup aborts the update without having overwritten anything yet.
            File existing = new File(libRoot, key);
            boolean replaced = existing.isDirectory();
            String oldVersion = "";
            if (replaced) {
                try {
                    oldVersion = readMeta(existing).version;
                } catch (Throwable ignored) {
                }
                if (!backup(libRoot, key)) {
                    deleteTree(tmp);
                    return "fail:" + ModPack.ERR_SAVE;
                }
            }
            if (pk.keep.size() > 0) {
                if (!moveDir(packTmp, packDst)) {
                    deleteTree(tmp);
                    return "fail:" + ModPack.ERR_SAVE;
                }
            } else {
                deleteTree(packDst);
            }
            if (!moveDir(payloadTmp, new File(libRoot, key))) {
                deleteTree(tmp);
                return "fail:" + ModPack.ERR_SAVE;
            }
            deleteTree(tmp);
            File dst = new File(libRoot, key);
            ModEntry e = new ModEntry();
            e.id = key;
            e.archive = archive;
            e.idAccepted = pk.idAccepted;
            e.bundle = inBundle ? archive : "";
            e.bundleMember = inBundle ? cleanDisplay(memberDir) : "";
            e.requires = new ArrayList<String>(pk.requires);
            String nm = readName(dst);
            if (nm.length() == 0) {
                nm = pk.spec ? pk.name : (inBundle ? memberDir : archiveBase);
            }
            if (nm.length() == 0) {
                nm = key;
            }
            e.name = cleanDisplay(nm);
            e.version = pk.spec ? pk.versionName : "";
            e.versionCode = pk.spec ? pk.versionCode : -1;
            e.specVersion = pk.specVersion;
            e.gameVersion = pk.spec ? pk.gvTarget : "";
            e.gameMin = pk.gvMin;
            e.gameMax = pk.gvMax;
            e.gameDev = pk.gvDev;
            e.authors = cleanDisplay(join(pk.authors, ", "));
            e.license = cleanDisplay(pk.license);
            e.description = cleanDisplay(pk.description);
            e.type = pk.spec ? "modpack" : "legacy";
            if (!pk.spec) {
                fillLegacyDisplay(e, dst);
            }
            e.warnings = join(pk.warnings, ",");
            finishInstall(e, dst, libRoot, "file:" + archive + (inBundle ? "#" + memberDir : ""));
            lastReplaced = replaced;
            lastOldVersion = oldVersion;
            lastNewVersion = e.version;
            lastInstalledIds.add(key);
            lastInstalledId = key;
            return "ok";
        } catch (Throwable t) {
            deleteTree(tmp);
            return "fail:" + ModPack.ERR_SAVE;
        }
    }

    /**
     * Bundle-level files: README.md / LICENSE at the archive root go to
     * <libRoot>/.ffm-pack/.bundle/<bundleKey>/ (bundleKey = safe base name + first 8 hex of
     * the archive SHA-256 so a re-import replaces the earlier copy).
     */
    private static void installBundleDocs(ArchiveSource src, List<ModPack.Entry> entries, File libRoot, String archive) {
        List<ModPack.Entry> docs = new ArrayList<ModPack.Entry>();
        ModPack.Entry readme = null;
        ModPack.Entry lic = null;
        for (int i = 0; i < entries.size(); i++) {
            ModPack.Entry e = entries.get(i);
            if (e.dir || e.junk || e.name.indexOf('/') >= 0) {
                continue;
            }
            if ("README.md".equals(e.name) || (readme == null && "readme.md".equalsIgnoreCase(e.name))) {
                if (readme == null || "README.md".equals(e.name)) {
                    readme = e;
                }
            } else if ("LICENSE".equals(e.name) || (lic == null && "license".equalsIgnoreCase(e.name))) {
                if (lic == null || "LICENSE".equals(e.name)) {
                    lic = e;
                }
            }
        }
        if (readme != null) {
            docs.add(readme);
        }
        if (lic != null) {
            docs.add(lic);
        }
        if (docs.isEmpty()) {
            return;
        }
        String base = archiveFileName(archive);
        int dot = base.lastIndexOf('.');
        if (dot > 0) {
            base = base.substring(0, dot);
        }
        base = cut(safeName(base), 48);
        String hash = src.sha256Hex();
        String bundleKey = (base.length() > 0 ? base + "_" : "") + hash.substring(0, Math.min(8, hash.length()));
        File dir = new File(new File(new File(libRoot, PACK_DIR), BUNDLE_DOCS), bundleKey);
        if (!dir.isDirectory() && !dir.mkdirs()) {
            return;
        }
        for (int i = 0; i < docs.size(); i++) {
            ModPack.Entry e = docs.get(i);
            InputStream in = src.open(e);
            if (in == null) {
                continue;
            }
            try {
                FileOutputStream fos = new FileOutputStream(new File(dir, e.name));
                try {
                    copy(in, fos);
                } finally {
                    fos.close();
                }
            } catch (Throwable ignored) {
            } finally {
                try {
                    in.close();
                } catch (Throwable ignored) {
                }
            }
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

    private static boolean isJunkName(String name) {
        if (name == null) {
            return false;
        }
        return "__MACOSX".equals(name) || ".DS_Store".equals(name) || "Thumbs.db".equals(name)
                || "desktop.ini".equals(name) || name.equalsIgnoreCase("__MACOSX");
    }

    private static boolean isXmlSpace(char c) {
        return c == ' ' || c == '\t' || c == '\r' || c == '\n';
    }

    private static boolean isXmlNameStart(char c) {
        return (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || c == '_' || c == ':';
    }

    private static boolean regionMatchesCI(String s, int at, String lit) {
        if (at < 0 || at + lit.length() > s.length()) {
            return false;
        }
        for (int k = 0; k < lit.length(); k++) {
            char a = s.charAt(at + k);
            char b = lit.charAt(k);
            if (a == b) {
                continue;
            }
            if (a >= 'A' && a <= 'Z') {
                a = (char) (a + 32);
            }
            if (b >= 'A' && b <= 'Z') {
                b = (char) (b + 32);
            }
            if (a != b) {
                return false;
            }
        }
        return true;
    }

    /** Index of the '>' closing a tag that starts at or after {@code from}, skipping quoted values. */
    private static int tagEnd(String s, int from) {
        char quote = 0;
        for (int i = from; i < s.length(); i++) {
            char c = s.charAt(i);
            if (quote != 0) {
                if (c == quote) {
                    quote = 0;
                }
            } else if (c == '"' || c == '\'') {
                quote = c;
            } else if (c == '>') {
                return i;
            }
        }
        return -1;
    }

    /** Start index of the closing tag {@code </tag>} after {@code from}, skipping comments / CDATA. */
    private static int findCloseTag(String src, int from, String tag) {
        int n = src.length();
        int i = from;
        while (i < n) {
            int lt = src.indexOf('<', i);
            if (lt < 0) {
                return -1;
            }
            if (src.startsWith("<!--", lt)) {
                int e = src.indexOf("-->", lt + 4);
                if (e < 0) {
                    return -1;
                }
                i = e + 3;
                continue;
            }
            if (src.startsWith("<![CDATA[", lt)) {
                int e = src.indexOf("]]>", lt + 9);
                if (e < 0) {
                    return -1;
                }
                i = e + 3;
                continue;
            }
            if (src.startsWith("</", lt)) {
                int nm = lt + 2;
                if (regionMatchesCI(src, nm, tag)) {
                    int k = nm + tag.length();
                    while (k < n && isXmlSpace(src.charAt(k))) {
                        k++;
                    }
                    if (k < n && src.charAt(k) == '>') {
                        return lt;
                    }
                }
            }
            if (lt + 1 >= n) {
                return -1;
            }
            char c1 = src.charAt(lt + 1);
            if (c1 != '/' && c1 != '!' && c1 != '?' && !isXmlNameStart(c1)) {
                // Plain '<' in text content, not a tag.
                i = lt + 1;
                continue;
            }
            int gt = tagEnd(src, lt + 1);
            if (gt < 0) {
                return -1;
            }
            i = gt + 1;
        }
        return -1;
    }

    /**
     * Value of the first {@code <tag>} element. The scan skips XML comments, CDATA sections,
     * processing instructions and quoted attribute text, so a {@code <tag>} mentioned inside
     * another element's CDATA or attribute cannot spoof the value; the target element may carry
     * attributes, contain CDATA, nested markup or XML entities, and tag prefixes such as
     * {@code <namespace>} are not matched. Comments inside the value are dropped and the result
     * is cleaned for display.
     */
    public static String tagGet(String text, String tag) {
        if (text == null || tag == null || tag.length() == 0) {
            return "";
        }
        try {
            String src = text;
            int n = src.length();
            int i = 0;
            while (i < n) {
                int lt = src.indexOf('<', i);
                if (lt < 0) {
                    return "";
                }
                if (src.startsWith("<!--", lt)) {
                    int e = src.indexOf("-->", lt + 4);
                    if (e < 0) {
                        return "";
                    }
                    i = e + 3;
                    continue;
                }
                if (src.startsWith("<![CDATA[", lt)) {
                    int e = src.indexOf("]]>", lt + 9);
                    if (e < 0) {
                        return "";
                    }
                    i = e + 3;
                    continue;
                }
                if (lt + 1 >= n) {
                    return "";
                }
                char c1 = src.charAt(lt + 1);
                if (c1 == '?') {
                    int e = src.indexOf("?>", lt + 2);
                    if (e < 0) {
                        return "";
                    }
                    i = e + 2;
                    continue;
                }
                if (c1 == '!') {
                    int gt = tagEnd(src, lt + 2);
                    if (gt < 0) {
                        return "";
                    }
                    i = gt + 1;
                    continue;
                }
                boolean closing = c1 == '/';
                int nameAt = lt + (closing ? 2 : 1);
                if (!closing && isXmlNameStart(c1) && regionMatchesCI(src, nameAt, tag)) {
                    int after = nameAt + tag.length();
                    if (after < n) {
                        char d = src.charAt(after);
                        if (isXmlSpace(d) || d == '/' || d == '>') {
                            int gt = tagEnd(src, after);
                            if (gt < 0) {
                                return "";
                            }
                            if (src.charAt(gt - 1) == '/' && gt - 1 >= after) {
                                return "";
                            }
                            int from = gt + 1;
                            int close = findCloseTag(src, from, tag);
                            if (close < 0) {
                                return "";
                            }
                            return cleanDisplay(tagValue(src, from, close)).trim();
                        }
                    }
                }
                if (closing || isXmlNameStart(c1)) {
                    int gt = tagEnd(src, nameAt);
                    if (gt < 0) {
                        i = lt + 1;
                    } else {
                        i = gt + 1;
                    }
                } else {
                    i = lt + 1;
                }
            }
        } catch (Throwable ignored) {
        }
        return "";
    }

    /**
     * Decodes the content between an opening and closing tag: text is entity-decoded, CDATA is
     * kept verbatim (including any markup or entity-looking text inside it), comments and nested
     * tags are dropped, and a plain '<' in text is kept.
     */
    private static String tagValue(String src, int from, int close) {
        StringBuilder out = new StringBuilder();
        int i = from;
        while (i < close) {
            if (src.startsWith("<!--", i)) {
                int e = src.indexOf("-->", i + 4);
                if (e < 0 || e + 3 > close) {
                    break;
                }
                i = e + 3;
            } else if (src.startsWith("<![CDATA[", i)) {
                int e = src.indexOf("]]>", i + 9);
                if (e < 0 || e + 3 > close) {
                    break;
                }
                out.append(src, i + 9, e);
                i = e + 3;
            } else if (src.charAt(i) == '<') {
                char next = i + 1 < close ? src.charAt(i + 1) : '\0';
                if (next == '?' || next == '!' || next == '/' || isXmlNameStart(next)) {
                    int gt = tagEnd(src, i + 1);
                    if (gt >= 0 && gt < close) {
                        out.append(' ');
                        i = gt + 1;
                        continue;
                    }
                }
                out.append('<');
                i++;
            } else {
                int next = src.indexOf('<', i);
                if (next < 0 || next > close) {
                    next = close;
                }
                out.append(xmlDecode(src.substring(i, next)));
                i = next;
            }
        }
        return out.toString();
    }

    /** Decodes the five XML entities and numeric character references; unknown text stays as is. */
    static String xmlDecode(String s) {
        if (s == null || s.indexOf('&') < 0) {
            return s == null ? "" : s;
        }
        StringBuilder sb = new StringBuilder(s.length());
        int n = s.length();
        int i = 0;
        while (i < n) {
            char c = s.charAt(i);
            if (c != '&') {
                sb.append(c);
                i++;
                continue;
            }
            int semi = s.indexOf(';', i + 1);
            if (semi < 0 || semi - i > 12) {
                sb.append(c);
                i++;
                continue;
            }
            String ent = s.substring(i + 1, semi);
            int cp = -1;
            if ("amp".equals(ent)) {
                cp = '&';
            } else if ("lt".equals(ent)) {
                cp = '<';
            } else if ("gt".equals(ent)) {
                cp = '>';
            } else if ("quot".equals(ent)) {
                cp = '"';
            } else if ("apos".equals(ent)) {
                cp = '\'';
            } else if ("nbsp".equals(ent)) {
                cp = 0xA0;
            } else if (ent.length() > 1 && ent.charAt(0) == '#') {
                try {
                    if (ent.length() > 2 && (ent.charAt(1) == 'x' || ent.charAt(1) == 'X')) {
                        cp = Integer.parseInt(ent.substring(2), 16);
                    } else {
                        cp = Integer.parseInt(ent.substring(1), 10);
                    }
                } catch (NumberFormatException ignored) {
                    cp = -1;
                }
            }
            if (cp < 0 || cp > 0x10FFFF || (cp >= 0xD800 && cp <= 0xDFFF)) {
                sb.append(c);
                i++;
            } else {
                sb.appendCodePoint(cp);
                i = semi + 1;
            }
        }
        return sb.toString();
    }

    private static void finishInstall(ModEntry e, File dst, File modRoot, String source) {
        e.source = source;
        e.installedTime = now();
        e.installed = true;
        long[] st = stats(dst);
        e.files = (int) st[0];
        e.bytes = st[1];
        e.statsCached = true;
        writeMeta(dst, e);
        writeIndex(modRoot);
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
            writeText(new File(modRoot, INDEX), sb.toString());
        } catch (Throwable ignored) {
        }
    }

    static String esc(String s) {
        if (s == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder(s.length() + 8);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\') {
                sb.append("\\\\");
            } else if (c == '"') {
                sb.append("\\\"");
            } else if (c == '\b') {
                sb.append("\\b");
            } else if (c == '\f') {
                sb.append("\\f");
            } else if (c == '\n') {
                sb.append("\\n");
            } else if (c == '\r') {
                sb.append("\\r");
            } else if (c == '\t') {
                sb.append("\\t");
            } else if (c < 0x20 || c == '\u2028' || c == '\u2029') {
                sb.append(String.format(Locale.US, "\\u%04x", Integer.valueOf(c)));
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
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
