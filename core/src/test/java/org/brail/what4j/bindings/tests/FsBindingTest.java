package org.brail.what4j.bindings.tests;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.brail.what4j.What4J;
import org.brail.what4j.fs.FileSystemPolicy;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mozilla.javascript.Context;
import org.mozilla.javascript.JavaScriptException;
import org.mozilla.javascript.Scriptable;
import org.mozilla.javascript.VarScope;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

public class FsBindingTest {
  private Context cx;
  private VarScope scope;
  private What4J what4j;

  @BeforeEach
  public void setUp() {
    cx = Context.enter();
    cx.setLanguageVersion(Context.VERSION_ES6);
    scope = (VarScope) cx.initSafeStandardObjects();
    what4j = new What4J(cx, scope);
  }

  @AfterEach
  public void tearDown() {
    Context.exit();
  }

  @Test
  public void testNodeFsSyncOperations(@TempDir Path tempDir) {
    FileSystemPolicy policy =
        FileSystemPolicy.builder().withTempDir(tempDir).sandboxTo(tempDir).build();
    what4j.setFileSystemPolicy(policy);
    what4j.load(cx, scope, "fs");

    // Write file in virtual /tmp
    cx.evaluateString(
        scope,
        "fs.writeFileSync('/tmp/hello.txt', 'Hello, World!');\n"
            + "var exists = fs.existsSync('/tmp/hello.txt');\n"
            + "var content = fs.readFileSync('/tmp/hello.txt', 'utf-8');\n"
            + "var stat = fs.statSync('/tmp/hello.txt');\n"
            + "var isFile = stat.isFile();\n"
            + "var isDir = stat.isDirectory();\n"
            + "var size = stat.size;\n",
        "test.js",
        1,
        null);

    assertEquals(true, scope.get("exists", scope));
    assertEquals("Hello, World!", scope.get("content", scope));
    assertEquals(true, scope.get("isFile", scope));
    assertEquals(false, scope.get("isDir", scope));
    assertEquals(13.0, ((Number) scope.get("size", scope)).doubleValue());

    // Append file
    cx.evaluateString(
        scope,
        "fs.appendFileSync('/tmp/hello.txt', ' More text.');\n"
            + "var content2 = fs.readFileSync('/tmp/hello.txt', 'utf-8');\n",
        "test.js",
        1,
        null);

    assertEquals("Hello, World! More text.", scope.get("content2", scope));

    // Directory operations
    cx.evaluateString(
        scope,
        "fs.mkdirSync('/tmp/subdir');\n"
            + "var list = fs.readdirSync('/tmp');\n"
            + "var hasHello = list.includes('hello.txt');\n"
            + "var hasSubdir = list.includes('subdir');\n",
        "test.js",
        1,
        null);

    assertEquals(true, scope.get("hasHello", scope));
    assertEquals(true, scope.get("hasSubdir", scope));

    // Unlink and rmdir
    cx.evaluateString(
        scope,
        "fs.unlinkSync('/tmp/hello.txt');\n"
            + "var existsAfter = fs.existsSync('/tmp/hello.txt');\n"
            + "fs.rmdirSync('/tmp/subdir');\n"
            + "var existsDir = fs.existsSync('/tmp/subdir');\n",
        "test.js",
        1,
        null);

    assertEquals(false, scope.get("existsAfter", scope));
    assertEquals(false, scope.get("existsDir", scope));
  }

  @Test
  public void testNodeFsPromises(@TempDir Path tempDir) {
    FileSystemPolicy policy =
        FileSystemPolicy.builder().withTempDir(tempDir).sandboxTo(tempDir).build();
    what4j.setFileSystemPolicy(policy);
    what4j.load(cx, scope, "fs");

    cx.evaluateString(
        scope,
        "var result = null;\n"
            + "fs.promises.writeFile('/tmp/promise.txt', 'Async content')\n"
            + "  .then(function() { return fs.promises.readFile('/tmp/promise.txt', 'utf-8'); })\n"
            + "  .then(function(c) { result = c; });\n",
        "test.js",
        1,
        null);

    what4j.getEventLoop().runUntilIdle(cx);
    assertEquals("Async content", scope.get("result", scope));
  }

  @Test
  public void testWhatwgFileSystemHandles(@TempDir Path tempDir) {
    FileSystemPolicy policy =
        FileSystemPolicy.builder().withTempDir(tempDir).sandboxTo(tempDir).build();
    what4j.setFileSystemPolicy(policy);
    what4j.load(cx, scope, "fs");

    cx.evaluateString(
        scope,
        "var readBackText = null;\n"
            + "var foundEntry = false;\n"
            + "var caughtError = null;\n"
            + "var dir = FileSystemDirectoryHandle.fromPath('/tmp');\n"
            + "dir.getFileHandle('handle-test.txt', { create: true })\n"
            + "  .then(function(fh) {\n"
            + "    return fh.createWritable()\n"
            + "      .then(function(w) {\n"
            + "        return w.write('Handle written text')\n"
            + "          .then(function() { return w.close(); })\n"
            + "          .then(function() { return fh.getFile(); });\n"
            + "      });\n"
            + "  })\n"
            + "  .then(function(file) {\n"
            + "    return file.text();\n"
            + "  })\n"
            + "  .then(function(t) {\n"
            + "    readBackText = t;\n"
            + "    return dir.entries().next();\n"
            + "  })\n"
            + "  .then(function(entry) {\n"
            + "    if (!entry.done && entry.value[0] === 'handle-test.txt') {\n"
            + "      foundEntry = true;\n"
            + "    }\n"
            + "    return dir.removeEntry('handle-test.txt');\n"
            + "  })\n"
            + "  .catch(function(err) {\n"
            + "    caughtError = err;\n"
            + "  });\n",
        "test.js",
        1,
        null);

    what4j.getEventLoop().runUntilIdle(cx);
    Object err = scope.get("caughtError", scope);
    if (err != null && err != org.mozilla.javascript.Scriptable.NOT_FOUND) {
      System.err.println("CAUGHT ERROR: " + Context.toString(err));
    }
    assertEquals("Handle written text", scope.get("readBackText", scope));
    assertEquals(true, scope.get("foundEntry", scope));
    assertFalse(Files.exists(tempDir.resolve("handle-test.txt")));
  }

  @Test
  public void testNodeFsStreams(@TempDir Path tempDir) {
    FileSystemPolicy policy =
        FileSystemPolicy.builder().withTempDir(tempDir).sandboxTo(tempDir).build();
    what4j.setFileSystemPolicy(policy);
    what4j.load(cx, scope, "fs");

    cx.evaluateString(
        scope,
        "var streamedText = '';\n"
            + "var ws = fs.createWriteStream('/tmp/stream-test.txt');\n"
            + "var writer = ws.getWriter();\n"
            + "writer.write('Chunk1 ')\n"
            + "  .then(function() { return writer.write('Chunk2'); })\n"
            + "  .then(function() { return writer.close(); })\n"
            + "  .then(function() {\n"
            + "    var rs = fs.createReadStream('/tmp/stream-test.txt');\n"
            + "    var reader = rs.getReader();\n"
            + "    function readNext() {\n"
            + "      return reader.read().then(function(step) {\n"
            + "        if (step.done) return;\n"
            + "        var dec = new TextDecoder();\n"
            + "        streamedText += dec.decode(step.value);\n"
            + "        return readNext();\n"
            + "      });\n"
            + "    }\n"
            + "    return readNext();\n"
            + "  });\n",
        "test.js",
        1,
        null);

    what4j.getEventLoop().runUntilIdle(cx);
    assertEquals("Chunk1 Chunk2", Context.toString(scope.get("streamedText", scope)));
  }

  @Test
  public void testSandboxRestrictionEnforcement(@TempDir Path tempDir) throws IOException {
    Path readDir = tempDir.resolve("read_allowed");
    Path writeDir = tempDir.resolve("write_allowed");
    Path outsideDir = tempDir.resolve("strictly_forbidden");
    Files.createDirectories(readDir);
    Files.createDirectories(writeDir);
    Files.createDirectories(outsideDir);

    Files.writeString(readDir.resolve("read.txt"), "Readable data");
    Files.writeString(outsideDir.resolve("secret.txt"), "Secret data");

    Path agentTmp = tempDir.resolve("agent_tmp");
    Files.createDirectories(agentTmp);

    FileSystemPolicy policy =
        FileSystemPolicy.builder()
            .allowRead(readDir)
            .allowWrite(writeDir)
            .withTempDir(agentTmp)
            .workingDirectory(readDir)
            .build();

    what4j.setFileSystemPolicy(policy);
    what4j.load(cx, scope, "fs");

    // Reading from readDir succeeds
    cx.evaluateString(
        scope, "var readData = fs.readFileSync('read.txt', 'utf-8');\n", "test.js", 1, null);
    assertEquals("Readable data", scope.get("readData", scope));

    // Writing to read-only directory fails with EACCES
    var writeToReadEx =
        assertThrows(
            JavaScriptException.class,
            () ->
                cx.evaluateString(
                    scope,
                    "fs.writeFileSync('read.txt', 'Overwriting forbidden');",
                    "test.js",
                    1,
                    null));
    Scriptable errObj1 = (Scriptable) writeToReadEx.getValue();
    assertEquals("EACCES", errObj1.get("code", errObj1));

    // Writing to writeDir succeeds
    String writePath = writeDir.resolve("output.txt").toString().replace("\\", "/");
    cx.evaluateString(
        scope,
        "fs.writeFileSync('"
            + writePath
            + "', 'Write successful');\n"
            + "var wroteData = fs.readFileSync('"
            + writePath
            + "', 'utf-8');\n",
        "test.js",
        1,
        null);
    assertEquals("Write successful", scope.get("wroteData", scope));

    // Accessing forbidden directory fails with EACCES
    String secretPath = outsideDir.resolve("secret.txt").toString().replace("\\", "/");
    var secretEx =
        assertThrows(
            JavaScriptException.class,
            () ->
                cx.evaluateString(
                    scope, "fs.readFileSync('" + secretPath + "', 'utf-8');", "test.js", 1, null));
    Scriptable errObj2 = (Scriptable) secretEx.getValue();
    assertEquals("EACCES", errObj2.get("code", errObj2));

    // Access to virtual /tmp is always permitted
    cx.evaluateString(
        scope,
        "fs.writeFileSync('/tmp/agent.txt', 'Agent isolated scratchpad');\n"
            + "var tmpData = fs.readFileSync('/tmp/agent.txt', 'utf-8');\n",
        "test.js",
        1,
        null);
    assertEquals("Agent isolated scratchpad", scope.get("tmpData", scope));
    assertTrue(Files.exists(agentTmp.resolve("agent.txt")));
  }
}
