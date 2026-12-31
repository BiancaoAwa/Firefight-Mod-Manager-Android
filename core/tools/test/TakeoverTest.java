package com.windowsgames.firefight;

import java.io.File;
import java.io.FileOutputStream;

/**
 * Offline checks for {@link Takeover}: the boot decision table, the marker files and the crash
 * text helpers. Run by tools/test/run.ps1.
 */
public class TakeoverTest {

    private static int passed = 0;
    private static int failed = 0;

    public static void main(String[] args) throws Exception {
        File base = new File(args.length > 0 ? args[0] : System.getProperty("java.io.tmpdir"),
                "takeover-" + System.nanoTime());
        base.mkdirs();
        testFreshLaunch(base, "fresh");
        testManagerReady(base, "ready");
        testStartGameMarker(base, "skip");
        testGameResumesWithoutDirty(base, "resume");
        testDiedInManager(base, "diedfg");
        testPendingLeftBehind(base, "pending");
        testAbort(base, "abort");
        testCrashRoundTrip(base, "crash");
        testNullDir();
        testDescribe();
        System.out.println("TakeoverTest: checks passed: " + passed + ", failed: " + failed);
        if (failed > 0) {
            System.exit(1);
        }
    }

    private static File dir(File base, String name) {
        File d = new File(base, name);
        d.mkdirs();
        return d;
    }

    private static void testFreshLaunch(File base, String name) {
        File d = dir(base, name);
        Takeover.Decision r = Takeover.onBoot(d);
        eq("fresh launch takes over", Takeover.ACTION_TAKEOVER, r.action);
        eq("fresh launch reason", "fresh-launch", r.reason);
        eq("fresh launch leaves the pending marker", true, new File(d, Takeover.FILE_PENDING).isFile());
        eq("fresh launch starts with no failures", 0, r.fails);
    }

    private static void testManagerReady(File base, String name) {
        File d = dir(base, name);
        Takeover.onBoot(d);
        Takeover.managerForeground(d);
        Takeover.managerReady(d);
        eq("manager ready removes the pending marker", false, new File(d, Takeover.FILE_PENDING).exists());
        eq("manager ready keeps the foreground marker", true, new File(d, Takeover.FILE_FG).isFile());
    }

    private static void testStartGameMarker(File base, String name) {
        File d = dir(base, name);
        Takeover.onBoot(d);
        Takeover.managerForeground(d);
        Takeover.requestStartGame(d);
        eq("requestStartGame sets the skip marker", true, new File(d, Takeover.FILE_SKIP).isFile());
        eq("requestStartGame drops the foreground marker", false, new File(d, Takeover.FILE_FG).exists());
        eq("requestStartGame drops the pending marker", false, new File(d, Takeover.FILE_PENDING).exists());
        Takeover.Decision r = Takeover.onBoot(d);
        eq("start-game marker boots straight into the game", Takeover.ACTION_GAME, r.action);
        eq("start-game marker reason", "start-game-marker", r.reason);
        eq("start-game marker is one-shot", false, new File(d, Takeover.FILE_SKIP).exists());
        Takeover.Decision again = Takeover.onBoot(d);
        eq("the next launch takes over again", Takeover.ACTION_TAKEOVER, again.action);
    }

    private static void testGameResumesWithoutDirty(File base, String name) {
        File d = dir(base, name);
        Takeover.onBoot(d);
        Takeover.managerForeground(d);
        Takeover.managerReady(d);
        Takeover.managerBackground(d);
        Takeover.Decision r = Takeover.onBoot(d);
        eq("closing the manager cleanly keeps the next launch taking over", Takeover.ACTION_TAKEOVER, r.action);
        eq("no failure recorded after a clean visit", 0, r.fails);
    }

    private static void testDiedInManager(File base, String name) {
        File d = dir(base, name);
        Takeover.onBoot(d);
        Takeover.managerForeground(d);
        Takeover.managerReady(d);
        // the process dies while the manager is on screen: no managerBackground, no onDestroy
        Takeover.Decision r = Takeover.onBoot(d);
        eq("a session that died in the manager boots into the game", Takeover.ACTION_GAME, r.action);
        eq("died-in-manager reason", "last-session-died-in-manager", r.reason);
        eq("died-in-manager counts a failure", 1, r.fails);
        eq("died-in-manager consumes the foreground marker", false, new File(d, Takeover.FILE_FG).exists());
        Takeover.Decision next = Takeover.onBoot(d);
        eq("the launch after a safe boot tries the takeover again", Takeover.ACTION_TAKEOVER, next.action);
        eq("failure count survives until a manager is ready", 1, next.fails);
        Takeover.managerReady(d);
        Takeover.Decision after = Takeover.onBoot(d);
        eq("manager ready resets the failure count", 0, after.fails);
    }

    private static void testPendingLeftBehind(File base, String name) {
        File d = dir(base, name);
        Takeover.onBoot(d);
        // the manager never reported ready (crash in its onCreate, or the process was killed)
        Takeover.Decision r = Takeover.onBoot(d);
        eq("a takeover that never became ready boots into the game", Takeover.ACTION_GAME, r.action);
        eq("pending-left reason", "last-takeover-not-ready", r.reason);
        eq("pending-left counts a failure", 1, r.fails);
        eq("pending-left consumes the pending marker", false, new File(d, Takeover.FILE_PENDING).exists());
        Takeover.Decision next = Takeover.onBoot(d);
        eq("the next launch after that tries the takeover again", Takeover.ACTION_TAKEOVER, next.action);
        eq("failure count survives until a manager is ready", 1, next.fails);
        eq("the retry writes the pending marker again", true, new File(d, Takeover.FILE_PENDING).isFile());
        Takeover.Decision second = Takeover.onBoot(d);
        eq("one more abandoned takeover is counted", 2, second.fails);
        eq("one more abandoned takeover still boots into the game", Takeover.ACTION_GAME, second.action);
        Takeover.onBoot(d);
        Takeover.managerReady(d);
        Takeover.Decision after = Takeover.onBoot(d);
        eq("a ready manager clears the whole failure streak", 0, after.fails);
        eq("the launch after a ready manager takes over", Takeover.ACTION_TAKEOVER, after.action);
    }

    private static void testAbort(File base, String name) {
        File d = dir(base, name);
        Takeover.onBoot(d);
        Takeover.abortTakeover(d);
        eq("abort removes the pending marker", false, new File(d, Takeover.FILE_PENDING).exists());
        Takeover.Decision r = Takeover.onBoot(d);
        eq("after an aborted launch the next launch takes over", Takeover.ACTION_TAKEOVER, r.action);
        eq("an aborted launch is not counted as a failure", 0, r.fails);
    }

    private static void testCrashRoundTrip(File base, String name) throws Exception {
        File d = dir(base, name);
        Takeover.recordCrash(d, "FATAL boom");
        eq("recorded crash text is returned once", "FATAL boom", Takeover.takeCrash(d));
        eq("crash marker is consumed", null, Takeover.takeCrash(d));
        Takeover.recordCrash(d, null);
        eq("null crash text is ignored", null, Takeover.takeCrash(d));
        StringBuilder big = new StringBuilder();
        for (int i = 0; i < 9000; i++) {
            big.append('x');
        }
        Takeover.recordCrash(d, big.toString());
        String back = Takeover.takeCrash(d);
        eq("long crash text is capped", 4000, back == null ? -1 : back.length());
        StringBuilder sur = new StringBuilder();
        for (int i = 0; i < 3999; i++) {
            sur.append('a');
        }
        sur.append("\uD83D\uDE00");
        Takeover.recordCrash(d, sur.toString());
        String sb = Takeover.takeCrash(d);
        eq("surrogate boundary is not split in crash text", Integer.valueOf(3999),
                Integer.valueOf(sb == null ? -1 : sb.length()));
        eq("surrogate boundary leaves no lone surrogate", Boolean.FALSE,
                Boolean.valueOf(sb != null && hasLoneSurrogate(sb)));
        StringBuilder hm = new StringBuilder();
        for (int i = 0; i < 3799; i++) {
            hm.append('h');
        }
        hm.append("\uD83D\uDE00");
        String desc = Takeover.describe(new RuntimeException(hm.toString()));
        eq("describe never leaves a lone surrogate", Boolean.FALSE, Boolean.valueOf(hasLoneSurrogate(desc)));
        File junk = new File(d, Takeover.FILE_FAILS);
        FileOutputStream fos = new FileOutputStream(junk);
        fos.write("not-a-number".getBytes("UTF-8"));
        fos.close();
        eq("a corrupt failure counter reads as zero", 0, Takeover.onBoot(d).fails);
    }

    private static void testNullDir() {
        Takeover.Decision r = Takeover.onBoot(null);
        eq("null state dir still lets the manager try", Takeover.ACTION_TAKEOVER, r.action);
        eq("null state dir reason", "no-state-dir", r.reason);
        Takeover.managerReady(null);
        Takeover.managerForeground(null);
        Takeover.managerBackground(null);
        Takeover.requestStartGame(null);
        Takeover.abortTakeover(null);
        Takeover.recordCrash(null, "x");
        eq("null state dir has no crash text", null, Takeover.takeCrash(null));
        pass("null state dir calls never throw");
    }

    private static void testDescribe() {
        RuntimeException root = new IllegalStateException("root cause");
        RuntimeException top = new RuntimeException("wrapped", root);
        String s = Takeover.describe(top);
        eq("describe names the throwable", true, s.contains("java.lang.RuntimeException: wrapped"));
        eq("describe names the cause", true, s.contains("java.lang.IllegalStateException: root cause"));
        eq("describe is one bounded block", true, s.length() < 3900);
        eq("describe(null)", "null", Takeover.describe(null));
        StringBuilder deep = new StringBuilder();
        Throwable cur = new RuntimeException("bottom");
        deep.append(Takeover.describe(cur));
        eq("describe of a plain throwable mentions the class", true, deep.toString().contains("RuntimeException"));
    }

    // ---- mini harness ----

    private static boolean hasLoneSurrogate(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (Character.isHighSurrogate(c)) {
                if (i + 1 >= s.length() || !Character.isLowSurrogate(s.charAt(i + 1))) {
                    return true;
                }
                i++;
            } else if (Character.isLowSurrogate(c)) {
                return true;
            }
        }
        return false;
    }

    private static void pass(String what) {
        passed++;
        System.out.println("  ok   " + what);
    }

    private static void eq(String what, Object want, Object got) {
        boolean ok = want == null ? got == null : want.equals(got);
        if (ok) {
            passed++;
            System.out.println("  ok   " + what);
        } else {
            failed++;
            System.out.println("  FAIL " + what + " (want " + want + ", got " + got + ")");
        }
    }
}
