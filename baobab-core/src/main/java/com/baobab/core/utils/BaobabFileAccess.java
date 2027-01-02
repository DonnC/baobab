package com.baobab.core.utils;

import java.io.IOException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.AclEntry;
import java.nio.file.attribute.AclEntryPermission;
import java.nio.file.attribute.AclEntryType;
import java.nio.file.attribute.AclFileAttributeView;
import java.nio.file.attribute.FileOwnerAttributeView;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.nio.file.attribute.UserPrincipal;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Keeps files with secrets (site keys, first-time passwords, directory settings, backups being restored) readable by the
 * account that runs Baobab only, on every system: POSIX permissions on Linux and macOS ({@code rw-------}, or
 * {@code rwx------} for a folder), and on Windows an access list that lets only that account and SYSTEM in, not
 * inherited from the folder above.
 *
 * <pre>{@code
 * BaobabFileAccess.createOwnerOnly(keyFile);          // new, empty, private file
 * BaobabFileAccess.ownerOnly(stagingFolder);          // an existing file or folder
 * if (BaobabFileAccess.othersCanRead(keyFile)) ...    // refuse a key others could copy
 * }</pre>
 */
public final class BaobabFileAccess {
    /** Windows accounts that may still open a private file: the system itself. Administrators can take ownership anyway. */
    private static final Set<String> SYSTEM_NAMES = Set.of("nt authority\\system", "system");

    private BaobabFileAccess() {
    }

    /** Creates {@code file}, empty, readable by this account only. Fails when it exists. */
    public static void createOwnerOnly(Path file) throws IOException {
        if (posix(file.getParent() == null ? file.toAbsolutePath().getParent() : file.getParent())) {
            Files.createFile(file, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
        } else {
            Files.createFile(file);
            ownerOnly(file);
        }
    }

    /** Makes an existing file or folder readable (and writable) by this account only. */
    public static void ownerOnly(Path path) throws IOException {
        if (posix(path)) {
            Files.setPosixFilePermissions(path, PosixFilePermissions.fromString(Files.isDirectory(path) ? "rwx------" : "rw-------"));
            return;
        }
        AclFileAttributeView acl = Files.getFileAttributeView(path, AclFileAttributeView.class);
        FileOwnerAttributeView owner = Files.getFileAttributeView(path, FileOwnerAttributeView.class);
        if (acl == null || owner == null) return;   // a file system with neither keeps its own access
        UserPrincipal me = owner.getOwner();
        List<AclEntry> entries = new ArrayList<>();
        entries.add(allowAll(me));
        try {
            entries.add(allowAll(path.getFileSystem().getUserPrincipalLookupService().lookupPrincipalByName("SYSTEM")));
        } catch (IOException | UnsupportedOperationException noSystemAccount) {
            // Only the owner then.
        }
        // Setting the list replaces what was inherited from the folder above.
        acl.setAcl(entries);
    }

    /** True when an account other than this one (and, on Windows, SYSTEM) can read {@code path}. */
    public static boolean othersCanRead(Path path) throws IOException {
        if (posix(path)) {
            Set<PosixFilePermission> permissions = Files.getPosixFilePermissions(path);
            return permissions.contains(PosixFilePermission.GROUP_READ) || permissions.contains(PosixFilePermission.OTHERS_READ);
        }
        AclFileAttributeView acl = Files.getFileAttributeView(path, AclFileAttributeView.class);
        FileOwnerAttributeView owner = Files.getFileAttributeView(path, FileOwnerAttributeView.class);
        if (acl == null || owner == null) return false;
        UserPrincipal me = owner.getOwner();
        for (AclEntry entry : acl.getAcl()) {
            if (entry.type() != AclEntryType.ALLOW || !entry.permissions().contains(AclEntryPermission.READ_DATA)) continue;
            String name = entry.principal().getName().toLowerCase(Locale.ROOT);
            if (!entry.principal().equals(me) && !SYSTEM_NAMES.contains(name)) return true;
        }
        return false;
    }

    /** What to tell someone to run to fix a file others can read, in their system's words. */
    public static String fixHint(Path path) {
        return posix(path) ? "chmod 600 " + path
                : "icacls \"" + path + "\" /inheritance:r /grant:r \"%USERNAME%:F\" \"SYSTEM:F\"";
    }

    private static AclEntry allowAll(UserPrincipal principal) {
        return AclEntry.newBuilder().setType(AclEntryType.ALLOW).setPrincipal(principal)
                .setPermissions(EnumSet.allOf(AclEntryPermission.class)).build();
    }

    private static boolean posix(Path path) {
        return (path == null ? FileSystems.getDefault() : path.getFileSystem()).supportedFileAttributeViews().contains("posix");
    }
}
