package org.brail.what4j.fs;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;

/** Default implementation of {@link FileSystemPolicy}. */
final class SandboxedFileSystemPolicy implements FileSystemPolicy {
  private final boolean unrestricted;
  private final Path tempDir;
  private final Path workingDirectory;
  private final List<Path> readRoots;
  private final List<Path> writeRoots;

  SandboxedFileSystemPolicy(
      boolean unrestricted,
      Path tempDir,
      Path workingDirectory,
      List<Path> readRoots,
      List<Path> writeRoots) {
    this.unrestricted = unrestricted;
    this.tempDir = tempDir;
    this.workingDirectory = Objects.requireNonNull(workingDirectory, "workingDirectory");
    this.readRoots = readRoots;
    this.writeRoots = writeRoots;
  }

  @Override
  public Path resolveAndAuthorize(String pathStr, AccessMode mode) throws IOException {
    Objects.requireNonNull(pathStr, "path cannot be null");
    Objects.requireNonNull(mode, "mode cannot be null");

    String cleanPath = pathStr.trim();
    if (cleanPath.isEmpty()) {
      cleanPath = ".";
    }

    // Check for virtual /tmp mapping
    if (tempDir != null && isTmpPath(cleanPath)) {
      Path resolvedTmp = resolveTmp(cleanPath);
      // Temp directory is always fully authorized for READ, WRITE, and DELETE.
      return resolvedTmp;
    }

    if (unrestricted) {
      Path p = Path.of(cleanPath);
      return (p.isAbsolute() ? p : workingDirectory.resolve(p)).normalize();
    }

    Path p = Path.of(cleanPath);
    Path abs = (p.isAbsolute() ? p : workingDirectory.resolve(p)).normalize();

    // Verify against allowed roots
    verifyPath(abs, mode, cleanPath);
    return abs;
  }

  private static boolean isTmpPath(String path) {
    return path.equals("/tmp")
        || path.equals("\\tmp")
        || path.startsWith("/tmp/")
        || path.startsWith("\\tmp\\")
        || path.startsWith("/tmp\\")
        || path.startsWith("\\tmp/");
  }

  private Path resolveTmp(String path) throws SecurityException {
    String sub = "";
    if (path.length() > 4) {
      sub = path.substring(5); // skip "/tmp/" or "\tmp\"
    }
    Path resolved = (sub.isEmpty() ? tempDir : tempDir.resolve(sub)).normalize();
    if (!resolved.startsWith(tempDir)) {
      throw new SecurityException("Access denied: path escapes virtual /tmp: " + path);
    }
    return resolved;
  }

  private void verifyPath(Path abs, AccessMode mode, String originalPath) throws IOException {
    Path candidate = abs;
    // To guard against symlink escapes, resolve the real path of the nearest existing ancestor
    Path existing = abs;
    while (existing != null && !Files.exists(existing)) {
      existing = existing.getParent();
    }
    Path real = existing != null ? existing.toRealPath() : abs;

    boolean authorized = false;
    if (mode == AccessMode.READ) {
      authorized =
          matchesAnyRoot(abs, real, readRoots)
              || matchesAnyRoot(abs, real, writeRoots)
              || (tempDir != null && matchesRoot(abs, real, tempDir));
    } else {
      // WRITE and DELETE
      authorized =
          matchesAnyRoot(abs, real, writeRoots)
              || (tempDir != null && matchesRoot(abs, real, tempDir));
    }

    if (!authorized) {
      throw new SecurityException(
          "Access denied: path '" + originalPath + "' is not permitted for " + mode);
    }
  }

  private static boolean matchesAnyRoot(Path abs, Path real, List<Path> roots) {
    for (Path root : roots) {
      if (matchesRoot(abs, real, root)) {
        return true;
      }
    }
    return false;
  }

  private static boolean matchesRoot(Path abs, Path real, Path root) {
    return abs.startsWith(root) && real.startsWith(root);
  }
}
