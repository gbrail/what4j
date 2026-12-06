// Node.js fs + WHATWG File System Handles implementation for What4j.
// Runs untranspiled on Rhino: no `class`, no `async`/`await`, no generators, no argument spread.

(function() {
  "use strict";

  const fsBinding = getBinding("fs");

  // --- Utility functions ---

  function isFunction(val) {
    return typeof val === "function";
  }

  function validatePathName(name) {
    if (typeof name !== "string" || name.length === 0) {
      throw new TypeError("Name must be a non-empty string");
    }
    if (name === "." || name === ".." || name.includes("/") || name.includes("\\")) {
      const err = new TypeError("Name '" + name + "' contains invalid characters or path separators");
      err.name = "TypeError";
      throw err;
    }
  }

  function joinPath(parent, child) {
    if (parent.endsWith("/") || parent.endsWith("\\")) {
      return parent + child;
    }
    return parent + "/" + child;
  }

  // --- Node.js fs: Stats ---

  function Stats(raw) {
    this.size = raw.size;
    this.mtimeMs = raw.mtimeMs;
    this.birthtimeMs = raw.birthtimeMs;
    this.atimeMs = raw.atimeMs;
    this.ctimeMs = raw.mtimeMs;
    this.mtime = new Date(raw.mtimeMs);
    this.birthtime = new Date(raw.birthtimeMs);
    this.atime = new Date(raw.atimeMs);
    this.ctime = new Date(raw.mtimeMs);
    this._isDirectory = raw.isDirectory;
    this._isFile = raw.isFile;
    this._isSymbolicLink = raw.isSymbolicLink;
  }

  Stats.prototype.isDirectory = function() {
    return this._isDirectory;
  };
  Stats.prototype.isFile = function() {
    return this._isFile;
  };
  Stats.prototype.isSymbolicLink = function() {
    return this._isSymbolicLink;
  };
  Stats.prototype.isBlockDevice = function() {
    return false;
  };
  Stats.prototype.isCharacterDevice = function() {
    return false;
  };
  Stats.prototype.isFIFO = function() {
    return false;
  };
  Stats.prototype.isSocket = function() {
    return false;
  };

  // --- Node.js fs: Dirent ---

  function Dirent(name, isFile, isDir, isSymlink) {
    this.name = name;
    this._isFile = isFile;
    this._isDir = isDir;
    this._isSymlink = isSymlink;
  }

  Dirent.prototype.isFile = function() {
    return this._isFile;
  };
  Dirent.prototype.isDirectory = function() {
    return this._isDir;
  };
  Dirent.prototype.isSymbolicLink = function() {
    return this._isSymlink;
  };
  Dirent.prototype.isBlockDevice = function() {
    return false;
  };
  Dirent.prototype.isCharacterDevice = function() {
    return false;
  };
  Dirent.prototype.isFIFO = function() {
    return false;
  };
  Dirent.prototype.isSocket = function() {
    return false;
  };

  // --- Node.js fs Synchronous Methods ---

  const fs = {};

  fs.Stats = Stats;
  fs.Dirent = Dirent;

  fs.readFileSync = function(path, options) {
    let encoding = null;
    if (typeof options === "string") {
      encoding = options;
    } else if (options && typeof options === "object") {
      encoding = options.encoding || null;
    }
    return fsBinding.readFile(path, encoding);
  };

  fs.writeFileSync = function(path, data, options) {
    let append = false;
    if (options && typeof options === "object") {
      if (options.flag === "a" || options.flag === "a+") {
        append = true;
      }
    }
    fsBinding.writeFile(path, data, append);
  };

  fs.appendFileSync = function(path, data, options) {
    fsBinding.writeFile(path, data, true);
  };

  fs.statSync = function(path, options) {
    const raw = fsBinding.stat(path, false);
    return new Stats(raw);
  };

  fs.lstatSync = function(path, options) {
    const raw = fsBinding.stat(path, true);
    return new Stats(raw);
  };

  fs.existsSync = function(path) {
    return fsBinding.exists(path);
  };

  fs.readdirSync = function(path, options) {
    let withTypes = false;
    if (options && typeof options === "object" && options.withFileTypes) {
      withTypes = true;
    }
    const raw = fsBinding.readdir(path, withTypes);
    if (!withTypes) {
      return Array.from(raw);
    }
    const result = [];
    for (let i = 0; i < raw.length; i++) {
      const e = raw[i];
      result.push(new Dirent(e.name, e.isFile, e.isDirectory, e.isSymbolicLink));
    }
    return result;
  };

  fs.mkdirSync = function(path, options) {
    let recursive = false;
    if (typeof options === "boolean") {
      recursive = options;
    } else if (options && typeof options === "object" && options.recursive) {
      recursive = true;
    }
    fsBinding.mkdir(path, recursive);
  };

  fs.rmSync = function(path, options) {
    let recursive = false;
    let force = false;
    if (options && typeof options === "object") {
      recursive = !!options.recursive;
      force = !!options.force;
    }
    fsBinding.rm(path, recursive, force);
  };

  fs.rmdirSync = function(path, options) {
    if (options && options.recursive) {
      fs.rmSync(path, options);
      return;
    }
    fsBinding.rmdir(path);
  };

  fs.unlinkSync = function(path) {
    fsBinding.unlink(path);
  };

  fs.renameSync = function(oldPath, newPath) {
    fsBinding.rename(oldPath, newPath);
  };

  fs.copyFileSync = function(src, dest) {
    fsBinding.copyFile(src, dest);
  };

  fs.truncateSync = function(path, len) {
    fsBinding.truncate(path, len || 0);
  };

  // --- Node.js fs: Callback API ---

  function wrapCallback(fn, args, callback) {
    Promise.resolve()
      .then(function() {
        return fn();
      })
      .then(function(res) {
        if (isFunction(callback)) {
          callback(null, res);
        }
      })
      .catch(function(err) {
        if (isFunction(callback)) {
          callback(err);
        }
      });
  }

  fs.readFile = function(path, options, callback) {
    if (isFunction(options)) {
      callback = options;
      options = null;
    }
    wrapCallback(function() {
      return fs.readFileSync(path, options);
    }, null, callback);
  };

  fs.writeFile = function(path, data, options, callback) {
    if (isFunction(options)) {
      callback = options;
      options = null;
    }
    wrapCallback(function() {
      return fs.writeFileSync(path, data, options);
    }, null, callback);
  };

  fs.appendFile = function(path, data, options, callback) {
    if (isFunction(options)) {
      callback = options;
      options = null;
    }
    wrapCallback(function() {
      return fs.appendFileSync(path, data, options);
    }, null, callback);
  };

  fs.stat = function(path, options, callback) {
    if (isFunction(options)) {
      callback = options;
      options = null;
    }
    wrapCallback(function() {
      return fs.statSync(path, options);
    }, null, callback);
  };

  fs.lstat = function(path, options, callback) {
    if (isFunction(options)) {
      callback = options;
      options = null;
    }
    wrapCallback(function() {
      return fs.lstatSync(path, options);
    }, null, callback);
  };

  fs.readdir = function(path, options, callback) {
    if (isFunction(options)) {
      callback = options;
      options = null;
    }
    wrapCallback(function() {
      return fs.readdirSync(path, options);
    }, null, callback);
  };

  fs.mkdir = function(path, options, callback) {
    if (isFunction(options)) {
      callback = options;
      options = null;
    }
    wrapCallback(function() {
      return fs.mkdirSync(path, options);
    }, null, callback);
  };

  fs.rm = function(path, options, callback) {
    if (isFunction(options)) {
      callback = options;
      options = null;
    }
    wrapCallback(function() {
      return fs.rmSync(path, options);
    }, null, callback);
  };

  fs.rmdir = function(path, options, callback) {
    if (isFunction(options)) {
      callback = options;
      options = null;
    }
    wrapCallback(function() {
      return fs.rmdirSync(path, options);
    }, null, callback);
  };

  fs.unlink = function(path, callback) {
    wrapCallback(function() {
      return fs.unlinkSync(path);
    }, null, callback);
  };

  fs.rename = function(oldPath, newPath, callback) {
    wrapCallback(function() {
      return fs.renameSync(oldPath, newPath);
    }, null, callback);
  };

  fs.copyFile = function(src, dest, callback) {
    wrapCallback(function() {
      return fs.copyFileSync(src, dest);
    }, null, callback);
  };

  fs.truncate = function(path, len, callback) {
    if (isFunction(len)) {
      callback = len;
      len = 0;
    }
    wrapCallback(function() {
      return fs.truncateSync(path, len);
    }, null, callback);
  };

  // --- Node.js fs: Streams ---

  fs.createReadStream = function(path, options) {
    options = options || {};
    const chunkSize = options.highWaterMark || 64 * 1024;
    let position = options.start || 0;
    const end = typeof options.end === "number" ? options.end : Infinity;

    return new ReadableStream({
      pull: function(controller) {
        if (position > end) {
          controller.close();
          return;
        }
        const bytesToRead = Math.min(chunkSize, end - position + 1);
        const chunk = fsBinding.readChunk(path, position, bytesToRead);
        if (!chunk || chunk.byteLength === 0) {
          controller.close();
          return;
        }
        position += chunk.byteLength;
        controller.enqueue(chunk);
      }
    });
  };

  fs.createWriteStream = function(path, options) {
    options = options || {};
    let position = 0;
    if (options.flags === "a") {
      position = -1; // append at end
    } else {
      fsBinding.writeFile(path, "", false); // truncate / create
    }

    return new WritableStream({
      write: function(chunk) {
        const written = fsBinding.writeChunk(path, position, chunk);
        if (position >= 0) {
          position += written;
        }
      }
    });
  };

  // --- Node.js fs.promises ---

  const promises = {
    readFile: function(path, options) {
      return Promise.resolve().then(function() {
        return fs.readFileSync(path, options);
      });
    },
    writeFile: function(path, data, options) {
      return Promise.resolve().then(function() {
        return fs.writeFileSync(path, data, options);
      });
    },
    appendFile: function(path, data, options) {
      return Promise.resolve().then(function() {
        return fs.appendFileSync(path, data, options);
      });
    },
    stat: function(path, options) {
      return Promise.resolve().then(function() {
        return fs.statSync(path, options);
      });
    },
    lstat: function(path, options) {
      return Promise.resolve().then(function() {
        return fs.lstatSync(path, options);
      });
    },
    readdir: function(path, options) {
      return Promise.resolve().then(function() {
        return fs.readdirSync(path, options);
      });
    },
    mkdir: function(path, options) {
      return Promise.resolve().then(function() {
        return fs.mkdirSync(path, options);
      });
    },
    rm: function(path, options) {
      return Promise.resolve().then(function() {
        return fs.rmSync(path, options);
      });
    },
    rmdir: function(path, options) {
      return Promise.resolve().then(function() {
        return fs.rmdirSync(path, options);
      });
    },
    unlink: function(path) {
      return Promise.resolve().then(function() {
        return fs.unlinkSync(path);
      });
    },
    rename: function(oldPath, newPath) {
      return Promise.resolve().then(function() {
        return fs.renameSync(oldPath, newPath);
      });
    },
    copyFile: function(src, dest) {
      return Promise.resolve().then(function() {
        return fs.copyFileSync(src, dest);
      });
    },
    truncate: function(path, len) {
      return Promise.resolve().then(function() {
        return fs.truncateSync(path, len);
      });
    },
    access: function(path) {
      return Promise.resolve().then(function() {
        if (!fs.existsSync(path)) {
          const err = new Error("ENOENT: no such file or directory, access '" + path + "'");
          err.code = "ENOENT";
          throw err;
        }
      });
    }
  };

  fs.promises = promises;

  // --- Self-contained File implementation for FileSystemFileHandle.getFile() ---

  function FileShim(bits, name, options) {
    options = options || {};
    this.name = String(name);
    this.lastModified = options.lastModified || Date.now();
    this.type = options.type || "";

    let totalLength = 0;
    const parts = [];
    if (bits && bits.length) {
      for (let i = 0; i < bits.length; i++) {
        const b = bits[i];
        let chunk;
        if (typeof b === "string") {
          chunk = new TextEncoder().encode(b);
        } else if (b instanceof Uint8Array) {
          chunk = b;
        } else if (b instanceof ArrayBuffer) {
          chunk = new Uint8Array(b);
        } else if (b && b.buffer instanceof ArrayBuffer) {
          chunk = new Uint8Array(b.buffer, b.byteOffset, b.byteLength);
        } else {
          chunk = new TextEncoder().encode(String(b));
        }
        parts.push(chunk);
        totalLength += chunk.byteLength;
      }
    }
    const combined = new Uint8Array(totalLength);
    let offset = 0;
    for (let i = 0; i < parts.length; i++) {
      combined.set(parts[i], offset);
      offset += parts[i].byteLength;
    }
    this._bytes = combined;
    this.size = combined.byteLength;
  }

  FileShim.prototype.arrayBuffer = function() {
    const bytes = this._bytes;
    return Promise.resolve().then(function() {
      return bytes.buffer.slice(bytes.byteOffset, bytes.byteOffset + bytes.byteLength);
    });
  };

  FileShim.prototype.text = function() {
    const bytes = this._bytes;
    return Promise.resolve().then(function() {
      return new TextDecoder().decode(bytes);
    });
  };

  FileShim.prototype.stream = function() {
    const bytes = this._bytes;
    return new ReadableStream({
      start: function(controller) {
        controller.enqueue(bytes);
        controller.close();
      }
    });
  };

  FileShim.prototype.slice = function(start, end, contentType) {
    const len = this._bytes.byteLength;
    let s = typeof start === "number" ? (start < 0 ? Math.max(len + start, 0) : Math.min(start, len)) : 0;
    let e = typeof end === "number" ? (end < 0 ? Math.max(len + end, 0) : Math.min(end, len)) : len;
    const span = Math.max(e - s, 0);
    const sub = this._bytes.subarray(s, s + span);
    return new FileShim([sub], this.name, {
      lastModified: this.lastModified,
      type: contentType || this.type
    });
  };

  // --- WHATWG File System Standard Handles (fs.spec.whatwg.org) ---

  function FileSystemHandle(kind, name) {
    this.kind = kind;
    this.name = name;
  }

  FileSystemHandle.prototype.isSameEntry = function(other) {
    const self = this;
    return Promise.resolve().then(function() {
      if (!other || !(other instanceof FileSystemHandle)) {
        return false;
      }
      return self.kind === other.kind && self._path === other._path;
    });
  };

  function FileSystemFileHandle(name, path) {
    FileSystemHandle.call(this, "file", name);
    this._path = path;
  }
  FileSystemFileHandle.prototype = Object.create(FileSystemHandle.prototype);
  FileSystemFileHandle.prototype.constructor = FileSystemFileHandle;

  FileSystemFileHandle.prototype.getFile = function() {
    const self = this;
    return Promise.resolve().then(function() {
      const st = fsBinding.stat(self._path, false);
      const bytes = fsBinding.readFile(self._path, null);
      const FileCtor = typeof globalThis.File === "function" ? globalThis.File : FileShim;
      return new FileCtor([bytes], self.name, { lastModified: st.mtimeMs });
    });
  };

  FileSystemFileHandle.prototype.createWritable = function(options) {
    const self = this;
    return Promise.resolve().then(function() {
      options = options || {};
      if (!options.keepExistingData) {
        fsBinding.writeFile(self._path, "", false);
      }
      return new FileSystemWritableFileStream(self._path);
    });
  };

  function FileSystemWritableFileStream(path) {
    const self = this;
    this._path = path;
    this._position = 0;

    const underlyingSink = {
      write: function(chunk) {
        return self._doWrite(chunk);
      },
      close: function() {
        return Promise.resolve();
      },
      abort: function() {
        return Promise.resolve();
      }
    };

    WritableStream.call(this, underlyingSink);
  }
  FileSystemWritableFileStream.prototype = Object.create(WritableStream.prototype);
  FileSystemWritableFileStream.prototype.constructor = FileSystemWritableFileStream;

  FileSystemWritableFileStream.prototype._doWrite = function(data) {
    const self = this;
    return Promise.resolve().then(function() {
      if (data && typeof data === "object" && typeof data.type === "string") {
        if (data.type === "write") {
          let pos = self._position;
          if (typeof data.position === "number") {
            pos = data.position;
          }
          const written = fsBinding.writeChunk(self._path, pos, data.data);
          self._position = pos + written;
          return;
        }
        if (data.type === "seek") {
          self._position = data.position;
          return;
        }
        if (data.type === "truncate") {
          fsBinding.truncate(self._path, data.size || 0);
          if (self._position > (data.size || 0)) {
            self._position = data.size || 0;
          }
          return;
        }
      }
      const written = fsBinding.writeChunk(self._path, self._position, data);
      self._position += written;
    });
  };

  FileSystemWritableFileStream.prototype.write = function(data) {
    const writer = this.getWriter();
    return writer.write(data).then(function() {
      writer.releaseLock();
    });
  };

  FileSystemWritableFileStream.prototype.seek = function(position) {
    return this.write({ type: "seek", position: position });
  };

  FileSystemWritableFileStream.prototype.truncate = function(size) {
    return this.write({ type: "truncate", size: size });
  };

  function FileSystemDirectoryHandle(name, path) {
    FileSystemHandle.call(this, "directory", name);
    this._path = path;
  }
  FileSystemDirectoryHandle.prototype = Object.create(FileSystemHandle.prototype);
  FileSystemDirectoryHandle.prototype.constructor = FileSystemDirectoryHandle;

  FileSystemDirectoryHandle.prototype.getFileHandle = function(name, options) {
    const self = this;
    return Promise.resolve().then(function() {
      validatePathName(name);
      options = options || {};
      const subPath = joinPath(self._path, name);
      if (options.create) {
        if (!fsBinding.exists(subPath)) {
          fsBinding.writeFile(subPath, "", false);
        }
      }
      const st = fsBinding.stat(subPath, false);
      if (st.isDirectory) {
        const err = new TypeError("Entry '" + name + "' is a directory, not a file");
        err.name = "TypeMismatchError";
        throw err;
      }
      return new FileSystemFileHandle(name, subPath);
    });
  };

  FileSystemDirectoryHandle.prototype.getDirectoryHandle = function(name, options) {
    const self = this;
    return Promise.resolve().then(function() {
      validatePathName(name);
      options = options || {};
      const subPath = joinPath(self._path, name);
      if (options.create) {
        if (!fsBinding.exists(subPath)) {
          fsBinding.mkdir(subPath, false);
        }
      }
      const st = fsBinding.stat(subPath, false);
      if (!st.isDirectory) {
        const err = new TypeError("Entry '" + name + "' is a file, not a directory");
        err.name = "TypeMismatchError";
        throw err;
      }
      return new FileSystemDirectoryHandle(name, subPath);
    });
  };

  FileSystemDirectoryHandle.prototype.removeEntry = function(name, options) {
    const self = this;
    return Promise.resolve().then(function() {
      validatePathName(name);
      options = options || {};
      const subPath = joinPath(self._path, name);
      const recursive = !!options.recursive;
      fsBinding.rm(subPath, recursive, false);
    });
  };

  FileSystemDirectoryHandle.prototype.resolve = function(possibleDescendant) {
    const self = this;
    return Promise.resolve().then(function() {
      if (!possibleDescendant || !possibleDescendant._path) {
        return null;
      }
      if (possibleDescendant._path === self._path) {
        return [];
      }
      const prefix = self._path.endsWith("/") || self._path.endsWith("\\") ? self._path : self._path + "/";
      if (!possibleDescendant._path.startsWith(prefix)) {
        return null;
      }
      const rest = possibleDescendant._path.substring(prefix.length);
      return rest.split(/[\/\\]+/);
    });
  };

  FileSystemDirectoryHandle.prototype.entries = function() {
    const self = this;
    let index = 0;
    let list = null;

    return {
      [Symbol.asyncIterator]: function() {
        return this;
      },
      next: function() {
        return Promise.resolve().then(function() {
          if (list === null) {
            const raw = fsBinding.readdir(self._path, true);
            list = [];
            for (let i = 0; i < raw.length; i++) {
              const ent = raw[i];
              const subPath = joinPath(self._path, ent.name);
              const handle = ent.isDirectory
                ? new FileSystemDirectoryHandle(ent.name, subPath)
                : new FileSystemFileHandle(ent.name, subPath);
              list.push([ent.name, handle]);
            }
          }
          if (index < list.length) {
            const value = list[index++];
            return { value: value, done: false };
          }
          return { value: undefined, done: true };
        });
      }
    };
  };

  FileSystemDirectoryHandle.prototype.values = function() {
    const iter = this.entries();
    return {
      [Symbol.asyncIterator]: function() {
        return this;
      },
      next: function() {
        return iter.next().then(function(step) {
          if (step.done) {
            return step;
          }
          return { value: step.value[1], done: false };
        });
      }
    };
  };

  FileSystemDirectoryHandle.prototype.keys = function() {
    const iter = this.entries();
    return {
      [Symbol.asyncIterator]: function() {
        return this;
      },
      next: function() {
        return iter.next().then(function(step) {
          if (step.done) {
            return step;
          }
          return { value: step.value[0], done: false };
        });
      }
    };
  };

  FileSystemDirectoryHandle.prototype[Symbol.asyncIterator] = FileSystemDirectoryHandle.prototype.entries;

  // Static entry points
  FileSystemDirectoryHandle.fromPath = function(path) {
    const name = path.replace(/[\/\\]+$/, "").split(/[\/\\]/).pop() || "";
    return new FileSystemDirectoryHandle(name, path);
  };

  FileSystemFileHandle.fromPath = function(path) {
    const name = path.split(/[\/\\]/).pop() || "";
    return new FileSystemFileHandle(name, path);
  };

  // --- Exports ---

  exports.fs = fs;
  exports.promises = promises;
  exports.FileSystemHandle = FileSystemHandle;
  exports.FileSystemFileHandle = FileSystemFileHandle;
  exports.FileSystemDirectoryHandle = FileSystemDirectoryHandle;
  exports.FileSystemWritableFileStream = FileSystemWritableFileStream;

  if (typeof globalThis !== "undefined") {
    globalThis.fs = fs;
    globalThis.FileSystemHandle = FileSystemHandle;
    globalThis.FileSystemFileHandle = FileSystemFileHandle;
    globalThis.FileSystemDirectoryHandle = FileSystemDirectoryHandle;
    globalThis.FileSystemWritableFileStream = FileSystemWritableFileStream;
    if (typeof globalThis.storage === "undefined") {
      globalThis.storage = {
        getDirectory: function() {
          return Promise.resolve(FileSystemDirectoryHandle.fromPath("/tmp"));
        }
      };
    }
    if (typeof globalThis.navigator !== "undefined" && typeof globalThis.navigator.storage === "undefined") {
      globalThis.navigator.storage = globalThis.storage;
    }
  }
})();
