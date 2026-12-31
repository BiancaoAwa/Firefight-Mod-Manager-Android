package com.windowsgames.firefight;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Reader for the Firefight mod package format (spec 0.1.0): archive rules of the central
 * directory, the payload root, Mod_Information.toml metadata, the validation table of
 * section 10 and the DOCS index.
 *
 * Errors reject the whole package; warnings let the import continue and are kept for display.
 * Pure Java so the same code runs on the device and in the offline JVM checks.
 */
public final class ModPack {

    /** Highest document version this reader supports (spec section 11). */
    public static final String SUPPORTED_SPEC = "0.2.0";

    public static final String META_TOML = "Mod_Information.toml";
    public static final String META_TOML_ALT = "ModInformation.toml";

    // Errors (section 10).
    public static final String ERR_BADZIP = "badzip";
    public static final String ERR_BADMETHOD = "badmethod";
    public static final String ERR_BADNAME = "badname";
    public static final String ERR_SYMLINK = "symlink";
    public static final String ERR_DUPPATH = "duppath";
    public static final String ERR_TOOMANY = "toomany";
    public static final String ERR_TOOBIG = "toobig";
    public static final String ERR_NOMODTXT = "nomodtxt";
    public static final String ERR_NESTEDMOD = "nestedmod";
    public static final String ERR_CONFLICT = "conflict";
    /** Retired in spec 0.2.0 (bundles are read by BundleReader); kept for the single-package API. */
    public static final String ERR_BUNDLE = "bundle";
    public static final String ERR_BADMETA = "badmeta";
    public static final String ERR_BADVER = "badver";
    public static final String ERR_BADFIELD = "badfield";
    public static final String ERR_GAMEVER = "gamever";
    public static final String ERR_LINKERR = "linkerr";
    public static final String ERR_DOCPATH = "docpath";
    public static final String ERR_SAVE = "save";

    // Warnings (section 10).
    public static final String WARN_META_MISSING = "meta_missing";
    public static final String WARN_SPEC_MISSING = "spec_missing";
    public static final String WARN_SPEC_NEWER = "spec_newer";
    public static final String WARN_ID_INVALID = "id_invalid";
    public static final String WARN_LINK_URL = "link_url";
    public static final String WARN_NOLICENSE = "nolicense";
    public static final String WARN_NODOC = "nodoc";
    public static final String WARN_DUP_ID = "dup_id";
    public static final String WARN_BADREQ = "badreq";

    public static final String KIND_PACKAGE = "package";
    public static final String KIND_BUNDLE = "bundle";
    public static final String KIND_REJECT = "reject";

    private static final Pattern ID_RE = Pattern.compile("^[a-z0-9][a-z0-9._-]{0,63}$");
    private static final Pattern VER_RE = Pattern.compile(
            "^(0|[1-9][0-9]*)\\.(0|[1-9][0-9]*)\\.(0|[1-9][0-9]*)$");
    private static final Pattern GAMEVER_RE = Pattern.compile("^(0|[1-9][0-9]*)(\\.(0|[1-9][0-9]*))*$");
    private static final Pattern LANG_RE = Pattern.compile("^[a-z]{2}(-[A-Z]{2})?$");
    private static final int MAX_DOC_BYTES = 1024 * 1024;
    private static final int MAX_META_BYTES = 512 * 1024;

    /** One archive entry (after the name rules of section 4.2). */
    public static final class Entry {
        public String name = "";
        /** Entry name exactly as stored in the archive (used to open it through ZipFile). */
        public String rawName = "";
        public boolean dir = false;
        /** Archiving-system metadata (__MACOSX/, ._*, .DS_Store, Thumbs.db, desktop.ini): not payload. */
        public boolean junk = false;
        /** Declared uncompressed size from the central directory. */
        public long size = 0;
        public int method = 0;
        /** Local header offset and compressed size from the central directory (raw entry reader). */
        public long localOffset = -1;
        public long compressedSize = -1;
    }

    /** One member of a bundle archive (spec 0.2.0 section 9.2). */
    public static final class Member {
        /** Top-level directory name of the member. */
        public String dir = "";
        /** Archive-relative package root: dir + "/". */
        public String root = "";
        /** True when the member has no Mod/ folder and no metadata: its payload is the member root. */
        public boolean legacy = false;
        public String payloadRoot = "";
        public String modTxt = "";
        /** Structural reject of this member (nomodtxt / conflict); "" when the layout is fine. */
        public String error = "";
        public String detail = "";
    }

    /** How the top level of an archive is laid out (section 10.2 of spec 0.2.0). */
    public static final class Classification {
        public String kind = KIND_REJECT;
        /** Archive-level reject code, or the single package's structural reject. */
        public String error = "";
        public String detail = "";
        /** Package: archive-relative package root, "" or "member/". */
        public String root = "";
        /** Package: false when the archive carries Mod/ or metadata at its top level. */
        public boolean legacy = false;
        public String payloadRoot = "";
        public String modTxt = "";
        public List<Member> members = new ArrayList<Member>();

        public boolean isReject() {
            return KIND_REJECT.equals(kind);
        }
    }

    /** One DOCS page: the archive-relative path, the language tag and the display title. */
    public static final class Doc {
        public String file = "";
        public String lang = "";
        public String title = "";
    }

    /** One accepted entry of the metadata links array. */
    public static final class Link {
        public String url = "";
        public String title = "";
    }

    /** Result of inspecting one archive. */
    public static final class Package {
        /** True when the archive carries a metadata file (a spec package); false for legacy packages. */
        public boolean spec = false;
        /** Exact archive name of the metadata file, or "". */
        public String metaName = "";
        public List<Entry> entries = new ArrayList<Entry>();
        /** Archive-relative package root: "" for a single package, "member/" for a bundle member. */
        public String root = "";
        /** Archive-relative payload prefix ending with '/', or "" for the archive root. */
        public String payloadRoot = "";
        /** Exact archive name of the mod.txt entry that defines the payload root. */
        public String modTxt = "";
        public boolean idAccepted = false;
        public String id = "";
        public String name = "";
        public String versionName = "";
        public int versionCode = -1;
        public String specVersion = "";
        public String gvTarget = "";
        public String gvMin = "";
        public String gvMax = "";
        public String gvDev = "";
        public List<String> authors = new ArrayList<String>();
        public String license = "";
        public String description = "";
        public List<Link> links = new ArrayList<Link>();
        public List<Doc> docs = new ArrayList<Doc>();
        /** Entries of the metadata requires array (optional, spec 0.2.0). */
        public List<String> requires = new ArrayList<String>();
        public List<String> warnings = new ArrayList<String>();
        public String error = "";
        public String detail = "";
        /** Package-level files kept in the library: metadata, README.md, LICENSE, DOCS/** (exact names). */
        public List<String> keep = new ArrayList<String>();
        public int entryCount = 0;
    }

    private ModPack() {
    }

    // ---------------------------------------------------------------- entry names (4.2)

    /**
     * Normalized entry name (backslashes turned into '/'), or null when the name breaks the
     * package rules: absolute path, ".." segment, drive letter, empty segment or a segment
     * over 255 bytes. A trailing '/' (directory entry) is kept.
     */
    public static String normEntry(String raw) {
        if (raw == null) {
            return null;
        }
        String s = raw.indexOf('\\') >= 0 ? raw.replace('\\', '/') : raw;
        int n = s.length();
        if (n == 0 || s.charAt(0) == '/') {
            return null;
        }
        int segStart = 0;
        for (int i = 0; i <= n; i++) {
            if (i < n && s.charAt(i) != '/') {
                continue;
            }
            int segLen = i - segStart;
            if (segLen == 0) {
                // an empty last segment is the marker of a directory entry ("DOCS/")
                if (i == n && s.charAt(n - 1) == '/') {
                    break;
                }
                return null;
            }
            if (segLen == 2 && s.charAt(segStart) == '.' && s.charAt(segStart + 1) == '.') {
                return null;
            }
            if (segLen >= 2 && s.charAt(segStart + 1) == ':') {
                return null;
            }
            if (utf8Length(s, segStart, i) > 255) {
                return null;
            }
            segStart = i + 1;
        }
        return s;
    }

    /** UTF-8 byte length of s[from, to) without building a byte array. */
    private static int utf8Length(String s, int from, int to) {
        int n = 0;
        for (int i = from; i < to; i++) {
            char c = s.charAt(i);
            if (c < 0x80) {
                n += 1;
            } else if (c < 0x800) {
                n += 2;
            } else if (Character.isHighSurrogate(c) && i + 1 < to && Character.isLowSurrogate(s.charAt(i + 1))) {
                n += 4;
                i++;
            } else {
                n += 3;
            }
        }
        return n;
    }

    /** ASCII-only lower case (spec names match ASCII case-insensitively). */
    private static String asciiLower(String s) {
        StringBuilder sb = null;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= 'A' && c <= 'Z') {
                if (sb == null) {
                    sb = new StringBuilder(s);
                }
                sb.setCharAt(i, (char) (c + 32));
            }
        }
        return sb == null ? s : sb.toString();
    }

    private static boolean equalsCI(String a, String b) {
        return a != null && b != null && a.length() == b.length()
                && regionCI(a, 0, a.length(), b);
    }

    /** ASCII case-insensitive comparison of s[from, to) with lit (no substring). */
    private static boolean regionCI(String s, int from, int to, String lit) {
        if (to - from != lit.length()) {
            return false;
        }
        for (int i = 0; i < lit.length(); i++) {
            char x = s.charAt(from + i);
            char y = lit.charAt(i);
            if (x == y) {
                continue;
            }
            if (x >= 'A' && x <= 'Z') {
                x = (char) (x + 32);
            }
            if (y >= 'A' && y <= 'Z') {
                y = (char) (y + 32);
            }
            if (x != y) {
                return false;
            }
        }
        return true;
    }

    private static String stripSlash(String n) {
        return n.endsWith("/") ? n.substring(0, n.length() - 1) : n;
    }

    private static String firstSeg(String norm) {
        String t = stripSlash(norm);
        int sl = t.indexOf('/');
        return sl < 0 ? t : t.substring(0, sl);
    }

    private static String baseNameOf(String norm) {
        String t = stripSlash(norm);
        int sl = t.lastIndexOf('/');
        return sl < 0 ? t : t.substring(sl + 1);
    }

    /** Directory prefix of a normalized entry name: "" or "A/B/". */
    private static String dirOf(String norm) {
        int sl = norm.lastIndexOf('/');
        return sl < 0 ? "" : norm.substring(0, sl + 1);
    }

    private static final Charset UTF8 = Charset.forName("UTF-8");

    static String strictUtf8(byte[] raw) {
        try {
            CharsetDecoder dec = UTF8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT);
            return dec.decode(ByteBuffer.wrap(raw)).toString();
        } catch (CharacterCodingException e) {
            return null;
        } catch (Throwable t) {
            return null;
        }
    }

    // ---------------------------------------------------------------- helpers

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

    /** Junk entries of the archiving system do not count when locating the payload (section 9). */
    static boolean isJunk(String norm, boolean dir) {
        int len = norm.length();
        if (len > 0 && norm.charAt(len - 1) == '/') {
            len--;
        }
        if (len <= 0) {
            return false;
        }
        int sl = norm.indexOf('/');
        int firstEnd = sl < 0 || sl >= len ? len : sl;
        if (regionCI(norm, 0, firstEnd, "__MACOSX")) {
            return true;
        }
        int bs = norm.lastIndexOf('/', len - 1);
        int baseStart = bs < 0 ? 0 : bs + 1;
        if (len - baseStart >= 2 && norm.charAt(baseStart) == '.' && norm.charAt(baseStart + 1) == '_') {
            return true;
        }
        return regionCI(norm, baseStart, len, ".DS_Store")
                || regionCI(norm, baseStart, len, "Thumbs.db")
                || regionCI(norm, baseStart, len, "desktop.ini");
    }

    private static byte[] readAll(InputStream in, int cap) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream(Math.min(cap + 1, 65536));
        byte[] buf = new byte[16384];
        int n;
        while ((n = in.read(buf)) > 0) {
            bos.write(buf, 0, n);
            if (bos.size() > cap) {
                break;
            }
        }
        return bos.toByteArray();
    }

    /** Regular file directly inside pkgRoot matching name (ci); exact spelling preferred. */
    private static Entry pickRootFile(List<Entry> entries, String pkgRoot, String name) {
        Entry ci = null;
        for (int k = 0; k < entries.size(); k++) {
            Entry e = entries.get(k);
            if (e.dir || e.junk) {
                continue;
            }
            if (!dirOf(e.name).equals(pkgRoot)) {
                continue;
            }
            String base = baseNameOf(e.name);
            if (name.equals(base)) {
                return e;
            }
            if (ci == null && equalsCI(base, name)) {
                ci = e;
            }
        }
        return ci;
    }

    /** Metadata file directly inside pkgRoot, or null. */
    private static Entry pickMeta(List<Entry> entries, String pkgRoot) {
        Entry meta = pickRootFile(entries, pkgRoot, META_TOML);
        if (meta == null) {
            meta = pickRootFile(entries, pkgRoot, META_TOML_ALT);
        }
        return meta;
    }

    /**
     * Directory named name directly inside pkgRoot (ci); exact segment preferred over a variant.
     * Returns the full archive prefix ending with '/' (e.g. "Mod/" or "member/Mod/"), or null.
     */
    private static String pickRootDir(List<Entry> entries, String pkgRoot, String name) {
        String exact = null;
        String ci = null;
        for (int k = 0; k < entries.size(); k++) {
            Entry e = entries.get(k);
            if (e.junk || !e.name.startsWith(pkgRoot)) {
                continue;
            }
            String rel = e.name.substring(pkgRoot.length());
            if (rel.length() == 0) {
                continue;
            }
            boolean isDirLike = e.dir || stripSlash(rel).indexOf('/') >= 0;
            if (!isDirLike) {
                continue;
            }
            String first = firstSeg(stripSlash(rel));
            if (name.equals(first)) {
                exact = first;
            } else if (ci == null && equalsCI(first, name)) {
                ci = first;
            }
        }
        String seg = exact != null ? exact : ci;
        return seg == null ? null : pkgRoot + seg + "/";
    }

    /** Regular file directly inside dirPrefix whose name matches name (ci); exact preferred. */
    private static String directFile(List<Entry> entries, String dirPrefix, String name) {
        String ci = null;
        for (int k = 0; k < entries.size(); k++) {
            Entry e = entries.get(k);
            if (e.dir || e.junk) {
                continue;
            }
            if (!e.name.startsWith(dirPrefix)) {
                continue;
            }
            String rest = e.name.substring(dirPrefix.length());
            if (rest.length() == 0 || rest.indexOf('/') >= 0) {
                continue;
            }
            if (name.equals(rest)) {
                return e.name;
            }
            if (ci == null && equalsCI(rest, name)) {
                ci = e.name;
            }
        }
        return ci;
    }

    /** A directory named Mod inside the payload root (section 5 / section 10 "nested Mod/Mod/"). */
    private static boolean hasNestedMod(List<Entry> entries, String root) {
        for (int k = 0; k < entries.size(); k++) {
            Entry e = entries.get(k);
            if (e.junk) {
                continue;
            }
            if (root.length() > 0 && !e.name.startsWith(root)) {
                continue;
            }
            String rel = root.length() > 0 ? e.name.substring(root.length()) : e.name;
            if (rel.length() == 0) {
                continue;
            }
            String t = stripSlash(rel);
            String first = firstSeg(t);
            boolean dirLike = e.dir || t.indexOf('/') >= 0;
            if (dirLike && equalsCI(first, "Mod")) {
                return true;
            }
        }
        return false;
    }

    /**
     * Directories inside scope that directly contain a regular mod.txt (junk ignored), in
     * archive order; the exact spelling "mod.txt" wins over a case variant in the same folder.
     */
    private static Map<String, String> modTxtDirs(List<Entry> entries, String scope) {
        Map<String, String> dirs = new LinkedHashMap<String, String>();
        for (int k = 0; k < entries.size(); k++) {
            Entry e = entries.get(k);
            if (e.dir || e.junk || !e.name.startsWith(scope)) {
                continue;
            }
            String base = baseNameOf(e.name);
            if (!equalsCI(base, "mod.txt")) {
                continue;
            }
            String dir = dirOf(e.name);
            String cur = dirs.get(dir);
            if (cur == null || "mod.txt".equals(base)) {
                dirs.put(dir, e.name);
            }
        }
        return dirs;
    }

    private static int depthOf(String dir) {
        int depth = 0;
        for (int q = 0; q < dir.length(); q++) {
            if (dir.charAt(q) == '/') {
                depth++;
            }
        }
        return depth;
    }

    private static int compareCodePoints(String a, String b) {
        int i = 0;
        int j = 0;
        while (i < a.length() && j < b.length()) {
            int ca = a.codePointAt(i);
            int cb = b.codePointAt(j);
            if (ca != cb) {
                return ca < cb ? -1 : 1;
            }
            i += Character.charCount(ca);
            j += Character.charCount(cb);
        }
        return (a.length() - i) - (b.length() - j);
    }

    /**
     * Layout rules of section 10.2 within one package root: a Mod/ folder (payload root Mod/,
     * a second folder with mod.txt is a conflict) or the unique shallowest folder that directly
     * contains mod.txt. Fills out.payloadRoot / out.modTxt; on failure fills out.error/detail.
     */
    private static boolean analyzePackage(List<Entry> entries, String pkgRoot, Classification out) {
        String modDir = pickRootDir(entries, pkgRoot, "Mod");
        Map<String, String> dirs = modTxtDirs(entries, pkgRoot);
        if (modDir != null) {
            String mt = directFile(entries, modDir, "mod.txt");
            if (mt == null) {
                out.error = ERR_NOMODTXT;
                out.detail = modDir + "mod.txt";
                return false;
            }
            for (Map.Entry<String, String> d : dirs.entrySet()) {
                if (!d.getKey().equals(modDir)) {
                    out.error = ERR_CONFLICT;
                    out.detail = d.getValue();
                    return false;
                }
            }
            out.payloadRoot = modDir;
            out.modTxt = mt;
            return true;
        }
        if (dirs.isEmpty()) {
            out.error = ERR_NOMODTXT;
            out.detail = "mod.txt";
            return false;
        }
        String win = null;
        String winMt = null;
        int best = Integer.MAX_VALUE;
        int ties = 0;
        for (Map.Entry<String, String> d : dirs.entrySet()) {
            int depth = depthOf(d.getKey());
            if (depth < best) {
                best = depth;
                win = d.getKey();
                winMt = d.getValue();
                ties = 1;
            } else if (depth == best) {
                ties++;
            }
        }
        if (win == null || ties != 1) {
            out.error = ERR_NOMODTXT;
            out.detail = "mod.txt";
            return false;
        }
        out.payloadRoot = win;
        out.modTxt = winMt;
        return true;
    }

    /** Top-level directories of the archive (non-junk, dir-like entries), distinct, in archive order. */
    private static List<String> topDirs(List<Entry> entries) {
        List<String> out = new ArrayList<String>();
        Set<String> seen = new HashSet<String>();
        for (int k = 0; k < entries.size(); k++) {
            Entry e = entries.get(k);
            if (e.junk) {
                continue;
            }
            String t = stripSlash(e.name);
            boolean dirLike = e.dir || t.indexOf('/') >= 0;
            if (!dirLike || t.length() == 0) {
                continue;
            }
            String first = firstSeg(t);
            if (first.length() == 0 || equalsCI(first, "__MACOSX")) {
                continue;
            }
            if (seen.add(first)) {
                out.add(first);
            }
        }
        return out;
    }

    /**
     * Classifies an archive by its top level (section 10.2, spec 0.2.0):
     * 1) top level has Mod/ or a metadata file -> single package;
     * 2) top level has mod.txt -> legacy package;
     * 3) top level has one or more member folders -> bundle;
     * 4) exactly one folder anywhere directly contains mod.txt -> legacy package;
     * 5) reject.
     */
    public static Classification classify(List<Entry> entries) {
        Classification cl = new Classification();
        if (entries == null || entries.isEmpty()) {
            cl.error = ERR_NOMODTXT;
            cl.detail = "mod.txt";
            return cl;
        }
        Entry rootMeta = pickMeta(entries, "");
        String rootModDir = pickRootDir(entries, "", "Mod");
        if (rootMeta != null || rootModDir != null) {
            cl.kind = KIND_PACKAGE;
            cl.root = "";
            cl.legacy = rootMeta == null;
            if (!analyzePackage(entries, "", cl)) {
                cl.kind = KIND_REJECT;
            }
            return cl;
        }
        String rootMt = directFile(entries, "", "mod.txt");
        if (rootMt != null) {
            cl.kind = KIND_PACKAGE;
            cl.root = "";
            cl.legacy = true;
            cl.payloadRoot = "";
            cl.modTxt = rootMt;
            return cl;
        }
        List<Member> members = new ArrayList<Member>();
        List<String> tops = topDirs(entries);
        for (int k = 0; k < tops.size(); k++) {
            String dir = tops.get(k);
            String root = dir + "/";
            String md = pickRootDir(entries, root, "Mod");
            boolean hasMeta = pickMeta(entries, root) != null;
            String mt = directFile(entries, root, "mod.txt");
            Member m = null;
            if (md != null || hasMeta) {
                m = new Member();
                m.dir = dir;
                m.root = root;
                m.legacy = false;
                Classification t = new Classification();
                if (analyzePackage(entries, root, t)) {
                    m.payloadRoot = t.payloadRoot;
                    m.modTxt = t.modTxt;
                } else {
                    m.error = t.error;
                    m.detail = t.detail;
                }
            } else if (mt != null) {
                m = new Member();
                m.dir = dir;
                m.root = root;
                m.legacy = true;
                m.payloadRoot = root;
                m.modTxt = mt;
            }
            if (m != null) {
                members.add(m);
            }
        }
        if (!members.isEmpty()) {
            Collections.sort(members, new java.util.Comparator<Member>() {
                public int compare(Member a, Member b) {
                    return compareCodePoints(a.dir, b.dir);
                }
            });
            if (members.size() > ArchiveSource.MAX_MEMBERS) {
                cl.error = ERR_TOOMANY;
                cl.detail = "";
                return cl;
            }
            cl.kind = KIND_BUNDLE;
            cl.members = members;
            return cl;
        }
        cl.kind = KIND_PACKAGE;
        cl.root = "";
        cl.legacy = true;
        if (!analyzePackage(entries, "", cl)) {
            cl.kind = KIND_REJECT;
            cl.detail = cl.detail;
        }
        return cl;
    }

    // ---------------------------------------------------------------- inspect

    /** Classifies the archive first; bundles are rejected with "bundle" (use BundleReader). */
    public static Classification classify(byte[] zip) {
        Classification cl = new Classification();
        if (zip == null || zip.length == 0) {
            cl.error = ERR_BADZIP;
            return cl;
        }
        ArchiveSource src = ArchiveSource.of(zip);
        try {
            ArchiveSource.Listing lst = src.listing();
            if (!lst.ok()) {
                cl.error = lst.error;
                cl.detail = lst.detail;
                return cl;
            }
            return classify(lst.entries);
        } finally {
            src.close();
        }
    }

    /** Inspects one archive: sections 4, 5, 6, 7 and 10 of the specification (single package). */
    public static Package inspect(byte[] zip) {
        if (zip == null || zip.length == 0) {
            return fail(new Package(), ERR_BADZIP, "");
        }
        ArchiveSource src = ArchiveSource.of(zip);
        try {
            return inspect(src);
        } finally {
            src.close();
        }
    }

    /** Inspects a validated archive source as one package (0.1.0 packages and 0.2.0 too). */
    public static Package inspect(ArchiveSource src) {
        Package p = new Package();
        if (src == null) {
            return fail(p, ERR_BADZIP, "");
        }
        ArchiveSource.Listing lst = src.listing();
        if (!lst.ok()) {
            return fail(p, lst.error, lst.detail);
        }
        List<Entry> entries = lst.entries;
        p.entries = entries;
        p.entryCount = entries.size();
        Classification cl = classify(entries);
        if (KIND_REJECT.equals(cl.kind)) {
            return fail(p, cl.error, cl.detail);
        }
        if (KIND_BUNDLE.equals(cl.kind)) {
            return fail(p, ERR_BUNDLE, "");
        }
        return inspectPackage(src, entries, cl.root, cl.payloadRoot, cl.modTxt, cl.legacy, p);
    }

    /**
     * Validates one package (its metadata, docs, links and requires) inside pkgRoot. The
     * payload root and mod.txt were resolved by the classification.
     */
    public static Package inspectPackage(ArchiveSource src, List<Entry> entries, String pkgRoot,
            String payloadRoot, String modTxt, boolean legacy, Package p) {
        p.root = pkgRoot;
        p.payloadRoot = payloadRoot;
        p.modTxt = modTxt;
        if (hasNestedMod(entries, payloadRoot)) {
            return fail(p, ERR_NESTEDMOD, payloadRoot + "Mod/");
        }
        Entry meta = pickMeta(entries, pkgRoot);
        p.keep = collectKeep(entries, pkgRoot, meta);
        if (meta == null) {
            warn(p, WARN_META_MISSING);
            p.specVersion = SUPPORTED_SPEC;
            return p;
        }
        p.spec = true;
        p.metaName = meta.name;
        if (meta.size > ArchiveSource.MAX_META_BYTES) {
            return fail(p, ERR_TOOBIG, meta.name);
        }
        byte[] mb = src.read(meta, ArchiveSource.MAX_META_BYTES);
        if (mb == null) {
            return fail(p, ERR_BADMETA, "read");
        }
        if (mb.length > ArchiveSource.MAX_META_BYTES) {
            return fail(p, ERR_TOOBIG, meta.name);
        }
        if (mb.length >= 3 && (mb[0] & 0xFF) == 0xEF && (mb[1] & 0xFF) == 0xBB && (mb[2] & 0xFF) == 0xBF) {
            return fail(p, ERR_BADMETA, "bom");
        }
        String text = strictUtf8(mb);
        if (text == null) {
            return fail(p, ERR_BADMETA, "utf8");
        }
        Map<String, Object> m = Toml.parse(text);
        if (m == null) {
            return fail(p, ERR_BADMETA, "toml");
        }
        validate(p, m, entries, pkgRoot);
        return p;
    }

    private static List<String> collectKeep(List<Entry> entries, String pkgRoot, Entry meta) {
        List<String> keep = new ArrayList<String>();
        if (meta != null) {
            keep.add(meta.name);
        }
        Entry readme = pickRootFile(entries, pkgRoot, "README.md");
        if (readme != null && !keep.contains(readme.name)) {
            keep.add(readme.name);
        }
        Entry lic = pickRootFile(entries, pkgRoot, "LICENSE");
        if (lic != null && !keep.contains(lic.name)) {
            keep.add(lic.name);
        }
        String docsDir = pickRootDir(entries, pkgRoot, "DOCS");
        if (docsDir != null) {
            for (int k = 0; k < entries.size(); k++) {
                Entry e = entries.get(k);
                if (!e.dir && !e.junk && e.name.startsWith(docsDir) && !keep.contains(e.name)) {
                    keep.add(e.name);
                }
            }
        }
        Collections.sort(keep);
        return keep;
    }

    // ---------------------------------------------------------------- section 10 validation

    private static void validate(Package p, Map<String, Object> m, List<Entry> entries, String pkgRoot) {
        // spec_version
        Object o = m.get("spec_version");
        if (o == null) {
            warn(p, WARN_SPEC_MISSING);
            p.specVersion = "0.1.0";
        } else if (!(o instanceof String) || !VER_RE.matcher((String) o).matches()) {
            fail(p, ERR_BADVER, "spec_version");
            return;
        } else {
            p.specVersion = (String) o;
            if (compareVersions(p.specVersion, SUPPORTED_SPEC) > 0) {
                warn(p, WARN_SPEC_NEWER);
            }
        }

        // name
        o = m.get("name");
        if (!(o instanceof String)) {
            fail(p, ERR_BADFIELD, "name");
            return;
        }
        String name = (String) o;
        int cps = name.codePointCount(0, name.length());
        if (cps < 1 || cps > 64) {
            fail(p, ERR_BADFIELD, "name");
            return;
        }
        p.name = name;

        // version_name
        o = m.get("version_name");
        if (!(o instanceof String)) {
            fail(p, ERR_BADFIELD, "version_name");
            return;
        }
        if (!VER_RE.matcher((String) o).matches()) {
            fail(p, ERR_BADVER, "version_name");
            return;
        }
        p.versionName = (String) o;

        // version_code
        o = m.get("version_code");
        if (!(o instanceof Long)) {
            fail(p, ERR_BADFIELD, "version_code");
            return;
        }
        long code = ((Long) o).longValue();
        if (code < 0) {
            fail(p, ERR_BADFIELD, "version_code");
            return;
        }
        p.versionCode = code > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) code;

        // game_version
        o = m.get("game_version");
        if (!(o instanceof Map)) {
            fail(p, ERR_GAMEVER, "game_version");
            return;
        }
        Map<?, ?> gv = (Map<?, ?>) o;
        Object t = gv.get("target");
        if (!(t instanceof String) || !isGameVer((String) t)) {
            fail(p, ERR_GAMEVER, "game_version.target");
            return;
        }
        p.gvTarget = (String) t;
        String[] gk = {"min", "max", "dev"};
        for (int k = 0; k < gk.length; k++) {
            Object v = gv.get(gk[k]);
            if (v == null) {
                continue;
            }
            if (!(v instanceof String) || !isGameVer((String) v)) {
                fail(p, ERR_GAMEVER, "game_version." + gk[k]);
                return;
            }
            if (k == 0) {
                p.gvMin = (String) v;
            } else if (k == 1) {
                p.gvMax = (String) v;
            } else {
                p.gvDev = (String) v;
            }
        }
        if (p.gvMin.length() > 0 && p.gvMax.length() > 0 && compareGameVer(p.gvMin, p.gvMax) > 0) {
            fail(p, ERR_GAMEVER, "game_version.min>max");
            return;
        }

        // authors
        o = m.get("authors");
        if (!(o instanceof List)) {
            fail(p, ERR_BADFIELD, "authors");
            return;
        }
        List<?> authors = (List<?>) o;
        if (authors.isEmpty()) {
            fail(p, ERR_BADFIELD, "authors");
            return;
        }
        for (int k = 0; k < authors.size(); k++) {
            Object a = authors.get(k);
            if (!(a instanceof String) || ((String) a).length() == 0) {
                fail(p, ERR_BADFIELD, "authors");
                return;
            }
            p.authors.add((String) a);
        }

        // id
        o = m.get("id");
        if (o != null) {
            if (!(o instanceof String)) {
                fail(p, ERR_BADFIELD, "id");
                return;
            }
            if (ID_RE.matcher((String) o).matches()) {
                p.idAccepted = true;
                p.id = (String) o;
            } else {
                warn(p, WARN_ID_INVALID);
            }
        }

        // license
        o = m.get("license");
        boolean licensePresent = false;
        if (o != null) {
            if (!(o instanceof String)) {
                fail(p, ERR_BADFIELD, "license");
                return;
            }
            p.license = (String) o;
            licensePresent = true;
        }

        // description
        o = m.get("description");
        if (o != null) {
            if (!(o instanceof String)) {
                fail(p, ERR_BADFIELD, "description");
                return;
            }
            String d = (String) o;
            if (d.codePointCount(0, d.length()) > 200 || d.indexOf('\n') >= 0 || d.indexOf('\r') >= 0) {
                fail(p, ERR_BADFIELD, "description");
                return;
            }
            p.description = d;
        }

        // links
        o = m.get("links");
        if (o != null) {
            if (!(o instanceof List)) {
                fail(p, ERR_BADFIELD, "links");
                return;
            }
            List<?> arr = (List<?>) o;
            for (int k = 0; k < arr.size(); k++) {
                Object e = arr.get(k);
                if (!(e instanceof Map)) {
                    fail(p, ERR_LINKERR, "links[" + k + "]");
                    return;
                }
                Map<?, ?> tb = (Map<?, ?>) e;
                Object u = tb.get("url");
                if (!(u instanceof String)) {
                    fail(p, ERR_LINKERR, "links[" + k + "].url");
                    return;
                }
                Object tt = tb.get("title");
                if (tt != null && !(tt instanceof String)) {
                    fail(p, ERR_LINKERR, "links[" + k + "].title");
                    return;
                }
                if (!isHttpsUrl((String) u)) {
                    warn(p, WARN_LINK_URL);
                    continue;
                }
                Link l = new Link();
                l.url = (String) u;
                l.title = tt == null ? "" : (String) tt;
                p.links.add(l);
            }
        }

        // docs
        Set<String> files = new HashSet<String>();
        for (int k = 0; k < entries.size(); k++) {
            Entry e = entries.get(k);
            if (!e.dir && !e.junk && e.name.startsWith(pkgRoot)) {
                files.add(e.name.substring(pkgRoot.length()));
            }
        }
        o = m.get("docs");
        if (o != null) {
            if (!(o instanceof List)) {
                fail(p, ERR_BADFIELD, "docs");
                return;
            }
            List<?> arr = (List<?>) o;
            for (int k = 0; k < arr.size(); k++) {
                Object e = arr.get(k);
                if (!(e instanceof Map)) {
                    fail(p, ERR_BADFIELD, "docs[" + k + "]");
                    return;
                }
                Map<?, ?> tb = (Map<?, ?>) e;
                Object f = tb.get("file");
                if (!(f instanceof String)) {
                    fail(p, ERR_DOCPATH, "docs[" + k + "].file");
                    return;
                }
                String rel = docPath((String) f);
                if (rel == null) {
                    fail(p, ERR_DOCPATH, "docs[" + k + "].file");
                    return;
                }
                Object lng = tb.get("lang");
                if (lng != null && !(lng instanceof String)) {
                    fail(p, ERR_BADFIELD, "docs[" + k + "].lang");
                    return;
                }
                Object ti = tb.get("title");
                if (ti != null && !(ti instanceof String)) {
                    fail(p, ERR_BADFIELD, "docs[" + k + "].title");
                    return;
                }
                String target = rel.endsWith("/") ? rel.substring(0, rel.length() - 1) : rel;
                if (target.length() == 0 || !files.contains(target)) {
                    warn(p, WARN_NODOC);
                    continue;
                }
                Doc d = new Doc();
                d.file = target;
                d.lang = lng == null ? "" : (String) lng;
                d.title = (ti != null && ((String) ti).length() > 0) ? (String) ti : docStem(target);
                p.docs.add(d);
            }
        }

        // requires (optional, spec 0.2.0): each entry a 1-64 char id; bad values are skipped
        o = m.get("requires");
        if (o != null) {
            if (!(o instanceof List)) {
                warn(p, WARN_BADREQ);
            } else {
                List<?> arr = (List<?>) o;
                for (int k = 0; k < arr.size(); k++) {
                    Object e = arr.get(k);
                    if (!(e instanceof String)) {
                        warn(p, WARN_BADREQ);
                        continue;
                    }
                    String s = (String) e;
                    int n = s.codePointCount(0, s.length());
                    if (n < 1 || n > 64 || !ID_RE.matcher(s).matches()) {
                        warn(p, WARN_BADREQ);
                        continue;
                    }
                    if (!p.requires.contains(s)) {
                        p.requires.add(s);
                    }
                }
            }
        }

        // license present but LICENSE absent
        if (licensePresent && pickRootFile(entries, pkgRoot, "LICENSE") == null) {
            warn(p, WARN_NOLICENSE);
        }
    }

    /** docs[].file: relative, '/' separators only, no ".."; null when it breaks the rules. */
    static String docPath(String f) {
        if (f == null || f.length() == 0) {
            return null;
        }
        if (f.charAt(0) == '/') {
            return null;
        }
        if (f.indexOf('\\') >= 0) {
            return null;
        }
        String[] segs = f.split("/", -1);
        for (int k = 0; k < segs.length; k++) {
            String seg = segs[k];
            if (seg.length() == 0) {
                if (k == segs.length - 1 && f.endsWith("/") && k > 0) {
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
        }
        return f;
    }

    static boolean isGameVer(String s) {
        return s != null && GAMEVER_RE.matcher(s).matches();
    }

    /** Compares two dotted integer versions; missing trailing components count as zero. */
    static int compareGameVer(String a, String b) {
        String[] x = a.split("\\.");
        String[] y = b.split("\\.");
        int len = Math.max(x.length, y.length);
        for (int k = 0; k < len; k++) {
            String p = k < x.length ? x[k] : "0";
            String q = k < y.length ? y[k] : "0";
            int c = compareNumeric(p, q);
            if (c != 0) {
                return c;
            }
        }
        return 0;
    }

    private static int compareVersions(String a, String b) {
        return compareGameVer(a, b);
    }

    public static final String GAMEVER_OK = "";
    public static final String GAMEVER_LOW = "low";
    public static final String GAMEVER_HIGH = "high";

    private static boolean isDottedInt(String s) {
        if (s == null || s.length() == 0) {
            return false;
        }
        boolean digit = false;
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch == '.') {
                if (!digit) {
                    return false;
                }
                digit = false;
            } else if (ch >= '0' && ch <= '9') {
                digit = true;
            } else {
                return false;
            }
        }
        return digit;
    }

    /**
     * Compares the running game version with the DECLARED game_version bounds of a package
     * (spec 6.3 SHOULD, 0.2.2). Only min and max are bounds: when min or max is absent that side
     * is simply not declared (spec: "When min or max is absent, no bound on that side is
     * declared"), and target is the release the payload targets, not a bound. Returns
     * GAMEVER_LOW, GAMEVER_HIGH or GAMEVER_OK when no bound is exceeded or cur is invalid.
     * (0.2.1 wrongly fell back to target and warned on every mod older than the running game.)
     */
    public static String gameCompatibility(String target, String min, String max, String cur) {
        if (!isDottedInt(cur)) {
            return GAMEVER_OK;
        }
        if (isDottedInt(min) && compareGameVer(cur, min) < 0) {
            return GAMEVER_LOW;
        }
        if (isDottedInt(max) && compareGameVer(cur, max) > 0) {
            return GAMEVER_HIGH;
        }
        return GAMEVER_OK;
    }

    /**
     * Human readable declared bounds of a package: "min ~ max" when both are declared,
     * "min+" for a minimum only, "<= max" for a maximum only, "" when neither is declared.
     */
    public static String gameCompatRange(String min, String max) {
        boolean hasLo = isDottedInt(min);
        boolean hasHi = isDottedInt(max);
        if (hasLo && hasHi) {
            return min.equals(max) ? min : min + " ~ " + max;
        }
        if (hasLo) {
            return min + "+";
        }
        if (hasHi) {
            return "<= " + max;
        }
        return "";
    }

    private static int compareNumeric(String p, String q) {
        p = stripLeadingZeros(p);
        q = stripLeadingZeros(q);
        if (p.length() != q.length()) {
            return p.length() < q.length() ? -1 : 1;
        }
        return p.compareTo(q);
    }

    private static String stripLeadingZeros(String s) {
        int i = 0;
        while (i < s.length() - 1 && s.charAt(i) == '0') {
            i++;
        }
        return i == 0 ? s : s.substring(i);
    }

    static boolean isHttpsUrl(String s) {
        if (s == null || s.length() == 0) {
            return false;
        }
        for (int k = 0; k < s.length(); k++) {
            char c = s.charAt(k);
            if (c <= ' ' || c == '"' || c == '<' || c == '>' || c == '\\' || c == '^' || c == '`'
                    || c == '{' || c == '|' || c == '}') {
                return false;
            }
        }
        try {
            URI u = new URI(s);
            if (!u.isAbsolute()) {
                return false;
            }
            if (!"https".equalsIgnoreCase(u.getScheme())) {
                return false;
            }
            String h = u.getHost();
            return h != null && h.length() > 0;
        } catch (Throwable t) {
            return false;
        }
    }

    /** File stem of a docs page name (section 7.1): <stem>_<lang>.md splits into stem and lang. */
    static String docStem(String rel) {
        String base = baseNameOf(rel);
        if (base.toLowerCase(Locale.US).endsWith(".md")) {
            base = base.substring(0, base.length() - 3);
        }
        int us = base.lastIndexOf('_');
        if (us > 0) {
            String suffix = base.substring(us + 1);
            if (LANG_RE.matcher(suffix).matches()) {
                return base.substring(0, us);
            }
        }
        return base;
    }

    /** Language tag of a docs page name, or "" when it has none. */
    static String docLang(String rel) {
        String base = baseNameOf(rel);
        if (base.toLowerCase(Locale.US).endsWith(".md")) {
            base = base.substring(0, base.length() - 3);
        }
        int us = base.lastIndexOf('_');
        if (us > 0) {
            String suffix = base.substring(us + 1);
            if (LANG_RE.matcher(suffix).matches()) {
                return suffix;
            }
        }
        return "";
    }

    // ---------------------------------------------------------------- library docs

    /** What a stored package shows on its detail page: links and docs, read in one pass. */
    public static final class View {
        public List<Link> links = new ArrayList<Link>();
        public List<Doc> docs = new ArrayList<Doc>();
    }

    /**
     * Pages of a stored package, for display: the indexed docs that exist in packDir, then the
     * .md pages found under DOCS/ that the index does not list.
     */
    public static List<Doc> listDocs(File packDir) {
        return view(packDir).docs;
    }

    /** Links of a stored package (from its metadata file), absolute https only. */
    public static List<Link> listLinks(File packDir) {
        return view(packDir).links;
    }

    /**
     * Reads the whole detail view of a stored package at once: the stored files are listed
     * once, the metadata file is parsed once, and doc paths are looked up in a map instead of
     * walking the directory tree again for every entry.
     */
    public static View view(File packDir) {
        View v = new View();
        if (packDir == null || !packDir.isDirectory()) {
            return v;
        }
        List<String> files = new ArrayList<String>();
        walkFiles(packDir, "", files);
        Set<String> exact = new HashSet<String>(files.size() * 2);
        Map<String, String> byLower = new HashMap<String, String>(files.size() * 2);
        for (int k = 0; k < files.size(); k++) {
            String rel = files.get(k);
            exact.add(rel);
            String low = asciiLower(rel);
            if (!byLower.containsKey(low)) {
                byLower.put(low, rel);
            }
        }
        String metaRel = pickTopFile(files, META_TOML);
        if (metaRel == null) {
            metaRel = pickTopFile(files, META_TOML_ALT);
        }
        Map<String, Object> m = null;
        if (metaRel != null) {
            try {
                m = Toml.parse(readText(new File(packDir, metaRel), MAX_META_BYTES));
            } catch (Throwable ignored) {
            }
        }
        collectLinks(m, v.links);
        collectDocs(m, files, exact, byLower, v.docs);
        return v;
    }

    private static void collectLinks(Map<String, Object> m, List<Link> out) {
        Object arr = m == null ? null : m.get("links");
        if (!(arr instanceof List)) {
            return;
        }
        List<?> l = (List<?>) arr;
        for (int k = 0; k < l.size(); k++) {
            Object e = l.get(k);
            if (!(e instanceof Map)) {
                continue;
            }
            Object u = ((Map<?, ?>) e).get("url");
            if (!(u instanceof String) || !isHttpsUrl((String) u)) {
                continue;
            }
            Object t = ((Map<?, ?>) e).get("title");
            Link link = new Link();
            link.url = (String) u;
            link.title = t instanceof String ? (String) t : "";
            out.add(link);
        }
    }

    private static void collectDocs(Map<String, Object> m, List<String> files,
            Set<String> exact, Map<String, String> byLower, List<Doc> out) {
        Set<String> seen = new HashSet<String>();
        Object d = m == null ? null : m.get("docs");
        if (d instanceof List) {
            List<?> arr = (List<?>) d;
            for (int k = 0; k < arr.size(); k++) {
                Object e = arr.get(k);
                if (!(e instanceof Map)) {
                    continue;
                }
                Map<?, ?> tb = (Map<?, ?>) e;
                Object f = tb.get("file");
                if (!(f instanceof String)) {
                    continue;
                }
                String rel = docPath((String) f);
                if (rel == null || rel.endsWith("/")) {
                    continue;
                }
                String stored = exact.contains(rel) ? rel : byLower.get(asciiLower(rel));
                if (stored == null || seen.contains(stored)) {
                    continue;
                }
                Doc doc = new Doc();
                doc.file = stored;
                Object lng = tb.get("lang");
                if (lng instanceof String) {
                    doc.lang = (String) lng;
                } else {
                    doc.lang = docLang(stored);
                }
                Object ti = tb.get("title");
                doc.title = (ti instanceof String && ((String) ti).length() > 0)
                        ? (String) ti : docStem(stored);
                seen.add(stored);
                out.add(doc);
            }
        }
        List<String> extra = new ArrayList<String>();
        String docsSeg = pickTopDir(files, "DOCS");
        if (docsSeg != null) {
            String prefix = docsSeg + "/";
            for (int k = 0; k < files.size(); k++) {
                String rel = files.get(k);
                if (!rel.startsWith(prefix)) {
                    continue;
                }
                int sl = rel.lastIndexOf('/');
                String base = rel.substring(sl + 1);
                if (base.toLowerCase(Locale.US).endsWith(".md")) {
                    extra.add(rel);
                }
            }
        }
        Collections.sort(extra);
        for (int k = 0; k < extra.size(); k++) {
            String rel = extra.get(k);
            if (seen.contains(rel)) {
                continue;
            }
            Doc doc = new Doc();
            doc.file = rel;
            doc.title = docStem(rel);
            doc.lang = docLang(rel);
            out.add(doc);
        }
    }

    /** Top-level regular file matching name (ASCII case-insensitive); exact spelling preferred. */
    private static String pickTopFile(List<String> files, String name) {
        String ci = null;
        for (int k = 0; k < files.size(); k++) {
            String rel = files.get(k);
            if (rel.indexOf('/') >= 0) {
                continue;
            }
            if (name.equals(rel)) {
                return rel;
            }
            if (ci == null && equalsCI(rel, name)) {
                ci = rel;
            }
        }
        return ci;
    }

    /** Name of the top-level directory matching name (ASCII case-insensitive), or null. */
    private static String pickTopDir(List<String> files, String name) {
        String ci = null;
        for (int k = 0; k < files.size(); k++) {
            String rel = files.get(k);
            int sl = rel.indexOf('/');
            if (sl != name.length() || !regionCI(rel, 0, sl, name)) {
                continue;
            }
            String seg = rel.substring(0, sl);
            if (name.equals(seg)) {
                return seg;
            }
            if (ci == null) {
                ci = seg;
            }
        }
        return ci;
    }

    /** Lists the regular files below dir as '/'-separated paths relative to the walk root. */
    private static void walkFiles(File dir, String prefix, List<String> out) {
        File[] kids = dir.listFiles();
        if (kids == null) {
            return;
        }
        for (int k = 0; k < kids.length; k++) {
            File f = kids[k];
            String rel = prefix.length() == 0 ? f.getName() : prefix + "/" + f.getName();
            if (f.isDirectory()) {
                walkFiles(f, rel, out);
            } else if (f.isFile()) {
                out.add(rel);
            }
        }
    }

    /** Resolves a stored file name case-insensitively; returns the real relative path or null. */
    private static String locateCi(File packDir, String rel) {
        String[] segs = rel.split("/");
        File cur = packDir;
        StringBuilder sb = new StringBuilder();
        for (int k = 0; k < segs.length; k++) {
            File[] kids = cur.listFiles();
            if (kids == null) {
                return null;
            }
            File hit = null;
            for (int j = 0; j < kids.length; j++) {
                if (equalsCI(kids[j].getName(), segs[k])) {
                    if (kids[j].getName().equals(segs[k])) {
                        hit = kids[j];
                        break;
                    }
                    if (hit == null) {
                        hit = kids[j];
                    }
                }
            }
            if (hit == null) {
                return null;
            }
            if (k == segs.length - 1 && !hit.isFile()) {
                return null;
            }
            if (k < segs.length - 1 && !hit.isDirectory()) {
                return null;
            }
            if (sb.length() > 0) {
                sb.append('/');
            }
            sb.append(hit.getName());
            cur = hit;
        }
        return sb.toString();
    }

    private static String relative(File root, File f) {
        try {
            String r = root.getCanonicalPath();
            String c = f.getCanonicalPath();
            if (!c.startsWith(r + File.separator)) {
                return null;
            }
            String rel = c.substring(r.length() + 1).replace('\\', '/');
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
        String norm = docPath(rel);
        if (norm == null || norm.endsWith("/")) {
            return "";
        }
        String stored = locateCi(packDir, norm.endsWith("/") ? norm.substring(0, norm.length() - 1) : norm);
        if (stored == null) {
            return "";
        }
        File f = new File(packDir, stored);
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
                String s = new String(all, "UTF-8");
                // A UTF-8 BOM is a file-encoding marker, not part of the document text.
                if (s.length() > 0 && s.charAt(0) == '\uFEFF') {
                    s = s.substring(1);
                }
                return s;
            } finally {
                in.close();
            }
        } catch (Throwable t) {
            return "";
        }
    }
}
