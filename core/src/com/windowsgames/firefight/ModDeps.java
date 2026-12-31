package com.windowsgames.firefight;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Prerequisite rules of the 0.2.0 list model (spec 0.2.0 requires field). Pure Java, no
 * Android types, so the offline checks run it directly.
 *
 * A "requires" token names a prerequisite: first an exact library key, else the accepted
 * package id (when several installed mods accept the same id, the first in list order wins).
 */
public final class ModDeps {

    public static final String OK = "ok";
    public static final String MISSING = "missing";
    public static final String CYCLE = "cycle";

    /** Outcome of enabling one mod. */
    public static final class Enable {
        /** "ok", "missing" or "cycle". */
        public String status = OK;
        /** Tokens (or a key) that are not installed. */
        public final List<String> missing = new ArrayList<String>();
        /** Cycle chain "A -> B -> A" when status is cycle. */
        public String cycle = "";
        /** Prerequisites that were switched on by this call (excludes the requested mod). */
        public final List<String> newlyEnabled = new ArrayList<String>();
        /** Pairs {prerequisite, dependent} moved by the normalisation. */
        public final List<String[]> adjusted = new ArrayList<String[]>();
        /** Resulting enabled list (copy) and order (copy) when status is ok. */
        public List<String> enabled = new ArrayList<String>();
        public List<String> order = new ArrayList<String>();
    }

    private ModDeps() {
    }

    /** Resolves a requires token: exact library key first, else the first mod accepting that id. */
    public static String resolve(String token, List<String> order, Map<String, String> ids) {
        if (token == null || order == null) {
            return null;
        }
        if (order.contains(token)) {
            return token;
        }
        if (ids != null) {
            for (int i = 0; i < order.size(); i++) {
                String key = order.get(i);
                if (token.equals(ids.get(key))) {
                    return key;
                }
            }
        }
        return null;
    }

    /**
     * Enables key: the transitive closure of its prerequisites is enabled too, missing
     * prerequisites and cycles reject the request (the old order/enabled stay untouched).
     * On success the enabled mods are normalised: a prerequisite placed below its dependent
     * moves right above the dependent; other entries keep their relative order.
     */
    public static Enable resolveEnable(List<String> orderIn, Map<String, List<String>> requires,
            Map<String, String> ids, List<String> enabledIn, String key) {
        Enable r = new Enable();
        List<String> order = new ArrayList<String>(orderIn == null ? new ArrayList<String>() : orderIn);
        if (key == null || !order.contains(key)) {
            r.status = MISSING;
            r.missing.add(key == null ? "" : key);
            return r;
        }
        Map<String, Integer> state = new HashMap<String, Integer>();
        List<String> stack = new ArrayList<String>();
        List<String> closure = new ArrayList<String>();
        if (!dfs(key, order, requires, ids, state, stack, closure, r)) {
            return r;
        }
        if (!r.missing.isEmpty()) {
            r.status = MISSING;
            return r;
        }
        List<String> newEnabled = new ArrayList<String>();
        if (enabledIn != null) {
            for (int i = 0; i < enabledIn.size(); i++) {
                String k = enabledIn.get(i);
                if (order.contains(k) && !newEnabled.contains(k)) {
                    newEnabled.add(k);
                }
            }
        }
        for (int i = 0; i < closure.size(); i++) {
            String k = closure.get(i);
            if (!newEnabled.contains(k)) {
                newEnabled.add(k);
                if (!k.equals(key)) {
                    r.newlyEnabled.add(k);
                }
            }
        }
        Set<String> enSet = new HashSet<String>(newEnabled);
        normalize(order, requires, ids, enSet, r.adjusted);
        r.status = OK;
        r.enabled = newEnabled;
        r.order = order;
        return r;
    }

    private static boolean dfs(String k, List<String> order, Map<String, List<String>> requires,
            Map<String, String> ids, Map<String, Integer> state, List<String> stack,
            List<String> closure, Enable r) {
        state.put(k, Integer.valueOf(1));
        stack.add(k);
        List<String> req = requires == null ? null : requires.get(k);
        if (req != null) {
            for (int i = 0; i < req.size(); i++) {
                String token = req.get(i);
                String p = resolve(token, order, ids);
                if (p == null) {
                    if (!r.missing.contains(token)) {
                        r.missing.add(token);
                    }
                    continue;
                }
                Integer st = state.get(p);
                if (st != null && st.intValue() == 1) {
                    int at = stack.indexOf(p);
                    StringBuilder sb = new StringBuilder();
                    for (int j = at < 0 ? 0 : at; j < stack.size(); j++) {
                        sb.append(stack.get(j)).append(" -> ");
                    }
                    sb.append(p);
                    r.cycle = sb.toString();
                    r.status = CYCLE;
                    return false;
                }
                if (st == null) {
                    if (!dfs(p, order, requires, ids, state, stack, closure, r)) {
                        return false;
                    }
                }
            }
        }
        state.put(k, Integer.valueOf(2));
        stack.remove(stack.size() - 1);
        closure.add(k);
        return true;
    }

    /**
     * Normalises the order of the enabled mods in place: for every enabled mod (top to
     * bottom) each prerequisite that sits below it is moved right above it. Disabled mods
     * never move. Every move is appended to adjusted as {prerequisite, dependent}.
     */
    public static void normalize(List<String> order, Map<String, List<String>> requires,
            Map<String, String> ids, Set<String> enabled, List<String[]> adjusted) {
        if (order == null || enabled == null || enabled.isEmpty()) {
            return;
        }
        int guard = 0;
        int limit = order.size() * order.size() + order.size() + 8;
        int i = 0;
        while (i < order.size() && guard++ < limit) {
            String m = order.get(i);
            if (!enabled.contains(m)) {
                i++;
                continue;
            }
            List<String> req = requires == null ? null : requires.get(m);
            boolean moved = false;
            if (req != null) {
                for (int j = 0; j < req.size(); j++) {
                    String p = resolve(req.get(j), order, ids);
                    if (p == null || p.equals(m) || !enabled.contains(p)) {
                        continue;
                    }
                    int pi = order.indexOf(p);
                    if (pi > i) {
                        order.remove(pi);
                        order.add(i, p);
                        if (adjusted != null) {
                            adjusted.add(new String[] {p, m});
                        }
                        moved = true;
                        break;
                    }
                }
            }
            if (!moved) {
                i++;
            }
        }
    }

    /**
     * Enabled mods that need key, directly or transitively, in list order (key itself excluded).
     */
    public static List<String> dependentsOf(List<String> order, Map<String, List<String>> requires,
            Map<String, String> ids, Set<String> enabled, String key) {
        List<String> out = new ArrayList<String>();
        if (order == null || enabled == null || key == null) {
            return out;
        }
        Set<String> hit = new HashSet<String>();
        hit.add(key);
        boolean changed = true;
        while (changed) {
            changed = false;
            for (int i = 0; i < order.size(); i++) {
                String k = order.get(i);
                if (k.equals(key) || !enabled.contains(k) || hit.contains(k)) {
                    continue;
                }
                List<String> req = requires == null ? null : requires.get(k);
                if (req == null) {
                    continue;
                }
                for (int j = 0; j < req.size(); j++) {
                    String p = resolve(req.get(j), order, ids);
                    if (p != null && hit.contains(p)) {
                        hit.add(k);
                        changed = true;
                        break;
                    }
                }
            }
        }
        for (int i = 0; i < order.size(); i++) {
            String k = order.get(i);
            if (!k.equals(key) && hit.contains(k) && enabled.contains(k)) {
                out.add(k);
            }
        }
        return out;
    }
}
