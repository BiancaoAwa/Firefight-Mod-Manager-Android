package com.windowsgames.firefight;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Offline checks for the mod package reader (ModPack, Toml) and installZip: entry-name rules,
 * the validation table of the spec, the library layout after a spec package and the legacy path.
 * Run by tools/test/run.ps1.
 */
public class ModPackTest {

    private static int passed = 0;
    private static int failed = 0;

    private static final String SPEC_META =
            "spec_version = 1\n"
            + "name = \"Sample Pack\"\n"
            + "version_name = \"1.0.0\"\n"
            + "version_code = 100\n"
            + "game_version = \"13.2.0\"\n"
            + "authors = [\"Awa\", \"Second\"]\n"
            + "id = \"sample.pack\"\n"
            + "update_code = 7\n"
            + "license = \"MIT\"\n"
            + "description = \"A sample package\"\n"
            + "homepage = \"https://example.com/p\"\n"
            + "\n[[docs]]\n"
            + "file = \"DOCS/About.md\"\n"
            + "lang = \"zh-rCN\"\n"
            + "title = \"关于\"\n";

    public static void main(String[] args) throws Exception {
        testEntryNames();
        testToml();
        testInspectSpecOk();
        testInspectVerdicts();
        testInstallSpec();
        testInstallLegacy();
        testInstallFails();
        testDocs();
        System.out.println("checks passed: " + passed + ", failed: " + failed);
        if (failed > 0) {
            System.exit(1);
        }
    }

    // ---- 4.2 entry names ----

    private static void testEntryNames() {
        eq("plain path kept", "Mod/mod.txt", ModPack.normEntry("Mod/mod.txt"));
        eq("backslash becomes slash", "Mod/Data/a.txt", ModPack.normEntry("Mod\\Data\\a.txt"));
        eq("directory entry kept", "DOCS/", ModPack.normEntry("DOCS/"));
        eq("absolute path rejected", null, ModPack.normEntry("/etc/passwd"));
        eq("parent segment rejected", null, ModPack.normEntry("../evil.txt"));
        eq("inner parent segment rejected", null, ModPack.normEntry("Mod/../../evil.txt"));
        eq("drive letter rejected", null, ModPack.normEntry("C:/Windows/x.dll"));
        eq("drive letter after backslash rejected", null, ModPack.normEntry("a\\D:x"));
        eq("empty name rejected", null, ModPack.normEntry(""));
        eq("empty middle segment rejected", null, ModPack.normEntry("a//b.txt"));
        char[] seg = new char[255];
        Arrays.fill(seg, 'a');
        eq("255-byte segment accepted", new String(seg) + "/x", ModPack.normEntry(new String(seg) + "/x"));
        eq("256-byte segment rejected", null, ModPack.normEntry(new String(seg) + "a/x"));
        char[] wide = new char[86];
        Arrays.fill(wide, '\u4e2d'); // 3 bytes each in UTF-8: 258 bytes
        eq("segment over 255 bytes rejected", null, ModPack.normEntry(new String(wide)));
    }

    // ---- TOML subset ----

    @SuppressWarnings("unchecked")
    private static void testToml() {
        Map<String, Object> m = Toml.parse(
                "# comment\n"
                + "spec_version = 1 # trailing\n"
                + "name = \"A \\\"quoted\\\" name\"\n"
                + "win = 'C:\\Games\\Firefight'\n"
                + "negative = -12\n"
                + "ratio = 1.5\n"
                + "flag = true\n"
                + "authors = [\n  \"One\",\n  \"Two\", # inline comment\n]\n"
                + "inline = { a = 1, b = \"x\" }\n"
                + "\n[info]\nkey = \"v\"\n"
                + "\n[[docs]]\nfile = \"DOCS/A.md\"\nlang = \"en\"\n"
                + "\n[[docs]]\nfile = \"DOCS/B.md\"\n");
        eq("toml parses", true, m != null);
        if (m == null) {
            return;
        }
        eq("toml int", Long.valueOf(1), m.get("spec_version"));
        eq("toml basic string escapes", "A \"quoted\" name", m.get("name"));
        eq("toml literal string", "C:\\Games\\Firefight", m.get("win"));
        eq("toml negative int", Long.valueOf(-12), m.get("negative"));
        eq("toml float", Double.valueOf(1.5), m.get("ratio"));
        eq("toml bool", Boolean.TRUE, m.get("flag"));
        eq("toml multiline array", Arrays.asList("One", "Two"), m.get("authors"));
        eq("toml inline table", Long.valueOf(1), ((Map<String, Object>) m.get("inline")).get("a"));
        eq("toml table", "v", ((Map<String, Object>) m.get("info")).get("key"));
        List<Object> docs = (List<Object>) m.get("docs");
        eq("toml array of tables size", Integer.valueOf(2), docs == null ? null : Integer.valueOf(docs.size()));
        eq("toml array of tables first", "DOCS/A.md",
                docs == null ? null : ((Map<String, Object>) docs.get(0)).get("file"));
        eq("toml unterminated string rejected", null, Toml.parse("name = \"abc\n"));
        eq("toml bad value rejected", null, Toml.parse("a = @\n"));
        eq("toml missing value rejected", null, Toml.parse("a =\n"));
        eq("toml trailing text rejected", null, Toml.parse("a = 1 b\n"));
    }

    // ---- inspect: a valid package ----

    private static void testInspectSpecOk() {
        ModPack.Package p = ModPack.inspect(specZip());
        eq("spec package recognised", true, p.spec);
        eq("spec package has no error", "", p.error);
        eq("spec package payload root", "Mod/", p.payloadRoot);
        eq("spec package id", "sample.pack", p.id);
        eq("spec package name", "Sample Pack", p.name);
        eq("spec package version_name", "1.0.0", p.versionName);
        eq("spec package version_code", 100, p.versionCode);
        eq("spec package spec_version", 1, p.specVersion);
        eq("spec package game_version", "13.2.0", p.gameVersion);
        eq("spec package authors", "[Awa, Second]", p.authors.toString());
        eq("spec package update_code", 7, p.updateCode);
        eq("spec package docs resolved", 1, p.docs.size());
        eq("spec package doc file", "DOCS/About.md", p.docs.get(0).file);
        eq("spec package doc lang", "zh-rCN", p.docs.get(0).lang);
        eq("spec package doc title", "关于", p.docs.get(0).title);
        eq("spec package warnings", "[]", p.warnings.toString());
        eq("spec package keeps package files", true, p.keep.contains("Mod_Information.toml")
                && p.keep.contains("README.md") && p.keep.contains("LICENSE")
                && p.keep.contains("DOCS/About.md") && p.keep.contains("DOCS/Extra.md"));
        eq("spec package does not keep payload", false, p.keep.contains("Mod/mod.txt"));
        eq("spec package does not keep other top-level", false, p.keep.contains("notes.txt"));

        ModPack.Package alt = ModPack.inspect(zip(
                "ModInformation.toml", SPEC_META,
                "Mod/mod.txt", "<name>X</name>",
                "LICENSE", "MIT",
                "DOCS/About.md", "# About"));
        eq("alternate metadata spelling recognised", true, alt.spec);
        eq("alternate metadata name", "ModInformation.toml", alt.metaName);
        eq("alternate metadata no error", "", alt.error);
        eq("alternate metadata warnings", "[]", alt.warnings.toString());

        ModPack.Package root = ModPack.inspect(zip(
                "Mod_Information.toml", SPEC_META.replace("DOCS/About.md", "DOCS/x.md"),
                "mod.txt", "<name>Root</name>",
                "LICENSE", "MIT",
                "DOCS/x.md", "# x"));
        eq("spec package without Mod/ uses root mod.txt", "", root.payloadRoot);
        eq("spec package without Mod/ accepted", "", root.error);

        ModPack.Package sub = ModPack.inspect(zip(
                "Mod_Information.toml", SPEC_META.replace("DOCS/About.md", "DOCS/x.md"),
                "sub/mod.txt", "<name>Sub</name>",
                "LICENSE", "MIT",
                "DOCS/x.md", "# x"));
        eq("spec package payload in one folder", "sub/", sub.payloadRoot);
        eq("spec package in folder accepted", "", sub.error);
    }

    // ---- inspect: the validation table ----

    private static void testInspectVerdicts() {
        ModPack.Package p = ModPack.inspect(zip(
                "Mod_Information.toml", SPEC_META,
                "Mod/Data/a.txt", "a"));
        eq("missing Mod/mod.txt", "nomodtxt", p.error);

        p = ModPack.inspect(zip("Mod/Data/a.txt", "a"));
        eq("legacy archive recognised", false, p.spec);
        eq("legacy archive warns meta_missing", "[meta_missing]", p.warnings.toString());

        p = ModPack.inspect(zip(
                "Mod_Information.toml", SPEC_META.replace("spec_version = 1\n", ""),
                "Mod/mod.txt", "x"));
        eq("spec_version missing: warning", "[spec_missing, nodoc, nolicense]", p.warnings.toString());
        eq("spec_version missing: treated as 1", 1, p.specVersion);
        eq("spec_version missing: no error", "", p.error);

        p = ModPack.inspect(zip(
                "Mod_Information.toml", SPEC_META.replace("spec_version = 1", "spec_version = 2"),
                "Mod/mod.txt", "x"));
        eq("newer spec_version: warning", true, p.warnings.contains("spec_newer"));
        eq("newer spec_version: still accepted", "", p.error);

        p = ModPack.inspect(zip(
                "Mod_Information.toml", SPEC_META.replace("spec_version = 1", "spec_version = \"1\""),
                "Mod/mod.txt", "x"));
        eq("spec_version wrong type", "badmeta", p.error);

        p = ModPack.inspect(zip(
                "Mod_Information.toml", SPEC_META.replace("authors = [\"Awa\", \"Second\"]\n", ""),
                "Mod/mod.txt", "x"));
        eq("authors missing", "badmeta", p.error);

        p = ModPack.inspect(zip(
                "Mod_Information.toml", SPEC_META.replace("name = \"Sample Pack\"\n", ""),
                "Mod/mod.txt", "x"));
        eq("name missing", "badmeta", p.error);

        p = ModPack.inspect(zip(
                "Mod_Information.toml", SPEC_META.replace("name = \"Sample Pack\"", "name = 5"),
                "Mod/mod.txt", "x"));
        eq("name wrong type", "badmeta", p.error);

        p = ModPack.inspect(zip(
                "Mod_Information.toml", SPEC_META.replace("version_name = \"1.0.0\"", "version_name = \"1.0\""),
                "Mod/mod.txt", "x"));
        eq("version_name not X.Y.Z", "verfmt", p.error);

        p = ModPack.inspect(zip(
                "Mod_Information.toml", SPEC_META.replace("version_name = \"1.0.0\"", "version_name = \"01.0.0\""),
                "Mod/mod.txt", "x"));
        eq("version_name leading zero rejected", "verfmt", p.error);

        p = ModPack.inspect(zip(
                "Mod_Information.toml", SPEC_META.replace("version_code = 100", "version_code = -1"),
                "Mod/mod.txt", "x"));
        eq("negative version_code", "verfmt", p.error);

        p = ModPack.inspect(zip(
                "Mod_Information.toml", SPEC_META.replace("version_code = 100\n", ""),
                "Mod/mod.txt", "x"));
        eq("version_code missing", "badmeta", p.error);

        p = ModPack.inspect(zip(
                "Mod_Information.toml", SPEC_META.replace("game_version = \"13.2.0\"\n", ""),
                "Mod/mod.txt", "x"));
        eq("game_version missing", "badmeta", p.error);

        p = ModPack.inspect(zip(
                "Mod_Information.toml", SPEC_META,
                "Mod/mod.txt", "x"));
        eq("license without LICENSE file: warning", true, p.warnings.contains("nolicense"));
        eq("license without LICENSE file: accepted", "", p.error);

        p = ModPack.inspect(zip(
                "Mod_Information.toml", SPEC_META,
                "Mod/mod.txt", "x",
                "LICENSE", "MIT"));
        eq("missing docs file warned", true, p.warnings.contains("nodoc"));
        eq("missing docs file ignored", 0, p.docs.size());
        eq("missing docs file accepted", "", p.error);

        p = ModPack.inspect(zip(
                "Mod_Information.toml", SPEC_META,
                "Mod/mod.txt", "x",
                "Mod/Mod/mod.txt", "x"));
        eq("nested Mod/Mod rejected", "nestedmod", p.error);

        p = ModPack.inspect(zip(
                "Mod_Information.toml", SPEC_META,
                "A/mod.txt", "x",
                "B/mod.txt", "x"));
        eq("two folders at the same depth", "ambiguous", p.error);

        p = ModPack.inspect(zip(
                "Mod_Information.toml", SPEC_META,
                "A/mod.txt", "x",
                "A/B/mod.txt", "x"));
        eq("shallower folder wins", "A/", p.payloadRoot);

        p = ModPack.inspect(zip(
                "Mod_Information.toml", SPEC_META,
                "..\\evil.txt", "x",
                "Mod/mod.txt", "x"));
        eq("unsafe entry name rejects the archive", "badname", p.error);

        p = ModPack.inspect("this is not a zip archive".getBytes());
        eq("not a zip", "badzip", p.error);

        p = ModPack.inspect(new byte[0]);
        eq("empty archive", "badzip", p.error);

        p = ModPack.inspect(zip(
                "Mod_Information.toml", SPEC_META.replace("id = \"sample.pack\"", "id = \"Bad ID\"")
                        .replace("update_code = 7", "update_code = \"seven\""),
                "Mod/mod.txt", "x"));
        eq("invalid optional fields are warnings", "", p.error);
        eq("invalid optional fields ignored", true, p.warnings.contains("badfield"));
        eq("invalid id ignored", "", p.id);
        eq("wrong type update_code ignored", 0, p.updateCode);

        p = ModPack.inspect(zip(
                "Mod_Information.toml", "name = [unclosed\n",
                "Mod/mod.txt", "x"));
        eq("unparseable metadata", "badmeta", p.error);
    }

    // ---- installZip: spec package ----

    private static void testInstallSpec() throws Exception {
        File root = tmpDir("spec");
        String r = ModImporter.installZip(new ByteArrayInputStream(specZip()), root, "sample_pack.ffmod");
        eq("spec install ok", "ok", r);
        eq("spec install id", "sample.pack", ModImporter.lastInstalledId);
        eq("spec install ids", "[sample.pack]", ModImporter.lastInstalledIds.toString());
        eq("spec install warnings", "[]", ModImporter.lastWarnings.toString());
        File lib = new File(root, "sample.pack");
        eq("payload mod.txt", true, new File(lib, "mod.txt").isFile());
        eq("payload data", true, new File(lib, "Data/a.txt").isFile());
        eq("metadata not in payload", false, new File(lib, "Mod_Information.toml").exists());
        eq("readme not in payload", false, new File(lib, "README.md").exists());
        eq("license not in payload", false, new File(lib, "LICENSE").exists());
        eq("docs not in payload", false, new File(lib, "DOCS").exists());
        eq("other top-level not in payload", false, new File(lib, "notes.txt").exists());
        File pack = new File(root, ".ffm-pack/sample.pack");
        eq("metadata kept in library", true, new File(pack, "Mod_Information.toml").isFile());
        eq("readme kept in library", true, new File(pack, "README.md").isFile());
        eq("license kept in library", true, new File(pack, "LICENSE").isFile());
        eq("docs kept in library", true, new File(pack, "DOCS/About.md").isFile());
        eq("unindexed docs page kept", true, new File(pack, "DOCS/Extra.md").isFile());
        eq("junk top-level not kept", false, new File(pack, "__MACOSX").exists());
        eq("temp folder removed", 0, countTmp(root));

        ModImporter.ModEntry e = ModImporter.readMeta(new File(root, "sample.pack"));
        eq("meta id", "sample.pack", e.id);
        eq("meta name from mod.txt tag", "Hero Mod", e.name);
        eq("meta version", "1.0.0", e.version);
        eq("meta version code", 100, e.versionCode);
        eq("meta spec version", 1, e.specVersion);
        eq("meta game version", "13.2.0", e.gameVersion);
        eq("meta authors", "Awa, Second", e.authors);
        eq("meta license", "MIT", e.license);
        eq("meta homepage", "https://example.com/p", e.homepage);
        eq("meta type", "modpack", e.type);
        eq("meta warnings", "", e.warnings);
        eq("meta files", 3, e.files);

        // Name fallback: mod.txt without a <name> tag uses the metadata name.
        File root2 = tmpDir("spec_noname");
        byte[] noTag = zip(
                "Mod_Information.toml", SPEC_META.replace("DOCS/About.md", "DOCS/x.md").replace("id = \"sample.pack\"\n", ""),
                "Mod/mod.txt", "<version>1</version>",
                "LICENSE", "MIT",
                "DOCS/x.md", "# x");
        String r2 = ModImporter.installZip(new ByteArrayInputStream(noTag), root2, "My Cool Pack (v2).zip");
        eq("archive name used when id is missing", "ok", r2);
        eq("archive base name is the key", "My Cool Pack (v2)", ModImporter.lastInstalledId);
        eq("metadata name kept for display", "Sample Pack",
                ModImporter.metaName(new File(root2, "My Cool Pack (v2)")));

        // Reinstall over the same id replaces the payload and keeps a backup.
        byte[] v2 = zip(
                "Mod_Information.toml", SPEC_META.replace("version_name = \"1.0.0\"", "version_name = \"2.0.0\"")
                        .replace("version_code = 100", "version_code = 200").replace("DOCS/About.md", "DOCS/About.md"),
                "Mod/mod.txt", "<name>Hero Mod</name>",
                "Mod/Data/b.txt", "b",
                "README.md", "r2",
                "LICENSE", "MIT",
                "DOCS/About.md", "# About v2");
        String r3 = ModImporter.installZip(new ByteArrayInputStream(v2), root, "sample_pack.ffmod");
        eq("reinstall ok", "ok", r3);
        eq("reinstall drops stale payload files", false, new File(lib, "Data/a.txt").exists());
        eq("reinstall keeps new payload files", true, new File(lib, "Data/b.txt").isFile());
        ModImporter.ModEntry e2 = ModImporter.readMeta(lib);
        eq("reinstall updates version", "2.0.0", e2.version);
        eq("reinstall updates version_code", 200, e2.versionCode);
        File bak = new File(root, ".backup/sample.pack");
        File[] baks = bak.listFiles();
        eq("reinstall keeps a backup", true, baks != null && baks.length >= 1);
        eq("backed up payload", true, baks != null && baks.length >= 1
                && new File(baks[0], "Data/a.txt").isFile());
    }

    // ---- installZip: legacy archives ----

    private static void testInstallLegacy() throws Exception {
        File root = tmpDir("legacy1");
        String r = ModImporter.installZip(new ByteArrayInputStream(zip(
                "hero/mod.txt", "<name>Hero Mod</name><version>1.2</version>",
                "hero/Data/a.txt", "a")), root, "hero.zip");
        eq("legacy single mod ok", "ok", r);
        eq("legacy single mod id from the name tag", "Hero Mod", ModImporter.lastInstalledId);
        eq("legacy payload installed flat", true, new File(root, "Hero Mod/mod.txt").isFile());
        eq("legacy warns meta_missing", "[meta_missing]", ModImporter.lastWarnings.toString());
        eq("legacy has no pack folder", false, new File(root, ".ffm-pack").exists());
        ModImporter.ModEntry e = ModImporter.readMeta(new File(root, "Hero Mod"));
        eq("legacy meta warnings", "meta_missing", e.warnings);
        eq("legacy meta has no version code", -1, e.versionCode);

        File root2 = tmpDir("legacy2");
        String r2 = ModImporter.installZip(new ByteArrayInputStream(zip(
                "A/mod.txt", "<name>Mod A</name>",
                "A/Data/a.txt", "a",
                "B/mod.txt", "<name>Mod B</name>",
                "B/Data/b.txt", "b")), root2, "bundle.zip");
        eq("legacy multi-mod ok", "ok", r2);
        eq("legacy multi-mod installs both", "[Mod A, Mod B]", ModImporter.lastInstalledIds.toString());
        eq("legacy multi-mod first published", "Mod A", ModImporter.lastInstalledId);
        eq("legacy multi-mod B payload", true, new File(root2, "Mod B/mod.txt").isFile());

        File root3 = tmpDir("legacy3");
        String r3 = ModImporter.installZip(new ByteArrayInputStream(zip(
                "mod.json", "{\"id\":\"example\",\"name\":\"Example Mod\",\"version\":\"1.0\"}",
                "README.txt", "hi")), root3, "example-mod.zip");
        eq("legacy mod.json archive ok", "ok", r3);
        eq("legacy mod.json id", "example", ModImporter.lastInstalledId);
        ModImporter.ModEntry je = ModImporter.readMeta(new File(root3, "example"));
        eq("legacy mod.json name", "Example Mod", je.name);
        eq("legacy mod.json version", "1.0", je.version);
    }

    // ---- installZip: rejected packages leave the library untouched ----

    private static void testInstallFails() throws Exception {
        File root = tmpDir("fails");
        String r = ModImporter.installZip(new ByteArrayInputStream(zip(
                "Mod_Information.toml", SPEC_META.replace("version_name = \"1.0.0\"", "version_name = \"1.0\""),
                "Mod/mod.txt", "x")), root, "bad.zip");
        eq("bad version fails with code", "fail:verfmt", r);
        eq("failed install leaves no entry", 0, root.listFiles().length);
        eq("failed install keeps no ids", "[]", ModImporter.lastInstalledIds.toString());

        r = ModImporter.installZip(new ByteArrayInputStream(zip(
                "Mod_Information.toml", SPEC_META,
                "Mod/Data/a.txt", "a")), root, "nomodtxt.zip");
        eq("missing mod.txt fails with code", "fail:nomodtxt", r);

        r = ModImporter.installZip(new ByteArrayInputStream(new byte[] {1, 2, 3, 4}), root, "junk.zip");
        eq("junk fails with code", "fail:badzip", r);

        r = ModImporter.installZip(new ByteArrayInputStream(zip(
                "Mod_Information.toml", SPEC_META,
                "A/mod.txt", "x",
                "B/mod.txt", "x")), root, "ambiguous.zip");
        eq("ambiguous fails with code", "fail:ambiguous", r);

        r = ModImporter.installZip(new ByteArrayInputStream(zip(
                "Mod_Information.toml", SPEC_META,
                "Mod/mod.txt", "x",
                "Mod/Mod/y.txt", "y")), root, "nested.zip");
        eq("nested Mod/Mod fails with code", "fail:nestedmod", r);

        r = ModImporter.installZip(new ByteArrayInputStream(zip(
                "/abs/evil.txt", "x",
                "Mod/mod.txt", "x")), root, "abs.zip");
        eq("unsafe path fails with code", "fail:badname", r);
        eq("library still empty after failures", 0, root.listFiles().length);
    }

    // ---- docs index of a stored package ----

    private static void testDocs() throws Exception {
        File root = tmpDir("docs");
        ModImporter.installZip(new ByteArrayInputStream(specZip()), root, "sample_pack.ffmod");
        File pack = new File(root, ".ffm-pack/sample.pack");
        List<ModPack.Doc> docs = ModPack.listDocs(pack);
        eq("docs count: indexed plus unindexed page", 2, docs.size());
        eq("indexed doc file", "DOCS/About.md", docs.get(0).file);
        eq("indexed doc title", "关于", docs.get(0).title);
        eq("indexed doc lang", "zh-rCN", docs.get(0).lang);
        eq("unindexed doc file", "DOCS/Extra.md", docs.get(1).file);
        eq("unindexed doc title", "Extra", docs.get(1).title);
        eq("doc text readable", "# About\n", ModPack.readDoc(pack, "DOCS/About.md"));
        eq("doc path cannot escape", "", ModPack.readDoc(pack, "../Mod_Information.toml"));
        eq("missing doc is empty", "", ModPack.readDoc(pack, "DOCS/None.md"));
        eq("no pack dir gives no docs", 0, ModPack.listDocs(new File(root, "nope")).size());
    }

    // ---- helpers ----

    private static byte[] specZip() {
        return zip(
                "Mod_Information.toml", SPEC_META,
                "README.md", "# Sample\n",
                "LICENSE", "MIT License\n",
                "DOCS/About.md", "# About\n",
                "DOCS/Extra.md", "# Extra\n",
                "notes.txt", "top-level extra, ignored\n",
                "__MACOSX/._x", "junk\n",
                "Mod/mod.txt", "<name>Hero Mod</name><version>1</version>",
                "Mod/Data/a.txt", "a");
    }

    private static byte[] zip(String... pairs) {
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            ZipOutputStream zos = new ZipOutputStream(bos);
            for (int i = 0; i + 1 < pairs.length; i += 2) {
                ZipEntry ze = new ZipEntry(pairs[i]);
                zos.putNextEntry(ze);
                if (!pairs[i].endsWith("/") && pairs[i + 1] != null) {
                    zos.write(pairs[i + 1].getBytes("UTF-8"));
                }
                zos.closeEntry();
            }
            zos.close();
            return bos.toByteArray();
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    private static int countTmp(File root) {
        File[] kids = root.listFiles();
        int n = 0;
        if (kids != null) {
            for (int i = 0; i < kids.length; i++) {
                if (kids[i].getName().startsWith(".tmp_")) {
                    n++;
                }
            }
        }
        return n;
    }

    private static File tmpDir(String name) throws Exception {
        File base = new File(System.getProperty("java.io.tmpdir"), "ffm_test_" + name + "_" + System.nanoTime());
        base.mkdirs();
        return base;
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
