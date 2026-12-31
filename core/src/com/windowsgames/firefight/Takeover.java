package com.windowsgames.firefight;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Launch takeover state, kept as small marker files under the sandbox root
 * ({@link Sandbox#rootOf}):
 *
 * <ul>
 * <li>{@code .ffm-takeover} - written right before ModManagerActivity is started, removed when
 * the manager reports ready. Left behind means the last takeover never came up.</li>
 * <li>{@code .ffm-skip-takeover} - written by the manager when it ends the process to restart
 * into the game; the next launch consumes it and goes straight into the game.</li>
 * <li>{@code .ffm-manager-fg} - present while the manager is in the foreground; left behind
 * means the last session died while the manager was on screen.</li>
 * <li>{@code .ffm-takeover-fails} - consecutive failed takeovers, reset when a manager reports
 * ready.</li>
 * <li>{@code .ffm-crash} - text of the last uncaught exception, consumed and logged on the next
 * launch.</li>
 * </ul>
 *
 * Pure Java (no Android imports) so tools/test can cover the whole boot decision table.
 * No method ever throws.
 */
public final class Takeover {

    /** Launch the manager on top of the game. */
    public static final int ACTION_TAKEOVER = 0;
    /** Keep the game alone: the manager stays out of this launch. */
    public static final int ACTION_GAME = 1;

    public static final String FILE_PENDING = ".ffm-takeover";
    public static final String FILE_SKIP = ".ffm-skip-takeover";
    public static final String FILE_FG = ".ffm-manager-fg";
    public static final String FILE_FAILS = ".ffm-takeover-fails";
    public static final String FILE_CRASH = ".ffm-crash";

    private static final int MAX_CRASH_CHARS = 4000;
    private static final int MAX_DESCRIBE_CHARS = 3800;
    private static final int MAX_READ_BYTES = 64 * 1024;
    private static final int MAX_FAILS = 1000000;

    private static int nextFails(int fails) {
        return fails >= MAX_FAILS || fails < 0 ? MAX_FAILS : fails + 1;
    }

    /** subSequence(0, max) that never leaves a high surrogate without its low partner. */
    static String cutText(String s, int max) {
        if (s == null) {
            return null;
        }
        if (s.length() <= max) {
            return s;
        }
        if (max <= 0) {
            return "";
        }
        int end = max;
        if (Character.isHighSurrogate(s.charAt(end - 1))) {
            end--;
        }
        return s.substring(0, end);
    }

    /** What the gate should do on this launch, and why (the reason goes to the log). */
    public static final class Decision {
        public final int action;
        public final String reason;
        public final int fails;

        Decision(int action, String reason, int fails) {
            this.action = action;
            this.reason = reason;
            this.fails = fails;
        }
    }

    private Takeover() {
    }

    /**
     * Called once per gate launch ({@code ModGateActivity.onCreate}). Consumes the one-shot markers and decides whether
     * this launch goes into the manager or straight into the game. A previous takeover that did
     * not reach "manager ready" (or a session that died while the manager was on screen) boots
     * straight into the game once instead of repeating the same failure.
     */
    public static Decision onBoot(File dir) {
        try {
            if (dir == null || (!dir.isDirectory() && !dir.mkdirs())) {
                return new Decision(ACTION_TAKEOVER, "no-state-dir", 0);
            }
            boolean skip = exists(dir, FILE_SKIP);
            boolean fg = exists(dir, FILE_FG);
            boolean pending = exists(dir, FILE_PENDING);
            int fails = readInt(dir, FILE_FAILS);
            if (skip) {
                remove(dir, FILE_SKIP);
                remove(dir, FILE_PENDING);
                remove(dir, FILE_FG);
                writeInt(dir, FILE_FAILS, 0);
                return new Decision(ACTION_GAME, "start-game-marker", 0);
            }
            if (fg) {
                remove(dir, FILE_FG);
                remove(dir, FILE_PENDING);
                int n = nextFails(fails);
                writeInt(dir, FILE_FAILS, n);
                return new Decision(ACTION_GAME, "last-session-died-in-manager", n);
            }
            if (pending) {
                remove(dir, FILE_PENDING);
                int n = nextFails(fails);
                writeInt(dir, FILE_FAILS, n);
                return new Decision(ACTION_GAME, "last-takeover-not-ready", n);
            }
            write(dir, FILE_PENDING, stamp());
            return new Decision(ACTION_TAKEOVER, "fresh-launch", fails);
        } catch (Throwable t) {
            return new Decision(ACTION_TAKEOVER, "state-error", 0);
        }
    }

    /** The manager finished building its UI: commit the takeover and reset the failure streak. */
    public static void managerReady(File dir) {
        try {
            if (dir == null) {
                return;
            }
            remove(dir, FILE_PENDING);
            writeInt(dir, FILE_FAILS, 0);
        } catch (Throwable ignored) {
        }
    }

    /** The manager came to the foreground. */
    public static void managerForeground(File dir) {
        try {
            if (dir != null) {
                write(dir, FILE_FG, stamp());
            }
        } catch (Throwable ignored) {
        }
    }

    /** The manager left the foreground (the game resumed, or a picker opened on top). */
    public static void managerBackground(File dir) {
        try {
            if (dir != null) {
                remove(dir, FILE_FG);
            }
        } catch (Throwable ignored) {
        }
    }

    /** The manager ends the process so the next launch goes straight into the game. */
    public static void requestStartGame(File dir) {
        try {
            if (dir == null) {
                return;
            }
            write(dir, FILE_SKIP, stamp());
            remove(dir, FILE_FG);
            remove(dir, FILE_PENDING);
        } catch (Throwable ignored) {
        }
    }

    /** The manager could not be started: drop the pending marker and let the game continue. */
    public static void abortTakeover(File dir) {
        try {
            if (dir != null) {
                remove(dir, FILE_PENDING);
            }
        } catch (Throwable ignored) {
        }
    }

    /** Keeps the text of an uncaught exception for the next launch to log. */
    public static void recordCrash(File dir, String text) {
        try {
            if (dir == null || text == null) {
                return;
            }
            String cut = cutText(text, MAX_CRASH_CHARS);
            write(dir, FILE_CRASH, cut);
        } catch (Throwable ignored) {
        }
    }

    /** Returns the last crash text and removes the marker, or null. */
    public static String takeCrash(File dir) {
        try {
            if (dir == null) {
                return null;
            }
            File f = new File(dir, FILE_CRASH);
            if (!f.isFile()) {
                return null;
            }
            String s = read(f);
            f.delete();
            return (s == null || s.length() == 0) ? null : s;
        } catch (Throwable t) {
            return null;
        }
    }

    /** One-line throwable summary plus the top stack frames; bounded so it fits into a log line. */
    public static String describe(Throwable t) {
        if (t == null) {
            return "null";
        }
        StringBuilder b = new StringBuilder();
        try {
            Throwable cur = t;
            for (int depth = 0; cur != null && depth < 3; depth++) {
                if (depth > 0) {
                    b.append(" <- caused by ");
                }
                b.append(cur.getClass().getName());
                if (cur.getMessage() != null) {
                    b.append(": ").append(cur.getMessage());
                }
                StackTraceElement[] st = cur.getStackTrace();
                for (int i = 0; st != null && i < st.length && i < 8; i++) {
                    b.append("\n    at ").append(st[i]);
                }
                if (st != null && st.length > 8) {
                    b.append("\n    ... ").append(st.length - 8).append(" more");
                }
                Throwable next = null;
                try {
                    next = cur.getCause();
                } catch (Throwable ignored) {
                }
                if (next == cur) {
                    break;
                }
                cur = next;
            }
        } catch (Throwable ignored) {
        }
        String s = b.toString();
        return s.length() > MAX_DESCRIBE_CHARS ? cutText(s, MAX_DESCRIBE_CHARS) + "..." : s;
    }

    // ---- file helpers: all swallow errors, none of them throws ----

    private static String stamp() {
        try {
            return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date());
        } catch (Throwable t) {
            return "";
        }
    }

    private static boolean exists(File dir, String name) {
        try {
            return new File(dir, name).exists();
        } catch (Throwable t) {
            return false;
        }
    }

    private static void remove(File dir, String name) {
        try {
            new File(dir, name).delete();
        } catch (Throwable ignored) {
        }
    }

    private static void write(File dir, String name, String text) {
        try {
            FileOutputStream fos = new FileOutputStream(new File(dir, name), false);
            try {
                fos.write(text.getBytes("UTF-8"));
            } finally {
                fos.close();
            }
        } catch (Throwable ignored) {
        }
    }

    private static String read(File f) {
        try {
            FileInputStream in = new FileInputStream(f);
            try {
                ByteArrayOutputStream bos = new ByteArrayOutputStream();
                byte[] buf = new byte[1024];
                int n;
                int total = 0;
                while (total < MAX_READ_BYTES && (n = in.read(buf)) > 0) {
                    int keep = Math.min(n, MAX_READ_BYTES - total);
                    bos.write(buf, 0, keep);
                    total += keep;
                }
                return new String(bos.toByteArray(), "UTF-8");
            } finally {
                in.close();
            }
        } catch (Throwable t) {
            return null;
        }
    }

    private static int readInt(File dir, String name) {
        try {
            String s = read(new File(dir, name));
            if (s == null) {
                return 0;
            }
            return Math.max(0, Integer.parseInt(s.trim()));
        } catch (Throwable t) {
            return 0;
        }
    }

    private static void writeInt(File dir, String name, int value) {
        write(dir, name, String.valueOf(value));
    }
}
