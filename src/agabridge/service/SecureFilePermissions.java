package agabridge.service;

import java.io.IOException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Set;

/**
 * Linux/POSIX sistemlerde kalici eslestirme, IPC ve gecmis dosyalarina sahip-ozel izin (0700 / 0600) uygular.
 */
public final class SecureFilePermissions {
    private static final boolean POSIX_SUPPORTED =
            FileSystems.getDefault().supportedFileAttributeViews().contains("posix");
    private static final Set<PosixFilePermission> OWNER_DIR_PERMS =
            PosixFilePermissions.fromString("rwx------");
    private static final Set<PosixFilePermission> OWNER_FILE_PERMS =
            PosixFilePermissions.fromString("rw-------");

    private SecureFilePermissions() {
    }

    public static void restrictDirectoryToOwner(Path dir) {
        if (!POSIX_SUPPORTED || dir == null || !Files.isDirectory(dir)) {
            return;
        }
        try {
            Files.setPosixFilePermissions(dir, OWNER_DIR_PERMS);
        } catch (UnsupportedOperationException | IOException ignored) {
        }
    }

    public static void restrictFileToOwner(Path file) {
        if (!POSIX_SUPPORTED || file == null || !Files.isRegularFile(file)) {
            return;
        }
        try {
            Files.setPosixFilePermissions(file, OWNER_FILE_PERMS);
        } catch (UnsupportedOperationException | IOException ignored) {
        }
    }
}
