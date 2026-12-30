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
    public static final String SUPPORTED_SPEC = "0.1.0";

    public static final String META_TOML = "Mod_Information.toml";
    public static final String META_TOML_ALT = "ModInformation.toml";

    // Errors (section 10).
    public static final String ERR_BADZIP = "badzip";
    public static final String ERR_BADMETHOD = "badmethod";
    public static final String ERR_BADNAME = "badname";
    public static final String ERR_SYMLINK = "symlink";
    public static final String ERR_DUPPATH = "duppath";
    public static final String ERR_NOMODTXT = "nomodtxt";
    public static final String ERR_NESTEDMOD = "nestedmod";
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
        public boolean dir = false;
        /** Archiving-system metadata (__MACOSX/, ._*, .DS_Store, Thumbs.db, desktop.ini): not payload. */
        public boolean junk = false;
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

    // ---------------------------------------------------------------- raw zip directory

    private static final class Raw {
        String name;
        int flags;
        int method;
        int host;
        int mode;
        long extAttrs;
        long csize;
        long usize;
        long lho;
        boolean dir;
        boolean symlink;
        boolean badType;
    }

    private static int u16(byte[] b, int p) {
        return (b[p] & 0xFF) | ((b[p + 1] & 0xFF) << 8);
    }

    private static long u32(byte[] b, int p) {
        return ((long) (b[p] & 0xFF)) | ((long) (b[p + 1] & 0xFF) << 8)
                | ((long) (b[p + 2] & 0xFF) << 16) | ((long) (b[p + 3] & 0xFF) << 24);
    }

    private static long u64(byte[] b, int p) {
        return u32(b, p) | (u32(b, p + 4) << 32);
    }

    private static int findEocd(byte[] b) {
        int min = Math.max(0, b.length - 22 - 65535);
        for (int i = b.length - 22; i >= min; i--) {
            if (b[i] == 0x50 && b[i + 1] == 0x4b && b[i + 2] == 0x05 && b[i + 3] == 0x06) {
                int cl = u16(b, i + 20);
                if (i + 22 + cl == b.length) {
                    return i;
                }
            }
        }
        return -1;
    }

    /** Reads the central directory; null when the bytes are not a readable ZIP. */
    private static List<Raw> readDirectory(byte[] b) {
        if (b == null || b.length < 22) {
            return null;
        }
        int e = findEocd(b);
        if (e < 0) {
            return null;
        }
        long total = u16(b, e + 10);
        long cdSize = u32(b, e + 12);
        long cdOff = u32(b, e + 16);
        if (total == 0xFFFF || cdSize == 0xFFFFFFFFL || cdOff == 0xFFFFFFFFL) {
            int loc = e - 20;
            if (loc < 0 || u32(b, loc) != 0x07064b50L) {
                return null;
            }
            long z64 = u64(b, loc + 8);
            if (z64 < 0 || z64 + 56 > b.length || u32(b, (int) z64) != 0x06064b50L) {
                return null;
            }
            total = u64(b, (int) z64 + 32);
            cdSize = u64(b, (int) z64 + 40);
            cdOff = u64(b, (int) z64 + 48);
        }
        if (cdOff < 0 || cdSize < 0 || total < 0 || cdOff + cdSize > b.length) {
            return null;
        }
        List<Raw> out = new ArrayList<Raw>();
        long p = cdOff;
        long end = cdOff + cdSize;
        for (long k = 0; k < total; k++) {
            if (p + 46 > end || u32(b, (int) p) != 0x02014b50L) {
                return null;
            }
            int q = (int) p;
            Raw r = new Raw();
            int vm = u16(b, q + 4);
            r.host = (vm >> 8) & 0xFF;
            r.flags = u16(b, q + 8);
            r.method = u16(b, q + 10);
            r.csize = u32(b, q + 20);
            r.usize = u32(b, q + 24);
            int nlen = u16(b, q + 28);
            int elen = u16(b, q + 30);
            int clen = u16(b, q + 32);
            r.extAttrs = u32(b, q + 38);
            r.lho = u32(b, q + 42);
            if (p + 46 + nlen + elen + clen > end) {
                return null;
            }
            byte[] rawName = Arrays.copyOfRange(b, q + 46, q + 46 + nlen);
            int x = q + 46 + nlen;
            int xend = x + elen;
            while (x + 4 <= xend) {
                int id = u16(b, x);
                int sz = u16(b, x + 2);
                x += 4;
                if (x + sz > xend) {
                    break;
                }
                if (id == 0x0001) {
                    int y = x;
                    if (r.usize == 0xFFFFFFFFL && y + 8 <= x + sz) {
                        r.usize = u64(b, y);
                        y += 8;
                    }
                    if (r.csize == 0xFFFFFFFFL && y + 8 <= x + sz) {
                        r.csize = u64(b, y);
                        y += 8;
                    }
                    if (r.lho == 0xFFFFFFFFL && y + 8 <= x + sz) {
                        r.lho = u64(b, y);
                    }
                }
                x += sz;
            }
            if (r.lho < 0 || r.lho + 30 > b.length || u32(b, (int) r.lho) != 0x04034b50L) {
                return null;
            }
            r.name = decodeName(rawName);
            r.dir = r.name.endsWith("/") || (r.extAttrs & 0x10) != 0;
            if (r.host == 3 || r.host == 19) {
                r.mode = (int) ((r.extAttrs >>> 16) & 0xFFFF);
                int type = r.mode & 0xF000;
                if (type == 0xA000) {
                    r.symlink = true;
                } else if (type == 0x4000) {
                    r.dir = true;
                } else if (type != 0 && type != 0x8000) {
                    r.badType = true;
                }
            }
            out.add(r);
            p += 46 + nlen + elen + clen;
        }
        return out;
    }

    /** Decodes an entry name: strict UTF-8 when the bytes are valid, else the code page fallback. */
    private static String decodeName(byte[] raw) {
        String s = strictUtf8(raw);
        if (s != null) {
            return s;
        }
        try {
            return new String(raw, "IBM437");
        } catch (Throwable t) {
            try {
                return new String(raw, "ISO-8859-1");
            } catch (Throwable t2) {
                return new String(raw);
            }
        }
    }

    private static final Charset UTF8 = Charset.forName("UTF-8");

    private static String strictUtf8(byte[] raw) {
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
    private static boolean isJunk(String norm, boolean dir) {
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

    /** Reads one entry by its exact normalized name. */
    private static byte[] readEntry(byte[] zip, String want, int cap) {
        try {
            ZipInputStream zin = new ZipInputStream(new ByteArrayInputStream(zip));
            try {
                ZipEntry ze;
                while ((ze = zin.getNextEntry()) != null) {
                    String norm = normEntry(ze.getName());
                    if (want.equals(norm) && !ze.isDirectory() && !norm.endsWith("/")) {
                        byte[] all = readAll(zin, cap + 1);
                        return all.length > cap ? null : all;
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

    /** Root-level regular file named name (ASCII case-insensitive); exact spelling preferred. */
    private static Entry pickRootFile(List<Entry> entries, String name, boolean exactOnly) {
        Entry ci = null;
        for (int k = 0; k < entries.size(); k++) {
            Entry e = entries.get(k);
            if (e.dir || e.name.indexOf('/') >= 0) {
                continue;
            }
            if (name.equals(e.name)) {
                return e;
            }
            if (!exactOnly && ci == null && equalsCI(e.name, name)) {
                ci = e;
            }
        }
        return ci;
    }

    /** Root-level directory entry matching name (ci); exact segment preferred over a variant. */
    private static String pickRootDir(List<Entry> entries, String name) {
        String exact = null;
        String ci = null;
        for (int k = 0; k < entries.size(); k++) {
            Entry e = entries.get(k);
            String t = stripSlash(e.name);
            if (t.length() == 0) {
                continue;
            }
            String first = firstSeg(t);
            boolean isDirLike = e.dir || t.indexOf('/') >= 0;
            if (!isDirLike) {
                continue;
            }
            if (name.equals(first)) {
                exact = first;
            } else if (ci == null && equalsCI(first, name)) {
                ci = first;
            }
        }
        return exact != null ? exact : ci;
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

    private static boolean isDirLike(Entry e) {
        return e.dir || stripSlash(e.name).indexOf('/') >= 0;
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

    /** Number of distinct directories that directly contain a regular mod.txt (junk ignored). */
    private static int countModTxtDirs(List<Entry> entries) {
        Set<String> dirs = new HashSet<String>();
        for (int k = 0; k < entries.size(); k++) {
            Entry e = entries.get(k);
            if (e.dir || e.junk) {
                continue;
            }
            if (equalsCI(baseNameOf(e.name), "mod.txt")) {
                dirs.add(dirOf(e.name));
            }
        }
        return dirs.size();
    }

    // ---------------------------------------------------------------- inspect

    /** Inspects one archive: sections 4, 5, 6, 7 and 10 of the specification. */
    public static Package inspect(byte[] zip) {
        Package p = new Package();
        if (zip == null || zip.length == 0) {
            return fail(p, ERR_BADZIP, "");
        }
        List<Raw> raw = readDirectory(zip);
        if (raw == null) {
            return fail(p, ERR_BADZIP, "");
        }
        Set<String> keys = new HashSet<String>();
        List<Entry> entries = new ArrayList<Entry>();
        for (int k = 0; k < raw.size(); k++) {
            Raw r = raw.get(k);
            String norm = normEntry(r.name);
            if (norm == null) {
                return fail(p, ERR_BADNAME, r.name == null ? "" : r.name);
            }
            boolean enc = (r.flags & 0x41) != 0;
            if (enc || (r.method != 0 && r.method != 8)) {
                return fail(p, ERR_BADMETHOD, norm);
            }
            if (r.symlink) {
                return fail(p, ERR_SYMLINK, norm);
            }
            if (r.badType) {
                return fail(p, ERR_BADNAME, norm);
            }
            Entry e = new Entry();
            e.name = norm;
            e.dir = r.dir || norm.endsWith("/");
            e.junk = isJunk(e.name, e.dir);
            String key = stripSlash(e.name);
            if (!keys.add(key)) {
                return fail(p, ERR_DUPPATH, e.name);
            }
            entries.add(e);
        }
        p.entries = entries;
        p.entryCount = entries.size();
        if (entries.isEmpty()) {
            return fail(p, ERR_NOMODTXT, "mod.txt");
        }

        // Section 9 step 2: payload root.
        String modSeg = pickRootDir(entries, "Mod");
        if (modSeg != null) {
            String root = modSeg + "/";
            String mt = directFile(entries, root, "mod.txt");
            if (mt == null) {
                return fail(p, ERR_NOMODTXT, root + "mod.txt");
            }
            p.modTxt = mt;
            p.payloadRoot = root;
            if (hasNestedMod(entries, root)) {
                return fail(p, ERR_NESTEDMOD, root + "Mod/");
            }
            if (countModTxtDirs(entries) > 1) {
                return fail(p, ERR_BUNDLE, "");
            }
        } else {
            Map<String, String> dirs = new LinkedHashMap<String, String>();
            for (int k = 0; k < entries.size(); k++) {
                Entry e = entries.get(k);
                if (e.dir || e.junk) {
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
            if (dirs.isEmpty()) {
                return fail(p, ERR_NOMODTXT, "mod.txt");
            }
            String shallowest = "";
            int bestDepth = Integer.MAX_VALUE;
            for (String d : dirs.keySet()) {
                int depth = 0;
                for (int q = 0; q < d.length(); q++) {
                    if (d.charAt(q) == '/') {
                        depth++;
                    }
                }
                if (depth < bestDepth) {
                    bestDepth = depth;
                    shallowest = d;
                }
            }
            if (hasNestedMod(entries, shallowest)) {
                return fail(p, ERR_NESTEDMOD, shallowest + "Mod/");
            }
            if (dirs.size() > 1) {
                return fail(p, ERR_BUNDLE, "");
            }
            p.payloadRoot = shallowest;
            p.modTxt = dirs.get(shallowest);
        }

        // Section 9 step 3: metadata file.
        Entry meta = pickRootFile(entries, META_TOML, false);
        if (meta == null) {
            meta = pickRootFile(entries, META_TOML_ALT, false);
        }
        p.keep = collectKeep(entries, meta);
        if (meta == null) {
            warn(p, WARN_META_MISSING);
            p.specVersion = SUPPORTED_SPEC;
            return p;
        }
        p.spec = true;
        p.metaName = meta.name;

        byte[] mb = readEntry(zip, meta.name, MAX_META_BYTES);
        if (mb == null) {
            return fail(p, ERR_BADMETA, "read");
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
        validate(p, m, entries);
        return p;
    }

    private static List<String> collectKeep(List<Entry> entries, Entry meta) {
        List<String> keep = new ArrayList<String>();
        if (meta != null) {
            keep.add(meta.name);
        }
        Entry readme = pickRootFile(entries, "README.md", false);
        if (readme != null && !keep.contains(readme.name)) {
            keep.add(readme.name);
        }
        Entry lic = pickRootFile(entries, "LICENSE", false);
        if (lic != null && !keep.contains(lic.name)) {
            keep.add(lic.name);
        }
        String docsDir = pickRootDir(entries, "DOCS");
        if (docsDir != null) {
            String prefix = docsDir + "/";
            for (int k = 0; k < entries.size(); k++) {
                Entry e = entries.get(k);
                if (!e.dir && !e.junk && e.name.startsWith(prefix) && !keep.contains(e.name)) {
                    keep.add(e.name);
                }
            }
        }
        Collections.sort(keep);
        return keep;
    }

    // ---------------------------------------------------------------- section 10 validation

    private static void validate(Package p, Map<String, Object> m, List<Entry> entries) {
        // spec_version
        Object o = m.get("spec_version");
        if (o == null) {
            warn(p, WARN_SPEC_MISSING);
            p.specVersion = SUPPORTED_SPEC;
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
            if (!e.dir) {
                files.add(e.name);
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

        // license present but LICENSE absent
        if (licensePresent && pickRootFile(entries, "LICENSE", false) == null) {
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

    private static int compareNumeric(String p, String q) {
        if (p.length() != q.length()) {
            return p.length() < q.length() ? -1 : 1;
        }
        return p.compareTo(q);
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
                return new String(all, "UTF-8");
            } finally {
                in.close();
            }
        } catch (Throwable t) {
            return "";
        }
    }
}
