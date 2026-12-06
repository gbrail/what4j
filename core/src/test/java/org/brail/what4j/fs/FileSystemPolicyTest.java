package org.brail.what4j.fs;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

public class FileSystemPolicyTest {

  @Test
  public void testSandboxedToDirectory(@TempDir Path tempDir) throws IOException {
    Path sandbox = tempDir.resolve("sandbox");
    Files.createDirectories(sandbox);
    Path outside = tempDir.resolve("outside");
    Files.createDirectories(outside);

    FileSystemPolicy policy = FileSystemPolicy.sandboxed(sandbox);

    // Within sandbox is allowed
    Path inside = policy.resolveAndAuthorize("file.txt", FileSystemPolicy.AccessMode.WRITE);
    assertTrue(inside.startsWith(sandbox));

    Path sub = policy.resolveAndAuthorize("sub/file.txt", FileSystemPolicy.AccessMode.READ);
    assertTrue(sub.startsWith(sandbox));

    // Traversal outside sandbox is rejected
    assertThrows(
        SecurityException.class,
        () -> policy.resolveAndAuthorize("../outside/foo.txt", FileSystemPolicy.AccessMode.READ));

    assertThrows(
        SecurityException.class,
        () -> policy.resolveAndAuthorize(outside.toString(), FileSystemPolicy.AccessMode.READ));
  }

  @Test
  public void testReadVsWriteRoots(@TempDir Path tempDir) throws IOException {
    Path readDir = tempDir.resolve("readonly");
    Files.createDirectories(readDir);
    Path writeDir = tempDir.resolve("readwrite");
    Files.createDirectories(writeDir);

    FileSystemPolicy policy =
        FileSystemPolicy.builder()
            .allowRead(readDir)
            .allowWrite(writeDir)
            .workingDirectory(readDir)
            .build();

    // Reading from readDir is permitted
    Path r1 = policy.resolveAndAuthorize("sample.txt", FileSystemPolicy.AccessMode.READ);
    assertTrue(r1.startsWith(readDir));

    // Writing to readDir is denied
    assertThrows(
        SecurityException.class,
        () -> policy.resolveAndAuthorize("sample.txt", FileSystemPolicy.AccessMode.WRITE));

    // Reading from writeDir is permitted
    Path r2 =
        policy.resolveAndAuthorize(
            writeDir.resolve("file.txt").toString(), FileSystemPolicy.AccessMode.READ);
    assertTrue(r2.startsWith(writeDir));

    // Writing to writeDir is permitted
    Path w =
        policy.resolveAndAuthorize(
            writeDir.resolve("file.txt").toString(), FileSystemPolicy.AccessMode.WRITE);
    assertTrue(w.startsWith(writeDir));
  }

  @Test
  public void testVirtualTmpAlwaysWritable(@TempDir Path tempDir) throws IOException {
    Path readDir = tempDir.resolve("readonly");
    Files.createDirectories(readDir);
    Path agentTmp = tempDir.resolve("agent_tmp");
    Files.createDirectories(agentTmp);

    FileSystemPolicy policy =
        FileSystemPolicy.builder()
            .allowRead(readDir)
            .withTempDir(agentTmp)
            .workingDirectory(readDir)
            .build();

    // /tmp is routed to agentTmp
    Path tmpFile = policy.resolveAndAuthorize("/tmp/foo.txt", FileSystemPolicy.AccessMode.WRITE);
    assertEquals(agentTmp.resolve("foo.txt"), tmpFile);

    Path tmpSub =
        policy.resolveAndAuthorize("/tmp/sub/bar.txt", FileSystemPolicy.AccessMode.DELETE);
    assertEquals(agentTmp.resolve("sub/bar.txt").normalize(), tmpSub);

    // Escapes from /tmp are blocked
    assertThrows(
        SecurityException.class,
        () -> policy.resolveAndAuthorize("/tmp/../../evil.txt", FileSystemPolicy.AccessMode.WRITE));
  }
}
