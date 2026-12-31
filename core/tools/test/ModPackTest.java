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
import java.util.zip.CRC32;
import java.util.zip.Deflater;

/**
 * Offline checks for the mod package reader (ModPack, Toml) and installZip against the
 * published package specification 0.1.0: archive rules of section 4, payload root of section 5,
 * metadata of section 6, DOCS of section 7 and every row of the validation table (section 10),
 * then the library layout after install and the legacy path.
 * Archives are built by hand (central directory included) so flags, method and unix mode can be set.
 * Run by tools/test/run.ps1.
 */
public class ModPackTest {

    private static int passed = 0;
    private static int failed = 0;

    private static final String SPEC_META =
            "spec_version = \"0.1.0\"\n"
            + "name = \"Sample Pack\"\n"
            + "version_name = \"1.0.0\"\n"
            + "version_code = 100\n"
            + "authors = [\"Awa\", \"Second\"]\n"
            + "id = \"sample.pack\"\n"
            + "license = \"MIT\"\n"
            + "description = \"A sample package\"\n"
            + "\n[game_version]\n"
            + "target = \"13.2.0\"\n"
            + "min = \"13.0.0\"\n"
            + "max = \"14.0.0\"\n"
            + "dev = \"13.2.5\"\n"
            + "\n[[links]]\n"
            + "title = \"Home\"\n"
            + "url = \"https://example.com/p\"\n"
            + "\n[[docs]]\n"
            + "file = \"DOCS/About.md\"\n"
            + "lang = \"zh-rCN\"\n"
            + "title = \"关于\"\n"
            + "\n[[docs]]\n"
            + "file = \"DOCS/Guide_ctx.md\"\n";

    private static final String META_HEAD =
            "spec_version = \"0.1.0\"\n"
            + "name = \"Mini\"\n"
            + "version_name = \"1.0.0\"\n"
            + "version_code = 1\n"
            + "authors = [\"A\"]\n";
    private static final String GV_OK = "\n[game_version]\ntarget = \"13.2.0\"\n";
    private static final String MIN_META = META_HEAD + GV_OK;

    /** Metadata with extra top-level keys placed before the game_version table. */
    private static String top(String extraTop) {
        return META_HEAD + extraTop + GV_OK;
    }

    public static void main(String[] args) throws Exception {
        testEntryNames();
        testToml();
        testInspectSpecOk();
        testArchiveRules();
        testPayloadRoots();
        testMetaRules();
        testFieldRules();
        testGameVersion();
        testLinks();
        testDocsRules();
        testWarnings();
        testInstallSpec();
        testInstallWarnings();
        testInstallLegacy();
        testInstallFails();
        testDocs();
        testSpec020();
        testReviewRound2();
        System.out.println("checks passed: " + passed + ", failed: " + failed);
        if (failed > 0) {
            System.exit(1);
        }
    }

    // ---------------------------------------------------------------- 4.2 entry names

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
        Arrays.fill(wide, '\u4e2d');
        eq("segment over 255 bytes rejected", null, ModPack.normEntry(new String(wide)));
    }

    // ---------------------------------------------------------------- TOML 1.0 reader

    @SuppressWarnings("unchecked")
    private static void testToml() {
        Map<String, Object> m = Toml.parse(
                "# comment\n"
                + "spec_version = \"0.1.0\" # trailing\n"
                + "name = \"A \\\"quoted\\\" name\"\n"
                + "win = 'C:\\Games\\Firefight'\n"
                + "negative = -12\n"
                + "ratio = 1.5\n"
                + "flag = true\n"
                + "hex = 0xDEAD_beef\n"
                + "oct = 0o755\n"
                + "bin = 0b1010\n"
                + "big = 1_000_000\n"
                + "special = inf\n"
                + "nan_v = nan\n"
                + "date = 1979-05-27T07:32:00Z\n"
                + "local = 1979-05-27\n"
                + "\"quoted key\" = 1\n"
                + "dotted.deep = \"dv\"\n"
                + "authors = [\n  \"One\",\n  \"Two\", # inline comment\n]\n"
                + "inline = { a = 1, b = \"x\" }\n"
                + "ml = \"\"\"\nline1\nline2\"\"\"\n"
                + "ml2 = '''\nraw \\n text'''\n"
                + "ml3 = \"\"\"join \\\n   me\"\"\"\n"
                + "\n[info]\nkey = \"v\"\n"
                + "\n[[docs]]\nfile = \"DOCS/A.md\"\nlang = \"en\"\n"
                + "\n[[docs]]\nfile = \"DOCS/B.md\"\ntags = [\"x\"]\n");
        eq("toml parses", true, m != null);
        if (m == null) {
            return;
        }
        eq("toml string", "0.1.0", m.get("spec_version"));
        eq("toml basic string escapes", "A \"quoted\" name", m.get("name"));
        eq("toml literal string", "C:\\Games\\Firefight", m.get("win"));
        eq("toml negative int", Long.valueOf(-12), m.get("negative"));
        eq("toml float", Double.valueOf(1.5), m.get("ratio"));
        eq("toml bool", Boolean.TRUE, m.get("flag"));
        eq("toml hex int", Long.valueOf(0xDEADBEEFL), m.get("hex"));
        eq("toml octal int", Long.valueOf(493), m.get("oct"));
        eq("toml binary int", Long.valueOf(10), m.get("bin"));
        eq("toml underscores", Long.valueOf(1000000), m.get("big"));
        eq("toml inf", Double.valueOf(Double.POSITIVE_INFINITY), m.get("special"));
        eq("toml nan", true, m.get("nan_v") instanceof Double && Double.isNaN(((Double) m.get("nan_v")).doubleValue()));
        eq("toml offset date-time", true, m.get("date") instanceof Toml.Date);
        eq("toml local date", true, m.get("local") instanceof Toml.Date);
        eq("toml quoted key", Long.valueOf(1), m.get("quoted key"));
        eq("toml dotted key", "dv", ((Map<String, Object>) m.get("dotted")).get("deep"));
        eq("toml multiline array", Arrays.asList("One", "Two"), m.get("authors"));
        eq("toml inline table", Long.valueOf(1), ((Map<String, Object>) m.get("inline")).get("a"));
        eq("toml table", "v", ((Map<String, Object>) m.get("info")).get("key"));
        eq("toml multiline basic string", "line1\nline2", m.get("ml"));
        eq("toml multiline literal string", "raw \\n text", m.get("ml2"));
        eq("toml line-ending backslash", "join me", m.get("ml3"));
        List<Object> docs = (List<Object>) m.get("docs");
        eq("toml array of tables size", Integer.valueOf(2), docs == null ? null : Integer.valueOf(docs.size()));
        eq("toml array of tables first", "DOCS/A.md",
                docs == null ? null : ((Map<String, Object>) docs.get(0)).get("file"));
        eq("toml unterminated string rejected", null, Toml.parse("name = \"abc\n"));
        eq("toml bad value rejected", null, Toml.parse("a = @\n"));
        eq("toml missing value rejected", null, Toml.parse("a =\n"));
        eq("toml trailing text rejected", null, Toml.parse("a = 1 b\n"));
        eq("toml duplicate key rejected", null, Toml.parse("a = 1\na = 2\n"));
        eq("toml key collides with table rejected", null, Toml.parse("[a]\nb = 1\n[a.b]\nc = 2\n"));
        eq("toml inline table trailing comma rejected", null, Toml.parse("t = { a = 1, }\n"));
        eq("toml array missing comma rejected", null, Toml.parse("a = [1 2]\n"));
        eq("toml bad date rejected", null, Toml.parse("d = 1979-13-40\n"));
        eq("toml feb 30 rejected", null, Toml.parse("d = 2024-02-30\n"));
        eq("toml leap day accepted", true, Toml.parse("d = 2024-02-29\n") != null);
        eq("toml bad time rejected", null, Toml.parse("t = 25:00:00\n"));
        eq("toml bad offset date-time rejected", null, Toml.parse("d = 1979-05-27T07:32:00+25:00\n"));
        eq("toml space date-time accepted", true, Toml.parse("d = 1979-05-27 07:32:00Z\n") != null);
    }

    // ---------------------------------------------------------------- inspect: a valid package

    private static void testInspectSpecOk() {
        ModPack.Package p = ModPack.inspect(specZip());
        eq("spec package recognised", true, p.spec);
        eq("spec package has no error", "", p.error);
        eq("spec package payload root", "Mod/", p.payloadRoot);
        eq("spec package mod.txt entry", "Mod/mod.txt", p.modTxt);
        eq("spec package meta name", "Mod_Information.toml", p.metaName);
        eq("spec package id accepted", true, p.idAccepted);
        eq("spec package id", "sample.pack", p.id);
        eq("spec package name", "Sample Pack", p.name);
        eq("spec package version_name", "1.0.0", p.versionName);
        eq("spec package version_code", 100, p.versionCode);
        eq("spec package spec_version", "0.1.0", p.specVersion);
        eq("spec package game target", "13.2.0", p.gvTarget);
        eq("spec package game min", "13.0.0", p.gvMin);
        eq("spec package game max", "14.0.0", p.gvMax);
        eq("spec package game dev", "13.2.5", p.gvDev);
        eq("spec package authors", "[Awa, Second]", p.authors.toString());
        eq("spec package license", "MIT", p.license);
        eq("spec package description", "A sample package", p.description);
        eq("spec package link count", 1, p.links.size());
        eq("spec package link title", "Home", p.links.get(0).title);
        eq("spec package link url", "https://example.com/p", p.links.get(0).url);
        eq("spec package docs resolved", 2, p.docs.size());
        eq("spec package doc 0 file", "DOCS/About.md", p.docs.get(0).file);
        eq("spec package doc 0 lang", "zh-rCN", p.docs.get(0).lang);
        eq("spec package doc 0 title", "关于", p.docs.get(0).title);
        eq("spec package doc 1 file", "DOCS/Guide_ctx.md", p.docs.get(1).file);
        eq("spec package doc 1 title default", "Guide_ctx", p.docs.get(1).title);
        eq("spec package doc 1 lang empty", "", p.docs.get(1).lang);
        eq("spec package warnings", "[]", p.warnings.toString());
        eq("keeps metadata", true, p.keep.contains("Mod_Information.toml"));
        eq("keeps README.md", true, p.keep.contains("README.md"));
        eq("keeps LICENSE", true, p.keep.contains("LICENSE"));
        eq("keeps DOCS files", true, p.keep.contains("DOCS/About.md") && p.keep.contains("DOCS/Extra_en.md"));
        eq("does not keep payload", false, p.keep.contains("Mod/mod.txt"));
        eq("does not keep extra top-level", false, p.keep.contains("notes.txt"));
        eq("junk entry flagged", true, findEntry(p, "__MACOSX/._x").junk);
        eq("payload entry not junk", false, findEntry(p, "Mod/Data/a.txt").junk);
        eq("deflate method accepted", "", ModPack.inspect(zip(
                "Mod_Information.toml", MIN_META, "Mod/mod.txt", "x")).error);
    }

    private static ModPack.Entry findEntry(ModPack.Package p, String name) {
        for (int i = 0; i < p.entries.size(); i++) {
            if (p.entries.get(i).name.equals(name)) {
                return p.entries.get(i);
            }
        }
        return new ModPack.Entry();
    }

    // ---------------------------------------------------------------- section 4: archive rules

    private static void testArchiveRules() {
        eq("random bytes are badzip", "badzip", ModPack.inspect(new byte[] {1, 2, 3, 4}).error);
        eq("empty bytes are badzip", "badzip", ModPack.inspect(new byte[0]).error);
        byte[] ok = zip("Mod/mod.txt", "x");
        eq("truncated zip is badzip", "badzip", ModPack.inspect(Arrays.copyOf(ok, ok.length / 2)).error);
        eq("trailing garbage after eocd is badzip", "badzip",
                ModPack.inspect(concat(ok, "junk".getBytes())).error);

        // methods and encryption
        byte[] bz = new ZipBuilder().add("Mod/mod.txt", "x", 12, 0, 20, 0).build();
        eq("bzip2 method rejected", "badmethod", ModPack.inspect(bz).error);
        byte[] enc = new ZipBuilder().add("Mod/mod.txt", "x", 0, 1, 20, 0).build();
        eq("encrypted entry rejected", "badmethod", ModPack.inspect(enc).error);
        byte[] strong = new ZipBuilder().add("Mod/mod.txt", "x", 0, 0x40, 20, 0).build();
        eq("strong encryption flag rejected", "badmethod", ModPack.inspect(strong).error);
        eq("badmethod detail names entry", "Mod/mod.txt", ModPack.inspect(enc).detail);
        byte[] stored = new ZipBuilder().add("Mod/mod.txt", "x", 0, 0, 20, 0).build();
        eq("stored method accepted", "", ModPack.inspect(stored).error);

        // symlink and unix types
        byte[] sym = new ZipBuilder().add("Mod/link.txt", "/etc/passwd", 0, 0, 3, 0xA1FF << 16).build();
        ModPack.Package ps = ModPack.inspect(sym);
        eq("unix symlink rejected", "symlink", ps.error);
        eq("symlink detail", "Mod/link.txt", ps.detail);
        eq("unix host 19 symlink rejected", "symlink",
                ModPack.inspect(new ZipBuilder().add("Mod/mod.txt", "x", 0, 0, 3, 0xA1FF << 16).build()).error);
        byte[] unixDir = new ZipBuilder().add("Mod/", "", 0, 0, 3, ((0x41ED << 16) | 0x10)).build();
        ModPack.Package pu = ModPack.inspect(unixDir);
        eq("unix directory entry is a dir", true, pu.entries.get(0).dir);
        eq("unix dir alone still has no mod.txt", "nomodtxt", pu.error);
        byte[] pipe = new ZipBuilder().add("Mod/pipe", "", 0, 0, 3, 0x11A4 << 16).build();
        eq("unix named pipe rejected", "badname", ModPack.inspect(pipe).error);
        byte[] winDirAttr = new ZipBuilder().add("Mod/Data", "", 0, 0, 0, 0x10).build();
        eq("dos directory attribute honoured", true, ModPack.inspect(winDirAttr).entries.get(0).dir);

        // names
        eq("absolute entry name rejected", "badname",
                ModPack.inspect(zip("/abs/evil.txt", "x", "Mod/mod.txt", "x")).error);
        eq("parent entry name rejected", "badname",
                ModPack.inspect(zip("../evil.txt", "x", "Mod/mod.txt", "x")).error);
        eq("empty segment rejected", "badname",
                ModPack.inspect(zip("Mod//a.txt", "x", "Mod/mod.txt", "x")).error);
        eq("drive letter entry rejected", "badname",
                ModPack.inspect(zip("C:/Windows/x.dll", "x", "Mod/mod.txt", "x")).error);
        char[] big = new char[256];
        Arrays.fill(big, 'b');
        eq("segment over 255 bytes rejected", "badname",
                ModPack.inspect(zip(new String(big) + "/a.txt", "x", "Mod/mod.txt", "x")).error);
        eq("badname detail names entry", "/abs/evil.txt",
                ModPack.inspect(zip("/abs/evil.txt", "x", "Mod/mod.txt", "x")).detail);
        eq("backslash entry name accepted", "",
                ModPack.inspect(zip("Mod\\Data\\a.txt", "x", "Mod\\mod.txt", "x")).error);

        // duplicates after normalization
        eq("duplicate path rejected", "duppath",
                ModPack.inspect(zip("Mod/mod.txt", "x", "Mod/mod.txt", "y")).error);
        eq("duplicate after backslash normalisation", "duppath",
                ModPack.inspect(zip("Mod/mod.txt", "x", "Mod\\mod.txt", "y")).error);
        eq("file and directory with same path rejected", "duppath",
                ModPack.inspect(new ZipBuilder()
                        .add("Mod/mod.txt", "x", 0, 0, 20, 0)
                        .add("Mod/mod.txt/", "", 0, 0, 20, 0x10)
                        .build()).error);
        eq("duppath detail names entry", "Mod/mod.txt",
                ModPack.inspect(zip("Mod/mod.txt", "x", "Mod\\mod.txt", "y")).detail);
        eq("directory entry plus its files allowed", "",
                ModPack.inspect(zip("Mod/", "", "Mod/mod.txt", "x")).error);

        // empty archive
        eq("empty archive has no mod.txt", "nomodtxt", ModPack.inspect(new ZipBuilder().build()).error);
    }

    // ---------------------------------------------------------------- section 5: payload root

    private static void testPayloadRoots() {
        ModPack.Package p = ModPack.inspect(zip("Mod/mod.txt", "x", "Mod/Data/a.txt", "a"));
        eq("top Mod/ root", "Mod/", p.payloadRoot);
        eq("top Mod/ legacy warn", "[meta_missing]", p.warnings.toString());
        eq("top Mod/ legacy spec version default", "0.2.0", p.specVersion);
        eq("top Mod/ legacy spec flag", false, p.spec);

        byte[] someZip = zip("SomePack/mod.txt", "x", "SomePack/Data/a.txt", "a");
        p = ModPack.inspect(someZip);
        eq("single folder root is a one-member bundle", "bundle", p.error);
        ModPack.Classification someCl = ModPack.classify(someZip);
        eq("single folder kind", ModPack.KIND_BUNDLE, someCl.kind);
        eq("single folder member count", 1, someCl.members.size());
        eq("single folder member dir", "SomePack", someCl.members.get(0).dir);
        eq("single folder member legacy", true, someCl.members.get(0).legacy);
        eq("single folder member payload root", "SomePack/", someCl.members.get(0).payloadRoot);
        p = ModPack.inspect(zip("a/b/c/mod.txt", "x"));
        eq("deep single folder root", "a/b/c/", p.payloadRoot);
        p = ModPack.inspect(zip("mod.txt", "x", "Data/a.txt", "a"));
        eq("root mod.txt is root payload", "", p.payloadRoot);
        eq("root mod.txt entry", "mod.txt", p.modTxt);
        eq("root payload warning", "[meta_missing]", p.warnings.toString());

        p = ModPack.inspect(zip("Mod/Data/a.txt", "a"));
        eq("top Mod/ without mod.txt", "nomodtxt", p.error);
        eq("nomodtxt detail", "Mod/mod.txt", p.detail);
        p = ModPack.inspect(zip("Readme.txt", "x", "Data/a.txt", "a"));
        eq("no mod.txt anywhere", "nomodtxt", p.error);

        p = ModPack.inspect(zip("A/mod.txt", "x", "B/mod.txt", "y"));
        eq("two folders with mod.txt is a bundle", "bundle", p.error);
        p = ModPack.inspect(zip("mod.txt", "x", "Sub/mod.txt", "y"));
        eq("root mod.txt wins over a sub folder mod.txt", "", p.error);
        eq("root mod.txt payload stays at the root", "", p.payloadRoot);
        p = ModPack.inspect(zip("A/mod.txt", "x", "B/deep/mod.txt", "y"));
        eq("two nested folders is a bundle", "bundle", p.error);

        p = ModPack.inspect(zip("Mod/mod.txt", "x", "Mod/Mod/Other.txt", "y"));
        eq("Mod/Mod/ inside payload rejected", "nestedmod", p.error);
        ModPack.Classification nestedCl = ModPack.classify(zip("Pack/mod.txt", "x", "Pack/Mod/mod.txt", "y"));
        eq("member with Mod/ beside a folder-root mod.txt is a conflict", ModPack.KIND_BUNDLE, nestedCl.kind);
        eq("member conflict error", "conflict", nestedCl.members.get(0).error);
        eq("member conflict detail", "Pack/mod.txt", nestedCl.members.get(0).detail);
        p = ModPack.inspect(zip("mod.txt", "x", "MOD/extra.txt", "y"));
        eq("top-level Mod/ wins over a root mod.txt: mod.txt must sit in Mod/", "nomodtxt", p.error);
        p = ModPack.inspect(zip("MOD/mod.txt", "x", "mod.txt", "y"));
        eq("stray root mod.txt beside a Mod/ payload is a conflict", "conflict", p.error);
        eq("root conflict detail names the stray mod.txt", "mod.txt", p.detail);
        p = ModPack.inspect(zip("Mod/mod.txt", "x", "Mod/Docs/readme.txt", "y", "Mod/Mods/a.txt", "z"));
        eq("Mods/ is not Mod/", "", p.error);

        // system junk ignored when locating the payload
        byte[] junkZip = zip("__MACOSX/Pack/._mod.txt", "x", "__MACOSX/Pack/mod.txt", "x",
                ".DS_Store", "x", "Thumbs.db", "x", "desktop.ini", "x", "Pack/._mod.txt", "x",
                "Pack/mod.txt", "x", "Pack/Data/a.txt", "a");
        p = ModPack.inspect(junkZip);
        ModPack.Classification junkCl = ModPack.classify(junkZip);
        eq("junk does not add members", 1, junkCl.members.size());
        eq("junk member dir", "Pack", junkCl.members.get(0).dir);
        eq("junk does not shadow the payload root", "Pack/", junkCl.members.get(0).payloadRoot);
        eq("junk entry flagged", true, findEntry(p, "__MACOSX/Pack/mod.txt").junk);
        eq("._ file flagged through base name", true, findEntry(p, "Pack/._mod.txt").junk);
        eq("plain payload file not junk", false, findEntry(p, "Pack/mod.txt").junk);
        p = ModPack.inspect(zip("__MACOSX/Mod/mod.txt", "x"));
        eq("mod.txt only inside junk is no payload", "nomodtxt", p.error);

        // extra top-level entries are ignored
        byte[] extraZip = zip("Pack/mod.txt", "x", "Other/readme.txt", "y", "loose.txt", "z");
        ModPack.Classification extraCl = ModPack.classify(extraZip);
        eq("non-payload top folders are not members", 1, extraCl.members.size());
        eq("payload chosen among extras", "Pack/", extraCl.members.get(0).payloadRoot);
        eq("top-level loose files ignored", "", extraCl.members.get(0).error);

        // case of the Mod folder and mod.txt
        p = ModPack.inspect(zip("MOD/MOD.TXT", "x", "MOD/Data/a.txt", "a"));
        eq("MOD/ matched case-insensitively", "", p.error);
        eq("MOD/ root keeps real spelling", "MOD/", p.payloadRoot);
        eq("mod.txt matched case-insensitively", "MOD/MOD.TXT", p.modTxt);
        p = ModPack.inspect(zip("Mod/mod.txt", "x", "MOD/other.txt", "y"));
        eq("exact Mod spelling preferred over variant", "Mod/", p.payloadRoot);
        ModPack.Classification spellCl = ModPack.classify(zip("Pack/mod.txt", "x", "Pack/MOD.TXT", "y"));
        eq("exact mod.txt spelling preferred in the same folder", "Pack/mod.txt", spellCl.members.get(0).modTxt);

        // metadata spelling and case
        p = ModPack.inspect(zip("mod_information.toml", MIN_META, "Mod/mod.txt", "x"));
        eq("metadata matched case-insensitively", "mod_information.toml", p.metaName);
        eq("ci metadata is a spec package", true, p.spec);
        p = ModPack.inspect(zip("ModInformation.toml", MIN_META, "Mod/mod.txt", "x"));
        eq("alternative metadata name accepted", "ModInformation.toml", p.metaName);
        p = ModPack.inspect(zip("modinformation.toml", MIN_META, "Mod/mod.txt", "x"));
        eq("alternative metadata name ci", true, p.spec);
        p = ModPack.inspect(zip("Mod_Information.toml", MIN_META, "MOD_INFORMATION.TOML", "spec_version = \"9.9.9\"\n",
                "Mod/mod.txt", "x"));
        eq("exact metadata spelling preferred", "Mod_Information.toml", p.metaName);
        eq("preferred metadata is the one parsed", "0.1.0", p.specVersion);
        p = ModPack.inspect(zip("Sub/Mod_Information.toml", MIN_META, "Mod/mod.txt", "x"));
        eq("metadata inside a folder is not metadata", false, p.spec);
        eq("metadata inside a folder left alone", "[meta_missing]", p.warnings.toString());
        p = ModPack.inspect(zip("DOCS/Mod_Information.toml", MIN_META, "Mod/mod.txt", "x"));
        eq("DOCS metadata is not the package metadata", false, p.spec);
    }

    // ---------------------------------------------------------------- section 6: metadata file

    private static void testMetaRules() {
        ModPack.Package p = ModPack.inspect(zip("Mod_Information.toml", "\uFEFF" + MIN_META, "Mod/mod.txt", "x"));
        eq("utf-8 bom rejected", "badmeta", p.error);
        eq("bom detail", "bom", p.detail);
        byte[] badUtf = new ZipBuilder()
                .add("Mod_Information.toml", new byte[] {(byte) 0xFF, (byte) 0xFE, 'a', 0}, 0, 0, 20, 0)
                .add("Mod/mod.txt", "x", 0, 0, 20, 0).build();
        ModPack.Package pu = ModPack.inspect(badUtf);
        eq("invalid utf-8 metadata rejected", "badmeta", pu.error);
        eq("invalid utf-8 detail", "utf8", pu.detail);
        eq("broken toml rejected", "badmeta",
                ModPack.inspect(zip("Mod_Information.toml", "name = \n", "Mod/mod.txt", "x")).error);
        eq("broken toml detail", "toml",
                ModPack.inspect(zip("Mod_Information.toml", "name = \n", "Mod/mod.txt", "x")).detail);
        eq("duplicate key in metadata rejected", "badmeta",
                ModPack.inspect(zip("Mod_Information.toml", MIN_META.replace("name = \"Mini\"", "name = \"Mini\"\nname = \"Again\""),
                        "Mod/mod.txt", "x")).error);
        ModPack.Package pe = ModPack.inspect(zip("Mod_Information.toml", "", "Mod/mod.txt", "x"));
        eq("empty metadata file has no name", "badfield", pe.error);
        eq("empty metadata file warns spec_missing", "[spec_missing]", pe.warnings.toString());

        // spec_version
        String noSpec = MIN_META.replace("spec_version = \"0.1.0\"\n", "");
        p = ModPack.inspect(zip("Mod_Information.toml", noSpec, "Mod/mod.txt", "x"));
        eq("missing spec_version warns", "[spec_missing]", p.warnings.toString());
        eq("missing spec_version defaults", "0.1.0", p.specVersion);
        eq("missing spec_version still ok", "", p.error);
        p = ModPack.inspect(zip("Mod_Information.toml", MIN_META.replace("0.1.0", "0.2.0"), "Mod/mod.txt", "x"));
        eq("current spec_version 0.2.0 does not warn", "[]", p.warnings.toString());
        eq("current spec_version kept", "0.2.0", p.specVersion);
        p = ModPack.inspect(zip("Mod_Information.toml", MIN_META.replace("0.1.0", "0.2.1"), "Mod/mod.txt", "x"));
        eq("newer spec_version warns", "[spec_newer]", p.warnings.toString());
        eq("newer spec_version kept", "0.2.1", p.specVersion);
        eq("newer spec_version still ok", "", p.error);
        eq("spec_version 0.10.0 is newer than 0.1.0", "[spec_newer]",
                ModPack.inspect(zip("Mod_Information.toml", MIN_META.replace("0.1.0", "0.10.0"), "Mod/mod.txt", "x"))
                        .warnings.toString());
        p = ModPack.inspect(zip("Mod_Information.toml", MIN_META.replace("0.1.0", "1.0"), "Mod/mod.txt", "x"));
        eq("spec_version not X.Y.Z rejected", "badver", p.error);
        eq("spec_version detail", "spec_version", p.detail);
        eq("spec_version with leading zero rejected", "badver",
                ModPack.inspect(zip("Mod_Information.toml", MIN_META.replace("0.1.0", "0.01.0"), "Mod/mod.txt", "x")).error);
        eq("spec_version as integer rejected", "badver",
                ModPack.inspect(zip("Mod_Information.toml", MIN_META.replace("spec_version = \"0.1.0\"", "spec_version = 1"),
                        "Mod/mod.txt", "x")).error);
        eq("spec_version older accepted", "",
                ModPack.inspect(zip("Mod_Information.toml", MIN_META.replace("0.1.0", "0.0.9"), "Mod/mod.txt", "x")).error);
    }

    // ---------------------------------------------------------------- section 10: fields

    private static void testFieldRules() {
        eq("name missing", "badfield", err(MIN_META.replace("name = \"Mini\"\n", ""), "name"));
        eq("name empty", "badfield", err(MIN_META.replace("name = \"Mini\"", "name = \"\""), "name"));
        char[] n64 = new char[64];
        Arrays.fill(n64, '\u4e2d');
        eq("64 character name accepted", "", err(MIN_META.replace("name = \"Mini\"", "name = \"" + new String(n64) + "\""), ""));
        char[] n65 = new char[65];
        Arrays.fill(n65, 'n');
        eq("65 character name rejected", "badfield", err(MIN_META.replace("name = \"Mini\"", "name = \"" + new String(n65) + "\""), "name"));
        eq("name wrong type", "badfield", err(MIN_META.replace("name = \"Mini\"", "name = 5"), "name"));

        eq("version_name missing", "badfield", err(MIN_META.replace("version_name = \"1.0.0\"\n", ""), "version_name"));
        eq("version_name bad format", "badver", err(MIN_META.replace("version_name = \"1.0.0\"", "version_name = \"1.0\""), "version_name"));
        eq("version_name leading zero", "badver", err(MIN_META.replace("version_name = \"1.0.0\"", "version_name = \"1.01.0\""), "version_name"));
        eq("version_name with suffix rejected", "badver", err(MIN_META.replace("version_name = \"1.0.0\"", "version_name = \"1.0.0-beta\""), "version_name"));
        eq("version_name wrong type", "badfield", err(MIN_META.replace("version_name = \"1.0.0\"", "version_name = 1"), "version_name"));
        eq("version_code missing", "badfield", err(MIN_META.replace("version_code = 1\n", ""), "version_code"));
        eq("version_code negative", "badfield", err(MIN_META.replace("version_code = 1", "version_code = -1"), "version_code"));
        eq("version_code zero accepted", "", err(MIN_META.replace("version_code = 1", "version_code = 0"), ""));
        eq("version_code float rejected", "badfield", err(MIN_META.replace("version_code = 1", "version_code = 1.5"), "version_code"));
        eq("version_code string rejected", "badfield", err(MIN_META.replace("version_code = 1", "version_code = \"1\""), "version_code"));

        eq("authors missing", "badfield", err(MIN_META.replace("authors = [\"A\"]\n", ""), "authors"));
        eq("authors empty", "badfield", err(MIN_META.replace("authors = [\"A\"]", "authors = []"), "authors"));
        eq("authors not a list", "badfield", err(MIN_META.replace("authors = [\"A\"]", "authors = \"A\""), "authors"));
        eq("authors empty string element", "badfield", err(MIN_META.replace("authors = [\"A\"]", "authors = [\"A\", \"\"]"), "authors"));
        eq("authors non-string element", "badfield", err(MIN_META.replace("authors = [\"A\"]", "authors = [\"A\", 1]"), "authors"));

        eq("id wrong type", "badfield", err(MIN_META.replace("authors = [\"A\"]", "authors = [\"A\"]\nid = 12"), "id"));
        eq("id uppercase starts invalid", "", err(MIN_META.replace("authors = [\"A\"]", "authors = [\"A\"]\nid = \"Sample\""), ""));
        ModPack.Package p = ModPack.inspect(zip("Mod_Information.toml",
                MIN_META.replace("authors = [\"A\"]", "authors = [\"A\"]\nid = \"Sample\""), "Mod/mod.txt", "x"));
        eq("invalid id warns", "[id_invalid]", p.warnings.toString());
        eq("invalid id not accepted", false, p.idAccepted);
        eq("invalid id not kept", "", p.id);
        p = ModPack.inspect(zip("Mod_Information.toml",
                MIN_META.replace("authors = [\"A\"]", "authors = [\"A\"]\nid = \"a.b-c_d\""), "Mod/mod.txt", "x"));
        eq("valid id charset accepted", "a.b-c_d", p.id);
        eq("valid id accepted flag", true, p.idAccepted);
        char[] id65 = new char[65];
        Arrays.fill(id65, 'a');
        eq("65 character id invalid", "[id_invalid]", ModPack.inspect(zip("Mod_Information.toml",
                MIN_META.replace("authors = [\"A\"]", "authors = [\"A\"]\nid = \"a" + new String(id65).substring(1) + "\""),
                "Mod/mod.txt", "x")).warnings.toString());
        eq("id starting with dot invalid", "[id_invalid]", ModPack.inspect(zip("Mod_Information.toml",
                MIN_META.replace("authors = [\"A\"]", "authors = [\"A\"]\nid = \".hidden\""), "Mod/mod.txt", "x"))
                .warnings.toString());
        eq("id with slash invalid", "[id_invalid]", ModPack.inspect(zip("Mod_Information.toml",
                MIN_META.replace("authors = [\"A\"]", "authors = [\"A\"]\nid = \"a/b\""), "Mod/mod.txt", "x"))
                .warnings.toString());

        eq("license wrong type", "badfield", err(MIN_META.replace("authors = [\"A\"]", "authors = [\"A\"]\nlicense = 5"), "license"));
        p = ModPack.inspect(zip("Mod_Information.toml", MIN_META.replace("authors = [\"A\"]", "authors = [\"A\"]\nlicense = \"MIT\""),
                "Mod/mod.txt", "x"));
        eq("license without LICENSE file warns", "[nolicense]", p.warnings.toString());
        p = ModPack.inspect(zip("LICENSE", "MIT\n", "Mod_Information.toml",
                MIN_META.replace("authors = [\"A\"]", "authors = [\"A\"]\nlicense = \"MIT\""), "Mod/mod.txt", "x"));
        eq("license with LICENSE file no warning", "[]", p.warnings.toString());
        p = ModPack.inspect(zip("license", "MIT\n", "Mod_Information.toml",
                MIN_META.replace("authors = [\"A\"]", "authors = [\"A\"]\nlicense = \"MIT\""), "Mod/mod.txt", "x"));
        eq("LICENSE matched case-insensitively", "[]", p.warnings.toString());

        eq("description wrong type", "badfield", err(MIN_META.replace("authors = [\"A\"]", "authors = [\"A\"]\ndescription = 5"), "description"));
        char[] d200 = new char[200];
        Arrays.fill(d200, 'd');
        eq("200 character description accepted", "", err(MIN_META.replace("authors = [\"A\"]",
                "authors = [\"A\"]\ndescription = \"" + new String(d200) + "\""), ""));
        eq("201 character description rejected", "badfield", err(MIN_META.replace("authors = [\"A\"]",
                "authors = [\"A\"]\ndescription = \"" + new String(d200) + "d\""), "description"));
        eq("multiline description rejected", "badfield", err(MIN_META.replace("authors = [\"A\"]",
                "authors = [\"A\"]\ndescription = \"\"\"one\ntwo\"\"\""), "description"));
        p = ModPack.inspect(zip("Mod_Information.toml", MIN_META.replace("authors = [\"A\"]",
                "authors = [\"A\"]\nunknown_key = \"ignored\""), "Mod/mod.txt", "x"));
        eq("unknown top-level key is not an error", "", p.error);
        eq("unknown top-level key no warning", "[]", p.warnings.toString());
    }

    private static void testGameVersion() {
        String base = "spec_version = \"0.1.0\"\nname = \"Mini\"\nversion_name = \"1.0.0\"\nversion_code = 1\nauthors = [\"A\"]\n";
        eq("game_version missing", "gamever", err(base, "game_version"));
        eq("target missing", "gamever", err(base + "[game_version]\nmin = \"1.0\"\n", "game_version.target"));
        eq("game_version not a table", "gamever", err(base + "game_version = \"13.2.0\"\n", "game_version"));
        eq("target with leading zero", "gamever", err(base + "[game_version]\ntarget = \"01.2\"\n", "game_version.target"));
        eq("target with trailing dot", "gamever", err(base + "[game_version]\ntarget = \"13.2.\"\n", "game_version.target"));
        eq("target non-string", "gamever", err(base + "[game_version]\ntarget = 13\n", "game_version.target"));
        eq("min with letter", "gamever", err(base + "[game_version]\ntarget = \"13.0\"\nmin = \"13.x\"\n", "game_version.min"));
        eq("min non-string", "gamever", err(base + "[game_version]\ntarget = \"13.0\"\nmin = 13\n", "game_version.min"));
        eq("max bad", "gamever", err(base + "[game_version]\ntarget = \"13.0\"\nmax = \".5\"\n", "game_version.max"));
        eq("dev bad", "gamever", err(base + "[game_version]\ntarget = \"13.0\"\ndev = \"13.0-dev\"\n", "game_version.dev"));
        eq("min greater than max", "gamever", err(base + "[game_version]\ntarget = \"13.0\"\nmin = \"14.0\"\nmax = \"13.9\"\n", "game_version.min>max"));
        eq("min greater than max numerically", "gamever", err(base + "[game_version]\ntarget = \"13.0\"\nmin = \"13.10\"\nmax = \"13.9\"\n", "game_version.min>max"));
        eq("min equal to max accepted", "", err(base + "[game_version]\ntarget = \"13.0\"\nmin = \"13.0.0\"\nmax = \"13.0\"\n", ""));
        eq("min less than max accepted", "", err(base + "[game_version]\ntarget = \"13.0\"\nmin = \"12.9\"\nmax = \"13.0\"\n", ""));
        eq("min alone accepted", "", err(base + "[game_version]\ntarget = \"13.0\"\nmin = \"12\"\n", ""));
        eq("extra game_version key ignored", "", err(base + "[game_version]\ntarget = \"13.0\"\nnote = \"x\"\n", ""));
        ModPack.Package p = ModPack.inspect(zip("Mod_Information.toml", base + "[game_version]\ntarget = \"13.2.0\"\n",
                "Mod/mod.txt", "x"));
        eq("target stored", "13.2.0", p.gvTarget);
        eq("optional game_version absent", "", p.gvMin + p.gvMax + p.gvDev);
    }

    private static void testLinks() {
        String base = MIN_META;
        eq("links not a list", "badfield", err(top("links = \"https://x.example\"\n"), "links"));
        eq("link entry not a table", "linkerr", err(top("links = [\"https://x.example\"]\n"), "links[0]"));
        eq("link missing url", "linkerr", err(base + "[[links]]\ntitle = \"t\"\n", "links[0].url"));
        eq("link url wrong type", "linkerr", err(base + "[[links]]\nurl = 5\n", "links[0].url"));
        eq("link title wrong type", "linkerr", err(base + "[[links]]\nurl = \"https://x.example\"\ntitle = 5\n", "links[0].title"));
        eq("second link error detail", "links[1].url", ModPack.inspect(zip("Mod_Information.toml",
                base + "[[links]]\nurl = \"https://x.example\"\n\n[[links]]\ntitle = \"t\"\n", "Mod/mod.txt", "x")).detail);

        ModPack.Package p = ModPack.inspect(zip("Mod_Information.toml",
                base + "[[links]]\nurl = \"http://plain.example\"\n\n[[links]]\nurl = \"https://ok.example/a\"\ntitle = \"Ok\"\n\n[[links]]\nurl = \"/relative\"\n",
                "Mod/mod.txt", "x"));
        eq("non-https links warn once", "[link_url]", p.warnings.toString());
        eq("only https link kept", 1, p.links.size());
        eq("kept link url", "https://ok.example/a", p.links.get(0).url);
        eq("kept link title", "Ok", p.links.get(0).title);
        eq("no scheme is link_url", "[link_url]", ModPack.inspect(zip("Mod_Information.toml",
                base + "[[links]]\nurl = \"example.com\"\n", "Mod/mod.txt", "x")).warnings.toString());
        eq("scheme-relative is link_url", "[link_url]", ModPack.inspect(zip("Mod_Information.toml",
                base + "[[links]]\nurl = \"//example.com\"\n", "Mod/mod.txt", "x")).warnings.toString());
        eq("ftp scheme is link_url", "[link_url]", ModPack.inspect(zip("Mod_Information.toml",
                base + "[[links]]\nurl = \"ftp://example.com\"\n", "Mod/mod.txt", "x")).warnings.toString());
        eq("https without host is link_url", "[link_url]", ModPack.inspect(zip("Mod_Information.toml",
                base + "[[links]]\nurl = \"https://\"\n", "Mod/mod.txt", "x")).warnings.toString());
        eq("empty link list accepted", "[]", ModPack.inspect(zip("Mod_Information.toml",
                top("links = []\n"), "Mod/mod.txt", "x")).warnings.toString());
    }

    private static void testDocsRules() {
        String base = MIN_META;
        eq("docs not a list", "badfield", err(top("docs = \"DOCS/A.md\"\n"), "docs"));
        eq("docs entry not a table", "badfield", err(top("docs = [\"DOCS/A.md\"]\n"), "docs[0]"));
        eq("docs file missing", "docpath", err(base + "[[docs]]\nlang = \"en\"\n", "docs[0].file"));
        eq("docs file wrong type", "docpath", err(base + "[[docs]]\nfile = 5\n", "docs[0].file"));
        eq("docs file absolute", "docpath", err(base + "[[docs]]\nfile = \"/DOCS/A.md\"\n", "docs[0].file"));
        eq("docs file with backslash", "docpath", err(base + "[[docs]]\nfile = \"DOCS\\\\A.md\"\n", "docs[0].file"));
        eq("docs file with parent", "docpath", err(base + "[[docs]]\nfile = \"DOCS/../A.md\"\n", "docs[0].file"));
        eq("docs file with drive letter", "docpath", err(base + "[[docs]]\nfile = \"C:/A.md\"\n", "docs[0].file"));
        eq("docs lang wrong type", "badfield", err(base + "[[docs]]\nfile = \"DOCS/A.md\"\nlang = 1\n", "docs[0].lang"));
        eq("docs title wrong type", "badfield", err(base + "[[docs]]\nfile = \"DOCS/A.md\"\ntitle = 1\n", "docs[0].title"));

        ModPack.Package p = ModPack.inspect(zip("Mod_Information.toml",
                base + "[[docs]]\nfile = \"DOCS/Missing.md\"\n\n[[docs]]\nfile = \"DOCS/Ok.md\"\ntitle = \"\"\n",
                "DOCS/Ok.md", "# Ok\n", "Mod/mod.txt", "x"));
        eq("missing doc file warns", "[nodoc]", p.warnings.toString());
        eq("missing doc dropped", 1, p.docs.size());
        eq("empty title falls back to stem", "Ok", p.docs.get(0).title);
        eq("doc file stored", "DOCS/Ok.md", p.docs.get(0).file);
        p = ModPack.inspect(zip("Mod_Information.toml",
                base + "[[docs]]\nfile = \"docs/ok.md\"\n",
                "DOCS/OK.md", "# Ok\n", "Mod/mod.txt", "x"));
        eq("doc path with another case names no entry", "[nodoc]", p.warnings.toString());
        eq("doc path with another case dropped", 0, p.docs.size());
        p = ModPack.inspect(zip("Mod_Information.toml",
                base + "[[docs]]\nfile = \"docs/ok.md\"\n",
                "docs/ok.md", "# Ok\n", "Mod/mod.txt", "x"));
        eq("doc path resolved exactly", 1, p.docs.size());
        eq("doc path stored as written", "docs/ok.md", p.docs.get(0).file);
        p = ModPack.inspect(zip("Mod_Information.toml", base + "[[docs]]\nfile = \"DOCS/\"\n", "DOCS/A.md", "a",
                "Mod/mod.txt", "x"));
        eq("directory path in docs is nodoc", "[nodoc]", p.warnings.toString());
        p = ModPack.inspect(zip("Mod_Information.toml", base + "[[docs]]\nfile = \"Mod/mod.txt\"\n", "Mod/mod.txt", "x"));
        eq("doc may point outside DOCS", 1, p.docs.size());
        eq("doc pointing outside DOCS keeps file", "Mod/mod.txt", p.docs.get(0).file);

        eq("docStem plain", "Guide", ModPack.docStem("DOCS/Guide.md"));
        eq("docStem lang split", "Guide", ModPack.docStem("DOCS/Guide_zh-CN.md"));
        eq("docStem lang two letters", "Guide", ModPack.docStem("DOCS/Guide_en.md"));
        eq("docStem keeps inner underscores", "My_Guide", ModPack.docStem("DOCS/My_Guide_fr.md"));
        eq("docStem invalid lang kept", "Guide_english", ModPack.docStem("DOCS/Guide_english.md"));
        eq("docStem last underscore split", "Guide_v2", ModPack.docStem("DOCS/Guide_v2_de.md"));
        eq("docStem underscore upper suffix not lang", "Guide_A", ModPack.docStem("DOCS/Guide_A.md"));
        eq("docLang plain empty", "", ModPack.docLang("DOCS/Guide.md"));
        eq("docLang region", "zh-CN", ModPack.docLang("DOCS/Guide_zh-CN.md"));
        eq("docLang two letters", "en", ModPack.docLang("DOCS/Guide_en.md"));
        eq("docLang invalid empty", "", ModPack.docLang("DOCS/Guide_english.md"));
    }

    private static void testWarnings() {
        // a package collecting several warnings at once
        String meta = "spec_version = \"0.3.0\"\n"
                + "name = \"Warn Pack\"\n"
                + "version_name = \"1.0.0\"\n"
                + "version_code = 2\n"
                + "authors = [\"A\"]\n"
                + "id = \"Bad Id\"\n"
                + "license = \"MIT\"\n"
                + "\n[game_version]\n"
                + "target = \"13.2.0\"\n"
                + "\n[[links]]\n"
                + "url = \"http://plain.example\"\n"
                + "\n[[docs]]\n"
                + "file = \"DOCS/Gone.md\"\n";
        ModPack.Package p = ModPack.inspect(zip("Mod_Information.toml", meta, "Mod/mod.txt", "x"));
        eq("multiple warnings accepted", "", p.error);
        eq("multiple warnings all recorded", "[spec_newer, id_invalid, link_url, nodoc, nolicense]", p.warnings.toString());
    }

    // ---------------------------------------------------------------- installZip: spec packages

    private static void testInstallSpec() throws Exception {
        File root = tmpDir("install");
        String r = ModImporter.installZip(new ByteArrayInputStream(specZip()), root, "sample_pack.ffmod");
        eq("spec install ok", "ok", r);
        eq("spec install warnings empty", "[]", ModImporter.lastWarnings.toString());
        eq("spec install error detail empty", "", ModImporter.lastErrorDetail);
        eq("spec install id list", "[sample.pack]", ModImporter.lastInstalledIds.toString());
        eq("spec install last id", "sample.pack", ModImporter.lastInstalledId);

        File dst = new File(root, "sample.pack");
        eq("payload mod.txt at payload root", true, new File(dst, "mod.txt").isFile());
        eq("payload data file", true, new File(dst, "Data/a.txt").isFile());
        eq("payload has no Mod folder", false, new File(dst, "Mod").exists());
        eq("payload has no metadata file", false, new File(dst, "Mod_Information.toml").exists());
        eq("payload has no README", false, new File(dst, "README.md").exists());
        eq("payload has no DOCS", false, new File(dst, "DOCS").exists());
        eq("payload has no junk", false, new File(dst, "__MACOSX").exists());
        eq("payload has no notes.txt", false, new File(dst, "notes.txt").exists());

        File pack = new File(root, ".ffm-pack/sample.pack");
        eq("pack keeps metadata", true, new File(pack, "Mod_Information.toml").isFile());
        eq("pack keeps README.md", true, new File(pack, "README.md").isFile());
        eq("pack keeps LICENSE", true, new File(pack, "LICENSE").isFile());
        eq("pack keeps docs", true, new File(pack, "DOCS/About.md").isFile());
        eq("pack keeps unindexed doc", true, new File(pack, "DOCS/Extra_en.md").isFile());
        eq("pack has no payload", false, new File(pack, "mod.txt").exists() || new File(pack, "Mod").exists());
        eq("pack has no extra top-level", false, new File(pack, "notes.txt").exists());

        ModImporter.ModEntry e = ModImporter.readMeta(dst);
        eq("meta id", "sample.pack", e.id);
        eq("meta name from mod.txt tag", "Hero Mod", e.name);
        eq("meta archive", "sample_pack.ffmod", e.archive);
        eq("meta id accepted", true, e.idAccepted);
        eq("meta version_name", "1.0.0", e.version);
        eq("meta version_code", 100, e.versionCode);
        eq("meta spec_version", "0.1.0", e.specVersion);
        eq("meta game target", "13.2.0", e.gameVersion);
        eq("meta game min", "13.0.0", e.gameMin);
        eq("meta game max", "14.0.0", e.gameMax);
        eq("meta game dev", "13.2.5", e.gameDev);
        eq("meta authors", "Awa, Second", e.authors);
        eq("meta license", "MIT", e.license);
        eq("meta description", "A sample package", e.description);
        eq("meta type", "modpack", e.type);
        eq("meta warnings empty", "", e.warnings);
        eq("no temp dirs left", 0, countTmp(root));

        // name falls back to metadata name without a mod.txt name tag, and keeps the row readable
        File root2 = tmpDir("install2");
        r = ModImporter.installZip(new ByteArrayInputStream(specZip("Mod/mod.txt", "<version>1</version>")), root2, "x.zip");
        eq("spec install without mod.txt tag ok", "ok", r);
        eq("name falls back to metadata name", "Sample Pack", ModImporter.readMeta(new File(root2, "sample.pack")).name);

        // reinstall replaces payload and package files
        byte[] v2 = zip("Mod_Information.toml", SPEC_META.replace("1.0.0", "2.0.0"),
                "DOCS/About.md", "# About v2\n", "Mod/mod.txt", "x", "Mod/New.txt", "new");
        r = ModImporter.installZip(new ByteArrayInputStream(v2), root, "sample_pack_v2.ffmod");
        eq("reinstall ok", "ok", r);
        File dst2 = new File(root, "sample.pack");
        eq("reinstall replaces payload", false, new File(dst2, "Data/a.txt").exists());
        eq("reinstall new payload file", true, new File(dst2, "New.txt").isFile());
        eq("reinstall replaces pack files", false, new File(root, ".ffm-pack/sample.pack/README.md").exists());
        eq("reinstall doc updated", "# About v2\n", ModPack.readDoc(new File(root, ".ffm-pack/sample.pack"), "DOCS/About.md"));
        eq("reinstall version", "2.0.0", ModImporter.readMeta(dst2).version);
        eq("no stray mods in library", 1, ModImporter.listInstalled(root).size());

        // a single directory in the archive becomes the payload root: files land directly in the slot
        File root3 = tmpDir("install3");
        r = ModImporter.installZip(new ByteArrayInputStream(zip("Mod_Information.toml", MIN_META,
                "SomePack/mod.txt", "x", "SomePack/Data/b.txt", "b", "notes.txt", "ignored")), root3, "mini.ffmod");
        eq("folder-root package ok", "ok", r);
        eq("folder-root key from name + archive", "Mini_mini", ModImporter.lastInstalledId);
        File dst3 = new File(root3, "Mini_mini");
        eq("folder-root payload flattened", true, new File(dst3, "mod.txt").isFile() && new File(dst3, "Data/b.txt").isFile());
        eq("folder-root no leftover folder", false, new File(dst3, "SomePack").exists());
        eq("folder-root no extra top-level", false, new File(dst3, "notes.txt").exists());
        eq("folder-root pack keeps meta", true, new File(root3, ".ffm-pack/Mini_mini/Mod_Information.toml").isFile());
        eq("folder-root meta id accepted false", false, ModImporter.readMeta(dst3).idAccepted);
        eq("folder-root meta archive", "mini.ffmod", ModImporter.readMeta(dst3).archive);

        // archive root mod.txt as payload
        File root4 = tmpDir("install4");
        r = ModImporter.installZip(new ByteArrayInputStream(zip("Mod_Information.toml", MIN_META,
                "mod.txt", "<name>Rootie</name>", "Data/c.txt", "c", "README.md", "# r\n", "DOCS/Manual.md", "# m\n",
                "LICENSE", "MIT\n")), root4, "rootpkg.zip");
        eq("root payload ok", "ok", r);
        File dst4 = new File(root4, "Mini_rootpkg");
        eq("root payload keeps payload files", true, new File(dst4, "Data/c.txt").isFile());
        eq("root payload excludes package files", false, new File(dst4, "Mod_Information.toml").exists()
                || new File(dst4, "README.md").exists() || new File(dst4, "DOCS").exists());
        eq("root payload mod.txt name tag", "Rootie", ModImporter.readMeta(dst4).name);
        eq("root payload pack keeps README", true, new File(root4, ".ffm-pack/Mini_rootpkg/README.md").isFile());
        eq("root payload pack keeps DOCS", true, new File(root4, ".ffm-pack/Mini_rootpkg/DOCS/Manual.md").isFile());
        eq("root payload pack keeps LICENSE", true, new File(root4, ".ffm-pack/Mini_rootpkg/LICENSE").isFile());

        // deflate payload works through ZipInputStream too
        File root5 = tmpDir("install5");
        eq("deflated package ok", "ok", ModImporter.installZip(new ByteArrayInputStream(specZipDeflated()), root5, "s.ffmod"));
        eq("deflated payload content", "a", readFile(new File(root5, "sample.pack/Data/a.txt")));

        // corrupt deflate stream: inspect passes the directory checks, extraction fails with save
        File root6 = tmpDir("install6");
        byte[] bad = new ZipBuilder().add("Mod_Information.toml", MIN_META, 8, 0, 20, 0)
                .add("Mod/mod.txt", "hello", 8, 0, 20, 0).build();
        // flip one byte inside the second entry's data so inflate fails
        byte[] corrupted = corruptLastData(bad);
        String rc = ModImporter.installZip(new ByteArrayInputStream(corrupted), root6, "bad.ffmod");
        eq("corrupt stream fails without traceback", true, rc.startsWith("fail:"));
        eq("corrupt stream leaves library empty", 0, root6.listFiles().length);

        // metadata with BOM: rejected before touching the library
        File root7 = tmpDir("install7");
        r = ModImporter.installZip(new ByteArrayInputStream(zip("Mod_Information.toml", "\uFEFF" + MIN_META,
                "Mod/mod.txt", "x")), root7, "bom.ffmod");
        eq("bom metadata rejected", "fail:badmeta", r);
        eq("bom library untouched", 0, root7.listFiles().length);
    }

    // ---------------------------------------------------------------- installZip: warnings and identity

    private static void testInstallWarnings() throws Exception {
        // invalid id: warning kept, library key is (name, archive file name)
        File root = tmpDir("warn1");
        String meta = MIN_META.replace("authors = [\"A\"]", "authors = [\"A\"]\nid = \"No Id\"\nlicense = \"MIT\"\n");
        String r = ModImporter.installZip(new ByteArrayInputStream(zip("Mod_Information.toml", meta,
                "Mod/mod.txt", "x")), root, "Cool Pack.zip");
        eq("warning package ok", "ok", r);
        eq("warning recorded", "[id_invalid, nolicense]", ModImporter.lastWarnings.toString());
        eq("key from name and archive base", "Mini_Cool Pack", ModImporter.lastInstalledId);
        ModImporter.ModEntry e = ModImporter.readMeta(new File(root, "Mini_Cool Pack"));
        eq("warnings stored in meta", "id_invalid,nolicense", e.warnings);
        eq("id not accepted in meta", false, e.idAccepted);

        // spec_missing
        File root2 = tmpDir("warn2");
        r = ModImporter.installZip(new ByteArrayInputStream(zip("Mod_Information.toml",
                MIN_META.replace("spec_version = \"0.1.0\"\n", ""), "Mod/mod.txt", "x")), root2, "x.zip");
        eq("spec_missing install ok", "ok", r);
        eq("spec_missing recorded", "[spec_missing]", ModImporter.lastWarnings.toString());
        eq("spec_missing default stored", "0.1.0", ModImporter.readMeta(new File(root2, "Mini_x")).specVersion);

        // spec_newer: accepted with warning
        File root3 = tmpDir("warn3");
        r = ModImporter.installZip(new ByteArrayInputStream(zip("Mod_Information.toml",
                MIN_META.replace("0.1.0", "0.5.0"), "Mod/mod.txt", "x")), root3, "y.zip");
        eq("spec_newer install ok", "ok", r);
        eq("spec_newer recorded", "[spec_newer]", ModImporter.lastWarnings.toString());
        eq("spec_newer stored", "0.5.0", ModImporter.readMeta(new File(root3, "Mini_y")).specVersion);

        // link_url: non-https link dropped with warning, rest imported
        File root4 = tmpDir("warn4");
        r = ModImporter.installZip(new ByteArrayInputStream(zip("Mod_Information.toml",
                MIN_META + "[[links]]\nurl = \"http://plain.example\"\n\n[[links]]\nurl = \"https://ok.example\"\ntitle = \"Ok\"\n",
                "Mod/mod.txt", "x")), root4, "z.zip");
        eq("link_url install ok", "ok", r);
        eq("link_url recorded", "[link_url]", ModImporter.lastWarnings.toString());
        List<ModPack.Link> links = ModPack.listLinks(new File(root4, ".ffm-pack/Mini_z"));
        eq("bad link not stored", 1, links.size());
        eq("stored link url", "https://ok.example", links.get(0).url);
        eq("stored link title", "Ok", links.get(0).title);

        // nodoc: missing doc dropped with warning
        File root5 = tmpDir("warn5");
        r = ModImporter.installZip(new ByteArrayInputStream(zip("Mod_Information.toml",
                MIN_META + "[[docs]]\nfile = \"DOCS/Gone.md\"\n", "Mod/mod.txt", "x")), root5, "w.zip");
        eq("nodoc install ok", "ok", r);
        eq("nodoc recorded", "[nodoc]", ModImporter.lastWarnings.toString());
        eq("nodoc nothing stored", 0, ModPack.listDocs(new File(root5, ".ffm-pack/Mini_w")).size());
    }

    // ---------------------------------------------------------------- installZip: legacy packages

    private static void testInstallLegacy() throws Exception {
        File root = tmpDir("legacy");
        String r = ModImporter.installZip(new ByteArrayInputStream(zip(
                "CoolPack/mod.txt", "<mod><name>Cool Mod</name></mod>",
                "CoolPack/Data/a.txt", "a")), root, "CoolPack.zip");
        eq("legacy install ok", "ok", r);
        eq("legacy warns meta_missing", "[meta_missing]", ModImporter.lastWarnings.toString());
        eq("legacy key is archive base", "CoolPack", ModImporter.lastInstalledId);
        File dst = new File(root, "CoolPack");
        eq("legacy payload flattened", true, new File(dst, "mod.txt").isFile() && new File(dst, "Data/a.txt").isFile());
        eq("legacy payload no wrapper folder", false, new File(dst, "CoolPack").exists());
        eq("legacy no pack folder", false, new File(root, ".ffm-pack/CoolPack").exists());
        ModImporter.ModEntry e = ModImporter.readMeta(dst);
        eq("legacy name from mod.txt", "Cool Mod", e.name);
        eq("legacy id accepted false", false, e.idAccepted);
        eq("legacy spec version default", "0.2.0", e.specVersion);
        eq("legacy archive", "CoolPack.zip", e.archive);
        eq("legacy warnings", "meta_missing", e.warnings);
        eq("legacy type", "legacy", e.type);
        eq("legacy version_code absent", -1, e.versionCode);
        eq("legacy game target empty", "", e.gameVersion);
        eq("no temp dirs left after legacy", 0, countTmp(root));

        // legacy without name tag: archive file name is the name
        File root2 = tmpDir("legacy2");
        r = ModImporter.installZip(new ByteArrayInputStream(zip("mod.txt", "plain", "Data/a.txt", "a")), root2, "My Mod (v1).zip");
        eq("legacy root mod.txt ok", "ok", r);
        eq("legacy archive base key", "My Mod (v1)", ModImporter.lastInstalledId);
        ModImporter.ModEntry e2 = ModImporter.readMeta(new File(root2, "My Mod (v1)"));
        eq("legacy name falls back to archive", "My Mod (v1)", e2.name);
        eq("legacy root payload files", true, new File(root2, "My Mod (v1)/Data/a.txt").isFile());

        // legacy with junk entries: junk is not payload
        File root3 = tmpDir("legacy3");
        r = ModImporter.installZip(new ByteArrayInputStream(zip("__MACOSX/._Mod/mod.txt", "junk", "Mod/mod.txt", "x",
                "Mod/.DS_Store", "junk", "Mod/Data/x.txt", "x")), root3, "j.zip");
        eq("legacy with junk ok", "ok", r);
        File dst3 = new File(root3, "j");
        eq("legacy junk skipped", false, new File(dst3, ".DS_Store").exists() || new File(dst3, "__MACOSX").exists());
        eq("legacy real file kept", true, new File(dst3, "Data/x.txt").isFile());

        // legacy with two mod.txt folders is installed as a two-member bundle
        File root4 = tmpDir("legacy4");
        r = ModImporter.installZip(new ByteArrayInputStream(zip("A/mod.txt", "x", "B/mod.txt", "y")), root4, "bundle.zip");
        eq("legacy bundle installs", "ok", r);
        eq("legacy bundle member keys", "[bundle@A, bundle@B]", ModImporter.lastInstalledIds.toString());
        eq("legacy bundle member A payload", true, new File(root4, "bundle@A/mod.txt").isFile());
        eq("legacy bundle member B payload", true, new File(root4, "bundle@B/mod.txt").isFile());

        // archive without mod.txt is rejected (no longer installed as a loose mod)
        File root5 = tmpDir("legacy5");
        r = ModImporter.installZip(new ByteArrayInputStream(zip("mod.json", "{\"name\": \"x\"}", "README.txt", "r")),
                root5, "nozip.zip");
        eq("archive without mod.txt rejected", "fail:nomodtxt", r);
        eq("no-mod.txt leaves library empty", 0, root5.listFiles().length);
    }

    // ---------------------------------------------------------------- installZip: rejected packages

    private static void testInstallFails() throws Exception {
        File root = tmpDir("fails");
        String r = ModImporter.installZip(new ByteArrayInputStream(zip(
                "Mod_Information.toml", SPEC_META,
                "A/mod.txt", "x", "B/mod.txt", "y")), root, "bundle.ffmod");
        eq("root metadata with two payload folders is ambiguous", "fail:nomodtxt", r);
        r = ModImporter.installZip(new ByteArrayInputStream(zip(
                "Mod_Information.toml", MIN_META + "[[links]]\ntitle = \"t\"\n", "Mod/mod.txt", "x")), root, "link.ffmod");
        eq("link error rejected", "fail:linkerr", r);
        eq("link error detail", "links[0].url", ModImporter.lastErrorDetail);
        r = ModImporter.installZip(new ByteArrayInputStream(zip(
                "Mod_Information.toml", MIN_META + "[[links]]\nurl = \"https://x.example\"\n[[links]]\ntitle = \"t\"\n",
                "Mod/mod.txt", "x")), root, "link2.ffmod");
        eq("second link error detail", "links[1].url", ModImporter.lastErrorDetail);
        r = ModImporter.installZip(new ByteArrayInputStream(zip(
                "Mod_Information.toml", MIN_META.replace("name = \"Mini\"", "name = 5"), "Mod/mod.txt", "x")),
                root, "field.ffmod");
        eq("bad field rejected", "fail:badfield", r);
        eq("bad field detail", "name", ModImporter.lastErrorDetail);
        r = ModImporter.installZip(new ByteArrayInputStream(zip(
                "Mod_Information.toml", MIN_META.replace("0.1.0", "0.1"), "Mod/mod.txt", "x")), root, "ver.ffmod");
        eq("bad version rejected", "fail:badver", r);
        eq("bad version detail", "spec_version", ModImporter.lastErrorDetail);
        r = ModImporter.installZip(new ByteArrayInputStream(zip(
                "Mod_Information.toml", MIN_META.replace("target = \"13.2.0\"", "target = \"013.2\""), "Mod/mod.txt", "x")),
                root, "gv.ffmod");
        eq("bad game_version rejected", "fail:gamever", r);
        eq("bad game_version detail", "game_version.target", ModImporter.lastErrorDetail);
        r = ModImporter.installZip(new ByteArrayInputStream(zip(
                "Mod_Information.toml", MIN_META + "[[docs]]\nfile = \"../evil.md\"\n", "Mod/mod.txt", "x")),
                root, "doc.ffmod");
        eq("bad doc path rejected", "fail:docpath", r);
        eq("bad doc path detail", "docs[0].file", ModImporter.lastErrorDetail);
        r = ModImporter.installZip(new ByteArrayInputStream(zip(
                "Mod_Information.toml", MIN_META, "Mod/Mod/x.txt", "x", "Mod/mod.txt", "x")), root, "nm.ffmod");
        eq("nested Mod/Mod rejected", "fail:nestedmod", r);
        eq("nested Mod/Mod detail", "Mod/Mod/", ModImporter.lastErrorDetail);
        r = ModImporter.installZip(new ByteArrayInputStream(zip(
                "/abs/evil.txt", "x", "Mod/mod.txt", "x")), root, "abs.ffmod");
        eq("unsafe path rejected", "fail:badname", r);
        r = ModImporter.installZip(new ByteArrayInputStream(new ZipBuilder()
                .add("Mod_Information.toml", MIN_META, 8, 0, 20, 0)
                .add("Mod/link.txt", "/etc/passwd", 0, 0, 3, 0xA1FF << 16).build()), root, "sym.ffmod");
        eq("symlink rejected", "fail:symlink", r);
        r = ModImporter.installZip(new ByteArrayInputStream(zip("Mod/mod.txt", "x", "Mod/other.txt", "y")), root, "junk.ffmod");
        eq("leftover file is fine", "ok", r);
        File root2 = tmpDir("fails2");
        r = ModImporter.installZip(new ByteArrayInputStream(new byte[] {1, 2, 3, 4}), root2, "junk.zip");
        eq("not a zip rejected", "fail:badzip", r);
        eq("empty error detail for badzip", "", ModImporter.lastErrorDetail);
        eq("library untouched after failures", 0, root2.listFiles().length);
    }

    // ---------------------------------------------------------------- docs and links of a stored package

    private static void testDocs() throws Exception {
        File root = tmpDir("docs");
        ModImporter.installZip(new ByteArrayInputStream(specZip()), root, "sample_pack.ffmod");
        File pack = new File(root, ".ffm-pack/sample.pack");
        List<ModPack.Doc> docs = ModPack.listDocs(pack);
        eq("docs count: indexed plus unindexed page", 3, docs.size());
        eq("indexed doc file", "DOCS/About.md", docs.get(0).file);
        eq("indexed doc title", "关于", docs.get(0).title);
        eq("indexed doc lang", "zh-rCN", docs.get(0).lang);
        eq("indexed doc stem title", "Guide_ctx", docs.get(1).title);
        eq("indexed doc missing default lang", "", docs.get(1).lang);
        eq("unindexed doc file", "DOCS/Extra_en.md", docs.get(2).file);
        eq("unindexed doc title is stem", "Extra", docs.get(2).title);
        eq("unindexed doc lang from suffix", "en", docs.get(2).lang);
        eq("doc text readable", "# About\n", ModPack.readDoc(pack, "DOCS/About.md"));
        eq("doc text readable case-insensitively", "# About\n", ModPack.readDoc(pack, "docs/about.md"));
        eq("doc path cannot escape", "", ModPack.readDoc(pack, "../Mod_Information.toml"));
        eq("doc path with backslash refused", "", ModPack.readDoc(pack, "DOCS\\About.md"));
        eq("missing doc is empty", "", ModPack.readDoc(pack, "DOCS/None.md"));
        eq("no pack dir gives no docs", 0, ModPack.listDocs(new File(root, "nope")).size());
        eq("no pack dir gives no links", 0, ModPack.listLinks(new File(root, "nope")).size());
        eq("links of stored package", 1, ModPack.listLinks(pack).size());
        eq("stored link title", "Home", ModPack.listLinks(pack).get(0).title);

        // DOCS folder spelled in lower case on disk, metadata spelled in lower case too
        File root2 = tmpDir("docs2");
        ModImporter.installZip(new ByteArrayInputStream(zip("mod_information.toml",
                MIN_META + "[[docs]]\nfile = \"DOCS/One.md\"\ntitle = \"One\"\n",
                "docs/One.md", "# one\n", "docs/Two_fr.md", "# deux\n", "docs/notes.txt", "not md\n",
                "Mod/mod.txt", "x")), root2, "d.ffmod");
        File pack2 = new File(root2, ".ffm-pack/Mini_d");
        List<ModPack.Doc> d2 = ModPack.listDocs(pack2);
        eq("lower-case docs dir: 2 pages", 2, d2.size());
        eq("lower-case docs dir: indexed file real spelling", "docs/One.md", d2.get(0).file);
        eq("lower-case docs dir: unindexed page", "docs/Two_fr.md", d2.get(1).file);
        eq("lower-case docs dir: unindexed lang", "fr", d2.get(1).lang);
        eq("lower-case docs dir: unindexed title is stem", "Two", d2.get(1).title);
        eq("lower-case docs read", "# deux\n", ModPack.readDoc(pack2, "DOCS/Two_fr.md"));

        // one-pass detail view: links, indexed docs and unindexed pages come back together
        ModPack.View view = ModPack.view(pack);
        eq("view links count", 1, view.links.size());
        eq("view link url", "https://example.com/p", view.links.get(0).url);
        eq("view link title", "Home", view.links.get(0).title);
        eq("view docs count", 3, view.docs.size());
        eq("view doc 0 file", "DOCS/About.md", view.docs.get(0).file);
        eq("view doc 0 title", "关于", view.docs.get(0).title);
        eq("view doc 2 file", "DOCS/Extra_en.md", view.docs.get(2).file);
        ModPack.View v2 = ModPack.view(pack2);
        eq("view lower-case docs count", 2, v2.docs.size());
        eq("view lower-case docs real spelling", "docs/One.md", v2.docs.get(0).file);
        eq("view of a missing dir is empty", 0, ModPack.view(new File(root, "nope")).docs.size()
                + ModPack.view(new File(root, "nope")).links.size());
        eq("view of null dir is empty", 0, ModPack.view(null).docs.size());
    }

    // ---------------------------------------------------------------- raw zip builder

    private static final class ZipBuilder {
        private final ByteArrayOutputStream out = new ByteArrayOutputStream();
        private final ByteArrayOutputStream cd = new ByteArrayOutputStream();
        private int count = 0;

        ZipBuilder add(String name, String text) {
            return add(name, text.getBytes(UTF8), 0, 0, 20, 0);
        }

        ZipBuilder add(String name, String text, int method, int flags, int host, int extAttrs) {
            return add(name, text.getBytes(UTF8), method, flags, host, extAttrs);
        }

        ZipBuilder add(String name, byte[] data, int method, int flags, int host, int extAttrs) {
            try {
                byte[] payload = method == 8 ? deflate(data) : data;
                CRC32 crc = new CRC32();
                crc.update(data);
                long c = crc.getValue();
                int lho = out.size();
                le32(out, 0x04034b50L);
                le16(out, 20);
                le16(out, flags);
                le16(out, method);
                le16(out, 0);
                le16(out, 0);
                le32(out, c);
                le32(out, payload.length);
                le32(out, data.length);
                byte[] nb = name.getBytes(UTF8);
                le16(out, nb.length);
                le16(out, 0);
                out.write(nb);
                out.write(payload);

                le32(cd, (0x02014b50L));
                le16(cd, (host << 8) | 20);
                le16(cd, 20);
                le16(cd, flags);
                le16(cd, method);
                le16(cd, 0);
                le16(cd, 0);
                le32(cd, c);
                le32(cd, payload.length);
                le32(cd, data.length);
                le16(cd, nb.length);
                le16(cd, 0);
                le16(cd, 0);
                le16(cd, 0);
                le16(cd, 0);
                le32(cd, extAttrs & 0xFFFFFFFFL);
                le32(cd, lho);
                cd.write(nb);
                count++;
            } catch (IOException e) {
                throw new RuntimeException(e);
            }
            return this;
        }

        byte[] build() {
            try {
                int cdOff = out.size();
                byte[] c = cd.toByteArray();
                out.write(c);
                le32(out, 0x06054b50L);
                le16(out, 0);
                le16(out, 0);
                le16(out, count);
                le16(out, count);
                le32(out, c.length);
                le32(out, cdOff);
                le16(out, 0);
                return out.toByteArray();
            } catch (IOException e) {
                throw new RuntimeException(e);
            }
        }
    }

    private static final java.nio.charset.Charset UTF8 = java.nio.charset.Charset.forName("UTF-8");

    private static void le16(ByteArrayOutputStream b, int v) {
        b.write(v & 0xFF);
        b.write((v >> 8) & 0xFF);
    }

    private static void le32(ByteArrayOutputStream b, long v) {
        b.write((int) (v & 0xFF));
        b.write((int) ((v >> 8) & 0xFF));
        b.write((int) ((v >> 16) & 0xFF));
        b.write((int) ((v >> 24) & 0xFF));
    }

    private static byte[] deflate(byte[] data) {
        Deflater d = new Deflater(Deflater.DEFAULT_COMPRESSION, true);
        d.setInput(data);
        d.finish();
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        while (!d.finished()) {
            int n = d.deflate(buf);
            if (n == 0) {
                break;
            }
            bos.write(buf, 0, n);
        }
        d.end();
        return bos.toByteArray();
    }

    private static byte[] concat(byte[] a, byte[] b) {
        byte[] r = new byte[a.length + b.length];
        System.arraycopy(a, 0, r, 0, a.length);
        System.arraycopy(b, 0, r, a.length, b.length);
        return r;
    }

    /** Flips one byte in the last local entry's compressed data to break the deflate stream. */
    private static byte[] corruptLastData(byte[] zip) {
        byte[] z = Arrays.copyOf(zip, zip.length);
        int eocd = z.length - 22;
        int cdOff = (int) le32At(z, eocd + 16);
        int n = (z[cdOff + 28] & 0xFF) | ((z[cdOff + 29] & 0xFF) << 8);
        int lho = (int) le32At(z, cdOff + 42);
        int nl = (z[lho + 26] & 0xFF) | ((z[lho + 27] & 0xFF) << 8);
        int dataAt = lho + 30 + nl;
        z[dataAt + 2] ^= 0x55;
        return z;
    }

    private static long le32At(byte[] b, int p) {
        return ((long) (b[p] & 0xFF)) | ((long) (b[p + 1] & 0xFF) << 8)
                | ((long) (b[p + 2] & 0xFF) << 16) | ((long) (b[p + 3] & 0xFF) << 24);
    }


    // ---------------------------------------------------------------- 0.2.0: spec, bundles, limits

    private static byte[] fakeBigZip(String[] names, long[] declared) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream cd = new ByteArrayOutputStream();
        int[] lhos = new int[names.length];
        try {
            for (int i = 0; i < names.length; i++) {
                byte[] nb = names[i].getBytes(UTF8);
                lhos[i] = out.size();
                le32(out, 0x04034b50L);
                le16(out, 20);
                le16(out, 0);
                le16(out, 0);
                le16(out, 0);
                le16(out, 0);
                le32(out, 0);
                le32(out, 0);
                le32(out, declared[i]);
                le16(out, nb.length);
                le16(out, 0);
                out.write(nb);
            }
            int cdOff = out.size();
            for (int i = 0; i < names.length; i++) {
                byte[] nb = names[i].getBytes(UTF8);
                le32(cd, 0x02014b50L);
                le16(cd, 20);
                le16(cd, 20);
                le16(cd, 0);
                le16(cd, 0);
                le16(cd, 0);
                le16(cd, 0);
                le32(cd, 0);
                le32(cd, 0);
                le32(cd, declared[i]);
                le16(cd, nb.length);
                le16(cd, 0);
                le16(cd, 0);
                le16(cd, 0);
                le16(cd, 0);
                le32(cd, 0);
                le32(cd, lhos[i]);
                cd.write(nb);
            }
            byte[] c = cd.toByteArray();
            out.write(c);
            le32(out, 0x06054b50L);
            le16(out, 0);
            le16(out, 0);
            le16(out, names.length);
            le16(out, names.length);
            le32(out, c.length);
            le32(out, cdOff);
            le16(out, 0);
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
        return out.toByteArray();
    }

    private static String readAll(java.io.InputStream in) throws IOException {
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0) {
                bos.write(buf, 0, n);
            }
            return new String(bos.toByteArray(), "UTF-8");
        } finally {
            in.close();
        }
    }

    private static ModPack.Entry findByName(List<ModPack.Entry> list, String name) {
        for (int i = 0; i < list.size(); i++) {
            if (name.equals(list.get(i).name)) {
                return list.get(i);
            }
        }
        return null;
    }

    private static void testSpec020() throws Exception {
        // spec_version 0.2.0 is the current document version
        ModPack.Package p = ModPack.inspect(zip("Mod_Information.toml", MIN_META.replace("0.1.0", "0.2.0"),
                "Mod/mod.txt", "x"));
        eq("0.2.0 metadata accepted clean", "", p.error);
        eq("0.2.0 metadata no warnings", "[]", p.warnings.toString());

        // requires: tokens accepted, invalid entries skipped with badreq, duplicates dropped
        String reqMeta = top("requires = [\"base.pack\", \"util\", \"Bad Id\", 3, \"\", \"base.pack\"]\n");
        p = ModPack.inspect(zip("Mod_Information.toml", reqMeta, "Mod/mod.txt", "x"));
        eq("requires valid tokens kept", "[base.pack, util]", p.requires.toString());
        eq("invalid requires warn badreq", "[badreq]", p.warnings.toString());
        eq("requires warning still ok", "", p.error);
        p = ModPack.inspect(zip("Mod_Information.toml", top("requires = \"base.pack\"\n"), "Mod/mod.txt", "x"));
        eq("requires not an array is not fatal", "", p.error);
        eq("requires not an array warns badreq", "[badreq]", p.warnings.toString());
        eq("requires not an array ignored", "[]", p.requires.toString());

        // conflict: Mod/ payload plus a stray mod.txt in its folder
        p = ModPack.inspect(zip("Mod/mod.txt", "x", "mod.txt", "y"));
        eq("Mod/ with stray mod.txt rejected as conflict", "conflict", p.error);
        eq("conflict detail", "mod.txt", p.detail);

        // entry count limit 4096
        ZipBuilder zb = new ZipBuilder();
        for (int i = 0; i < 4097; i++) {
            zb.add("f" + i + ".txt", "x", 0, 0, 20, 0);
        }
        byte[] many = zb.build();
        p = ModPack.inspect(many);
        eq("over 4096 entries rejected", "toomany", p.error);

        // single entry declared over 256 MiB
        byte[] big = fakeBigZip(new String[] {"Mod/mod.txt", "Mod/big.bin"}, new long[] {11, 256L * 1024 * 1024 + 1});
        p = ModPack.inspect(big);
        eq("entry over 256 MiB rejected", "toobig", p.error);
        eq("toobig detail names the entry", "Mod/big.bin", p.detail);

        // three entries of 200 MiB each: total over 512 MiB
        byte[] total = fakeBigZip(new String[] {"Mod/a.bin", "Mod/b.bin", "Mod/c.bin"},
                new long[] {200L * 1024 * 1024, 200L * 1024 * 1024, 200L * 1024 * 1024});
        p = ModPack.inspect(total);
        eq("total over 512 MiB rejected", "toobig", p.error);

        // expansion ratio over 100: declared 1 MiB in a few hundred bytes
        byte[] ratio = fakeBigZip(new String[] {"Mod/mod.txt", "Mod/bomb.bin"}, new long[] {11, 1024L * 1024});
        p = ModPack.inspect(ratio);
        eq("expansion ratio over 100 rejected", "toobig", p.error);

        // bundle of 33 members is rejected
        ZipBuilder mb = new ZipBuilder();
        for (int i = 0; i < 33; i++) {
            mb.add(String.format("M%02d/mod.txt", i), "x", 0, 0, 20, 0);
        }
        ModPack.Classification cl = ModPack.classify(mb.build());
        eq("over 32 bundle members rejected", "toomany", cl.error);
        eq("over 32 bundle members kind reject", ModPack.KIND_REJECT, cl.kind);

        // ArchiveSource: bytes and file backends agree
        byte[] sample = specZip();
        File dir = tmpDir("src020");
        File f = new File(dir, "sample.ffmod");
        FileOutputStream fos = new FileOutputStream(f);
        fos.write(sample);
        fos.close();
        ArchiveSource byBytes = ArchiveSource.of(sample);
        ArchiveSource byFile = ArchiveSource.of(f);
        try {
            ArchiveSource.Listing lb = byBytes.listing();
            ArchiveSource.Listing lf = byFile.listing();
            eq("bytes listing ok", true, lb.ok());
            eq("file listing ok", true, lf.ok());
            eq("file listing entry count", lb.entries.size(), lf.entries.size());
            ModPack.Entry eb = findByName(lb.entries, "Mod/Data/a.txt");
            ModPack.Entry ef = findByName(lf.entries, "Mod/Data/a.txt");
            eq("file listing finds payload entry", true, ef != null);
            eq("bytes entry content", "a", readAll(byBytes.open(eb)));
            eq("file entry content", "a", readAll(byFile.open(ef)));
            eq("file and bytes sha256 agree", byBytes.sha256Hex(), byFile.sha256Hex());
            eq("sha256 is 64 hex chars", 64, byFile.sha256Hex().length());
            eq("read cap returns bounded bytes", 1, byFile.read(ef, 64).length);
        } finally {
            byBytes.close();
            byFile.close();
        }

        // bundle install: members sorted by dir, keys, report, bundle docs
        File lib = tmpDir("bundle020");
        byte[] bundleZip = zip(
                "Beta/mod.txt", "<mod><name>Beta Mod</name></mod>",
                "Beta/Data/b.txt", "b",
                "Alpha/Mod_Information.toml", MIN_META.replace("name = \"Mini\"", "name = \"Alpha\""),
                "Alpha/Mod/mod.txt", "<mod><name>Alpha Mod</name></mod>",
                "README.md", "# Bundle\n",
                "LICENSE", "MIT\n");
        ModPack.Classification bcl = ModPack.classify(bundleZip);
        eq("bundle kind", ModPack.KIND_BUNDLE, bcl.kind);
        eq("bundle member count", 2, bcl.members.size());
        eq("bundle members sorted", "Alpha,Beta", bcl.members.get(0).dir + "," + bcl.members.get(1).dir);
        eq("bundle spec member not legacy", false, bcl.members.get(0).legacy);
        eq("bundle legacy member", true, bcl.members.get(1).legacy);
        ArchiveSource bsrc = ArchiveSource.of(bundleZip);
        ModImporter.ImportOutcome out;
        try {
            out = ModImporter.installArchive(bsrc, lib, "AlphaPack.zip");
        } finally {
            bsrc.close();
        }
        eq("bundle outcome kind", "bundle", out.kind);
        eq("bundle outcome ok", true, out.ok);
        eq("bundle ok count", 1, out.okCount);
        eq("bundle warn count (legacy meta_missing)", 1, out.warnCount);
        eq("bundle reject count", 0, out.rejectCount);
        eq("bundle report member count", 2, out.members.size());
        eq("bundle report alpha key", "Alpha_AlphaPack@Alpha", out.members.get(0).key);
        eq("bundle report alpha status", "ok", out.members.get(0).status);
        eq("bundle report beta status", "warn", out.members.get(1).status);
        eq("bundle report beta code", "meta_missing", out.members.get(1).code);
        eq("bundle installed ids", "[Alpha_AlphaPack@Alpha, AlphaPack@Beta]", ModImporter.lastInstalledIds.toString());
        eq("bundle last installed id", "AlphaPack@Beta", ModImporter.lastInstalledId);
        eq("bundle legacy member payload", true, new File(lib, "AlphaPack@Beta/Data/b.txt").isFile());
        eq("bundle spec member payload", true, new File(lib, "Alpha_AlphaPack@Alpha/mod.txt").isFile());
        eq("bundle spec member pack files", true,
                new File(lib, ".ffm-pack/Alpha_AlphaPack@Alpha/Mod_Information.toml").isFile());
        ModImporter.ModEntry be = ModImporter.readMeta(new File(lib, "AlphaPack@Beta"));
        eq("bundle member meta archive", "AlphaPack.zip", be.archive);
        eq("bundle member meta bundle", "AlphaPack.zip", be.bundle);
        eq("bundle member meta member dir", "Beta", be.bundleMember);
        ArchiveSource hashSrc = ArchiveSource.of(bundleZip);
        String hash8 = hashSrc.sha256Hex().substring(0, 8);
        hashSrc.close();
        File bdocs = new File(lib, ".ffm-pack/.bundle/AlphaPack_" + hash8);
        eq("bundle readme stored", true, new File(bdocs, "README.md").isFile());
        eq("bundle readme content", "# Bundle\n", readFile(new File(bdocs, "README.md")));
        eq("bundle license stored", true, new File(bdocs, "LICENSE").isFile());

        // bundle with duplicate ids: later member warns dup_id, both install
        File lib2 = tmpDir("dup020");
        byte[] dupZip = zip(
                "A/Mod_Information.toml", top("id = \"same.id\"\n"), "A/Mod/mod.txt", "x",
                "B/Mod_Information.toml", top("id = \"same.id\"\n"), "B/Mod/mod.txt", "y");
        ArchiveSource dsrc = ArchiveSource.of(dupZip);
        try {
            out = ModImporter.installArchive(dsrc, lib2, "dup.zip");
        } finally {
            dsrc.close();
        }
        eq("dup id bundle ok", true, out.ok);
        eq("dup id ok count", 1, out.okCount);
        eq("dup id warn count", 1, out.warnCount);
        eq("dup id first member clean", "ok", out.members.get(0).status);
        eq("dup id second member warns", "warn", out.members.get(1).status);
        eq("dup id second member code", "dup_id", out.members.get(1).code);
        eq("dup id member keys", "[same.id@A, same.id@B]", ModImporter.lastInstalledIds.toString());
        eq("dup id warning stored in meta", true,
                ModImporter.readMeta(new File(lib2, "same.id@B")).warnings.indexOf("dup_id") >= 0);

        // one rejected member does not block the others
        File lib3 = tmpDir("iso020");
        byte[] mixZip = zip(
                "A/Mod_Information.toml", "name = \n", "A/Mod/mod.txt", "x",
                "B/mod.txt", "<mod><name>B</name></mod>", "B/Data/x.txt", "x");
        ArchiveSource msrc = ArchiveSource.of(mixZip);
        try {
            out = ModImporter.installArchive(msrc, lib3, "RejectOne.zip");
        } finally {
            msrc.close();
        }
        eq("mixed bundle ok", true, out.ok);
        eq("mixed bundle ok count", 0, out.okCount);
        eq("mixed bundle warn count", 1, out.warnCount);
        eq("mixed bundle reject count", 1, out.rejectCount);
        eq("mixed bundle rejected member dir", "A", out.members.get(0).dir);
        eq("mixed bundle rejected member status", "rejected", out.members.get(0).status);
        eq("mixed bundle rejected member code", "badmeta", out.members.get(0).code);
        eq("mixed bundle accepted member key", "RejectOne@B", out.members.get(1).key);
        eq("mixed bundle installed only the good member", "[RejectOne@B]", ModImporter.lastInstalledIds.toString());
        eq("mixed bundle rejected member absent", false, new File(lib3, "RejectOne@A").exists());

        // requires stored in the installed metadata
        File lib4 = tmpDir("req020");
        String r = ModImporter.installZip(new ByteArrayInputStream(zip("Mod_Information.toml", reqMeta,
                "Mod/mod.txt", "x")), lib4, "req.ffmod");
        eq("requires package installs", "ok", r);
        ModImporter.ModEntry re = ModImporter.readMeta(new File(lib4, ModImporter.lastInstalledId));
        eq("requires stored in meta", "[base.pack, util]", re.requires.toString());
    }

    /** Round 2 hardening: TOML depth, junk docs, declared entry size enforcement, metadata cleaning. */
    private static void testReviewRound2() throws Exception {
        StringBuilder deep = new StringBuilder("v = ");
        for (int i = 0; i < 100; i++) {
            deep.append('[');
        }
        deep.append('1');
        for (int i = 0; i < 100; i++) {
            deep.append(']');
        }
        eq("toml rejects deeply nested arrays", null, Toml.parse(deep.toString()));
        StringBuilder deepTables = new StringBuilder("v = ");
        for (int i = 0; i < 100; i++) {
            deepTables.append("{a=");
        }
        deepTables.append('1');
        for (int i = 0; i < 100; i++) {
            deepTables.append('}');
        }
        eq("toml rejects deeply nested inline tables", null, Toml.parse(deepTables.toString()));
        StringBuilder okDeep = new StringBuilder("v = ");
        for (int i = 0; i < 20; i++) {
            okDeep.append('[');
        }
        okDeep.append('1');
        for (int i = 0; i < 20; i++) {
            okDeep.append(']');
        }
        eq("toml keeps moderately nested arrays", Boolean.TRUE,
                Boolean.valueOf(Toml.parse(okDeep.toString()) != null));

        ModPack.Package p = ModPack.inspect(zip("Mod_Information.toml",
                MIN_META + "[[docs]]\nfile = \"DOCS/.DS_Store\"\n",
                "Mod/mod.txt", "x", "DOCS/.DS_Store", "junk"));
        eq("docs referencing a junk entry is a warning", "", p.error);
        eq("docs junk entry warns nodoc", "[nodoc]", p.warnings.toString());
        eq("docs junk entry is not stored", 0, p.docs.size());

        byte[] pkg = zip("Mod_Information.toml", MIN_META,
                "Mod/mod.txt", "x", "Mod/Data/a.txt", "hello");
        byte[] patched = patchCentralUsize(pkg, "Mod/Data/a.txt", 2);
        ArchiveSource src = ArchiveSource.of(patched);
        try {
            ArchiveSource.Listing lst = src.listing();
            eq("patched central directory still lists", true, lst.ok());
            ModPack.Entry e = findByName(lst.entries, "Mod/Data/a.txt");
            eq("patched central declared size", Long.valueOf(2), e == null ? null : Long.valueOf(e.size));
            java.io.InputStream in = e == null ? null : src.open(e);
            boolean threw = false;
            if (in == null) {
                threw = false;
            } else {
                byte[] first = new byte[2];
                int n1 = in.read(first);
                eq("patched entry first read within size", 2, n1);
                try {
                    in.read();
                } catch (IOException ex) {
                    threw = true;
                }
                in.close();
            }
            eq("entry over declared size throws", Boolean.TRUE, Boolean.valueOf(threw));
            eq("read rejects entry over declared size", null, src.read(e, 64));
        } finally {
            src.close();
        }
        File lib = tmpDir("capinstall");
        String r = ModImporter.installZip(new ByteArrayInputStream(patched), lib, "cap.zip");
        eq("install rejects entry over declared size", true, r.startsWith("fail:"));
        eq("rejected oversized entry leaves library empty", 0, lib.listFiles().length);

        File root = tmpDir("cleanmeta");
        String dirty = "spec_version = \"0.1.0\"\n"
                + "name = \"N\u202Eame\"\n"
                + "version_name = \"1.0.0\"\n"
                + "version_code = 1\n"
                + "authors = [\"A\u202EB\"]\n"
                + "license = \"M\u202EIT\"\n"
                + "description = \"D\u202Eesc\"\n"
                + "[game_version]\n"
                + "target = \"13.2.0\"\n";
        r = ModImporter.installZip(new ByteArrayInputStream(zip("Mod_Information.toml", dirty,
                "Mod/mod.txt", "<version>1</version>")), root, "dirty.ffmod");
        eq("dirty metadata installs ok", "ok", r);
        String key = ModImporter.lastInstalledId;
        File metaFile = new File(new File(root, key), ModImporter.META);
        String rawMeta = readFile(metaFile);
        eq("stored metadata has no bidi controls", Boolean.FALSE,
                Boolean.valueOf(rawMeta.indexOf('\u202E') >= 0));
        ModImporter.ModEntry me = ModImporter.readMeta(new File(root, key));
        eq("cleaned meta name", "Name", me.name);
        eq("cleaned meta authors", "AB", me.authors);
        eq("cleaned meta license", "MIT", me.license);
        eq("cleaned meta description", "Desc", me.description);
    }

    /** Returns a copy of a single-entry-size-patched zip: changes the central usize of one entry. */
    private static byte[] patchCentralUsize(byte[] zip, String targetName, int newSize) {
        byte[] z = Arrays.copyOf(zip, zip.length);
        int eocd = z.length - 22;
        while (eocd >= 0 && le32At(z, eocd) != 0x06054b50L) {
            eocd--;
        }
        int count = (z[eocd + 10] & 0xFF) | ((z[eocd + 11] & 0xFF) << 8);
        int p = (int) le32At(z, eocd + 16);
        for (int i = 0; i < count; i++) {
            int nl = (z[p + 28] & 0xFF) | ((z[p + 29] & 0xFF) << 8);
            int el = (z[p + 30] & 0xFF) | ((z[p + 31] & 0xFF) << 8);
            int cl = (z[p + 32] & 0xFF) | ((z[p + 33] & 0xFF) << 8);
            String name = new String(z, p + 46, nl, UTF8);
            if (targetName.equals(name)) {
                z[p + 24] = (byte) (newSize & 0xFF);
                z[p + 25] = (byte) ((newSize >> 8) & 0xFF);
                z[p + 26] = (byte) ((newSize >> 16) & 0xFF);
                z[p + 27] = (byte) ((newSize >> 24) & 0xFF);
                return z;
            }
            p += 46 + nl + el + cl;
        }
        return z;
    }

    // ---------------------------------------------------------------- helpers

    /** Metadata error check: inspect must reject with code and record the expected detail. */
    private static String err(String meta, String wantDetail) {
        ModPack.Package p = ModPack.inspect(zip("Mod_Information.toml", meta, "Mod/mod.txt", "x"));
        if (p.error.length() == 0) {
            return "";
        }
        if (!wantDetail.equals(p.detail)) {
            return p.error + " detail=" + p.detail;
        }
        return p.error;
    }

    private static byte[] specZip() {
        return new ZipBuilder()
                .add("Mod_Information.toml", SPEC_META, 8, 0, 0, 0)
                .add("README.md", "# Sample\n", 8, 0, 0, 0)
                .add("LICENSE", "MIT License\n", 8, 0, 0, 0)
                .add("DOCS/About.md", "# About\n", 8, 0, 0, 0)
                .add("DOCS/Guide_ctx.md", "# Guide\n", 8, 0, 0, 0)
                .add("DOCS/Extra_en.md", "# Extra\n", 8, 0, 0, 0)
                .add("notes.txt", "top-level extra, ignored\n", 8, 0, 0, 0)
                .add("__MACOSX/._x", "junk\n", 8, 0, 0, 0)
                .add("Mod/mod.txt", "<name>Hero Mod</name><version>1</version>", 8, 0, 0, 0)
                .add("Mod/Data/a.txt", "a", 8, 0, 0, 0)
                .build();
    }

    private static byte[] specZipDeflated() {
        return new ZipBuilder()
                .add("Mod_Information.toml", SPEC_META, 8, 0, 0, 0)
                .add("Mod/mod.txt", "x", 8, 0, 0, 0)
                .add("Mod/Data/a.txt", "a", 8, 0, 0, 0)
                .build();
    }

    private static byte[] specZip(String modTxtName, String modTxtBody) {
        return new ZipBuilder()
                .add("Mod_Information.toml", SPEC_META, 0, 0, 0, 0)
                .add("DOCS/About.md", "# About\n", 0, 0, 0, 0)
                .add(modTxtName, modTxtBody, 0, 0, 0, 0)
                .add("Mod/Data/a.txt", "a", 0, 0, 0, 0)
                .build();
    }

    /** Stored entries for short texts: name/value pairs. Empty value for a name ending with '/'. */
    private static byte[] zip(String... pairs) {
        ZipBuilder z = new ZipBuilder();
        for (int i = 0; i + 1 < pairs.length; i += 2) {
            String name = pairs[i];
            String val = pairs[i + 1] == null ? "" : pairs[i + 1];
            if (name.endsWith("/")) {
                z.add(name, "", 0, 0, 20, 0x10);
            } else {
                z.add(name, val, 0, 0, 20, 0);
            }
        }
        return z.build();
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

    private static String readFile(File f) throws IOException {
        FileInputStream in = new FileInputStream(f);
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0) {
                bos.write(buf, 0, n);
            }
            return new String(bos.toByteArray(), "UTF-8");
        } finally {
            in.close();
        }
    }

    private static File tmpDir(String name) {
        File base = new File(System.getProperty("java.io.tmpdir"), "ffm_test_" + name + "_" + System.nanoTime());
        base.mkdirs();
        return base;
    }

    private static void eq(String what, Object want, Object got) {
        if (want == null ? got == null : want.equals(got)) {
            passed++;
        } else {
            failed++;
            System.out.println("  FAIL " + what + ": want " + want + ", got " + got);
        }
    }
}
