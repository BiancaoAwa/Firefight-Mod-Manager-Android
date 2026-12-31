package com.windowsgames.firefight;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Reads a bundle archive (spec 0.2.0, section 9.2): every member folder is validated on its
 * own as a package (a Mod/ folder or a metadata file makes it a package member, a direct
 * mod.txt makes it a legacy member). A rejected member never rejects the others; members are
 * returned in codepoint order of their directory name. Two members with the same accepted
 * package id: the later one gets the warning dup_id and both are installed separately.
 */
public final class BundleReader {

    public static final class MemberResult {
        public ModPack.Member member;
        /** Validated package, or null when the member was rejected. */
        public ModPack.Package pkg;
        public String error = "";
        public String detail = "";
        public List<String> warnings = new ArrayList<String>();
    }

    public static final class Bundle {
        public String archiveError = "";
        public String archiveDetail = "";
        public final List<MemberResult> members = new ArrayList<MemberResult>();
    }

    private BundleReader() {
    }

    public static Bundle read(ArchiveSource src) {
        Bundle b = new Bundle();
        if (src == null) {
            b.archiveError = ModPack.ERR_BADZIP;
            return b;
        }
        ArchiveSource.Listing lst = src.listing();
        if (!lst.ok()) {
            b.archiveError = lst.error;
            b.archiveDetail = lst.detail;
            return b;
        }
        ModPack.Classification cl = ModPack.classify(lst.entries);
        if (ModPack.KIND_REJECT.equals(cl.kind)) {
            b.archiveError = cl.error;
            b.archiveDetail = cl.detail;
            return b;
        }
        if (!ModPack.KIND_BUNDLE.equals(cl.kind)) {
            return b;
        }
        if (cl.members.size() > ArchiveSource.MAX_MEMBERS) {
            b.archiveError = ModPack.ERR_TOOMANY;
            return b;
        }
        Set<String> acceptedIds = new HashSet<String>();
        for (int i = 0; i < cl.members.size(); i++) {
            ModPack.Member m = cl.members.get(i);
            MemberResult r = new MemberResult();
            r.member = m;
            if (m.error != null && m.error.length() > 0) {
                r.error = m.error;
                r.detail = m.detail == null ? "" : m.detail;
                b.members.add(r);
                continue;
            }
            ModPack.Package p = new ModPack.Package();
            p.entries = lst.entries;
            p.entryCount = lst.entries.size();
            ModPack.inspectPackage(src, lst.entries, m.root, m.payloadRoot, m.modTxt, m.legacy, p);
            if (p.error.length() > 0) {
                r.error = p.error;
                r.detail = p.detail;
                b.members.add(r);
                continue;
            }
            if (p.spec && p.idAccepted) {
                if (!acceptedIds.add(p.id) && !p.warnings.contains(ModPack.WARN_DUP_ID)) {
                    p.warnings.add(ModPack.WARN_DUP_ID);
                }
            }
            r.pkg = p;
            r.warnings.addAll(p.warnings);
            b.members.add(r);
        }
        return b;
    }
}
