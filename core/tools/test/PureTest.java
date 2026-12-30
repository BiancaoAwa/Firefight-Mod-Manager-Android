package com.windowsgames.firefight;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Offline checks for the Android-free helpers of the importer classes: list order
 * merging, numbered moves and the multi-mod.txt tree scan. Run by tools/test/run.ps1.
 */
public class PureTest {

    private static int passed = 0;
    private static int failed = 0;

    public static void main(String[] args) throws Exception {
        testMergeOrder();
        testPermuteList();
        testLoadFreeze();
        testMoveIn();
        testFirstCode();
        testApplyOrder();
        testMoveList();
        testFindModRoots(args.length > 0 ? args[0] : System.getProperty("java.io.tmpdir"));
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
    }

    private static void testPermuteList() {
        eq("permuteList moves inside the listed slots and leaves a folderless code alone",
                list("CCCC", "AAAA", "BBBB", "DDDD"),
                MapImporter.permuteList(list("AAAA", "BBBB", "CCCC", "DDDD"),
                        list("AAAA", "BBBB", "CCCC"), "CCCC", 0));
        eq("permuteList shifts the codes in between instead of swapping",
                list("Q", "R", "P", "S"),
                MapImporter.permuteList(list("P", "Q", "R", "S"),
                        list("P", "Q", "R", "S"), "P", 2));
        eq("permuteList keeps a folderless code in its slot",
                list("CCCC", "XXXX", "AAAA", "BBBB"),
                MapImporter.permuteList(list("AAAA", "XXXX", "BBBB", "CCCC"),
                        list("AAAA", "BBBB", "CCCC"), "CCCC", 0));
        eq("permuteList clamps a position past the end",
                list("BBBB", "CCCC", "AAAA", "DDDD"),
                MapImporter.permuteList(list("AAAA", "BBBB", "CCCC", "DDDD"),
                        list("AAAA", "BBBB", "CCCC"), "AAAA", 99));
        eq("permuteList refuses an unchanged position", null,
                MapImporter.permuteList(list("AAAA", "BBBB"), list("AAAA", "BBBB"), "AAAA", 0));
        eq("permuteList refuses a code without a folder", null,
                MapImporter.permuteList(list("AAAA", "BBBB"), list("AAAA"), "BBBB", 0));
    }

    private static void testLoadFreeze() {
        List<String> present = list("AAAA", "BBBB", "CCCC");
        eq("a materialised display order ignores the code table order",
                list("AAAA", "BBBB", "CCCC"),
                MapImporter.mergeOrder(list("AAAA", "BBBB", "CCCC"),
                        list("CCCC", "AAAA", "BBBB"), present));
        eq("an unmaterialised display order follows the code table order",
                list("CCCC", "AAAA", "BBBB"),
                MapImporter.mergeOrder(list(), list("CCCC", "AAAA", "BBBB"), present));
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
