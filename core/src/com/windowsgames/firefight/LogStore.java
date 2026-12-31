package com.windowsgames.firefight;

import android.content.ContentValues;
import android.content.Context;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Append-only event log of the manager, written next to the game data and mirrored into
 * MediaStore where the platform requires it.
 * Not implemented: log upload, size-based rotation.
 */

public final class LogStore {

    public static final String DIR_NAME = "Firefight-Mod-Manager";
    public static final int MAX_FILES = 10;
    private static final String PREFIX = "log_";

    private static final List<String> buffer = new ArrayList<String>();
    private static String baseName = null;
    private static File file = null;
    private static Uri uri = null;
    private static String shownPath = "";
    private static boolean ready = false;
    /** Lines already written to the current sink; later events append only what is new. */
    private static int writtenLines = 0;
    private static SimpleDateFormat clock = null;

    private LogStore() {
    }

    private static String stamp() {
        if (clock == null) {
            clock = new SimpleDateFormat("HH:mm:ss.SSS", Locale.US);
        }
        return clock.format(new Date());
    }

    private static String newBaseName() {
        return PREFIX + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date());
    }

    private static boolean usableDir(File d) {
        if (d == null) {
            return false;
        }
        if (!d.isDirectory() && !d.mkdirs()) {
            return false;
        }
        return d.canWrite();
    }

    public static File publicDir(Context c) {
        try {
            File dl = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
            if (dl == null) {
                return null;
            }
            File d = new File(new File(dl, DIR_NAME), c.getPackageName());
            if (usableDir(d)) {
                return d;
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    public static File fallbackDir(Context c) {
        try {
            File ext = c.getExternalFilesDir(null);
            if (ext == null) {
                return null;
            }
            File d = new File(new File(ext, DIR_NAME), c.getPackageName());
            if (usableDir(d)) {
                return d;
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    public static synchronized void init(Context c) {
        if (ready || c == null) {
            return;
        }
        baseName = newBaseName();
        writtenLines = 0;
        File d = publicDir(c);
        if (d != null) {
            file = new File(d, baseName + ".txt");
            shownPath = file.getAbsolutePath();
        }
        ready = true;
    }

    public static synchronized void event(Context c, String msg) {
        try {
            // One clean line per event: file names from providers may carry line breaks or bidi controls.
            buffer.add(stamp() + "  " + ModImporter.cleanDisplay(msg));
        } catch (Throwable ignored) {
            return;
        }
        flush(c);
    }

    private static String joined(int from, int to) {
        StringBuilder sb = new StringBuilder(Math.max(16, (to - from) * 64));
        for (int i = from; i < to; i++) {
            sb.append(buffer.get(i)).append('\n');
        }
        return sb.toString();
    }

    private static byte[] raw(int from, int to) {
        try {
            return joined(from, to).getBytes("UTF-8");
        } catch (Throwable t) {
            return null;
        }
    }

    private static void flush(Context c) {
        if (c == null) {
            return;
        }
        init(c);
        int total = buffer.size();
        if (total == 0) {
            return;
        }
        // Appending events one by one to a file we already wrote: write only the new lines
        // instead of rewriting the whole buffer on every event.
        if (file != null && writtenLines > 0 && writtenLines < total) {
            byte[] tail = raw(writtenLines, total);
            if (tail != null) {
                FileOutputStream fos = null;
                try {
                    fos = new FileOutputStream(file, true);
                    fos.write(tail);
                    fos.close();
                    fos = null;
                    writtenLines = total;
                    shownPath = file.getAbsolutePath();
                    return;
                } catch (Throwable t) {
                    if (fos != null) {
                        try {
                            fos.close();
                        } catch (Throwable ignored) {
                        }
                    }
                    file = null;
                    writtenLines = 0;
                }
            }
        }
        if (file != null && writtenLines == total && ready) {
            return;
        }
        byte[] all = raw(0, total);
        if (all == null) {
            return;
        }
        if (file != null) {
            FileOutputStream fos = null;
            try {
                fos = new FileOutputStream(file, false);
                fos.write(all);
                fos.close();
                fos = null;
                shownPath = file.getAbsolutePath();
                writtenLines = total;
                return;
            } catch (Throwable t) {
                if (fos != null) {
                    try {
                        fos.close();
                    } catch (Throwable ignored) {
                    }
                }
                file = null;
                writtenLines = 0;
            }
        }
        if (uri != null) {
            try {
                OutputStream os = c.getContentResolver().openOutputStream(uri, "wt");
                os.write(all);
                os.close();
                writtenLines = total;
                return;
            } catch (Throwable t) {
                uri = null;
                writtenLines = 0;
            }
        }
        if (Build.VERSION.SDK_INT >= 29) {
            try {
                ContentValues v = new ContentValues();
                v.put(MediaStore.MediaColumns.DISPLAY_NAME, baseName + ".txt");
                v.put(MediaStore.MediaColumns.MIME_TYPE, "text/plain");
                v.put(MediaStore.MediaColumns.RELATIVE_PATH,
                        Environment.DIRECTORY_DOWNLOADS + "/" + DIR_NAME + "/" + c.getPackageName());
                Uri u = c.getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
                if (u != null) {
                    boolean wrote = false;
                    OutputStream os = null;
                    try {
                        os = c.getContentResolver().openOutputStream(u, "wt");
                        if (os != null) {
                            os.write(all);
                            os.close();
                            os = null;
                            wrote = true;
                        }
                    } catch (Throwable ignored) {
                    } finally {
                        if (os != null) {
                            try {
                                os.close();
                            } catch (Throwable ignored) {
                            }
                        }
                    }
                    if (wrote) {
                        uri = u;
                        writtenLines = total;
                        shownPath = "Download/" + DIR_NAME + "/" + c.getPackageName() + "/" + baseName + ".txt";
                        return;
                    }
                    // Do not leave an empty row behind when the stream could not be opened/written.
                    try {
                        c.getContentResolver().delete(u, null, null);
                    } catch (Throwable ignored) {
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        try {
            File d = fallbackDir(c);
            if (d != null) {
                File f = new File(d, baseName + ".txt");
                FileOutputStream fos = new FileOutputStream(f, false);
                try {
                    fos.write(all);
                } finally {
                    fos.close();
                }
                // Keep using the fallback file as the sink so later events append only new lines
                // instead of rewriting the whole buffer (or retrying MediaStore on every event).
                file = f;
                writtenLines = total;
                shownPath = f.getAbsolutePath();
            }
        } catch (Throwable ignored) {
        }
    }

    public static synchronized String path(Context c) {
        init(c);
        return shownPath == null ? "" : shownPath;
    }

    public static synchronized void prune(Context c) {
        try {
            // Prune both sinks: public logs and fallback logs accumulate independently.
            pruneDir(publicDir(c));
            pruneDir(fallbackDir(c));
        } catch (Throwable ignored) {
        }
    }

    private static void pruneDir(File d) {
        if (d == null) {
            return;
        }
        try {
            File[] all = d.listFiles();
            if (all == null) {
                return;
            }
            List<File> logs = new ArrayList<File>();
            for (int i = 0; i < all.length; i++) {
                File f = all[i];
                if (f.isFile() && f.getName().startsWith(PREFIX) && f.getName().endsWith(".txt")) {
                    logs.add(f);
                }
            }
            if (logs.size() <= MAX_FILES) {
                return;
            }
            File[] arr = logs.toArray(new File[logs.size()]);
            Arrays.sort(arr, new Comparator<File>() {
                public int compare(File a, File b) {
                    return b.getName().compareTo(a.getName());
                }
            });
            for (int i = MAX_FILES; i < arr.length; i++) {
                try {
                    arr[i].delete();
                } catch (Throwable ignored) {
                }
            }
        } catch (Throwable ignored) {
        }
    }
}
