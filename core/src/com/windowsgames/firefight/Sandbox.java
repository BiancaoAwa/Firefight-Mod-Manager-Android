package com.windowsgames.firefight;

import android.content.Context;

import java.io.File;

/**
 * Resolves the game's sandbox root directory: where {@code Mod/}, {@code Custom Maps/} and the
 * takeover markers live. One place for the whole manager (it used to live on the injected game
 * activity; the gate is a plain activity now and the game's own activity stays untouched).
 */
public final class Sandbox {

    private Sandbox() {
    }

    private static boolean usable(File d) {
        if (d == null) {
            return false;
        }
        if (!d.isDirectory() && !d.mkdirs()) {
            return false;
        }
        return d.canWrite();
    }

    /** Returns the first writable candidate under the app's external files dir, or null. Never throws. */
    public static File rootOf(Context c) {
        if (c == null) {
            return null;
        }
        try {
            File d = new File("/storage/emulated/0/Android/data/"
                    + c.getPackageName() + "/files");
            if (usable(d)) {
                return d;
            }
        } catch (Throwable ignored) {
        }
        try {
            File d = c.getExternalFilesDir(null);
            if (usable(d)) {
                return d;
            }
        } catch (Throwable ignored) {
        }
        try {
            File d = new File(c.getApplicationInfo().dataDir, "files");
            if (usable(d)) {
                return d;
            }
        } catch (Throwable ignored) {
        }
        return null;
    }
}
