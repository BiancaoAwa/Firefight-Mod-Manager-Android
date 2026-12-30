package com.windowsgames.firefight;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Reader for the Firefight mod package format (spec 0.1.0): archive entry checks, the
 * Mod_Information.toml metadata, the validation verdicts and the DOCS index.
 *
 * Errors reject the whole package; warnings let the import continue and are kept for display.
 * Pure Java so the same code runs on the device and in the offline JVM checks.
 */
public final class ModPack {

    public static final int SUPPORTED_SPEC = 1;

    public static final String META_TOML = "Mod_Information.toml";
    public static final String META_TOML_ALT = "ModInformation.toml";

    public static final String ERR_BADZIP = "badzip";
    public static final String ERR_BADNAME = "badname";
    public static final String ERR_NOMODTXT = "nomodtxt";
    public static final String ERR_BADMETA = "badmeta";
    public static final String ERR_VERFMT = "verfmt";
    public static final String ERR_NESTEDMOD = "nestedmod";
    public static final String ERR_AMBIGUOUS = "ambiguous";
    public static final String ERR_SAVE = "save";

    public static final String WARN_META_MISSING = "meta_missing";
    public static final String WARN_SPEC_MISSING = "spec_missing";
    public static final String WARN_SPEC_NEWER = "spec_newer";
    public static final String WARN_NOLICENSE = "nolicense";
    public static final String WARN_NODOC = "nodoc";
    public static final String WARN_BADFIELD = "badfield";

    private static final Pattern ID_RE = Pattern.compile("^[a-z0-9._-]{1,64}$");
    private static final Pattern VER_RE = Pattern.compile(
            "^(0|[1-9][0-9]*)\\.(0|[1-9][0-9]*)\\.(0|[1-9][0-9]*)$");
    private static final int MAX_DOC_BYTES = 1024 * 1024;

    /** One DOCS page: the archive-relative path, the language tag and the display title. */
    public static final class Doc {
        public String file = "";
        public String lang = "";
        public String title = "";
    }

    /** Result of inspecting one archive. */
    public static final class Package {
        public boolean spec = false;
        public String metaName = "";
        public String id = "";
        public String name = "";
        public String versionName = "";
        public int versionCode = -1;
        public String gameVersion = "";
        public List<String> authors = new ArrayList<String>();
        public int updateCode = 0;
        public String license = "";
        public String description = "";
        public String homepage = "";
        public int specVersion = 0;
        public List<Doc> docs = new ArrayList<Doc>();
        public List<String> warnings = new ArrayList<String>();
        public String error = "";
        public String detail = "";
        /** Archive-relative payload prefix ending with '/', or "" for the archive root. */
        public String payloadRoot = "";
        /** Package-level files kept in the library: metadata, README.md, LICENSE, DOCS/**. */
        public List<String> keep = new ArrayList<String>();
        public int entries = 0;
    }

    private ModPack() {
    }

    /**
     * Normalized entry name (backslashes turned into '/'), or null when the name breaks the
     * package rules: absolute path, ".." segment, drive letter or a segment over 255 bytes.
     */
    public static String normEntry(String raw) {
        if (raw == null) {
            return null;
        }
        String s = raw.replace('\\', '/');
        if (s.length() == 0 || s.startsWith("/")) {
            return null;
        }
        String[] parts = s.split("/", -1);
        for (int i = 0; i < parts.length; i++) {
            String seg = parts[i];
            if (seg.length() == 0) {
                if (i == parts.length - 1 && s.endsWith("/")) {
                    continue;
                }
                return null;
            }
            if ("..".equals(seg)) {
                return null;
            }
            if (seg.length() >= 2 && seg.charAt(1) == ':') {
                return null;
            }
            if (utf8Length(seg) > 255) {
                return null;
            }
        }
        return s;
    }

    private static int utf8Length(String s) {
        try {
            return s.getBytes("UTF-8").length;
        } catch (Throwable t) {
            return s.length();
        }
    }

    private static void warn(Package p, String code) {
        if (!p.warnings.contains(code)) {
            p.warnings.add(code);
        }
    }

    private static Package fail(Package p, String code, String detail) {
        p.error = code;
        p.detail = detail == null ? "" : detail;
        return p;
    }

    private static boolean isPackageFile(String n) {
        return META_TOML.equals(n) || META_TOML_ALT.equals(n) || "README.md".equals(n)
                || "LICENSE".equals(n) || n.startsWith("DOCS/");
    }

    /** Inspects one archive and applies the import flow and validation table of the spec. */
    public static Package inspect(byte[] zip) {
        Package p = new Package();
        if (zip == null || zip.length == 0) {
            return fail(p, ERR_BADZIP, "");
        }
        List<String> names = new ArrayList<String>();
        Set<String> files = new HashSet<String>();
        try {
            ZipInputStream zin = new ZipInputStream(new ByteArrayInputStream(zip));
            try {
                ZipEntry ze;
                while ((ze = zin.getNextEntry()) != null) {
                    String raw = ze.getName();
                    String norm = normEntry(raw);
                    if (norm == null) {
                        return fail(p, ERR_BADNAME, raw == null ? "" : raw);
                    }
                    boolean dir = ze.isDirectory() || norm.endsWith("/");
                    names.add(norm);
                    if (!dir) {
                        files.add(norm);
                    }
                    p.entries++;
                    zin.closeEntry();
                }
            } finally {
                try {
                    zin.close();
                } catch (Throwable ignored) {
                }
            }
        } catch (Throwable t) {
            return fail(p, ERR_BADZIP, "");
        }
        if (p.entries == 0) {
            return fail(p, ERR_BADZIP, "");
        }

        String meta = files.contains(META_TOML) ? META_TOML
                : files.contains(META_TOML_ALT) ? META_TOML_ALT : "";
        if (meta.length() == 0) {
            warn(p, WARN_META_MISSING);
            return p;
        }
        p.spec = true;
        p.metaName = meta;

        byte[] metaBytes = readEntry(zip, meta);
        Map<String, Object> m = metaBytes == null ? null
                : Toml.parse(new String(metaBytes, java.nio.charset.Charset.forName("UTF-8")));
        if (m == null) {
            return fail(p, ERR_BADMETA, "toml");
        }

        Object sv = m.get("spec_version");
        if (sv == null) {
            warn(p, WARN_SPEC_MISSING);
            p.specVersion = 1;
        } else if (sv instanceof Long) {
            long v = ((Long) sv).longValue();
            if (v < 0) {
                return fail(p, ERR_BADMETA, "spec_version");
            }
            p.specVersion = v > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) v;
            if (v > SUPPORTED_SPEC) {
                warn(p, WARN_SPEC_NEWER);
            }
        } else {
            return fail(p, ERR_BADMETA, "spec_version");
        }

        Object o = m.get("name");
        if (!(o instanceof String)) {
            return fail(p, ERR_BADMETA, "name");
        }
        String name = (String) o;
        if (name.length() < 1 || name.length() > 64) {
            return fail(p, ERR_BADMETA, "name");
        }
        p.name = name;

        o = m.get("version_name");
        if (!(o instanceof String)) {
            return fail(p, ERR_BADMETA, "version_name");
        }
        if (!VER_RE.matcher((String) o).matches()) {
            return fail(p, ERR_VERFMT, "version_name");
        }
        p.versionName = (String) o;

        o = m.get("version_code");
        if (!(o instanceof Long)) {
            return fail(p, ERR_BADMETA, "version_code");
        }
        long code = ((Long) o).longValue();
        if (code < 0) {
            return fail(p, ERR_VERFMT, "version_code");
        }
        p.versionCode = code > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) code;

        o = m.get("game_version");
        if (!(o instanceof String) || ((String) o).length() == 0) {
            return fail(p, ERR_BADMETA, "game_version");
        }
        p.gameVersion = (String) o;

        o = m.get("authors");
        if (!(o instanceof List)) {
            return fail(p, ERR_BADMETA, "authors");
        }
        List<?> authors = (List<?>) o;
        if (authors.isEmpty()) {
            return fail(p, ERR_BADMETA, "authors");
        }
        for (int i = 0; i < authors.size(); i++) {
            if (!(authors.get(i) instanceof String)) {
                return fail(p, ERR_BADMETA, "authors");
            }
            p.authors.add((String) authors.get(i));
        }

        o = m.get("id");
        if (o != null) {
            if (o instanceof String && ID_RE.matcher((String) o).matches()) {
                p.id = (String) o;
            } else {
                warn(p, WARN_BADFIELD);
            }
        }
        o = m.get("update_code");
        if (o != null) {
            if (o instanceof Long) {
                p.updateCode = ((Long) o).intValue();
            } else {
                warn(p, WARN_BADFIELD);
            }
        }
        o = m.get("license");
        if (o != null) {
            if (o instanceof String) {
                p.license = (String) o;
            } else {
                warn(p, WARN_BADFIELD);
            }
        }
        o = m.get("description");
        if (o != null) {
            if (o instanceof String) {
                p.description = (String) o;
            } else {
                warn(p, WARN_BADFIELD);
            }
        }
        o = m.get("homepage");
        if (o != null) {
            if (o instanceof String) {
                p.homepage = (String) o;
            } else {
                warn(p, WARN_BADFIELD);
            }
        }
        o = m.get("docs");
        if (o != null) {
            if (!(o instanceof List)) {
                warn(p, WARN_BADFIELD);
            } else {
                List<?> arr = (List<?>) o;
                for (int i = 0; i < arr.size(); i++) {
                    Object e = arr.get(i);
                    if (!(e instanceof Map)) {
                        warn(p, WARN_BADFIELD);
                        continue;
                    }
                    Map<?, ?> t = (Map<?, ?>) e;
                    Object f = t.get("file");
                    if (!(f instanceof String)) {
                        warn(p, WARN_BADFIELD);
                        continue;
                    }
                    String rel = normEntry((String) f);
                    if (rel == null || rel.endsWith("/") || !files.contains(rel)) {
                        warn(p, WARN_NODOC);
                        continue;
                    }
                    Doc d = new Doc();
                    d.file = rel;
                    Object lang = t.get("lang");
                    if (lang instanceof String) {
                        d.lang = (String) lang;
                    } else if (lang != null) {
                        warn(p, WARN_BADFIELD);
                    }
                    Object title = t.get("title");
                    if (title instanceof String && ((String) title).length() > 0) {
                        d.title = (String) title;
                    } else {
                        d.title = stem(rel);
                        if (title != null && !(title instanceof String)) {
                            warn(p, WARN_BADFIELD);
                        }
                    }
                    p.docs.add(d);
                }
            }
        }

        if (p.license.length() > 0 && !files.contains("LICENSE")) {
            warn(p, WARN_NOLICENSE);
        }

        for (int i = 0; i < names.size(); i++) {
            String n = names.get(i);
            if (n.startsWith("Mod/Mod/") || n.equals("Mod/Mod")) {
                return fail(p, ERR_NESTEDMOD, n);
            }
        }

        boolean hasModDir = false;
        for (int i = 0; i < names.size(); i++) {
            if (names.get(i).startsWith("Mod/")) {
                hasModDir = true;
                break;
            }
        }
        if (hasModDir) {
            if (!files.contains("Mod/mod.txt")) {
                return fail(p, ERR_NOMODTXT, "Mod/mod.txt");
            }
            p.payloadRoot = "Mod/";
        } else {
            int best = Integer.MAX_VALUE;
            List<String> cands = new ArrayList<String>();
            for (String f : files) {
                if (!f.equals("mod.txt") && !f.endsWith("/mod.txt")) {
                    continue;
                }
                String dir = f.length() == 7 ? "" : f.substring(0, f.length() - 7);
                int depth = 0;
                for (int k = 0; k < dir.length(); k++) {
                    if (dir.charAt(k) == '/') {
                        depth++;
                    }
                }
                if (depth < best) {
                    best = depth;
                    cands.clear();
                    cands.add(dir);
                } else if (depth == best) {
                    cands.add(dir);
                }
            }
            if (cands.isEmpty()) {
                return fail(p, ERR_NOMODTXT, "mod.txt");
            }
            if (cands.size() > 1) {
                return fail(p, ERR_AMBIGUOUS, cands.get(0) + " | " + cands.get(1));
            }
            p.payloadRoot = cands.get(0);
        }

        List<String> keep = new ArrayList<String>();
        for (String f : files) {
            if (isPackageFile(f)) {
                keep.add(f);
            }
        }
        Collections.sort(keep);
        p.keep = keep;
        return p;
    }

    private static String stem(String rel) {
        int slash = rel.lastIndexOf('/');
        String base = slash >= 0 ? rel.substring(slash + 1) : rel;
        if (base.toLowerCase(java.util.Locale.US).endsWith(".md")) {
            base = base.substring(0, base.length() - 3);
        }
        return base;
    }

    private static byte[] readEntry(byte[] zip, String want) {
        try {
            ZipInputStream zin = new ZipInputStream(new ByteArrayInputStream(zip));
            try {
                ZipEntry ze;
                while ((ze = zin.getNextEntry()) != null) {
                    String norm = normEntry(ze.getName());
                    if (want.equals(norm) && !ze.isDirectory()) {
                        return readAll(zin, MAX_DOC_BYTES);
                    }
                    zin.closeEntry();
                }
            } finally {
                zin.close();
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static byte[] readAll(InputStream in, int cap) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) {
            bos.write(buf, 0, n);
            if (bos.size() > cap) {
                break;
            }
        }
        return bos.toByteArray();
    }

    /**
     * Pages of a stored package, for display: the indexed docs that exist in packDir, then the
     * pages found under DOCS/ that the index does not list.
     */
    public static List<Doc> listDocs(File packDir) {
        List<Doc> out = new ArrayList<Doc>();
        if (packDir == null || !packDir.isDirectory()) {
            return out;
        }
        Set<String> seen = new HashSet<String>();
        File mf = new File(packDir, META_TOML);
        if (!mf.isFile()) {
            mf = new File(packDir, META_TOML_ALT);
        }
        if (mf.isFile()) {
            try {
                Map<String, Object> m = Toml.parse(readText(mf, MAX_DOC_BYTES));
                Object d = m == null ? null : m.get("docs");
                if (d instanceof List) {
                    List<?> arr = (List<?>) d;
                    for (int i = 0; i < arr.size(); i++) {
                        Object e = arr.get(i);
                        if (!(e instanceof Map)) {
                            continue;
                        }
                        Map<?, ?> t = (Map<?, ?>) e;
                        Object f = t.get("file");
                        if (!(f instanceof String)) {
                            continue;
                        }
                        String rel = normEntry((String) f);
                        if (rel == null || rel.endsWith("/") || seen.contains(rel)) {
                            continue;
                        }
                        File df = new File(packDir, rel);
                        if (!df.isFile() || !isInside(df, packDir)) {
                            continue;
                        }
                        Doc doc = new Doc();
                        doc.file = rel;
                        Object lang = t.get("lang");
                        if (lang instanceof String) {
                            doc.lang = (String) lang;
                        }
                        Object title = t.get("title");
                        doc.title = (title instanceof String && ((String) title).length() > 0)
                                ? (String) title : stem(rel);
                        seen.add(rel);
                        out.add(doc);
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        List<String> extra = new ArrayList<String>();
        collectPages(new File(packDir, "DOCS"), packDir, extra);
        Collections.sort(extra);
        for (int i = 0; i < extra.size(); i++) {
            String rel = extra.get(i);
            if (seen.contains(rel)) {
                continue;
            }
            Doc doc = new Doc();
            doc.file = rel;
            doc.title = stem(rel);
            out.add(doc);
        }
        return out;
    }

    private static void collectPages(File dir, File root, List<String> out) {
        if (dir == null || !dir.isDirectory()) {
            return;
        }
        File[] kids = dir.listFiles();
        if (kids == null) {
            return;
        }
        for (int i = 0; i < kids.length; i++) {
            File k = kids[i];
            if (k.isDirectory()) {
                collectPages(k, root, out);
            } else if (k.getName().toLowerCase(java.util.Locale.US).endsWith(".md")) {
                String rel = relative(root, k);
                if (rel != null) {
                    out.add(rel);
                }
            }
        }
    }

    private static String relative(File root, File f) {
        try {
            String r = root.getCanonicalPath();
            String c = f.getCanonicalPath();
            if (!c.startsWith(r)) {
                return null;
            }
            String rel = c.substring(r.length()).replace('\\', '/');
            while (rel.startsWith("/")) {
                rel = rel.substring(1);
            }
            return rel.length() == 0 ? null : rel;
        } catch (Throwable t) {
            return null;
        }
    }

    private static boolean isInside(File child, File parent) {
        String rel = relative(parent, child);
        return rel != null;
    }

    /** Text of one stored docs page; empty when the file is missing, unsafe or too large. */
    public static String readDoc(File packDir, String rel) {
        if (packDir == null || rel == null) {
            return "";
        }
        String norm = normEntry(rel);
        if (norm == null || norm.endsWith("/")) {
            return "";
        }
        File f = new File(packDir, norm);
        if (!f.isFile() || !isInside(f, packDir)) {
            return "";
        }
        return readText(f, MAX_DOC_BYTES);
    }

    private static String readText(File f, int cap) {
        try {
            FileInputStream in = new FileInputStream(f);
            try {
                byte[] all = readAll(in, cap);
                return new String(all, java.nio.charset.Charset.forName("UTF-8"));
            } finally {
                in.close();
            }
        } catch (Throwable t) {
            return "";
        }
    }
}
