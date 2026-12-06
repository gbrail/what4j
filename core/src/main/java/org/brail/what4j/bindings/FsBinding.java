package org.brail.what4j.bindings;

import org.brail.what4j.What4J;
import org.brail.what4j.fs.FileSystemPolicy;
import org.brail.what4j.fs.FileSystemPolicy.AccessMode;
import org.mozilla.javascript.Context;
import org.mozilla.javascript.LambdaFunction;
import org.mozilla.javascript.ScriptRuntime;
import org.mozilla.javascript.Scriptable;
import org.mozilla.javascript.ScriptableObject;
import org.mozilla.javascript.Undefined;
import org.mozilla.javascript.VarScope;
import org.mozilla.javascript.typedarrays.NativeArrayBuffer;
import org.mozilla.javascript.typedarrays.NativeArrayBufferView;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.List;

/**
 * Java binding for filesystem operations backing the {@code fs} module and WHATWG FileSystem
 * handles.
 */
public final class FsBinding {

  public static Scriptable init(Context cx, VarScope scope) {
    var o = cx.newObject(scope);
    o.put("stat", o, new LambdaFunction(scope, "stat", 2, FsBinding::stat));
    o.put("readFile", o, new LambdaFunction(scope, "readFile", 2, FsBinding::readFile));
    o.put("writeFile", o, new LambdaFunction(scope, "writeFile", 3, FsBinding::writeFile));
    o.put("readdir", o, new LambdaFunction(scope, "readdir", 2, FsBinding::readdir));
    o.put("mkdir", o, new LambdaFunction(scope, "mkdir", 2, FsBinding::mkdir));
    o.put("rm", o, new LambdaFunction(scope, "rm", 3, FsBinding::rm));
    o.put("unlink", o, new LambdaFunction(scope, "unlink", 1, FsBinding::unlink));
    o.put("rmdir", o, new LambdaFunction(scope, "rmdir", 1, FsBinding::rmdir));
    o.put("rename", o, new LambdaFunction(scope, "rename", 2, FsBinding::rename));
    o.put("copyFile", o, new LambdaFunction(scope, "copyFile", 2, FsBinding::copyFile));
    o.put("exists", o, new LambdaFunction(scope, "exists", 1, FsBinding::exists));
    o.put("truncate", o, new LambdaFunction(scope, "truncate", 2, FsBinding::truncate));
    o.put("readChunk", o, new LambdaFunction(scope, "readChunk", 3, FsBinding::readChunk));
    o.put("writeChunk", o, new LambdaFunction(scope, "writeChunk", 3, FsBinding::writeChunk));
    return o;
  }

  private static FileSystemPolicy getPolicy(VarScope scope) {
    return What4J.getFileSystemPolicy(scope);
  }

  private static Object stat(Context cx, VarScope scope, Object self, Object[] args) {
    if (args.length < 1) {
      throw ScriptRuntime.typeError("stat requires at least 1 argument");
    }
    String pathStr = Context.toString(args[0]);
    boolean lstat = args.length > 1 && Context.toBoolean(args[1]);
    try {
      Path path = getPolicy(scope).resolveAndAuthorize(pathStr, AccessMode.READ);
      BasicFileAttributes attrs =
          lstat
              ? Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS)
              : Files.readAttributes(path, BasicFileAttributes.class);
      return toStatsObject(cx, scope, attrs);
    } catch (NoSuchFileException e) {
      throw createFsError(cx, scope, "ENOENT", "No such file or directory: " + pathStr);
    } catch (SecurityException e) {
      throw createFsError(cx, scope, "EACCES", e.getMessage());
    } catch (IOException e) {
      throw createFsError(cx, scope, "EIO", e.getMessage());
    }
  }

  private static Object readFile(Context cx, VarScope scope, Object self, Object[] args) {
    if (args.length < 1) {
      throw ScriptRuntime.typeError("readFile requires at least 1 argument");
    }
    String pathStr = Context.toString(args[0]);
    String encoding =
        args.length > 1 && args[1] != null && !Undefined.isUndefined(args[1])
            ? Context.toString(args[1])
            : null;
    try {
      Path path = getPolicy(scope).resolveAndAuthorize(pathStr, AccessMode.READ);
      byte[] bytes = Files.readAllBytes(path);
      if ("utf-8".equalsIgnoreCase(encoding) || "utf8".equalsIgnoreCase(encoding)) {
        return new String(bytes, StandardCharsets.UTF_8);
      }
      return toUint8Array(cx, scope, bytes);
    } catch (NoSuchFileException e) {
      throw createFsError(cx, scope, "ENOENT", "No such file or directory: " + pathStr);
    } catch (SecurityException e) {
      throw createFsError(cx, scope, "EACCES", e.getMessage());
    } catch (IOException e) {
      throw createFsError(cx, scope, "EIO", e.getMessage());
    }
  }

  private static Object writeFile(Context cx, VarScope scope, Object self, Object[] args) {
    if (args.length < 2) {
      throw ScriptRuntime.typeError("writeFile requires at least 2 arguments");
    }
    String pathStr = Context.toString(args[0]);
    byte[] bytes = extractBytes(args[1]);
    boolean append = args.length > 2 && Context.toBoolean(args[2]);
    try {
      Path path = getPolicy(scope).resolveAndAuthorize(pathStr, AccessMode.WRITE);
      Path parent = path.getParent();
      if (parent != null && !Files.exists(parent)) {
        throw createFsError(cx, scope, "ENOENT", "Parent directory does not exist: " + parent);
      }
      if (append) {
        Files.write(
            path,
            bytes,
            StandardOpenOption.CREATE,
            StandardOpenOption.WRITE,
            StandardOpenOption.APPEND);
      } else {
        Files.write(
            path,
            bytes,
            StandardOpenOption.CREATE,
            StandardOpenOption.WRITE,
            StandardOpenOption.TRUNCATE_EXISTING);
      }
      return Undefined.instance;
    } catch (SecurityException e) {
      throw createFsError(cx, scope, "EACCES", e.getMessage());
    } catch (IOException e) {
      throw createFsError(cx, scope, "EIO", e.getMessage());
    }
  }

  private static Object readdir(Context cx, VarScope scope, Object self, Object[] args) {
    if (args.length < 1) {
      throw ScriptRuntime.typeError("readdir requires at least 1 argument");
    }
    String pathStr = Context.toString(args[0]);
    boolean withTypes = args.length > 1 && Context.toBoolean(args[1]);
    try {
      Path path = getPolicy(scope).resolveAndAuthorize(pathStr, AccessMode.READ);
      List<Object> entries = new ArrayList<>();
      try (DirectoryStream<Path> stream = Files.newDirectoryStream(path)) {
        for (Path entry : stream) {
          String name = entry.getFileName().toString();
          if (withTypes) {
            Scriptable entObj = cx.newObject(scope);
            entObj.put("name", entObj, name);
            boolean isDir = Files.isDirectory(entry, LinkOption.NOFOLLOW_LINKS);
            boolean isFile = Files.isRegularFile(entry, LinkOption.NOFOLLOW_LINKS);
            boolean isSymlink = Files.isSymbolicLink(entry);
            entObj.put("isDirectory", entObj, isDir);
            entObj.put("isFile", entObj, isFile);
            entObj.put("isSymbolicLink", entObj, isSymlink);
            entries.add(entObj);
          } else {
            entries.add(name);
          }
        }
      }
      return cx.newArray(scope, entries.toArray());
    } catch (NoSuchFileException e) {
      throw createFsError(cx, scope, "ENOENT", "No such directory: " + pathStr);
    } catch (SecurityException e) {
      throw createFsError(cx, scope, "EACCES", e.getMessage());
    } catch (IOException e) {
      throw createFsError(cx, scope, "EIO", e.getMessage());
    }
  }

  private static Object mkdir(Context cx, VarScope scope, Object self, Object[] args) {
    if (args.length < 1) {
      throw ScriptRuntime.typeError("mkdir requires at least 1 argument");
    }
    String pathStr = Context.toString(args[0]);
    boolean recursive = args.length > 1 && Context.toBoolean(args[1]);
    try {
      Path path = getPolicy(scope).resolveAndAuthorize(pathStr, AccessMode.WRITE);
      if (recursive) {
        Files.createDirectories(path);
      } else {
        Files.createDirectory(path);
      }
      return Undefined.instance;
    } catch (SecurityException e) {
      throw createFsError(cx, scope, "EACCES", e.getMessage());
    } catch (IOException e) {
      throw createFsError(cx, scope, "EEXIST", e.getMessage());
    }
  }

  private static Object rm(Context cx, VarScope scope, Object self, Object[] args) {
    if (args.length < 1) {
      throw ScriptRuntime.typeError("rm requires at least 1 argument");
    }
    String pathStr = Context.toString(args[0]);
    boolean recursive = args.length > 1 && Context.toBoolean(args[1]);
    boolean force = args.length > 2 && Context.toBoolean(args[2]);
    try {
      Path path = getPolicy(scope).resolveAndAuthorize(pathStr, AccessMode.DELETE);
      if (!Files.exists(path, LinkOption.NOFOLLOW_LINKS)) {
        if (force) {
          return Undefined.instance;
        }
        throw createFsError(cx, scope, "ENOENT", "No such file or directory: " + pathStr);
      }
      if (recursive && Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) {
        Files.walkFileTree(
            path,
            new SimpleFileVisitor<>() {
              @Override
              public FileVisitResult visitFile(Path file, BasicFileAttributes attrs)
                  throws IOException {
                Files.delete(file);
                return FileVisitResult.CONTINUE;
              }

              @Override
              public FileVisitResult postVisitDirectory(Path dir, IOException exc)
                  throws IOException {
                if (exc != null) {
                  throw exc;
                }
                Files.delete(dir);
                return FileVisitResult.CONTINUE;
              }
            });
      } else {
        Files.delete(path);
      }
      return Undefined.instance;
    } catch (SecurityException e) {
      throw createFsError(cx, scope, "EACCES", e.getMessage());
    } catch (IOException e) {
      throw createFsError(cx, scope, "EIO", e.getMessage());
    }
  }

  private static Object unlink(Context cx, VarScope scope, Object self, Object[] args) {
    if (args.length < 1) {
      throw ScriptRuntime.typeError("unlink requires at least 1 argument");
    }
    String pathStr = Context.toString(args[0]);
    try {
      Path path = getPolicy(scope).resolveAndAuthorize(pathStr, AccessMode.DELETE);
      Files.delete(path);
      return Undefined.instance;
    } catch (NoSuchFileException e) {
      throw createFsError(cx, scope, "ENOENT", "No such file: " + pathStr);
    } catch (SecurityException e) {
      throw createFsError(cx, scope, "EACCES", e.getMessage());
    } catch (IOException e) {
      throw createFsError(cx, scope, "EIO", e.getMessage());
    }
  }

  private static Object rmdir(Context cx, VarScope scope, Object self, Object[] args) {
    if (args.length < 1) {
      throw ScriptRuntime.typeError("rmdir requires at least 1 argument");
    }
    String pathStr = Context.toString(args[0]);
    try {
      Path path = getPolicy(scope).resolveAndAuthorize(pathStr, AccessMode.DELETE);
      Files.delete(path);
      return Undefined.instance;
    } catch (NoSuchFileException e) {
      throw createFsError(cx, scope, "ENOENT", "No such directory: " + pathStr);
    } catch (SecurityException e) {
      throw createFsError(cx, scope, "EACCES", e.getMessage());
    } catch (IOException e) {
      throw createFsError(cx, scope, "EIO", e.getMessage());
    }
  }

  private static Object rename(Context cx, VarScope scope, Object self, Object[] args) {
    if (args.length < 2) {
      throw ScriptRuntime.typeError("rename requires at least 2 arguments");
    }
    String srcStr = Context.toString(args[0]);
    String destStr = Context.toString(args[1]);
    try {
      Path src = getPolicy(scope).resolveAndAuthorize(srcStr, AccessMode.DELETE);
      Path dest = getPolicy(scope).resolveAndAuthorize(destStr, AccessMode.WRITE);
      Files.move(src, dest, StandardCopyOption.REPLACE_EXISTING);
      return Undefined.instance;
    } catch (NoSuchFileException e) {
      throw createFsError(cx, scope, "ENOENT", "No such file or directory: " + srcStr);
    } catch (SecurityException e) {
      throw createFsError(cx, scope, "EACCES", e.getMessage());
    } catch (IOException e) {
      throw createFsError(cx, scope, "EIO", e.getMessage());
    }
  }

  private static Object copyFile(Context cx, VarScope scope, Object self, Object[] args) {
    if (args.length < 2) {
      throw ScriptRuntime.typeError("copyFile requires at least 2 arguments");
    }
    String srcStr = Context.toString(args[0]);
    String destStr = Context.toString(args[1]);
    try {
      Path src = getPolicy(scope).resolveAndAuthorize(srcStr, AccessMode.READ);
      Path dest = getPolicy(scope).resolveAndAuthorize(destStr, AccessMode.WRITE);
      Files.copy(src, dest, StandardCopyOption.REPLACE_EXISTING);
      return Undefined.instance;
    } catch (NoSuchFileException e) {
      throw createFsError(cx, scope, "ENOENT", "No such file: " + srcStr);
    } catch (SecurityException e) {
      throw createFsError(cx, scope, "EACCES", e.getMessage());
    } catch (IOException e) {
      throw createFsError(cx, scope, "EIO", e.getMessage());
    }
  }

  private static Object exists(Context cx, VarScope scope, Object self, Object[] args) {
    if (args.length < 1) {
      return false;
    }
    String pathStr = Context.toString(args[0]);
    try {
      Path path = getPolicy(scope).resolveAndAuthorize(pathStr, AccessMode.READ);
      return Files.exists(path);
    } catch (SecurityException | IOException e) {
      return false;
    }
  }

  private static Object truncate(Context cx, VarScope scope, Object self, Object[] args) {
    if (args.length < 2) {
      throw ScriptRuntime.typeError("truncate requires 2 arguments");
    }
    String pathStr = Context.toString(args[0]);
    long len = (long) Context.toNumber(args[1]);
    try {
      Path path = getPolicy(scope).resolveAndAuthorize(pathStr, AccessMode.WRITE);
      try (FileChannel fc = FileChannel.open(path, StandardOpenOption.WRITE)) {
        fc.truncate(len);
      }
      return Undefined.instance;
    } catch (NoSuchFileException e) {
      throw createFsError(cx, scope, "ENOENT", "No such file: " + pathStr);
    } catch (SecurityException e) {
      throw createFsError(cx, scope, "EACCES", e.getMessage());
    } catch (IOException e) {
      throw createFsError(cx, scope, "EIO", e.getMessage());
    }
  }

  private static Object readChunk(Context cx, VarScope scope, Object self, Object[] args) {
    if (args.length < 3) {
      throw ScriptRuntime.typeError("readChunk requires 3 arguments (path, position, length)");
    }
    String pathStr = Context.toString(args[0]);
    long position = (long) Context.toNumber(args[1]);
    int length = (int) Context.toNumber(args[2]);
    try {
      Path path = getPolicy(scope).resolveAndAuthorize(pathStr, AccessMode.READ);
      try (FileChannel fc = FileChannel.open(path, StandardOpenOption.READ)) {
        fc.position(position);
        ByteBuffer buf = ByteBuffer.allocate(length);
        int read = fc.read(buf);
        if (read <= 0) {
          return Undefined.instance;
        }
        buf.flip();
        byte[] bytes = new byte[read];
        buf.get(bytes);
        return toUint8Array(cx, scope, bytes);
      }
    } catch (NoSuchFileException e) {
      throw createFsError(cx, scope, "ENOENT", "No such file: " + pathStr);
    } catch (SecurityException e) {
      throw createFsError(cx, scope, "EACCES", e.getMessage());
    } catch (IOException e) {
      throw createFsError(cx, scope, "EIO", e.getMessage());
    }
  }

  private static Object writeChunk(Context cx, VarScope scope, Object self, Object[] args) {
    if (args.length < 3) {
      throw ScriptRuntime.typeError("writeChunk requires 3 arguments (path, position, data)");
    }
    String pathStr = Context.toString(args[0]);
    long position = (long) Context.toNumber(args[1]);
    byte[] bytes = extractBytes(args[2]);
    try {
      Path path = getPolicy(scope).resolveAndAuthorize(pathStr, AccessMode.WRITE);
      try (FileChannel fc =
          FileChannel.open(path, StandardOpenOption.CREATE, StandardOpenOption.WRITE)) {
        if (position >= 0) {
          fc.position(position);
        } else {
          fc.position(fc.size());
        }
        ByteBuffer buf = ByteBuffer.wrap(bytes);
        while (buf.hasRemaining()) {
          fc.write(buf);
        }
      }
      return bytes.length;
    } catch (SecurityException e) {
      throw createFsError(cx, scope, "EACCES", e.getMessage());
    } catch (IOException e) {
      throw createFsError(cx, scope, "EIO", e.getMessage());
    }
  }

  private static Scriptable toStatsObject(Context cx, VarScope scope, BasicFileAttributes attrs) {
    Scriptable obj = cx.newObject(scope);
    obj.put("size", obj, (double) attrs.size());
    obj.put("mtimeMs", obj, (double) attrs.lastModifiedTime().toMillis());
    obj.put("birthtimeMs", obj, (double) attrs.creationTime().toMillis());
    obj.put("atimeMs", obj, (double) attrs.lastAccessTime().toMillis());
    obj.put("isDirectory", obj, attrs.isDirectory());
    obj.put("isFile", obj, attrs.isRegularFile());
    obj.put("isSymbolicLink", obj, attrs.isSymbolicLink());
    return obj;
  }

  private static Object toUint8Array(Context cx, VarScope scope, byte[] bytes) {
    var ab = cx.newObject(scope, "ArrayBuffer", new Object[] {bytes.length});
    var result = cx.newObject(scope, "Uint8Array", new Object[] {ab});
    var buffer = ((NativeArrayBuffer) ab).getByteBuffer();
    buffer.rewind();
    buffer.put(bytes);
    buffer.rewind();
    return result;
  }

  private static byte[] extractBytes(Object arg) {
    if (arg == null || Undefined.isUndefined(arg)) {
      return new byte[0];
    }
    if (arg instanceof String s) {
      return s.getBytes(StandardCharsets.UTF_8);
    }
    if (arg instanceof NativeArrayBuffer buffer) {
      ByteBuffer bb = buffer.getByteBuffer();
      if (bb == null) {
        throw ScriptRuntime.typeError("Detached ArrayBuffer");
      }
      bb.rewind();
      byte[] bytes = new byte[bb.limit()];
      bb.get(bytes);
      return bytes;
    }
    if (arg instanceof NativeArrayBufferView view) {
      ByteBuffer bb = view.getBuffer().getByteBuffer();
      if (bb == null) {
        throw ScriptRuntime.typeError("Detached buffer view");
      }
      int offset = view.getByteOffset();
      int length = view.getByteLength();
      bb.position(offset);
      bb.limit(offset + length);
      byte[] bytes = new byte[length];
      bb.get(bytes);
      return bytes;
    }
    if (arg instanceof byte[] b) {
      return b;
    }
    return Context.toString(arg).getBytes(StandardCharsets.UTF_8);
  }

  private static RuntimeException createFsError(
      Context cx, VarScope scope, String code, String message) {
    Scriptable err = (Scriptable) cx.newObject(scope, "Error", new Object[] {message});
    err.put("code", err, code);
    return new org.mozilla.javascript.JavaScriptException(err, null, 0);
  }
}
