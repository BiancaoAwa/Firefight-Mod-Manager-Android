package com.windowsgames.firefight;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Offline checks for the Android-free helpers: list order merging, moves, the mod.txt tree
 * scan, prerequisite closure / cycles / dependents / normalisation (ModDeps) and the
 * 0.2.0 library key rules. Run by tools/test/run.ps1.
 */
public class PureTest {

    private static int passed = 0;
    private static int failed = 0;

    public static void main(String[] args) throws Exception {
        testMergeOrder();
        testMoveIn();
        testFirstCode();
        testApplyOrder();
        testMoveList();
        testFindModRoots(args.length > 0 ? args[0] : System.getProperty("java.io.tmpdir"));
        testResolve();
        testEnableClosure();
        testEnableReordersPrerequisite();
        testEnableMissing();
        testEnableCycle();
        testEnableSelfCycle();
        testEnableAlreadyEnabledPrereq();
        testDependents();
        testDependentsOnlyEnabled();
        testNormalizeOnReorder();
        testNormalizeIgnoresDisabled();
        testMemberKeys();
        testTextHelpers();
        testGameCompat();
        testHumanSize();
        File tmpRoot = new File(args.length > 0 ? args[0] : System.getProperty("java.io.tmpdir"));
        testOverlayReport(tmpRoot);
        testMetaCache(tmpRoot);
        testAdversarialFiles(tmpRoot);
        testReviewRound2(tmpRoot);
        testReviewRound3(tmpRoot);
        System.out.println("checks passed: " + passed + ", failed: " + failed);
        if (failed > 0) {
            System.exit(1);
        }
    }

    private static void testMergeOrder() {
        eq("mergeOrder drops absent and duplicate codes",
                list("BBBB", "CCCC", "AAAA", "EEEE"),
                MapImporter.mergeOrder(list("BBBB", "DDDD"), list("CCCC", "AAAA"),
                        list("AAAA", "BBBB", "CCCC", "EEEE")));
        eq("mergeOrder keeps the saved order first",
                list("DDDD", "CCCC", "AAAA"),
                MapImporter.mergeOrder(list("DDDD"), list("CCCC"), list("AAAA", "CCCC", "DDDD")));
        eq("mergeOrder with no saved order follows the table then the folder order",
                list("CCCC", "AAAA", "BBBB"),
                MapImporter.mergeOrder(list(), list("CCCC", "AAAA"), list("AAAA", "BBBB", "CCCC")));
        eq("materialised order ignores the code table order",
                list("AAAA", "BBBB", "CCCC"),
                MapImporter.mergeOrder(list("AAAA", "BBBB", "CCCC"),
                        list("CCCC", "AAAA", "BBBB"), list("AAAA", "BBBB", "CCCC")));
    }

    private static void testMoveIn() {
        List<String> l = list("A", "B", "C");
        eq("moveIn down", Boolean.TRUE, Boolean.valueOf(MapImporter.moveIn(l, 0, 2)));
        eq("moveIn result", list("B", "C", "A"), l);
        eq("moveIn to the same place is refused", Boolean.FALSE,
                Boolean.valueOf(MapImporter.moveIn(l, 0, 0)));
        eq("moveIn below zero is refused", Boolean.FALSE,
                Boolean.valueOf(MapImporter.moveIn(l, 0, -1)));
        eq("moveIn past the end is refused", Boolean.FALSE,
                Boolean.valueOf(MapImporter.moveIn(l, 0, 9)));
    }

    private static void testFirstCode() {
        eq("firstCode plain", "AAAA", MapImporter.firstCode("AAAA"));
        eq("firstCode upper cases", "ABCD", MapImporter.firstCode("  abcd  "));
        eq("firstCode cuts at =", "AAAA", MapImporter.firstCode("AAAA=Side A"));
        eq("firstCode cuts at |", "AAAA", MapImporter.firstCode("AAAA|Side A"));
        eq("firstCode takes the first token", "AAAA", MapImporter.firstCode("AAAA BBBB"));
        eq("firstCode rejects a comment", null, MapImporter.firstCode("// AAAA"));
        eq("firstCode rejects a short token", null, MapImporter.firstCode("AAA"));
        eq("firstCode rejects an empty line", null, MapImporter.firstCode("   "));
        eq("firstCode rejects null", null, MapImporter.firstCode(null));
    }

    private static void testApplyOrder() {
        ModImporter.Slot a = slot("a");
        ModImporter.Slot b = slot("b");
        ModImporter.Slot c = slot("c");
        List<ModImporter.Slot> out = ModImporter.applyOrder(
                new ArrayList<ModImporter.Slot>(Arrays.asList(a, b, c)), list("c", "a", "gone"));
        eq("applyOrder size", Integer.valueOf(3), Integer.valueOf(out.size()));
        eq("applyOrder puts the named ids first", "c,a,b", ids(out));
        eq("applyOrder empties the pool", Integer.valueOf(0),
                Integer.valueOf(ModImporter.applyOrder(new ArrayList<ModImporter.Slot>(), list("x")).size()));
        eq("applyOrder takes a repeated id once", "c,a,b",
                ids(ModImporter.applyOrder(new ArrayList<ModImporter.Slot>(Arrays.asList(a, b, c)),
                        list("c", "c", "a"))));
        eq("applyOrder keeps the read order without an order", "a,b,c",
                ids(ModImporter.applyOrder(new ArrayList<ModImporter.Slot>(Arrays.asList(a, b, c)),
                        list())));
    }

    private static void testMoveList() {
        List<String> l = list("a", "b", "c");
        eq("moveList down", Boolean.TRUE, Boolean.valueOf(ModImporter.moveList(l, 2, 0)));
        eq("moveList result", list("c", "a", "b"), l);
        eq("moveList to the same place is refused", Boolean.FALSE,
                Boolean.valueOf(ModImporter.moveList(l, 1, 1)));
    }

    private static void testFindModRoots(String workDir) throws Exception {
        File tmp = new File(workDir, "ffm-pure-" + System.nanoTime());
        File a = dir(new File(tmp, "a"));
        touch(new File(a, "mod.txt"));
        File nested = dir(new File(a, "sub"));
        touch(new File(nested, "mod.txt"));
        File bc = dir(new File(tmp, "b/c"));
        touch(new File(bc, "mod.txt"));
        File mac = dir(new File(tmp, "__MACOSX/x"));
        touch(new File(mac, "mod.txt"));
        File jsonOnly = dir(new File(tmp, "d"));
        touch(new File(jsonOnly, "mod.json"));
        File deep = dir(new File(tmp, "e/f/g/h/i"));
        touch(new File(deep, "mod.txt"));

        List<File> roots = ModImporter.findModRoots(tmp);
        eq("findModRoots count", Integer.valueOf(2), Integer.valueOf(roots.size()));
        eq("findModRoots keeps the outer folder", a.getCanonicalPath(), roots.get(0).getCanonicalPath());
        eq("findModRoots finds a nested folder", bc.getCanonicalPath(), roots.get(1).getCanonicalPath());
        eq("findModRoots on a mod folder itself", Integer.valueOf(1),
                Integer.valueOf(ModImporter.findModRoots(a).size()));
        deleteTree(tmp);
    }

    // ---------------------------------------------------------------- ModDeps

    private static void testResolve() {
        Map<String, String> ids = new HashMap<String, String>();
        ids.put("cool-mod", "cool");
        eq("resolve prefers an exact library key", "cool", ModDeps.resolve("cool", list("cool", "cool-mod"), ids));
        eq("resolve falls back to an accepted id", "cool-mod", ModDeps.resolve("cool", list("other", "cool-mod"), ids));
        eq("resolve returns null for an unknown token", null, ModDeps.resolve("missing", list("cool-mod"), ids));
        eq("resolve without an id map uses keys only", null, ModDeps.resolve("cool", list("other"), null));
    }

    private static void testEnableClosure() {
        Map<String, List<String>> req = reqs("C", "B", "B", "A");
        ModDeps.Enable r = ModDeps.resolveEnable(list("A", "B", "C"), req, null, list(), "C");
        eq("closure status", "ok", r.status);
        eq("closure enabled includes prerequisites", "[A, B, C]", r.enabled.toString());
        eq("closure newly enabled are the prerequisites", "[A, B]", r.newlyEnabled.toString());
        eq("closure order keeps top-down", "A,B,C", join(r.order));
        eq("closure needs no reorder when already ordered", "", pairs(r.adjusted));
    }

    private static void testEnableReordersPrerequisite() {
        Map<String, List<String>> req = reqs("C", "A");
        ModDeps.Enable r = ModDeps.resolveEnable(list("B", "C", "A"), req, null, list(), "C");
        eq("reorder status", "ok", r.status);
        eq("prereq moves right above its dependent", "B,A,C", join(r.order));
        eq("reorder adjusted", "A->C", pairs(r.adjusted));
        eq("reorder enabled list (closure order)", "[A, C]", r.enabled.toString());
    }

    private static void testEnableMissing() {
        Map<String, List<String>> req = reqs("C", "B", "B", "gone");
        List<String> order = list("B", "C");
        ModDeps.Enable r = ModDeps.resolveEnable(order, req, null, list(), "C");
        eq("missing status", "missing", r.status);
        eq("missing token listed", "[gone]", r.missing.toString());
        eq("missing leaves the order alone", "B,C", join(order));
        ModDeps.Enable r2 = ModDeps.resolveEnable(order, reqs(), null, list(), "nope");
        eq("enabling an unknown key is missing", "missing", r2.status);
        eq("unknown key listed", "[nope]", r2.missing.toString());
    }

    private static void testEnableCycle() {
        Map<String, List<String>> req = reqs("A", "B", "B", "A");
        ModDeps.Enable r = ModDeps.resolveEnable(list("A", "B"), req, null, list(), "A");
        eq("cycle status", "cycle", r.status);
        eq("cycle chain", "A -> B -> A", r.cycle);
        Map<String, List<String>> req3 = reqs("A", "B", "B", "C", "C", "A");
        ModDeps.Enable r3 = ModDeps.resolveEnable(list("A", "B", "C"), req3, null, list(), "A");
        eq("three node cycle chain", "A -> B -> C -> A", r3.cycle);
    }

    private static void testEnableSelfCycle() {
        ModDeps.Enable r = ModDeps.resolveEnable(list("A"), reqs("A", "A"), null, list(), "A");
        eq("self cycle status", "cycle", r.status);
        eq("self cycle chain", "A -> A", r.cycle);
    }

    private static void testEnableAlreadyEnabledPrereq() {
        Map<String, List<String>> req = reqs("C", "A");
        ModDeps.Enable r = ModDeps.resolveEnable(list("A", "B", "C"), req, null, list("A"), "C");
        eq("already enabled prereq not reported newly", "[]", r.newlyEnabled.toString());
        eq("already enabled prereq kept once", "[A, C]", r.enabled.toString());
        eq("order untouched when already above", "A,B,C", join(r.order));
    }

    private static void testDependents() {
        Map<String, List<String>> req = reqs("B", "A", "C", "B");
        List<String> dep = ModDeps.dependentsOf(list("A", "B", "C", "D"), req, null,
                new HashSet<String>(list("A", "B", "C", "D")), "A");
        eq("dependents are transitive and in list order", "[B, C]", dep.toString());
        List<String> depC = ModDeps.dependentsOf(list("A", "B", "C"), req, null,
                new HashSet<String>(list("A", "B", "C")), "C");
        eq("last dependent has no dependents", "[]", depC.toString());
    }

    private static void testDependentsOnlyEnabled() {
        Map<String, List<String>> req = reqs("B", "A", "C", "B");
        List<String> dep = ModDeps.dependentsOf(list("A", "B", "C"), req, null,
                new HashSet<String>(list("A", "B")), "A");
        eq("disabled dependents are not reported", "[B]", dep.toString());
    }

    private static void testNormalizeOnReorder() {
        Map<String, List<String>> req = reqs("B", "A");
        Set<String> en = new HashSet<String>(list("A", "B"));
        List<String> order = list("B", "X", "A");
        List<String[]> adj = new ArrayList<String[]>();
        ModDeps.normalize(order, req, null, en, adj);
        eq("normalize moves prereq above dependent", "A,B,X", join(order));
        eq("normalize adjusted pair", "A->B", pairs(adj));
        List<String> ok = list("A", "B");
        List<String[]> adj2 = new ArrayList<String[]>();
        ModDeps.normalize(ok, req, null, en, adj2);
        eq("normalize leaves a valid order alone", "A,B", join(ok));
        eq("normalize reports nothing for a valid order", 0, adj2.size());
    }

    private static void testNormalizeIgnoresDisabled() {
        Map<String, List<String>> req = reqs("A", "B");
        Set<String> en = new HashSet<String>(list("A"));
        List<String> order = list("A", "B");
        List<String[]> adj = new ArrayList<String[]>();
        ModDeps.normalize(order, req, null, en, adj);
        eq("disabled prerequisite stays in place", "A,B", join(order));
        eq("disabled prerequisite reports nothing", 0, adj.size());
    }

    private static void testGameCompat() {
        // 0.2.2: spec 6.3 -- only declared min/max are bounds; target is not a bound.
        eq("gameCompat target only, game newer -> ok", ModPack.GAMEVER_OK,
                ModPack.gameCompatibility("13.2.0", "", "", "13.4.1"));
        eq("gameCompat target only, game older -> ok", ModPack.GAMEVER_OK,
                ModPack.gameCompatibility("13.4.1", "", "", "13.2.0"));
        eq("gameCompat below declared min", ModPack.GAMEVER_LOW,
                ModPack.gameCompatibility("13.4.1", "13.5.0", "", "13.4.1"));
        eq("gameCompat on declared min", ModPack.GAMEVER_OK,
                ModPack.gameCompatibility("13.4.1", "13.4.1", "", "13.4.1"));
        eq("gameCompat above declared max", ModPack.GAMEVER_HIGH,
                ModPack.gameCompatibility("13.2.0", "", "13.3.0", "13.4.1"));
        eq("gameCompat on declared max", ModPack.GAMEVER_OK,
                ModPack.gameCompatibility("13.2.0", "", "13.4.1", "13.4.1"));
        eq("gameCompat inside range", ModPack.GAMEVER_OK,
                ModPack.gameCompatibility("13.4.1", "13.4.1", "13.4.9", "13.4.5"));
        eq("gameCompat below lower bound", ModPack.GAMEVER_LOW,
                ModPack.gameCompatibility("13.4.1", "13.4.0", "13.4.1", "13.3.9"));
        eq("gameCompat malformed running version", ModPack.GAMEVER_OK,
                ModPack.gameCompatibility("13.4.1", "13.0", "13.3", "abc"));
        eq("gameCompat empty running version", ModPack.GAMEVER_OK,
                ModPack.gameCompatibility("13.4.1", "13.0", "13.3", ""));
        eq("gameCompat no declared bounds", ModPack.GAMEVER_OK,
                ModPack.gameCompatibility("", "", "", "13.4.1"));
        eq("gameCompat malformed bounds ignored", ModPack.GAMEVER_OK,
                ModPack.gameCompatibility("13.4.1", "x", "y", "13.4.1"));
        eq("gameCompat range none", "", ModPack.gameCompatRange("", ""));
        eq("gameCompat range min only", "13.2.0+", ModPack.gameCompatRange("13.2.0", ""));
        eq("gameCompat range max only", "<= 13.3.0", ModPack.gameCompatRange("", "13.3.0"));
        eq("gameCompat range min+max", "13.0 ~ 13.5.0", ModPack.gameCompatRange("13.0", "13.5.0"));
        eq("gameCompat range equal bounds", "13.4.1", ModPack.gameCompatRange("13.4.1", "13.4.1"));
    }

    private static void testHumanSize() {
        eq("size 0 B", "0 B", ModImporter.mb(0));
        eq("size negative clamps to 0 B", "0 B", ModImporter.mb(-5));
        eq("size bytes", "334 B", ModImporter.mb(334));
        eq("size 1 KB boundary", "1.0 KB", ModImporter.mb(1024));
        eq("size fractional KB", "1.5 KB", ModImporter.mb(1536));
        eq("size MB boundary", "1.0 MB", ModImporter.mb(1024L * 1024L));
        eq("size fractional MB", "4.5 MB", ModImporter.mb(4718592L));
        eq("size GB", "1.50 GB", ModImporter.mb(1610612736L));
    }

    private static void testOverlayReport(File tmp) throws Exception {
        File lib = new File(tmp, "overlay-lib");
        deleteTree(lib);
        dir(lib);
        eq("overlay: missing report is empty", 0, ModImporter.overlayOverrides(lib).size());
        File r = new File(lib, ModImporter.OVERLAY_REPORT);
        writeText(r, "sig=a;b\nO\ta\tb\tdata/units.bin\nO\ta\tc\tMod/mod.txt\nO\tb\tc\tdata/units.bin\n");
        List<String[]> rows = ModImporter.overlayOverrides(lib);
        eq("overlay: rows parsed", 3, rows.size());
        eq("overlay: row loser", "a", rows.get(0)[0]);
        eq("overlay: row winner", "b", rows.get(0)[1]);
        eq("overlay: row path", "data/units.bin", rows.get(0)[2]);
        int[] ca = ModImporter.overlayCounts(lib, "a");
        eq("overlay: a overrides nothing", 0, ca[0]);
        eq("overlay: a overridden twice", 2, ca[1]);
        int[] cb = ModImporter.overlayCounts(lib, "b");
        eq("overlay: b overrides one", 1, cb[0]);
        eq("overlay: b overridden once", 1, cb[1]);
        int[] cc = ModImporter.overlayCounts(lib, "c");
        eq("overlay: c overrides two", 2, cc[0]);
        eq("overlay: c overridden none", 0, cc[1]);
        int[] cz = ModImporter.overlayCounts(lib, "zzz");
        eq("overlay: unknown key zero", 0, cz[0] + cz[1]);
        writeText(r, "O\tx\ty\tdata/weird\tname.bin\r\n");
        List<String[]> rows2 = ModImporter.overlayOverrides(lib);
        eq("overlay: tab in path stays in the path column", "data/weird\tname.bin", rows2.get(0)[2]);
    }

    private static void testMetaCache(File tmp) throws Exception {
        File d = new File(tmp, "meta-cache-mod");
        deleteTree(d);
        dir(d);
        writeText(new File(d, "a.txt"), "12345");
        writeText(new File(d, "b.txt"), "1234567");
        writeText(new File(d, "sub/c.txt"), "123");
        ModImporter.ModEntry e0 = ModImporter.readMeta(d);
        eq("meta: walk files", 3, e0.files);
        eq("meta: walk bytes", 15L, e0.bytes);
        eq("meta: walk not cached", false, e0.statsCached);
        writeText(new File(d, ModImporter.META), "id=meta-cache-mod\nname=Cache\nfiles=99\nbytes=123456\n");
        ModImporter.ModEntry e1 = ModImporter.readMeta(d);
        eq("meta: cached files win", 99, e1.files);
        eq("meta: cached bytes win", 123456L, e1.bytes);
        eq("meta: cached flag", true, e1.statsCached);
        writeText(new File(d, ModImporter.META), "id=meta-cache-mod\nfiles=99\n");
        ModImporter.ModEntry e2 = ModImporter.readMeta(d);
        eq("meta: partial cache falls back", false, e2.statsCached);
        eq("meta: partial cache walks tree", 4, e2.files);
    }

    private static void writeText(File f, String text) throws Exception {
        f.getParentFile().mkdirs();
        FileOutputStream out = new FileOutputStream(f);
        out.write(text.getBytes("UTF-8"));
        out.close();
    }

    private static void testMemberKeys() {
        eq("plain member segment", "legacy-mod", ModImporter.escapeMember("legacy-mod"));
        eq("non ASCII member is UTF-8 %XX escaped", "%E4%B8%AD%E6%96%87", ModImporter.escapeMember("\u4e2d\u6587"));
        eq("space becomes %20", "a%20b", ModImporter.escapeMember("a b"));
        eq("multi member key", "foo@a", ModImporter.memberKey("foo", "a", 3));
        eq("single member bundle keeps base key", "overhaul", ModImporter.memberKey("overhaul", "overhaul", 1));
        eq("single member legacy key uses member dir", "legacy-mod", ModImporter.memberKey("legacy-mod", "legacy-mod", 1));
        String longBase = new String(new char[120]).replace('\0', 'x');
        String k = ModImporter.memberKey(longBase, "member", 2);
        eq("member key length capped at 100", Integer.valueOf(100), Integer.valueOf(k.length()));
        eq("member key ends with the member segment", Boolean.TRUE, Boolean.valueOf(k.endsWith("@member")));
        char[] seg100 = new char[100];
        Arrays.fill(seg100, 'a');
        eq("member segment capped at 64", Integer.valueOf(64),
                Integer.valueOf(ModImporter.escapeMember(new String(seg100)).length()));
    }

    private static Map<String, List<String>> reqs(String... kv) {
        Map<String, List<String>> m = new HashMap<String, List<String>>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            List<String> l = m.get(kv[i]);
            if (l == null) {
                l = new ArrayList<String>();
                m.put(kv[i], l);
            }
            l.add(kv[i + 1]);
        }
        return m;
    }

    private static String pairs(List<String[]> adj) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < adj.size(); i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(adj.get(i)[0]).append("->").append(adj.get(i)[1]);
        }
        return sb.toString();
    }

    private static String join(List<String> l) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < l.size(); i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(l.get(i));
        }
        return sb.toString();
    }

    private static ModImporter.Slot slot(String id) {
        ModImporter.Slot s = new ModImporter.Slot();
        s.id = id;
        return s;
    }

    private static String ids(List<ModImporter.Slot> list) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < list.size(); i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(list.get(i).id);
        }
        return sb.toString();
    }

    private static File dir(File f) {
        f.mkdirs();
        return f;
    }

    private static void touch(File f) throws Exception {
        f.getParentFile().mkdirs();
        FileOutputStream out = new FileOutputStream(f);
        out.write("x".getBytes("UTF-8"));
        out.close();
    }

    private static void deleteTree(File f) {
        File[] kids = f.listFiles();
        if (kids != null) {
            for (int i = 0; i < kids.length; i++) {
                deleteTree(kids[i]);
            }
        }
        f.delete();
    }

    private static List<String> list(String... items) {
        return new ArrayList<String>(Arrays.asList(items));
    }

    /** Adversarial text cases: legacy metadata decoding, JSON escaping, display sanitising. */
    private static void testTextHelpers() throws Exception {
        // jsonGet: escaped quotes, unicode escapes, key name quoted inside another string, arrays.
        eq("jsonGet plain", "Mod", ModImporter.jsonGet("{\"name\": \"Mod\"}", "name"));
        eq("jsonGet escaped quote", "Cafe \"Bar\" \\ x", ModImporter.jsonGet(
                "{\"name\": \"Cafe \\\"Bar\\\" \\\\ x\"}", "name"));
        eq("jsonGet unicode escape", "\u4e2d\u6587", ModImporter.jsonGet(
                "{\"name\": \"\\u4e2d\\u6587\"}", "name"));
        eq("jsonGet key inside value ignored", "Real", ModImporter.jsonGet(
                "{\"description\": \"use \\\"name\\\": \\\"Fake\\\"\", \"name\": \"Real\"}", "name"));
        eq("jsonGet escaped backslash before quote", "a\\b", ModImporter.jsonGet(
                "{\"name\": \"a\\\\b\", \"other\": 1}", "name"));
        eq("jsonGet missing", "", ModImporter.jsonGet("{\"version\": \"1.0.0\"}", "name"));
        eq("jsonGet broken string", "", ModImporter.jsonGet("{\"name\": \"oops", "name"));
        eq("jsonGet scalar", "123", ModImporter.jsonGet("{\"size\": 123, \"name\": \"x\"}", "size"));

        // tagGet: attributes, entities, CDATA, comments, self-closing, nested markup.
        eq("tagGet attributes", "Mod A", ModImporter.tagGet("<name lang=\"en\">Mod A</name>", "name"));
        eq("tagGet entities", "A & B < C", ModImporter.tagGet(
                "<name>A &amp; B &lt; C</name>", "name"));
        eq("tagGet numeric entity", "A\u00e9Z", ModImporter.tagGet(
                "<name>A&#233;Z</name>", "name"));
        eq("tagGet cdata", "A <b> & C", ModImporter.tagGet(
                "<name><![CDATA[A <b> & C]]></name>", "name"));
        eq("tagGet comment ignored", "Real", ModImporter.tagGet(
                "<!-- <name>Fake</name> --><name>Real</name>", "name"));
        eq("tagGet self closing", "", ModImporter.tagGet("<name/>", "name"));
        eq("tagGet nested markup", "A B", ModImporter.tagGet("<name>A<b>B</b></name>", "name"));
        eq("tagGet tag prefix not matched", "", ModImporter.tagGet("<namespace>x</namespace>", "name"));
        eq("tagGet skips CDATA of another element", "Real", ModImporter.tagGet(
                "<description><![CDATA[<name>Fake</name>]]></description><name>Real</name>", "name"));
        eq("tagGet skips attribute text of another tag", "Real", ModImporter.tagGet(
                "<info note=\"<name>Fake</name>\"/><name>Real</name>", "name"));
        eq("tagGet drops comments inside the value", "AB", ModImporter.tagGet(
                "<name>A<!-- x -->B</name>", "name"));
        eq("tagGet keeps a plain less-than in text", "A < B", ModImporter.tagGet(
                "<name>A < B</name>", "name"));
        eq("tagGet CDATA keeps comment markers", "a <!-- b --> c", ModImporter.tagGet(
                "<name><![CDATA[a <!-- b --> c]]></name>", "name"));
        eq("tagGet self closing with attribute", "", ModImporter.tagGet(
                "<name attr=\"x\"/>", "name"));
        eq("tagGet skips processing instruction", "Real", ModImporter.tagGet(
                "<?xml version=\"1.0\"?><name>Real</name>", "name"));

        // cleanDisplay / safeName: bidi overrides and control characters never reach the UI.
        eq("cleanDisplay bidi removed", "Modtxt.exe", ModImporter.cleanDisplay("Mod\u202Etxt.exe"));
        eq("cleanDisplay zero width removed", "ab", ModImporter.cleanDisplay("a\u200Bb"));
        eq("cleanDisplay tab becomes space", "A B", ModImporter.cleanDisplay("A\tB"));
        eq("cleanDisplay newline space", "A B", ModImporter.cleanDisplay("A\nB"));
        eq("cleanDisplay lone surrogate", "a\uFFFDb", ModImporter.cleanDisplay("a\uD800b"));
        eq("cleanDisplay keeps emoji", "a\uD83D\uDE00b", ModImporter.cleanDisplay("a\uD83D\uDE00b"));
        eq("cleanDisplay line separator becomes space", "A B", ModImporter.cleanDisplay("A\u2028B"));
        eq("cleanDisplay paragraph separator becomes space", "A B", ModImporter.cleanDisplay("A\u2029B"));
        eq("cleanDisplay drops tag characters", "AB", ModImporter.cleanDisplay("A\uDB40\uDC41B"));
        eq("cleanDisplay drops interlinear annotation", "AB", ModImporter.cleanDisplay("A\uFFF9B"));
        eq("cleanDisplay keeps regional indicator flags", "\uD83C\uDDFA\uD83C\uDDF8",
                ModImporter.cleanDisplay("\uD83C\uDDFA\uD83C\uDDF8"));
        eq("safeName bidi replaced", "M__od", ModImporter.safeName("M\u202E\u2066od"));
        eq("safeName line separator replaced", "A_B", ModImporter.safeName("A\u2028B"));
        eq("safeName tag characters replaced", "A__B", ModImporter.safeName("A\uDB40\uDC41B"));
        eq("safeName zero width replaced", "a_b", ModImporter.safeName("a\u200Bb"));
        eq("safeName trailing dots stripped", "name", ModImporter.safeName("name..."));
        eq("safeName control replaced", "a_b", ModImporter.safeName("a\tb"));
        eq("safeName empty dots", "", ModImporter.safeName("..."));

        // cut: never splits a surrogate pair.
        eq("cut below limit", "abc", ModImporter.cut("abc", 5));
        eq("cut plain", "abc", ModImporter.cut("abcdef", 3));
        eq("cut surrogate safe", "a", ModImporter.cut("a\uD83D\uDE00b", 2));
        eq("cut after surrogate", "a\uD83D\uDE00", ModImporter.cut("a\uD83D\uDE00b", 3));

        // esc: JSON control characters are escaped so the index file stays valid JSON.
        eq("esc quotes", "a\\\"b\\\\c", ModImporter.esc("a\"b\\c"));
        eq("esc controls", "a\\nb\\tc\\u0001", ModImporter.esc("a\nb\tc\u0001"));
        eq("esc line separator", "a\\u2028b", ModImporter.esc("a\u2028b"));

        // xmlDecode: numeric references and entity names.
        eq("xmlDecode hex", "A\u00e9", ModImporter.xmlDecode("A&#xE9;"));
        eq("xmlDecode unknown kept", "A&bogus;B", ModImporter.xmlDecode("A&bogus;B"));
        eq("xmlDecode surrogate rejected", "&#xD800;", ModImporter.xmlDecode("&#xD800;"));

        // Version bounds: a leading zero in the running game version must not flip the compare.
        eq("gameCompatibility leading zero", ModPack.GAMEVER_OK,
                ModPack.gameCompatibility("", "1.02", "", "1.2"));

        // BOM stripping and map text files: code table rewrites are stable and keep comments.
        eq("stripBom removes leading BOM", "abc", ModImporter.stripBom("\uFEFFabc"));
        eq("stripBom leaves plain text", "abc", ModImporter.stripBom("abc"));
        eq("parseCodes drops BOM and duplicates", list("AAAA", "BBBB"),
                MapImporter.parseCodes("\uFEFFaaaa\nBBBB\naaaa\n"));
        eq("parseOrder drops BOM and invalid lines", list("BBBB", "AAAA"),
                MapImporter.parseOrder("\uFEFFbbbb\nBAD\nAAAA\nbbbb\n"));
        eq("rewriteCodes keeps comment lines and drops BOM", "BBBB\n// note\nAAAA\n",
                MapImporter.rewriteCodes("\uFEFFAAAA\n// note\nBBBB\n", list("BBBB", "AAAA")));
        eq("rewriteCodes keeps a single blank line", "AAAA\n\nBBBB\n",
                MapImporter.rewriteCodes("AAAA\n\nBBBB\n", list("AAAA", "BBBB")));
        String once = MapImporter.rewriteCodes("AAAA\nBBBB\n", list("AAAA", "BBBB"));
        eq("rewriteCodes trailing newline is not a blank line", "AAAA\nBBBB\n", once);
        eq("rewriteCodes second pass identical", once, MapImporter.rewriteCodes(once, list("AAAA", "BBBB")));
        eq("rewriteCodes adds a missing code", "AAAA\nBBBB\n", MapImporter.rewriteCodes("AAAA\n", list("AAAA", "BBBB")));

        // Map scenario <name>: comments/prefix tags cannot spoof it, CDATA works, controls cleaned.
        File maps = new File(System.getProperty("java.io.tmpdir"), "ffm_map_" + System.nanoTime());
        File md = new File(maps, "AAAA");
        dir(md);
        writeText(new File(md, "AAAA-scenarios.txt"),
                "<!-- <name>Fake</name> --><names>Spoof</names>"
                        + "<name lang=\"en\"><![CDATA[Real & Co]]></name>");
        eq("mapName skips comment/prefix and reads CDATA", "Real & Co", MapImporter.mapName(md, "AAAA"));
        writeText(new File(md, "AAAA-scenarios.txt"), "<name>A\u202EB</name>");
        eq("mapName cleans bidi controls", "AB", MapImporter.mapName(md, "AAAA"));
        eq("mapName missing scenario file", "", MapImporter.mapName(md, "BBBB"));
        MapImporter.MapEntry mpe = new MapImporter.MapEntry();
        mpe.code = "A\u202EB";
        eq("map entry display cleans the code fallback", "AB", mpe.display(null));
        deleteTree(maps);

        // Docs: a UTF-8 BOM is stripped from stored docs pages.
        File root = new File(System.getProperty("java.io.tmpdir"), "ffm_doc_" + System.nanoTime());
        File docs = new File(root, "DOCS");
        dir(docs);
        FileOutputStream out = new FileOutputStream(new File(docs, "About.md"));
        out.write(new byte[]{(byte) 0xEF, (byte) 0xBB, (byte) 0xBF});
        out.write("# About\n".getBytes("UTF-8"));
        out.close();
        eq("readDoc strips BOM", "# About\n", ModPack.readDoc(root, "DOCS/About.md"));
        deleteTree(root);
    }

    /** File-level hardening: zip slip, zip limits, map segment lookup, meta spoofing, legacy names. */
    private static void testAdversarialFiles(File workDir) throws Exception {
        File root = new File(workDir, "ffm_adv_" + System.nanoTime());
        File dst = dir(new File(root, "map"));
        ByteArrayOutputStream zos = new ByteArrayOutputStream();
        ZipOutputStream zout = new ZipOutputStream(zos);
        zout.putNextEntry(new ZipEntry("../evil.txt"));
        zout.write("evil".getBytes("UTF-8"));
        zout.closeEntry();
        zout.putNextEntry(new ZipEntry("Sub/../../evil2.txt"));
        zout.write("evil".getBytes("UTF-8"));
        zout.closeEntry();
        zout.putNextEntry(new ZipEntry("Data/"));
        zout.closeEntry();
        zout.putNextEntry(new ZipEntry("Data/ok.txt"));
        zout.write("okay".getBytes("UTF-8"));
        zout.closeEntry();
        zout.putNextEntry(new ZipEntry("\u4e2d\u6587.txt"));
        zout.write("cn".getBytes("UTF-8"));
        zout.closeEntry();
        zout.close();
        int extracted = MapImporter.extractZip(new ByteArrayInputStream(zos.toByteArray()), dst);
        eq("map zip extracts only safe entries", Integer.valueOf(2), Integer.valueOf(extracted));
        eq("map zip traversal sibling not written", Boolean.FALSE, Boolean.valueOf(new File(root, "evil.txt").exists()));
        eq("map zip traversal parent not written", Boolean.FALSE, Boolean.valueOf(new File(workDir, "evil2.txt").exists()));
        eq("map zip keeps nested file", Boolean.TRUE, Boolean.valueOf(new File(dst, "Data/ok.txt").isFile()));
        eq("map zip keeps unicode file name", Boolean.TRUE, Boolean.valueOf(new File(dst, "\u4e2d\u6587.txt").isFile()));

        eq("map segment rejects parent", Boolean.FALSE, Boolean.valueOf(MapImporter.safeMapSegment("..")));
        eq("map segment rejects separator", Boolean.FALSE, Boolean.valueOf(MapImporter.safeMapSegment("a/b")));
        eq("map segment rejects backslash", Boolean.FALSE, Boolean.valueOf(MapImporter.safeMapSegment("a\\b")));
        eq("map segment rejects hidden", Boolean.FALSE, Boolean.valueOf(MapImporter.safeMapSegment(".tmp_1")));
        eq("map segment rejects control", Boolean.FALSE, Boolean.valueOf(MapImporter.safeMapSegment("AB\u0001")));
        eq("map segment accepts normal and unicode", Boolean.TRUE, Boolean.valueOf(MapImporter.safeMapSegment("AAAA") && MapImporter.safeMapSegment("\u5730\u56fe")));
        File mapsRoot = dir(new File(root, "maps"));
        File lower = dir(new File(mapsRoot, "abcd"));
        eq("map dir finds other letter case", lower.getCanonicalPath(), MapImporter.findMapDir(mapsRoot, "ABCD").getCanonicalPath());
        eq("map dir rejects traversal", null, MapImporter.findMapDir(mapsRoot, "../x"));
        eq("map dir ignores hidden folders", null, MapImporter.findMapDir(mapsRoot, ".tmp"));

        File spoof = dir(new File(root, "real-key"));
        writeText(new File(spoof, ModImporter.META), "id=evil-key\nname=Mod\u202E\nversion=1.0\u202Ez\n"
                + "gameVersion=13.0\u2028x\nwarnings=dup_id\u202E\nrequires=a, b\u202Ez\n"
                + "specVersion=0.2.0\narchive=bad\u202E.zip\nidAccepted=1\n");
        ModImporter.ModEntry me = ModImporter.readMeta(spoof);
        eq("meta id cannot rename the slot", "real-key", me.id);
        eq("meta spoofed idAccepted cleared", Boolean.FALSE, Boolean.valueOf(me.idAccepted));
        eq("meta name cleaned", "Mod", me.name);
        eq("meta version cleaned", "1.0z", me.version);
        eq("meta gameVersion cleaned", "13.0 x", me.gameVersion);
        eq("meta warnings cleaned", "dup_id", me.warnings);
        eq("meta requires tokens cleaned", "[a, bz]", me.requires.toString());
        eq("meta archive cleaned", "bad.zip", me.archive);
        eq("metaName cleaned", "Mod", ModImporter.metaName(spoof));
        ModImporter.ModEntry lab = new ModImporter.ModEntry();
        lab.id = "bad\u202Eid";
        lab.version = "1\u202E2";
        eq("label cleans id fallback and version", "badid  (v12)", lab.label());

        byte[] legacy = legacyNameZip();
        ArchiveSource mem = ArchiveSource.of(legacy);
        ArchiveSource.Listing ml = mem.listing();
        eq("legacy zip lists both entries", Integer.valueOf(2), Integer.valueOf(ml.entries.size()));
        ModPack.Entry leg = null;
        for (int i = 0; i < ml.entries.size(); i++) {
            if (!"Mod/mod.txt".equals(ml.entries.get(i).name)) {
                leg = ml.entries.get(i);
            }
        }
        byte[] got = leg == null ? null : mem.read(leg, 1024);
        eq("legacy name reads from memory archive", "payload", got == null ? null : new String(got, "UTF-8"));
        mem.close();
        File zf = new File(root, "legacy.zip");
        FileOutputStream fz = new FileOutputStream(zf);
        fz.write(legacy);
        fz.close();
        ArchiveSource fs = ArchiveSource.of(zf);
        ArchiveSource.Listing fl = fs.listing();
        ModPack.Entry leg2 = null;
        for (int i = 0; i < fl.entries.size(); i++) {
            if (!"Mod/mod.txt".equals(fl.entries.get(i).name)) {
                leg2 = fl.entries.get(i);
            }
        }
        byte[] got2 = leg2 == null ? null : fs.read(leg2, 1024);
        eq("legacy name reads from file archive", "payload", got2 == null ? null : new String(got2, "UTF-8"));
        fs.close();
        deleteTree(root);
    }

    /** Round 2 hardening: mixed CDATA values, safe library keys, bounded text reads, map replace. */
    private static void testReviewRound2(File workDir) throws Exception {
        eq("tagGet mixed CDATA then text", "A <b> & B tail", ModImporter.tagGet(
                "<name><![CDATA[A <b> & B]]> tail</name>", "name"));
        eq("tagGet CDATA keeps entity-looking text", "&amp; <b>", ModImporter.tagGet(
                "<name><![CDATA[&amp; <b>]]></name>", "name"));
        eq("tagGet CDATA plus decoded entity in text", "<x> & y", ModImporter.tagGet(
                "<name><![CDATA[<x>]]> &amp; y</name>", "name"));
        eq("tagGet text then CDATA then text", "a & &lt;b&gt; c", ModImporter.tagGet(
                "<name>a &amp; <![CDATA[&lt;b&gt;]]> c</name>", "name"));

        eq("safe key normal id", Boolean.TRUE, Boolean.valueOf(ModImporter.isSafeKey("same.id@A")));
        eq("safe key spaces", Boolean.TRUE, Boolean.valueOf(ModImporter.isSafeKey("My Mod (v1)")));
        eq("safe key rejects parent", Boolean.FALSE, Boolean.valueOf(ModImporter.isSafeKey("..")));
        eq("safe key rejects traversal", Boolean.FALSE, Boolean.valueOf(ModImporter.isSafeKey("../Mod")));
        eq("safe key rejects hidden folder", Boolean.FALSE, Boolean.valueOf(ModImporter.isSafeKey(".ffm-pack")));
        eq("safe key rejects slash", Boolean.FALSE, Boolean.valueOf(ModImporter.isSafeKey("a/b")));
        eq("safe key rejects backslash", Boolean.FALSE, Boolean.valueOf(ModImporter.isSafeKey("a\\b")));
        eq("safe key rejects newline", Boolean.FALSE, Boolean.valueOf(ModImporter.isSafeKey("a\nb")));

        File huge = new File(workDir, "ffm_bigtext_" + System.nanoTime());
        StringBuilder sb = new StringBuilder("<mod><name>BigMod</name></mod>");
        for (int i = 0; i < 1500000; i++) {
            sb.append('x');
        }
        writeText(new File(huge, "mod.txt"), sb.toString());
        eq("readName survives a huge mod.txt", "BigMod", ModImporter.readName(huge));
        deleteTree(huge);

        File maps = new File(workDir, "ffm_mapswap_" + System.nanoTime());
        File old = dir(new File(maps, "abcd"));
        writeText(new File(old, "old.txt"), "old");
        File content = dir(new File(maps, ".tmp_new"));
        writeText(new File(content, "new.txt"), "new");
        eq("map replace succeeds", Boolean.TRUE,
                Boolean.valueOf(MapImporter.replaceMapFolder(maps, "ABCD", content)));
        File placed = new File(maps, "ABCD");
        eq("map replace uses upper-case folder", Boolean.TRUE, Boolean.valueOf(placed.isDirectory()));
        boolean lowerNamed = false;
        File[] mapKids = maps.listFiles();
        for (int i = 0; mapKids != null && i < mapKids.length; i++) {
            if ("abcd".equals(mapKids[i].getName())) {
                lowerNamed = true;
            }
        }
        eq("map replace leaves no lower-case entry", Boolean.FALSE, Boolean.valueOf(lowerNamed));
        eq("map replace writes new content", Boolean.TRUE, Boolean.valueOf(new File(placed, "new.txt").isFile()));
        eq("map replace removes old content", Boolean.FALSE, Boolean.valueOf(new File(placed, "old.txt").exists()));
        eq("map replace cleans aside folder", Boolean.FALSE, Boolean.valueOf(new File(maps, ".old").exists()));

        File content2 = dir(new File(maps, ".tmp_new2"));
        writeText(new File(content2, "second.txt"), "2");
        eq("map replace existing succeeds", Boolean.TRUE,
                Boolean.valueOf(MapImporter.replaceMapFolder(maps, "ABCD", content2)));
        eq("map second replace keeps only new files", Boolean.FALSE,
                Boolean.valueOf(new File(placed, "new.txt").exists())
                        && !new File(placed, "second.txt").isFile());
        eq("map second replace cleans aside folder", Boolean.FALSE,
                Boolean.valueOf(new File(maps, ".old").exists()));
        deleteTree(maps);
    }

    /** Round 3 hardening: map code detection fallback and overlay file/dir replacement. */
    private static void testReviewRound3(File workDir) throws Exception {
        File root = new File(workDir, "ffm_review3_" + System.nanoTime());
        File junk = dir(new File(root, "map-junk"));
        writeText(new File(junk, "notes.txt"), "not a map");
        eq("detectCode rejects a non-map zip name fallback", null,
                MapImporter.detectCode(junk, "ABCD.zip"));
        File junkSub = dir(new File(root, "map-junk-sub"));
        writeText(new File(new File(junkSub, "docs"), "readme.txt"), "no");
        eq("detectCode rejects a folder-only non-map tree", null,
                MapImporter.detectCode(junkSub, "ABCD.zip"));
        File m1 = dir(new File(root, "map-image"));
        touch(new File(m1, "ABCD-map.jpg"));
        eq("detectCode accepts a map-image zip name fallback", "ABCD",
                MapImporter.detectCode(m1, "ABCD.zip"));
        File m2 = dir(new File(root, "map-nested"));
        touch(new File(new File(m2, "inner"), "ABCD-map.png"));
        eq("detectCode looks through folders for map files", "ABCD",
                MapImporter.detectCode(m2, "ABCD.zip"));
        File m3 = dir(new File(root, "map-world"));
        touch(new File(m3, "ABCD-world.dat"));
        eq("detectCode scans world dat regardless of zip name", "ABCD",
                MapImporter.detectCode(m3, "whatever.zip"));

        // Overlay rebuild must not fail when a later mod changes a path's type (file <-> dir).
        File srcA = dir(new File(root, "srcA"));
        writeText(new File(new File(srcA, "slot"), "old.txt"), "old");
        File srcB = dir(new File(root, "srcB"));
        writeText(new File(srcB, "slot"), "new!");
        File dst = dir(new File(root, "dst"));
        ModImporter.copyPayload(srcA, dst, true);
        eq("copyPayload dir first", Boolean.TRUE, Boolean.valueOf(new File(dst, "slot").isDirectory()));
        ModImporter.copyPayload(srcB, dst, true);
        eq("copyPayload file replaces dir", Boolean.TRUE, Boolean.valueOf(new File(dst, "slot").isFile()));
        eq("copyPayload file content after dir", "new!",
                new String(java.nio.file.Files.readAllBytes(new File(dst, "slot").toPath()), "UTF-8"));
        File srcC = dir(new File(root, "srcC"));
        writeText(new File(srcC, "other"), "one");
        File srcD = dir(new File(root, "srcD"));
        writeText(new File(new File(srcD, "other"), "inner.txt"), "two");
        ModImporter.copyPayload(srcC, dst, true);
        ModImporter.copyPayload(srcD, dst, true);
        eq("copyPayload dir replaces file", Boolean.TRUE,
                Boolean.valueOf(new File(dst, "other").isDirectory()));
        eq("copyPayload dir replacement content", "two",
                new String(java.nio.file.Files.readAllBytes(new File(dst, "other/inner.txt").toPath()), "UTF-8"));
        deleteTree(root);
    }

    /** Minimal stored zip whose second entry name is GBK bytes with the UTF-8 flag clear. */
    private static byte[] legacyNameZip() throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream cd = new ByteArrayOutputStream();
        byte[][] names = {
                "Mod/mod.txt".getBytes("US-ASCII"),
                concatBytes("Mod/".getBytes("US-ASCII"), new byte[]{(byte) 0xD6, (byte) 0xD0, (byte) 0xCE, (byte) 0xC4, '.', 't', 'x', 't'})
        };
        byte[][] datas = {"meta".getBytes("UTF-8"), "payload".getBytes("UTF-8")};
        int count = 0;
        for (int i = 0; i < names.length; i++) {
            CRC32 crc = new CRC32();
            crc.update(datas[i]);
            long c = crc.getValue();
            int lho = out.size();
            le32p(out, 0x04034b50L);
            le16p(out, 20);
            le16p(out, 0);
            le16p(out, 0);
            le16p(out, 0);
            le16p(out, 0);
            le32p(out, c);
            le32p(out, datas[i].length);
            le32p(out, datas[i].length);
            le16p(out, names[i].length);
            le16p(out, 0);
            out.write(names[i]);
            out.write(datas[i]);
            le32p(cd, 0x02014b50L);
            le16p(cd, 20);
            le16p(cd, 20);
            le16p(cd, 0);
            le16p(cd, 0);
            le16p(cd, 0);
            le16p(cd, 0);
            le32p(cd, c);
            le32p(cd, datas[i].length);
            le32p(cd, datas[i].length);
            le16p(cd, names[i].length);
            le16p(cd, 0);
            le16p(cd, 0);
            le16p(cd, 0);
            le16p(cd, 0);
            le32p(cd, 0);
            le32p(cd, lho);
            cd.write(names[i]);
            count++;
        }
        int cdOff = out.size();
        byte[] cbytes = cd.toByteArray();
        out.write(cbytes);
        le32p(out, 0x06054b50L);
        le16p(out, 0);
        le16p(out, 0);
        le16p(out, count);
        le16p(out, count);
        le32p(out, cbytes.length);
        le32p(out, cdOff);
        le16p(out, 0);
        return out.toByteArray();
    }

    private static byte[] concatBytes(byte[] a, byte[] b) {
        byte[] r = new byte[a.length + b.length];
        System.arraycopy(a, 0, r, 0, a.length);
        System.arraycopy(b, 0, r, a.length, b.length);
        return r;
    }

    private static void le16p(ByteArrayOutputStream b, int v) {
        b.write(v & 0xFF);
        b.write((v >> 8) & 0xFF);
    }

    private static void le32p(ByteArrayOutputStream b, long v) {
        b.write((int) (v & 0xFF));
        b.write((int) ((v >> 8) & 0xFF));
        b.write((int) ((v >> 16) & 0xFF));
        b.write((int) ((v >> 24) & 0xFF));
    }

    private static void eq(String what, Object want, Object got) {
        if (want == null ? got == null : want.equals(got)) {
            passed++;
            System.out.println("  ok   " + what);
        } else {
            failed++;
            System.out.println("  FAIL " + what + ": want " + want + ", got " + got);
        }
    }
}
