package com.windowsgames.firefight;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipInputStream;

/**
 * Random access over a mod archive (spec 0.2.0, section 4): the central directory is parsed
 * and validated once (path rules, encryption/method, symlink, duplicates, entry count and
 * declared size limits), then single entries are opened on demand as streams.
 *
 * Two back ends share the same validation: a byte array (small archives, offline checks) and
 * a file (materialised imports on the device, streamed through ZipFile).
 */
public final class ArchiveSource implements Closeable {

    /** Archive limits of spec 0.2.0 section 4. */
    public static final int MAX_ENTRIES = 4096;
    public static final int MAX_MEMBERS = 32;
    public static final long MAX_ENTRY_BYTES = 256L * 1024 * 1024;
    public static final long MAX_TOTAL_BYTES = 512L * 1024 * 1024;
    public static final int MAX_TOTAL_RATIO = 100;
    public static final int MAX_META_BYTES = 512 * 1024;

    /** Result of reading the central directory: an error or the validated entries. */
    public static final class Listing {
        public String error = "";
        public String detail = "";
        public long archiveSize = 0;
        public final List<ModPack.Entry> entries = new ArrayList<ModPack.Entry>();

        public boolean ok() {
            return error.length() == 0;
        }
    }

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

    private final byte[] data;
    private final File file;
    private final String displayName;
    private RandomAccessFile raf;
    private ZipFile zip;
    private Listing listing;
    private boolean closed;

    private ArchiveSource(byte[] data, File file, String displayName) {
        this.data = data;
        this.file = file;
        this.displayName = displayName == null ? "" : displayName;
    }

    /** In-memory archive (used by the offline checks). */
    public static ArchiveSource of(byte[] zip) {
        return new ArchiveSource(zip, null, "");
    }

    /** File archive; streams entries through ZipFile without loading the whole archive. */
    public static ArchiveSource of(File f) {
        return new ArchiveSource(null, f, f == null ? "" : f.getName());
    }

    public long size() {
        if (data != null) {
            return data.length;
        }
        return file == null ? 0 : file.length();
    }

    public String name() {
        return displayName;
    }

    // ---------------------------------------------------------------- central directory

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

    private interface LocalCheck {
        boolean ok(long lho) throws IOException;
    }

    private static List<Raw> readDirBytes(byte[] b) {
        if (b == null || b.length < 22) {
            return null;
        }
        int min = Math.max(0, b.length - 22 - 65535);
        int e = -1;
        for (int i = b.length - 22; i >= min; i--) {
            if (b[i] == 0x50 && b[i + 1] == 0x4b && b[i + 2] == 0x05 && b[i + 3] == 0x06
                    && i + 22 + u16(b, i + 20) == b.length) {
                e = i;
                break;
            }
        }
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
        final byte[] zip = b;
        return parseCentral(b, (int) cdOff, (int) cdSize, total, b.length, new LocalCheck() {
            public boolean ok(long lho) {
                return lho >= 0 && lho + 30 <= zip.length && u32(zip, (int) lho) == 0x04034b50L;
            }
        });
    }

    private static List<Raw> readDirFile(RandomAccessFile f, long len) throws IOException {
        if (len < 22) {
            return null;
        }
        int tailLen = (int) Math.min(len, 22L + 65535L + 20L);
        byte[] tail = new byte[tailLen];
        f.seek(len - tailLen);
        f.readFully(tail);
        int e = -1;
        for (int i = tailLen - 22; i >= 0; i--) {
            if (tail[i] == 0x50 && tail[i + 1] == 0x4b && tail[i + 2] == 0x05 && tail[i + 3] == 0x06
                    && i + 22 + u16(tail, i + 20) == tailLen) {
                e = i;
                break;
            }
        }
        if (e < 0) {
            return null;
        }
        long total = u16(tail, e + 10);
        long cdSize = u32(tail, e + 12);
        long cdOff = u32(tail, e + 16);
        if (total == 0xFFFF || cdSize == 0xFFFFFFFFL || cdOff == 0xFFFFFFFFL) {
            int loc = e - 20;
            if (loc < 0 || u32(tail, loc) != 0x07064b50L) {
                return null;
            }
            long z64 = u64(tail, loc + 8);
            if (z64 < 0 || z64 + 56 > len) {
                return null;
            }
            byte[] rec = new byte[56];
            f.seek(z64);
            f.readFully(rec);
            if (u32(rec, 0) != 0x06064b50L) {
                return null;
            }
            total = u64(rec, 32);
            cdSize = u64(rec, 40);
            cdOff = u64(rec, 48);
        }
        if (cdOff < 0 || cdSize < 0 || total < 0 || cdOff + cdSize > len) {
            return null;
        }
        if (cdSize > 64L * 1024 * 1024) {
            return null;
        }
        byte[] cd = new byte[(int) cdSize];
        f.seek(cdOff);
        f.readFully(cd);
        final RandomAccessFile rf = f;
        return parseCentral(cd, 0, cd.length, total, len, new LocalCheck() {
            public boolean ok(long lho) throws IOException {
                if (lho < 0 || lho + 30 > len) {
                    return false;
                }
                byte[] sig = new byte[4];
                rf.seek(lho);
                rf.readFully(sig);
                return u32(sig, 0) == 0x04034b50L;
            }
        });
    }

    /** Parses total central directory records stored in buf[off, off + cdSize). */
    private static List<Raw> parseCentral(byte[] buf, int off, int cdSize, long total, long zipLen,
            LocalCheck check) {
        if (total > 65535) {
            // beyond any readable archive; the entry limit check reports the normal case
            return null;
        }
        List<Raw> out = new ArrayList<Raw>();
        int p = off;
        int end = off + cdSize;
        for (long k = 0; k < total; k++) {
            if (p + 46 > end || u32(buf, p) != 0x02014b50L) {
                return null;
            }
            Raw r = new Raw();
            int vm = u16(buf, p + 4);
            r.host = (vm >> 8) & 0xFF;
            r.flags = u16(buf, p + 8);
            r.method = u16(buf, p + 10);
            r.csize = u32(buf, p + 20);
            r.usize = u32(buf, p + 24);
            int nlen = u16(buf, p + 28);
            int elen = u16(buf, p + 30);
            int clen = u16(buf, p + 32);
            r.extAttrs = u32(buf, p + 38);
            r.lho = u32(buf, p + 42);
            if (p + 46 + nlen + elen + clen > end) {
                return null;
            }
            byte[] rawName = Arrays.copyOfRange(buf, p + 46, p + 46 + nlen);
            int x = p + 46 + nlen;
            int xend = x + elen;
            while (x + 4 <= xend) {
                int id = u16(buf, x);
                int sz = u16(buf, x + 2);
                x += 4;
                if (x + sz > xend) {
                    break;
                }
                if (id == 0x0001) {
                    int y = x;
                    if (r.usize == 0xFFFFFFFFL && y + 8 <= x + sz) {
                        r.usize = u64(buf, y);
                        y += 8;
                    }
                    if (r.csize == 0xFFFFFFFFL && y + 8 <= x + sz) {
                        r.csize = u64(buf, y);
                        y += 8;
                    }
                    if (r.lho == 0xFFFFFFFFL && y + 8 <= x + sz) {
                        r.lho = u64(buf, y);
                    }
                }
                x += sz;
            }
            try {
                if (!check.ok(r.lho)) {
                    return null;
                }
            } catch (IOException ioe) {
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
        // zip length is not needed any more once the local headers were checked
        if (zipLen < 0) {
            return null;
        }
        return out;
    }

    // ---------------------------------------------------------------- validated listing

    private static void validate(List<Raw> raw, Listing out, long archiveSize) {
        if (raw == null) {
            out.error = ModPack.ERR_BADZIP;
            out.detail = "";
            return;
        }
        if (raw.size() > MAX_ENTRIES) {
            out.error = ModPack.ERR_TOOMANY;
            out.detail = "";
            return;
        }
        Set<String> keys = new HashSet<String>();
        long total = 0;
        for (int k = 0; k < raw.size(); k++) {
            Raw r = raw.get(k);
            String norm = ModPack.normEntry(r.name);
            if (norm == null) {
                out.error = ModPack.ERR_BADNAME;
                out.detail = r.name == null ? "" : r.name;
                return;
            }
            if ((r.flags & 0x41) != 0 || (r.method != 0 && r.method != 8)) {
                out.error = ModPack.ERR_BADMETHOD;
                out.detail = norm;
                return;
            }
            if (r.symlink) {
                out.error = ModPack.ERR_SYMLINK;
                out.detail = norm;
                return;
            }
            if (r.badType) {
                out.error = ModPack.ERR_BADNAME;
                out.detail = norm;
                return;
            }
            ModPack.Entry e = new ModPack.Entry();
            e.name = norm;
            e.rawName = r.name;
            e.dir = r.dir || norm.endsWith("/");
            e.junk = ModPack.isJunk(e.name, e.dir);
            e.size = r.usize;
            e.method = r.method;
            e.localOffset = r.lho;
            e.compressedSize = r.csize;
            String key = e.name.endsWith("/") ? e.name.substring(0, e.name.length() - 1) : e.name;
            if (!keys.add(key)) {
                out.error = ModPack.ERR_DUPPATH;
                out.detail = e.name;
                return;
            }
            if (r.usize > MAX_ENTRY_BYTES) {
                out.error = ModPack.ERR_TOOBIG;
                out.detail = norm;
                return;
            }
            total += Math.max(0, r.usize);
            if (total > MAX_TOTAL_BYTES) {
                out.error = ModPack.ERR_TOOBIG;
                out.detail = "";
                return;
            }
            out.entries.add(e);
        }
        long limit = Math.max(archiveSize, 1L) * MAX_TOTAL_RATIO;
        if (total > limit) {
            out.error = ModPack.ERR_TOOBIG;
            out.detail = "";
        }
    }

    /** Reads and validates the central directory once; the result is cached. */
    public Listing listing() {
        if (listing != null) {
            return listing;
        }
        Listing out = new Listing();
        try {
            if (data != null) {
                out.archiveSize = data.length;
                validate(readDirBytes(data), out, data.length);
            } else if (file != null && file.isFile()) {
                out.archiveSize = file.length();
                raf = new RandomAccessFile(file, "r");
                validate(readDirFile(raf, out.archiveSize), out, out.archiveSize);
            } else {
                out.error = ModPack.ERR_BADZIP;
            }
        } catch (Throwable t) {
            out.error = ModPack.ERR_BADZIP;
            out.detail = "";
            out.entries.clear();
        }
        listing = out;
        return out;
    }

    // ---------------------------------------------------------------- entry streams

    /** Opens one regular entry as a stream, or null when it cannot be read. */
    public InputStream open(ModPack.Entry e) {
        if (e == null || e.dir) {
            return null;
        }
        try {
            if (data != null) {
                ZipInputStream zin = new ZipInputStream(new ByteArrayInputStream(data));
                boolean hit = false;
                try {
                    ZipEntry ze;
                    while ((ze = zin.getNextEntry()) != null) {
                        String norm = ModPack.normEntry(ze.getName());
                        if (!ze.isDirectory() && e.name.equals(norm)) {
                            hit = true;
                            break;
                        }
                        zin.closeEntry();
                    }
                } catch (Throwable ignored) {
                    hit = false;
                }
                if (hit) {
                    return new CappedEntryInputStream(zin, e.size);
                }
                try {
                    zin.close();
                } catch (Throwable ignored) {
                }
                // ZipInputStream decodes names as UTF-8: a legacy non-UTF-8 entry name never
                // matches there, so read that entry straight from its local header instead.
                InputStream raw = openRaw(e);
                return raw == null ? null : new CappedEntryInputStream(raw, e.size);
            }
            InputStream raw = null;
            try {
                if (zip == null) {
                    zip = new ZipFile(file);
                }
                ZipEntry ze = zip.getEntry(e.rawName != null && e.rawName.length() > 0 ? e.rawName : e.name);
                if (ze != null && !ze.isDirectory()) {
                    raw = zip.getInputStream(ze);
                }
            } catch (Throwable ignored) {
                // ZipFile(File) decodes lookup names as UTF-8 and may reject legacy name bytes;
                // the raw reader below does not depend on that decoding.
            }
            if (raw == null) {
                raw = openRaw(e);
            }
            return raw == null ? null : new CappedEntryInputStream(raw, e.size);
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * Opens an entry from its central-directory location: local header + raw compressed bytes.
     * Works for any stored name bytes because the lookup already happened in validate().
     */
    private InputStream openRaw(ModPack.Entry e) {
        try {
            if (e.localOffset < 0 || e.compressedSize < 0) {
                return null;
            }
            if (e.method != 0 && e.method != 8) {
                return null;
            }
            long dataOff;
            if (data != null) {
                long lho = e.localOffset;
                if (lho + 30 > data.length || u32(data, (int) lho) != 0x04034b50L) {
                    return null;
                }
                long nlen = u16(data, (int) lho + 26);
                long elen = u16(data, (int) lho + 28);
                dataOff = lho + 30 + nlen + elen;
                if (dataOff < 0 || dataOff + e.compressedSize > data.length) {
                    return null;
                }
                InputStream raw = new ByteArrayInputStream(data, (int) dataOff, (int) e.compressedSize);
                return e.method == 0 ? raw : new java.util.zip.InflaterInputStream(raw, new java.util.zip.Inflater(true), 8192);
            }
            if (file == null) {
                return null;
            }
            RandomAccessFile rf = new RandomAccessFile(file, "r");
            long dataOff2;
            try {
                long len = rf.length();
                if (e.localOffset + 30 > len) {
                    return null;
                }
                rf.seek(e.localOffset);
                byte[] lh = new byte[30];
                rf.readFully(lh);
                if (u32(lh, 0) != 0x04034b50L) {
                    return null;
                }
                long nlen = u16(lh, 26);
                long elen = u16(lh, 28);
                dataOff2 = e.localOffset + 30 + nlen + elen;
                if (dataOff2 < 0 || dataOff2 + e.compressedSize > len) {
                    return null;
                }
            } finally {
                rf.close();
            }
            java.io.FileInputStream fis = new java.io.FileInputStream(file);
            try {
                fis.getChannel().position(dataOff2);
            } catch (Throwable t) {
                fis.close();
                return null;
            }
            InputStream raw = new BoundedInputStream(fis, e.compressedSize);
            return e.method == 0 ? raw : new java.util.zip.InflaterInputStream(raw, new java.util.zip.Inflater(true), 8192);
        } catch (Throwable t) {
            return null;
        }
    }

    /** A stream limited to len bytes of the underlying stream; close() closes the delegate. */
    private static final class BoundedInputStream extends InputStream {
        private final InputStream in;
        private long left;

        BoundedInputStream(InputStream in, long len) {
            this.in = in;
            this.left = len < 0 ? 0 : len;
        }

        public int read() throws IOException {
            if (left <= 0) {
                return -1;
            }
            int b = in.read();
            if (b >= 0) {
                left--;
            }
            return b;
        }

        public int read(byte[] b, int off, int len) throws IOException {
            if (left <= 0) {
                return -1;
            }
            int want = (int) Math.min(len, left);
            int n = in.read(b, off, want);
            if (n > 0) {
                left -= n;
            }
            return n;
        }

        public void close() throws IOException {
            in.close();
        }
    }

    /**
     * Enforces the uncompressed size declared in the central directory while reading: a
     * truncated/lying size or a deflate bomb that expands past it raises IOException instead of
     * silently writing more bytes than validate() counted.
     */
    private static final class CappedEntryInputStream extends InputStream {
        private final InputStream in;
        private long left;

        CappedEntryInputStream(InputStream in, long declared) {
            this.in = in;
            this.left = declared < 0 ? 0 : declared;
        }

        private void checkExtra() throws IOException {
            if (in.read() >= 0) {
                throw new IOException("entry exceeds declared size");
            }
        }

        public int read() throws IOException {
            if (left <= 0) {
                checkExtra();
                return -1;
            }
            int b = in.read();
            if (b >= 0) {
                left--;
            }
            return b;
        }

        public int read(byte[] b, int off, int len) throws IOException {
            if (len == 0) {
                return 0;
            }
            if (left <= 0) {
                checkExtra();
                return -1;
            }
            int want = (int) Math.min(len, left);
            int n = in.read(b, off, want);
            if (n > 0) {
                left -= n;
            }
            return n;
        }

        public void close() throws IOException {
            in.close();
        }
    }

    /** Reads one entry up to cap bytes; null when missing, unreadable or larger than cap. */
    public byte[] read(ModPack.Entry e, int cap) {
        InputStream in = open(e);
        if (in == null) {
            return null;
        }
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream(Math.min(cap + 1, 65536));
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) {
                bos.write(buf, 0, n);
                if (bos.size() > cap) {
                    return null;
                }
            }
            return bos.toByteArray();
        } catch (Throwable t) {
            return null;
        } finally {
            try {
                in.close();
            } catch (Throwable ignored) {
            }
        }
    }

    /** Lower-case SHA-256 of the whole archive. */
    public String sha256Hex() {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            if (data != null) {
                md.update(data);
            } else if (file != null) {
                InputStream in = new java.io.FileInputStream(file);
                try {
                    byte[] buf = new byte[65536];
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        md.update(buf, 0, n);
                    }
                } finally {
                    in.close();
                }
            }
            byte[] d = md.digest();
            StringBuilder sb = new StringBuilder(d.length * 2);
            for (int k = 0; k < d.length; k++) {
                sb.append(Character.forDigit((d[k] >> 4) & 0xF, 16));
                sb.append(Character.forDigit(d[k] & 0xF, 16));
            }
            return sb.toString();
        } catch (Throwable t) {
            return "";
        }
    }

    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        if (zip != null) {
            try {
                zip.close();
            } catch (Throwable ignored) {
            }
            zip = null;
        }
        if (raf != null) {
            try {
                raf.close();
            } catch (Throwable ignored) {
            }
            raf = null;
        }
    }
}
