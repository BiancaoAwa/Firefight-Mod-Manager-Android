package com.windowsgames.firefight;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;

import java.io.File;

/**
 * Launcher gate: the only activity the launcher starts. A plain {@link Activity} that never
 * touches SDL, so entering the mod manager happens before any native library is loaded and
 * {@code libmain.so} reads {@code Mod/} only after the player is done choosing mods.
 *
 * <p>The game's own activity ({@code com.windowsgames.firefight.MyGame}, the original
 * {@code SDLActivity} subclass shipped in the game dex) is only started from here or from the
 * manager's "start game" button via {@link #startGame(Activity, String)}. {@link Takeover}
 * decides whether this launch goes through the manager first (fresh launch) or straight into the
 * game (the previous takeover never became ready / the session died in the manager).</p>
 *
 * <p>The game activity is started at most once per process by this class: SDL2 must not be
 * initialised twice in one process (the old in-place restart broke the game's audio). A new gate
 * in a process where the game already ran skips the takeover and starts the game directly.</p>
 */
public class ModGateActivity extends Activity {

    private static final String LOG_TAG = "FFM";
    /** The game's original entry class, shipped in the game dex (kept untouched by the patch). */
    static final String GAME_ACTIVITY = "com.windowsgames.firefight.MyGame";

    /** Latches once the takeover was requested in this process, so a second gate cannot stack managers. */
    private static boolean takeoverAttempted = false;
    /** True once the game activity was started in this process. */
    private static boolean gameStarted = false;
    private static boolean crashHookInstalled = false;
    private static File stateDir = null;

    protected void onCreate(Bundle savedInstanceState) {
        long started = System.currentTimeMillis();
        super.onCreate(savedInstanceState);
        try {
            L10n.init(this);
            LogStore.init(this);
            LogStore.event(this, "== Firefight Mod Manager "
                    + ModManagerActivity.VERSION + " (" + ModManagerActivity.BUILD + ") start ==");
            LogStore.prune(this);
        } catch (Throwable t) {
        }
        try {
            stateDir = Sandbox.rootOf(this);
        } catch (Throwable t) {
            stateDir = null;
        }
        installCrashHook();
        log("gate.onCreate: recreated=" + (savedInstanceState != null)
                + " stateDir=" + (stateDir == null ? "none" : stateDir.getAbsolutePath()));
        String crash = Takeover.takeCrash(stateDir);
        if (crash != null) {
            log("last session ended with an uncaught exception: " + crash);
        }
        try {
            decideLaunch(savedInstanceState);
        } catch (Throwable t) {
            log("launch decision failed, going straight to the game: " + Takeover.describe(t));
            launchGame("decision-failed");
        }
        log("gate.onCreate done in " + (System.currentTimeMillis() - started) + " ms");
    }

    private void decideLaunch(Bundle savedInstanceState) {
        if (savedInstanceState != null) {
            log("gate recreated; going straight to the game");
            launchGame("recreated");
            return;
        }
        synchronized (ModGateActivity.class) {
            if (gameStarted) {
                log("game already ran in this process; takeover skipped");
                launchGame("game-already-started");
                return;
            }
            if (takeoverAttempted) {
                log("takeover already attempted in this process; going straight to the game");
                launchGame("takeover-already-attempted");
                return;
            }
            takeoverAttempted = true;
        }
        Takeover.Decision d = Takeover.onBoot(stateDir);
        log("boot decision: action=" + (d.action == Takeover.ACTION_TAKEOVER ? "takeover" : "game")
                + " reason=" + d.reason + " fails=" + d.fails);
        if (d.action != Takeover.ACTION_TAKEOVER) {
            launchGame("decision:" + d.reason);
            return;
        }
        openManager();
    }

    /** Shows the manager. No SDL library has been loaded at this point. */
    private void openManager() {
        try {
            if (isFinishing() || isDestroyed()) {
                log("manager launch skipped: gate is finishing");
                Takeover.abortTakeover(stateDir);
                launchGame("gate-finishing");
                return;
            }
            long t0 = System.currentTimeMillis();
            startActivity(new Intent(this, ModManagerActivity.class));
            log("manager launch sent before any SDL library is loaded (startActivity took "
                    + (System.currentTimeMillis() - t0) + " ms)");
            finish();
        } catch (Throwable t) {
            Takeover.abortTakeover(stateDir);
            log("manager launch failed, going straight to the game: " + Takeover.describe(t));
            launchGame("manager-launch-failed");
        }
    }

    private void launchGame(String why) {
        if (startGame(this, why)) {
            finish();
        }
    }

    /**
     * Starts the game's own SDL activity. Used by the gate and by the manager's "start game"
     * button. Returns true when the start intent was handed to the platform; on failure only a
     * log line is written and the caller keeps its screen.
     */
    static boolean startGame(Activity from, String why) {
        if (from == null) {
            return false;
        }
        synchronized (ModGateActivity.class) {
            if (gameStarted) {
                // SDL must not be initialised a second time in this process: a repeated tap or
                // a recreated gate treats the already-started game as launched.
                logTo(from, "game launch skipped (already started): " + why);
                return true;
            }
            gameStarted = true;
        }
        try {
            long t0 = System.currentTimeMillis();
            Intent i = new Intent();
            i.setClassName(from.getPackageName(), GAME_ACTIVITY);
            from.startActivity(i);
            logTo(from, "game launch sent (" + why + ", startActivity took "
                    + (System.currentTimeMillis() - t0) + " ms)");
            return true;
        } catch (Throwable t) {
            synchronized (ModGateActivity.class) {
                gameStarted = false;
            }
            logTo(from, "game launch failed (" + why + "): " + Takeover.describe(t));
            return false;
        }
    }

    /**
     * Writes an uncaught exception of this process into the manager log and leaves a marker for
     * the next launch, then lets the platform handler terminate the process as usual.
     */
    private void installCrashHook() {
        if (crashHookInstalled) {
            return;
        }
        crashHookInstalled = true;
        try {
            final Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();
            Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler() {
                public void uncaughtException(Thread thread, Throwable error) {
                    try {
                        String text = "FATAL uncaught exception on thread " + thread.getName()
                                + ": " + Takeover.describe(error);
                        log(text);
                        Takeover.recordCrash(stateDir, text);
                    } catch (Throwable ignored) {
                    }
                    if (previous != null) {
                        previous.uncaughtException(thread, error);
                    }
                }
            });
        } catch (Throwable t) {
            log("crash hook not installed: " + Takeover.describe(t));
        }
    }

    private void log(String msg) {
        logTo(this, msg);
    }

    private static void logTo(Context c, String msg) {
        try {
            LogStore.event(c, msg);
        } catch (Throwable ignored) {
        }
        try {
            android.util.Log.i(LOG_TAG, msg);
        } catch (Throwable ignored) {
        }
    }
}
