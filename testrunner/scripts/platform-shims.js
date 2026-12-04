var GLOBAL = {
    isWindow: function () {
        return false;
    },
    isWorker: function () {
        return true;
    },
    isShadowRealm: function () {
        return false;
    }
};

// setTimeout and clearTimeout are provided by the Java test harness
// (see MinimalTimers), which fires pending timers with real wall-clock
// deadlines once the test script and the first microtask drain are done.

var __domExceptionCodes = {
    IndexSizeError: 1,
    DOMStringSizeError: 2,
    HierarchyRequestError: 3,
    WrongDocumentError: 4,
    InvalidCharacterError: 5,
    NoDataAllowedError: 6,
    NoModificationAllowedError: 7,
    NotFoundError: 8,
    NotSupportedError: 9,
    InUseAttributeError: 10,
    InvalidStateError: 11,
    SyntaxError: 12,
    InvalidModificationError: 13,
    NamespaceError: 14,
    InvalidAccessError: 15,
    ValidationError: 16,
    TypeMismatchError: 17,
    SecurityError: 18,
    NetworkError: 19,
    AbortError: 20,
    URLMismatchError: 21,
    QuotaExceededError: 22,
    TimeoutError: 23,
    InvalidNodeTypeError: 24,
    DataCloneError: 25
};

var DOMException = function (message, name) {
    var err = new Error(message);
    err.name = name || "Error";
    err.code = __domExceptionCodes[err.name] || 0;
    // Give the instance the DOMException prototype chain (per the spec,
    // DOMException inherits from Error) so that `instanceof DOMException`
    // and `instanceof Error` both work.
    Object.setPrototypeOf(err, DOMException.prototype);
    return err;
};

DOMException.prototype = Object.create(Error.prototype);
DOMException.prototype.constructor = DOMException;

var __domExceptionConstants = [
    ["INDEX_SIZE_ERR", 1],
    ["DOMSTRING_SIZE_ERR", 2],
    ["HIERARCHY_REQUEST_ERR", 3],
    ["WRONG_DOCUMENT_ERR", 4],
    ["INVALID_CHARACTER_ERR", 5],
    ["NO_DATA_ALLOWED_ERR", 6],
    ["NO_MODIFICATION_ALLOWED_ERR", 7],
    ["NOT_FOUND_ERR", 8],
    ["NOT_SUPPORTED_ERR", 9],
    ["INUSE_ATTRIBUTE_ERR", 10],
    ["INVALID_STATE_ERR", 11],
    ["SYNTAX_ERR", 12],
    ["INVALID_MODIFICATION_ERR", 13],
    ["NAMESPACE_ERR", 14],
    ["INVALID_ACCESS_ERR", 15],
    ["VALIDATION_ERR", 16],
    ["TYPE_MISMATCH_ERR", 17],
    ["SECURITY_ERR", 18],
    ["NETWORK_ERR", 19],
    ["ABORT_ERR", 20],
    ["URL_MISMATCH_ERR", 21],
    ["QUOTA_EXCEEDED_ERR", 22],
    ["TIMEOUT_ERR", 23],
    ["INVALID_NODE_TYPE_ERR", 24],
    ["DATA_CLONE_ERR", 25]
];

for (var __i = 0; __i < __domExceptionConstants.length; __i++) {
    Object.defineProperty(DOMException, __domExceptionConstants[__i][0], {
        value: __domExceptionConstants[__i][1],
        writable: true,
        enumerable: true,
        configurable: true
    });
}

// A minimal AbortSignal / AbortController, sufficient for the parts of
// the standards implemented here (the WHATWG "AbortController" standard):
// construction, the signal's aborted/reason attributes, abort(reason)
// with the DOMException default, the AbortSignal.abort() static, and
// "abort" event listeners (which the spec requires to run synchronously
// when the signal is aborted).
//
// Genuine signal instances are branded (via brandSymbol) so that
// implementations can distinguish them from lookalikes such as
// Object.create(AbortSignal.prototype).
var AbortSignal = function () {
    this._aborted = false;
    this._reason = undefined;
    this._listeners = [];
    this[AbortSignal.brandSymbol] = true;
};

AbortSignal.brandSymbol = Symbol("AbortSignal brand");

Object.defineProperty(AbortSignal.prototype, "aborted", {
    get: function () {
        return this._aborted;
    },
    enumerable: false,
    configurable: true
});

Object.defineProperty(AbortSignal.prototype, "reason", {
    get: function () {
        return this._reason;
    },
    enumerable: false,
    configurable: true
});

AbortSignal.prototype.addEventListener = function (type, listener) {
    if (type === "abort") {
        this._listeners.push(listener);
    }
};

AbortSignal.prototype.removeEventListener = function (type, listener) {
    if (type !== "abort") {
        return;
    }
    var i = this._listeners.indexOf(listener);
    if (i >= 0) {
        this._listeners.splice(i, 1);
    }
};

var AbortController = function () {
    this._signal = new AbortSignal();
};

Object.defineProperty(AbortController.prototype, "signal", {
    get: function () {
        return this._signal;
    },
    enumerable: false,
    configurable: true
});

AbortSignal.abort = function (reason) {
    var controller = new AbortController();
    controller.abort(reason);
    return controller.signal;
};

AbortController.prototype.abort = function (reason) {
    var signal = this._signal;
    if (signal._aborted) {
        return;
    }
    signal._aborted = true;
    signal._reason = reason === undefined ?
        new DOMException("The operation was aborted.", "AbortError") : reason;
    var listeners = signal._listeners.slice();
    for (var i = 0; i < listeners.length; i++) {
        listeners[i].call(signal);
    }
};

var structuredClone = function (value, options) {
    var transferList = [];
    var transferSet = new Set();
    if (options !== undefined && options !== null) {
        if (typeof options !== "object" && typeof options !== "function") {
            throw new TypeError("Failed to execute 'structuredClone': options must be an object.");
        }
        var rawTransfer = options.transfer;
        if (rawTransfer !== undefined) {
            if (rawTransfer === null || typeof rawTransfer[Symbol.iterator] !== "function") {
                throw new TypeError("Failed to execute 'structuredClone': transfer is not iterable.");
            }
            var arr = Array.from(rawTransfer);
            for (var i = 0; i < arr.length; i++) {
                var item = arr[i];
                if (!(item instanceof ArrayBuffer) || item.detached || transferSet.has(item)) {
                    throw new DOMException("The object could not be cloned or transferred.", "DataCloneError");
                }
                transferSet.add(item);
                transferList.push(item);
            }
        }
    }

    var viewInfo = null;
    if (ArrayBuffer.isView(value)) {
        if (value.buffer.detached) {
            throw new DOMException("Cannot clone a view of a detached ArrayBuffer.", "DataCloneError");
        }
        viewInfo = {
            viewed: value.buffer,
            byteOffset: value.byteOffset,
            byteLength: value.byteLength,
            isDataView: value instanceof DataView,
            ctor: value.constructor
        };
    }

    var transferredMap = new Map();
    for (var j = 0; j < transferList.length; j++) {
        var buf = transferList[j];
        transferredMap.set(buf, buf.transfer());
    }

    if (value === undefined || value === null ||
        typeof value === "boolean" || typeof value === "number" || typeof value === "string") {
        return value;
    }
    if (value instanceof ArrayBuffer) {
        if (transferredMap.has(value)) {
            return transferredMap.get(value);
        }
        if (value.detached) {
            throw new DOMException("Cannot clone a detached ArrayBuffer.", "DataCloneError");
        }
        var copy = new ArrayBuffer(value.byteLength);
        new Uint8Array(copy).set(new Uint8Array(value));
        return copy;
    }
    if (viewInfo !== null) {
        var outBuffer;
        if (transferredMap.has(viewInfo.viewed)) {
            outBuffer = transferredMap.get(viewInfo.viewed);
        } else {
            outBuffer = new ArrayBuffer(viewInfo.viewed.byteLength);
            new Uint8Array(outBuffer).set(new Uint8Array(viewInfo.viewed));
        }
        if (viewInfo.isDataView) {
            return new DataView(outBuffer, viewInfo.byteOffset, viewInfo.byteLength);
        }
        return new viewInfo.ctor(
            outBuffer, viewInfo.byteOffset, viewInfo.byteLength / viewInfo.ctor.BYTES_PER_ELEMENT);
    }
    throw new DOMException("The value could not be cloned.", "DataCloneError");
};

var FormData = function () {
    this._entries = [];
};

FormData.prototype.append = function (name, value) {
    this._entries.push([String(name), String(value)]);
};

FormData.prototype.delete = function (name) {
    var key = String(name);
    for (var i = this._entries.length - 1; i >= 0; i--) {
        if (this._entries[i][0] === key) {
            this._entries.splice(i, 1);
        }
    }
};

FormData.prototype.get = function (name) {
    var key = String(name);
    for (var i = 0; i < this._entries.length; i++) {
        if (this._entries[i][0] === key) {
            return this._entries[i][1];
        }
    }
    return null;
};

FormData.prototype.getAll = function (name) {
    var key = String(name);
    var out = [];
    for (var i = 0; i < this._entries.length; i++) {
        if (this._entries[i][0] === key) {
            out.push(this._entries[i][1]);
        }
    }
    return out;
};

FormData.prototype.has = function (name) {
    var key = String(name);
    for (var i = 0; i < this._entries.length; i++) {
        if (this._entries[i][0] === key) {
            return true;
        }
    }
    return false;
};

FormData.prototype.set = function (name, value) {
    var key = String(name);
    var val = String(value);
    var firstIndex = -1;
    for (var i = 0; i < this._entries.length; i++) {
        if (this._entries[i][0] === key) {
            if (firstIndex === -1) {
                this._entries[i][1] = val;
                firstIndex = i;
            } else {
                this._entries.splice(i, 1);
                i--;
            }
        }
    }
    if (firstIndex === -1) {
        this._entries.push([key, val]);
    }
};

FormData.prototype.entries = function () {
    var entries = this._entries;
    var i = 0;
    var iter = {
        next: function () {
            if (i < entries.length) {
                var pair = [entries[i][0], entries[i][1]];
                i++;
                return { value: pair, done: false };
            }
            return { value: undefined, done: true };
        }
    };
    iter[Symbol.iterator] = function () { return this; };
    return iter;
};

FormData.prototype.keys = function () {
    var entries = this._entries;
    var i = 0;
    var iter = {
        next: function () {
            if (i < entries.length) {
                return { value: entries[i++][0], done: false };
            }
            return { value: undefined, done: true };
        }
    };
    iter[Symbol.iterator] = function () { return this; };
    return iter;
};

FormData.prototype.values = function () {
    var entries = this._entries;
    var i = 0;
    var iter = {
        next: function () {
            if (i < entries.length) {
                return { value: entries[i++][1], done: false };
            }
            return { value: undefined, done: true };
        }
    };
    iter[Symbol.iterator] = function () { return this; };
    return iter;
};

FormData.prototype.forEach = function (callback, thisArg) {
    for (var i = 0; i < this._entries.length; i++) {
        callback.call(thisArg, this._entries[i][1], this._entries[i][0], this);
    }
};

FormData.prototype[Symbol.iterator] = FormData.prototype.entries;

// Minimal W3C File API Blob shim for Fetch / FormData / Response.blob() tests.
function __utf8EncodeStr(str) {
    if (typeof TextEncoder === "function") {
        return new TextEncoder().encode(str);
    }
    var bytes = [];
    for (var i = 0; i < str.length; i++) {
        var cp = str.charCodeAt(i);
        if (cp >= 0xd800 && cp <= 0xdbff && i + 1 < str.length) {
            var next = str.charCodeAt(i + 1);
            if (next >= 0xdc00 && next <= 0xdfff) {
                cp = 0x10000 + ((cp - 0xd800) << 10) + (next - 0xdc00);
                i++;
            } else {
                cp = 0xfffd;
            }
        } else if (cp >= 0xd800 && cp <= 0xdfff) {
            cp = 0xfffd;
        }
        if (cp < 0x80) {
            bytes.push(cp);
        } else if (cp < 0x800) {
            bytes.push(0xc0 | (cp >> 6), 0x80 | (cp & 0x3f));
        } else if (cp < 0x10000) {
            bytes.push(0xe0 | (cp >> 12), 0x80 | ((cp >> 6) & 0x3f), 0x80 | (cp & 0x3f));
        } else {
            bytes.push(
                0xf0 | (cp >> 18),
                0x80 | ((cp >> 12) & 0x3f),
                0x80 | ((cp >> 6) & 0x3f),
                0x80 | (cp & 0x3f)
            );
        }
    }
    return new Uint8Array(bytes);
}

var Blob = function (blobParts, options) {
    if (!(this instanceof Blob)) {
        throw new TypeError("Failed to construct 'Blob': Please use the 'new' operator.");
    }
    var chunks = [];
    var totalSize = 0;
    if (blobParts !== undefined) {
        var parts = Array.from(blobParts);
        for (var i = 0; i < parts.length; i++) {
            var part = parts[i];
            var u8;
            if (part instanceof Blob) {
                u8 = part._bytes;
            } else if (part instanceof ArrayBuffer) {
                u8 = new Uint8Array(part);
            } else if (ArrayBuffer.isView(part)) {
                u8 = new Uint8Array(part.buffer, part.byteOffset, part.byteLength);
            } else {
                u8 = __utf8EncodeStr(String(part));
            }
            chunks.push(u8);
            totalSize += u8.byteLength;
        }
    }
    var merged = new Uint8Array(totalSize);
    var offset = 0;
    for (var j = 0; j < chunks.length; j++) {
        merged.set(chunks[j], offset);
        offset += chunks[j].byteLength;
    }
    this._bytes = merged;
    var type = "";
    if (options !== undefined && options !== null && options.type !== undefined) {
        var raw = String(options.type);
        var valid = true;
        for (var k = 0; k < raw.length; k++) {
            var c = raw.charCodeAt(k);
            if (c < 0x20 || c > 0x7e) {
                valid = false;
                break;
            }
        }
        type = valid ? raw.toLowerCase() : "";
    }
    this._type = type;
};

Object.defineProperty(Blob.prototype, "size", {
    get: function () { return this._bytes.byteLength; },
    enumerable: true,
    configurable: true
});

Object.defineProperty(Blob.prototype, "type", {
    get: function () { return this._type; },
    enumerable: true,
    configurable: true
});

Blob.prototype.bytes = function () {
    return Promise.resolve(new Uint8Array(this._bytes));
};

Blob.prototype.arrayBuffer = function () {
    return Promise.resolve(new Uint8Array(this._bytes).buffer);
};

Blob.prototype.text = function () {
    if (typeof TextDecoder === "function") {
        return Promise.resolve(new TextDecoder().decode(this._bytes));
    }
    var out = "";
    for (var i = 0; i < this._bytes.length; i++) {
        out += String.fromCharCode(this._bytes[i]);
    }
    return Promise.resolve(out);
};

Blob.prototype.slice = function (start, end, contentType) {
    var len = this._bytes.byteLength;
    var s = start === undefined ? 0 : Number(start);
    s = s < 0 ? Math.max(len + s, 0) : Math.min(s, len);
    var e = end === undefined ? len : Number(end);
    e = e < 0 ? Math.max(len + e, 0) : Math.min(e, len);
    var span = Math.max(e - s, 0);
    return new Blob([this._bytes.subarray(s, s + span)], {
        type: contentType === undefined ? "" : String(contentType)
    });
};

Blob.prototype.stream = function () {
    var bytes = this._bytes;
    return new ReadableStream({
        type: "bytes",
        start: function (controller) {
            if (bytes.byteLength > 0) {
                controller.enqueue(new Uint8Array(bytes));
            }
            controller.close();
        }
    });
};
