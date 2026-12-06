package org.brail.what4j.fs;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * Policy interface for controlling filesystem access from JavaScript modules.
 *
 * <p>Supports sandboxing to a specific root directory, distinct read-only vs. write-capable roots,
 * and a dedicated virtual "/tmp" directory that is always writable and under full control of the
 * agent.
 */
public interface FileSystemPolicy {

  enum AccessMode {
    READ,
    WRITE,
    DELETE
  }

  /**
   * Resolves a path string (virtual, absolute, or relative) against the policy and authorizes it
   * for the given {@link AccessMode}.
   *
   * @param pathStr the path requested by the script (e.g. "/tmp/foo", "data.txt", "C:/app")
   * @param mode the access mode requested
   * @return the resolved, canonicalized host {@link Path}
   * @throws IOException if the path cannot be resolved or accessed
   * @throws SecurityException if access is not permitted by this policy
   */
  Path resolveAndAuthorize(String pathStr, AccessMode mode) throws IOException;

  /** Returns a new {@link Builder} to configure a customized {@link FileSystemPolicy}. */
  static Builder builder() {
    return new Builder();
  }

  /** Returns an unrestricted policy that allows full host filesystem access. */
  static FileSystemPolicy unrestricted() {
    return new Builder().unrestricted(true).build();
  }

  /** Returns a policy sandboxed strictly to the given directory. */
  static FileSystemPolicy sandboxed(Path root) {
    return new Builder().sandboxTo(root).build();
  }

  /** Builder for constructing {@link FileSystemPolicy} instances. */
  final class Builder {
    private boolean unrestricted = false;
    private Path tempDir;
    private Path workingDirectory = Path.of("").toAbsolutePath().normalize();
    private final List<Path> readRoots = new ArrayList<>();
    private final List<Path> writeRoots = new ArrayList<>();

    public Builder unrestricted(boolean unrestricted) {
      this.unrestricted = unrestricted;
      return this;
    }

    /**
     * Sandboxes all filesystem access to the given root directory. Sets the working directory to
     * {@code root} unless already specified.
     */
    public Builder sandboxTo(Path root) {
      Objects.requireNonNull(root, "root cannot be null");
      Path norm = root.toAbsolutePath().normalize();
      this.readRoots.add(norm);
      this.writeRoots.add(norm);
      this.workingDirectory = norm;
      return this;
    }

    /** Adds permitted read roots. */
    public Builder allowRead(Path... roots) {
      for (Path r : roots) {
        if (r != null) {
          this.readRoots.add(r.toAbsolutePath().normalize());
        }
      }
      return this;
    }

    /** Adds permitted write roots (also automatically readable). */
    public Builder allowWrite(Path... roots) {
      for (Path r : roots) {
        if (r != null) {
          Path norm = r.toAbsolutePath().normalize();
          this.writeRoots.add(norm);
          this.readRoots.add(norm);
        }
      }
      return this;
    }

    /**
     * Configures a dedicated directory backing the virtual "/tmp" path. All access to "/tmp" (and
     * its subpaths) is routed here and is always fully readable and writable.
     */
    public Builder withTempDir(Path tempDir) {
      if (tempDir != null) {
        this.tempDir = tempDir.toAbsolutePath().normalize();
      } else {
        this.tempDir = null;
      }
      return this;
    }

    /** Sets the working directory used to resolve relative paths. */
    public Builder workingDirectory(Path cwd) {
      Objects.requireNonNull(cwd, "cwd cannot be null");
      this.workingDirectory = cwd.toAbsolutePath().normalize();
      return this;
    }

    public FileSystemPolicy build() {
      return new SandboxedFileSystemPolicy(
          unrestricted,
          tempDir,
          workingDirectory,
          Collections.unmodifiableList(new ArrayList<>(readRoots)),
          Collections.unmodifiableList(new ArrayList<>(writeRoots)));
    }
  }
}
