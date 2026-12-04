// WHATWG Fetch standard implementation: Headers, Request, Response, Body, and fetch().
// Runs untranspiled on Rhino: no `class`, no `async`/`await`, no argument
// spread. Prefer `const`/`let` over `var`.

const encodingBinding = getBinding("encoding");
const urlBinding = getBinding("url");
const fetchBinding = getBinding("fetch");
const internalBinding = getBinding("internal");

// ======================================================================
// WebIDL / Infra string & byte helpers
// ======================================================================

function toByteString(value) {
  if (typeof value === "symbol") {
    throw new TypeError("Cannot convert a Symbol value to a ByteString.");
  }
  const str = String(value);
  for (var i = 0; i < str.length; i++) {
    if (str.charCodeAt(i) > 0xff) {
      throw new TypeError("Cannot convert string to ByteString: code point > 255.");
    }
  }
  return str;
}

function toUSVString(value) {
  if (typeof value === "symbol") {
    throw new TypeError("Cannot convert a Symbol value to a USVString.");
  }
  return urlBinding.toUSVString(String(value));
}

function asciiLowercase(str) {
  var out = "";
  for (var i = 0; i < str.length; i++) {
    var c = str.charCodeAt(i);
    if (c >= 0x41 && c <= 0x5a) {
      c += 0x20;
    }
    out += String.fromCharCode(c);
  }
  return out;
}

function asciiUppercase(str) {
  var out = "";
  for (var i = 0; i < str.length; i++) {
    var c = str.charCodeAt(i);
    if (c >= 0x61 && c <= 0x7a) {
      c -= 0x20;
    }
    out += String.fromCharCode(c);
  }
  return out;
}

function isHttpTokenCodePoint(c) {
  return (
    (c >= 0x30 && c <= 0x39) || // 0-9
    (c >= 0x41 && c <= 0x5a) || // A-Z
    (c >= 0x61 && c <= 0x7a) || // a-z
    c === 0x21 || // !
    c === 0x23 || // #
    c === 0x24 || // $
    c === 0x25 || // %
    c === 0x26 || // &
    c === 0x27 || // '
    c === 0x2a || // *
    c === 0x2b || // +
    c === 0x2d || // -
    c === 0x2e || // .
    c === 0x5e || // ^
    c === 0x5f || // _
    c === 0x60 || // `
    c === 0x7c || // |
    c === 0x7e // ~
  );
}

function isHeaderName(name) {
  if (name.length === 0) {
    return false;
  }
  for (var i = 0; i < name.length; i++) {
    if (!isHttpTokenCodePoint(name.charCodeAt(i))) {
      return false;
    }
  }
  return true;
}

function isHttpWhitespace(c) {
  return c === 0x09 || c === 0x0a || c === 0x0d || c === 0x20;
}

function normalizeHeaderValue(potentialValue) {
  var start = 0;
  var end = potentialValue.length;
  while (start < end && isHttpWhitespace(potentialValue.charCodeAt(start))) {
    start++;
  }
  while (end > start && isHttpWhitespace(potentialValue.charCodeAt(end - 1))) {
    end--;
  }
  return potentialValue.substring(start, end);
}

function isHeaderValue(value) {
  for (var i = 0; i < value.length; i++) {
    const c = value.charCodeAt(i);
    if (c === 0x00 || c === 0x0a || c === 0x0d || c > 0xff) {
      return false;
    }
  }
  return true;
}

function isReasonPhrase(value) {
  for (var i = 0; i < value.length; i++) {
    const c = value.charCodeAt(i);
    if (!(c === 0x09 || (c >= 0x20 && c <= 0x7e) || (c >= 0x80 && c <= 0xff))) {
      return false;
    }
  }
  return true;
}

function getBaseURLString() {
  if (typeof globalThis.location === "object" && globalThis.location !== null &&
      typeof globalThis.location.href === "string" && globalThis.location.href.length > 0) {
    return globalThis.location.href;
  }
  return undefined;
}

function parseURLWithBase(input) {
  const base = getBaseURLString();
  return base !== undefined ? new URL(input, base) : new URL(input);
}

// ======================================================================
// Header guards & forbidden header checks
// ======================================================================

const FORBIDDEN_REQUEST_HEADER_NAMES = new Set([
  "accept-charset",
  "accept-encoding",
  "access-control-request-headers",
  "access-control-request-method",
  "connection",
  "content-length",
  "cookie",
  "cookie2",
  "date",
  "dnt",
  "expect",
  "host",
  "keep-alive",
  "origin",
  "referer",
  "set-cookie",
  "te",
  "trailer",
  "transfer-encoding",
  "upgrade",
  "via",
]);

const FORBIDDEN_METHOD_OVERRIDE_HEADERS = new Set([
  "x-http-method-override",
  "x-http-method",
  "x-method-override",
]);

const FORBIDDEN_METHODS = new Set(["connect", "trace", "track"]);

const FORBIDDEN_RESPONSE_HEADER_NAMES = new Set(["set-cookie", "set-cookie2"]);

const STANDARD_METHODS = new Set(["DELETE", "GET", "HEAD", "OPTIONS", "POST", "PUT"]);

function normalizeMethod(method) {
  const upper = asciiUppercase(method);
  if (STANDARD_METHODS.has(upper)) {
    return upper;
  }
  return method;
}

function isForbiddenMethod(method) {
  return FORBIDDEN_METHODS.has(asciiLowercase(method));
}

function isForbiddenRequestHeader(name, value) {
  const lowerName = asciiLowercase(name);
  if (FORBIDDEN_REQUEST_HEADER_NAMES.has(lowerName)) {
    return true;
  }
  if (lowerName.startsWith("proxy-") || lowerName.startsWith("sec-")) {
    return true;
  }
  if (FORBIDDEN_METHOD_OVERRIDE_HEADERS.has(lowerName)) {
    const parts = String(value).split(",");
    for (var i = 0; i < parts.length; i++) {
      const token = asciiLowercase(normalizeHeaderValue(parts[i]));
      if (FORBIDDEN_METHODS.has(token)) {
        return true;
      }
    }
  }
  return false;
}

function isForbiddenResponseHeaderName(name) {
  return FORBIDDEN_RESPONSE_HEADER_NAMES.has(asciiLowercase(name));
}

function isCorsUnsafeRequestHeaderByte(c) {
  return (c < 0x20 && c !== 0x09) || c === 0x7f ||
    c === 0x22 || c === 0x28 || c === 0x29 || c === 0x3a ||
    c === 0x3c || c === 0x3e || c === 0x3f || c === 0x40 ||
    c === 0x5b || c === 0x5c || c === 0x5d || c === 0x7b ||
    c === 0x7d;
}

function isCorsSafelistedRequestHeader(name, value) {
  if (value.length > 128) {
    return false;
  }
  const lower = asciiLowercase(name);
  if (lower === "accept") {
    for (var i = 0; i < value.length; i++) {
      if (isCorsUnsafeRequestHeaderByte(value.charCodeAt(i))) {
        return false;
      }
    }
    return true;
  }
  if (lower === "accept-language" || lower === "content-language") {
    for (var j = 0; j < value.length; j++) {
      const c = value.charCodeAt(j);
      const safe =
        (c >= 0x30 && c <= 0x39) ||
        (c >= 0x41 && c <= 0x5a) ||
        (c >= 0x61 && c <= 0x7a) ||
        c === 0x20 || c === 0x2a || c === 0x2c ||
        c === 0x2d || c === 0x2e || c === 0x3b || c === 0x3d;
      if (!safe) {
        return false;
      }
    }
    return true;
  }
  if (lower === "content-type") {
    for (var k = 0; k < value.length; k++) {
      if (isCorsUnsafeRequestHeaderByte(value.charCodeAt(k))) {
        return false;
      }
    }
    const semi = value.indexOf(";");
    const essence = asciiLowercase(
      normalizeHeaderValue(semi === -1 ? value : value.substring(0, semi))
    );
    return (
      essence === "application/x-www-form-urlencoded" ||
      essence === "multipart/form-data" ||
      essence === "text/plain"
    );
  }
  return false;
}

function isNoCorsSafelistedRequestHeaderName(name) {
  const lower = asciiLowercase(name);
  return (
    lower === "accept" ||
    lower === "accept-language" ||
    lower === "content-language" ||
    lower === "content-type"
  );
}

// ======================================================================
// Header list operations
// ======================================================================

const kHeaderList = Symbol("headerList");
const kGuard = Symbol("guard");

function isHeaders(object) {
  return object !== null && typeof object === "object" && object[kHeaderList] !== undefined;
}

function cloneHeaderList(list) {
  const copy = [];
  for (var i = 0; i < list.length; i++) {
    copy.push([list[i][0], list[i][1]]);
  }
  return copy;
}

function headerListContains(list, name) {
  const lower = asciiLowercase(name);
  for (var i = 0; i < list.length; i++) {
    if (asciiLowercase(list[i][0]) === lower) {
      return true;
    }
  }
  return false;
}

function headerListGet(list, name) {
  const lower = asciiLowercase(name);
  var result = null;
  for (var i = 0; i < list.length; i++) {
    if (asciiLowercase(list[i][0]) === lower) {
      if (result === null) {
        result = list[i][1];
      } else {
        result += ", " + list[i][1];
      }
    }
  }
  return result;
}

function headerListAppend(list, name, value) {
  const lower = asciiLowercase(name);
  for (var i = 0; i < list.length; i++) {
    if (asciiLowercase(list[i][0]) === lower) {
      name = list[i][0];
      break;
    }
  }
  list.push([name, value]);
}

function headerListDelete(list, name) {
  const lower = asciiLowercase(name);
  for (var i = list.length - 1; i >= 0; i--) {
    if (asciiLowercase(list[i][0]) === lower) {
      list.splice(i, 1);
    }
  }
}

function headerListSet(list, name, value) {
  const lower = asciiLowercase(name);
  var firstIndex = -1;
  for (var i = 0; i < list.length; i++) {
    if (asciiLowercase(list[i][0]) === lower) {
      if (firstIndex === -1) {
        list[i][1] = value;
        firstIndex = i;
      } else {
        list.splice(i, 1);
        i--;
      }
    }
  }
  if (firstIndex === -1) {
    list.push([name, value]);
  }
}

function headerListSortAndCombine(list) {
  const headers = [];
  const combined = new Map();
  const setCookies = [];
  for (var i = 0; i < list.length; i++) {
    const name = asciiLowercase(list[i][0]);
    const value = list[i][1];
    if (name === "set-cookie") {
      setCookies.push([name, value]);
    } else if (combined.has(name)) {
      combined.set(name, combined.get(name) + ", " + value);
    } else {
      combined.set(name, value);
    }
  }
  const names = Array.from(combined.keys());
  if (setCookies.length > 0) {
    names.push("set-cookie");
  }
  names.sort();
  for (var j = 0; j < names.length; j++) {
    const n = names[j];
    if (n === "set-cookie") {
      for (var k = 0; k < setCookies.length; k++) {
        headers.push(setCookies[k]);
      }
    } else {
      headers.push([n, combined.get(n)]);
    }
  }
  return headers;
}

function headersValidateAndNormalize(name, value) {
  name = toByteString(name);
  value = normalizeHeaderValue(toByteString(value));
  if (!isHeaderName(name)) {
    throw new TypeError("Invalid header name: " + name);
  }
  if (!isHeaderValue(value)) {
    throw new TypeError("Invalid header value.");
  }
  return [name, value];
}

function headersAppend(headers, name, value) {
  const normalized = headersValidateAndNormalize(name, value);
  name = normalized[0];
  value = normalized[1];
  const guard = headers[kGuard];
  if (guard === "immutable") {
    throw new TypeError("Headers are immutable.");
  }
  if (guard === "request" && isForbiddenRequestHeader(name, value)) {
    return;
  }
  if (guard === "request-no-cors") {
    var temporaryValue = headerListGet(headers[kHeaderList], name);
    if (temporaryValue === null) {
      temporaryValue = value;
    } else {
      temporaryValue += ", " + value;
    }
    if (!isCorsSafelistedRequestHeader(name, temporaryValue)) {
      return;
    }
  }
  if (guard === "response" && isForbiddenResponseHeaderName(name)) {
    return;
  }
  headerListAppend(headers[kHeaderList], name, value);
}

function headersRemovePrivilegedNoCorsHeaders(headers) {
  headerListDelete(headers[kHeaderList], "range");
}

function headersFill(headers, init) {
  if (init === undefined) {
    return;
  }
  if (init === null || (typeof init !== "object" && typeof init !== "function")) {
    throw new TypeError("Headers init must be an object or sequence.");
  }
  const iteratorMethod = init[Symbol.iterator];
  if (iteratorMethod !== undefined && iteratorMethod !== null) {
    if (typeof iteratorMethod !== "function") {
      throw new TypeError("Headers init iterator is not callable.");
    }
    const items = Array.from(init);
    for (var i = 0; i < items.length; i++) {
      const entry = items[i];
      if (entry === null || typeof entry !== "object") {
        throw new TypeError("Header entry must be a sequence of length 2.");
      }
      const pair = Array.from(entry);
      if (pair.length !== 2) {
        throw new TypeError("Header entry must have exactly 2 elements.");
      }
      headersAppend(headers, pair[0], pair[1]);
    }
  } else {
    const pairs = [];
    const keys = Reflect.ownKeys(init);
    for (var j = 0; j < keys.length; j++) {
      const key = keys[j];
      const desc = Object.getOwnPropertyDescriptor(init, key);
      if (desc !== undefined && desc.enumerable) {
        const typedKey = toByteString(key);
        const typedValue = toByteString(init[key]);
        pairs.push([typedKey, typedValue]);
      }
    }
    for (var k = 0; k < pairs.length; k++) {
      headersAppend(headers, pairs[k][0], pairs[k][1]);
    }
  }
}

function createHeaders(headerList, guard) {
  const h = Object.create(Headers.prototype);
  h[kHeaderList] = headerList;
  h[kGuard] = guard;
  return h;
}

// ======================================================================
// Headers class
// ======================================================================

function Headers(init) {
  if (!(this instanceof Headers)) {
    throw new TypeError("Failed to construct 'Headers': Please use the 'new' operator.");
  }
  this[kHeaderList] = [];
  this[kGuard] = "none";
  if (init !== undefined) {
    headersFill(this, init);
  }
}

Headers.prototype.append = function (name, value) {
  if (!isHeaders(this)) {
    throw new TypeError("Illegal invocation");
  }
  if (arguments.length < 2) {
    throw new TypeError("Failed to execute 'append' on 'Headers': 2 arguments required.");
  }
  headersAppend(this, name, value);
};

Headers.prototype["delete"] = function (name) {
  if (!isHeaders(this)) {
    throw new TypeError("Illegal invocation");
  }
  if (arguments.length < 1) {
    throw new TypeError("Failed to execute 'delete' on 'Headers': 1 argument required.");
  }
  name = toByteString(name);
  if (!isHeaderName(name)) {
    throw new TypeError("Invalid header name: " + name);
  }
  const guard = this[kGuard];
  if (guard === "immutable") {
    throw new TypeError("Headers are immutable.");
  }
  if (guard === "request" && isForbiddenRequestHeader(name, "")) {
    return;
  }
  if (
    guard === "request-no-cors" &&
    !isNoCorsSafelistedRequestHeaderName(name) &&
    asciiLowercase(name) !== "range"
  ) {
    return;
  }
  if (guard === "response" && isForbiddenResponseHeaderName(name)) {
    return;
  }
  headerListDelete(this[kHeaderList], name);
  if (guard === "request-no-cors") {
    headersRemovePrivilegedNoCorsHeaders(this);
  }
};

Headers.prototype.get = function (name) {
  if (!isHeaders(this)) {
    throw new TypeError("Illegal invocation");
  }
  if (arguments.length < 1) {
    throw new TypeError("Failed to execute 'get' on 'Headers': 1 argument required.");
  }
  name = toByteString(name);
  if (!isHeaderName(name)) {
    throw new TypeError("Invalid header name: " + name);
  }
  return headerListGet(this[kHeaderList], name);
};

Headers.prototype.getSetCookie = function () {
  if (!isHeaders(this)) {
    throw new TypeError("Illegal invocation");
  }
  const list = this[kHeaderList];
  const values = [];
  for (var i = 0; i < list.length; i++) {
    if (asciiLowercase(list[i][0]) === "set-cookie") {
      values.push(list[i][1]);
    }
  }
  return values;
};

Headers.prototype.has = function (name) {
  if (!isHeaders(this)) {
    throw new TypeError("Illegal invocation");
  }
  if (arguments.length < 1) {
    throw new TypeError("Failed to execute 'has' on 'Headers': 1 argument required.");
  }
  name = toByteString(name);
  if (!isHeaderName(name)) {
    throw new TypeError("Invalid header name: " + name);
  }
  return headerListContains(this[kHeaderList], name);
};

Headers.prototype.set = function (name, value) {
  if (!isHeaders(this)) {
    throw new TypeError("Illegal invocation");
  }
  if (arguments.length < 2) {
    throw new TypeError("Failed to execute 'set' on 'Headers': 2 arguments required.");
  }
  const normalized = headersValidateAndNormalize(name, value);
  name = normalized[0];
  value = normalized[1];
  const guard = this[kGuard];
  if (guard === "immutable") {
    throw new TypeError("Headers are immutable.");
  }
  if (guard === "request" && isForbiddenRequestHeader(name, value)) {
    return;
  }
  if (guard === "request-no-cors" && !isCorsSafelistedRequestHeader(name, value)) {
    return;
  }
  if (guard === "response" && isForbiddenResponseHeaderName(name)) {
    return;
  }
  headerListSet(this[kHeaderList], name, value);
  if (guard === "request-no-cors") {
    headersRemovePrivilegedNoCorsHeaders(this);
  }
};

function makeHeadersIterator(headers, kind) {
  var index = 0;
  const iterator = {
    next: function () {
      const pairs = headerListSortAndCombine(headers[kHeaderList]);
      if (index >= pairs.length) {
        return { value: undefined, done: true };
      }
      const pair = pairs[index++];
      if (kind === "key") {
        return { value: pair[0], done: false };
      }
      if (kind === "value") {
        return { value: pair[1], done: false };
      }
      return { value: [pair[0], pair[1]], done: false };
    },
  };
  Object.defineProperty(iterator, Symbol.iterator, {
    value: function () {
      return this;
    },
    enumerable: false,
    writable: true,
    configurable: true,
  });
  return iterator;
}

Headers.prototype.entries = function () {
  if (!isHeaders(this)) {
    throw new TypeError("Illegal invocation");
  }
  return makeHeadersIterator(this, "key+value");
};

Headers.prototype.keys = function () {
  if (!isHeaders(this)) {
    throw new TypeError("Illegal invocation");
  }
  return makeHeadersIterator(this, "key");
};

Headers.prototype.values = function () {
  if (!isHeaders(this)) {
    throw new TypeError("Illegal invocation");
  }
  return makeHeadersIterator(this, "value");
};

Object.defineProperty(Headers.prototype, Symbol.iterator, {
  value: Headers.prototype.entries,
  enumerable: false,
  writable: true,
  configurable: true,
});

Headers.prototype.forEach = function (callback, thisArg) {
  if (!isHeaders(this)) {
    throw new TypeError("Illegal invocation");
  }
  if (typeof callback !== "function") {
    throw new TypeError("Failed to execute 'forEach' on 'Headers': callback is not a function.");
  }
  const pairs = headerListSortAndCombine(this[kHeaderList]);
  for (var i = 0; i < pairs.length; i++) {
    callback.call(thisArg, pairs[i][1], pairs[i][0], this);
  }
};

// ======================================================================
// Body helpers & Body mixin
// ======================================================================

const kBody = Symbol("body");
const kHeaders = Symbol("headers");
const kRequestState = Symbol("requestState");
const kResponseState = Symbol("responseState");

function isBodyObject(object) {
  return object !== null && typeof object === "object" &&
    (object[kRequestState] !== undefined || object[kResponseState] !== undefined);
}

function isBodyUnusable(body) {
  if (body === null) {
    return false;
  }
  return internalBinding.isReadableStreamDisturbed(body.stream) || body.stream.locked;
}

function makeByteStreamFromBytes(bytes) {
  var pulled = false;
  return new ReadableStream({
    type: "bytes",
    pull: function (controller) {
      if (!pulled) {
        pulled = true;
        if (bytes.byteLength > 0) {
          controller.enqueue(new Uint8Array(bytes));
        }
        controller.close();
      }
    },
  });
}

function copyBufferSourceBytes(source) {
  if (source instanceof ArrayBuffer) {
    if (source.detached) {
      throw new TypeError("Cannot extract body from a detached ArrayBuffer.");
    }
    return new Uint8Array(new Uint8Array(source));
  }
  if (ArrayBuffer.isView(source)) {
    if (source.buffer.detached) {
      throw new TypeError("Cannot extract body from a view of a detached ArrayBuffer.");
    }
    return new Uint8Array(
      new Uint8Array(source.buffer, source.byteOffset, source.byteLength)
    );
  }
  throw new TypeError("Invalid BufferSource");
}

function escapeMultipartName(str) {
  return str.replace(/\r/g, "%0D").replace(/\n/g, "%0A").replace(/"/g, "%22");
}

var formBoundaryCounter = 0;

function serializeFormData(formData) {
  formBoundaryCounter++;
  const boundary = "----what4jFormBoundary" + formBoundaryCounter + "_" +
    Math.floor(Math.random() * 1e9);
  var out = "";
  var count = 0;
  for (var entry of formData) {
    count++;
    const name = escapeMultipartName(String(entry[0]));
    const val = String(entry[1]);
    out += "--" + boundary + "\r\n";
    out += "Content-Disposition: form-data; name=\"" + name + "\"\r\n\r\n";
    out += val + "\r\n";
  }
  if (count > 0) {
    out += "--" + boundary + "--\r\n";
  }
  return {
    bytes: encodingBinding.utf8Encode(out),
    contentType: "multipart/form-data; boundary=" + boundary,
  };
}

function extractBody(object, keepalive) {
  if (internalBinding.isReadableStream(object)) {
    if (keepalive) {
      throw new TypeError("Cannot use a ReadableStream body with keepalive.");
    }
    if (object.locked || internalBinding.isReadableStreamDisturbed(object)) {
      throw new TypeError("ReadableStream body is locked or disturbed.");
    }
    return {
      body: { stream: object, source: null, length: null },
      contentType: null,
    };
  }
  if (typeof globalThis.Blob === "function" && object instanceof globalThis.Blob) {
    const stream = typeof object.stream === "function"
      ? object.stream()
      : makeByteStreamFromBytes(object._bytes || new Uint8Array(0));
    const type = object.type ? String(object.type) : "";
    return {
      body: { stream: stream, source: object, length: object.size },
      contentType: type !== "" ? type : null,
    };
  }
  if (object instanceof ArrayBuffer || ArrayBuffer.isView(object)) {
    const bytes = copyBufferSourceBytes(object);
    return {
      body: {
        stream: makeByteStreamFromBytes(bytes),
        source: bytes,
        length: bytes.byteLength,
      },
      contentType: null,
    };
  }
  if (typeof globalThis.FormData === "function" && object instanceof globalThis.FormData) {
    const serialized = serializeFormData(object);
    return {
      body: {
        stream: makeByteStreamFromBytes(serialized.bytes),
        source: serialized.bytes,
        length: serialized.bytes.byteLength,
      },
      contentType: serialized.contentType,
    };
  }
  if (object instanceof URLSearchParams) {
    const bytes = encodingBinding.utf8Encode(object.toString());
    return {
      body: {
        stream: makeByteStreamFromBytes(bytes),
        source: bytes,
        length: bytes.byteLength,
      },
      contentType: "application/x-www-form-urlencoded;charset=UTF-8",
    };
  }
  const usv = toUSVString(object);
  const bytes = encodingBinding.utf8Encode(usv);
  return {
    body: {
      stream: makeByteStreamFromBytes(bytes),
      source: bytes,
      length: bytes.byteLength,
    },
    contentType: "text/plain;charset=UTF-8",
  };
}

function cloneBody(body) {
  if (body === null) {
    return null;
  }
  const branches = internalBinding.tee(body.stream, true);
  body.stream = branches[0];
  return {
    stream: branches[1],
    source: body.source,
    length: body.length,
  };
}

function readAllBytesFromStream(stream) {
  return new Promise(function (resolve, reject) {
    internalBinding.readAllBytes(stream, resolve, reject);
  });
}

function getBodyMimeType(obj) {
  const ct = headerListGet(obj[kHeaders][kHeaderList], "content-type");
  if (ct === null) {
    return "";
  }
  return asciiLowercase(normalizeHeaderValue(ct));
}

function parseMimeEssenceAndParams(contentType) {
  const parts = contentType.split(";");
  const essence = asciiLowercase(normalizeHeaderValue(parts[0]));
  const params = {};
  for (var i = 1; i < parts.length; i++) {
    const eq = parts[i].indexOf("=");
    if (eq !== -1) {
      const k = asciiLowercase(normalizeHeaderValue(parts[i].substring(0, eq)));
      var v = normalizeHeaderValue(parts[i].substring(eq + 1));
      if (v.length >= 2 && v.charAt(0) === "\"" && v.charAt(v.length - 1) === "\"") {
        v = v.substring(1, v.length - 1);
      }
      params[k] = v;
    }
  }
  return { essence: essence, params: params };
}

function parseMultipartFormData(bytes, boundary) {
  if (typeof globalThis.FormData !== "function") {
    throw new TypeError("FormData is not available.");
  }
  const raw = encodingBinding.utf8Decode(bytes);
  const delim = "--" + boundary;
  if (raw.indexOf(delim + "--") === -1) {
    throw new TypeError("Invalid multipart/form-data body: missing closing boundary.");
  }
  const fd = new globalThis.FormData();
  const sections = raw.split(delim);
  for (var i = 1; i < sections.length; i++) {
    var section = sections[i];
    if (section.startsWith("--")) {
      break;
    }
    if (section.startsWith("\r\n")) {
      section = section.substring(2);
    } else if (section.startsWith("\n")) {
      section = section.substring(1);
    }
    var sepIdx = section.indexOf("\r\n\r\n");
    var sepLen = 4;
    if (sepIdx === -1) {
      sepIdx = section.indexOf("\n\n");
      sepLen = 2;
    }
    if (sepIdx === -1) {
      continue;
    }
    const headersPart = section.substring(0, sepIdx);
    var bodyPart = section.substring(sepIdx + sepLen);
    if (bodyPart.endsWith("\r\n")) {
      bodyPart = bodyPart.substring(0, bodyPart.length - 2);
    } else if (bodyPart.endsWith("\n")) {
      bodyPart = bodyPart.substring(0, bodyPart.length - 1);
    }
    const nameMatch = /name="([^"]*)"/.exec(headersPart);
    if (nameMatch !== null) {
      fd.append(nameMatch[1], bodyPart);
    }
  }
  return fd;
}

function convertConsumedBytes(obj, kind, bytes) {
  if (kind === "bytes") {
    return bytes;
  }
  if (kind === "arrayBuffer") {
    return bytes.buffer;
  }
  if (kind === "text") {
    return new TextDecoder("utf-8").decode(bytes);
  }
  if (kind === "json") {
    return JSON.parse(new TextDecoder("utf-8").decode(bytes));
  }
  if (kind === "blob") {
    if (typeof globalThis.Blob !== "function") {
      throw new TypeError("Blob is not supported.");
    }
    return new globalThis.Blob([bytes], { type: getBodyMimeType(obj) });
  }
  if (kind === "formData") {
    const ct = headerListGet(obj[kHeaders][kHeaderList], "content-type");
    if (ct === null) {
      throw new TypeError("Missing Content-Type header for formData().");
    }
    const parsedMime = parseMimeEssenceAndParams(ct);
    if (parsedMime.essence === "application/x-www-form-urlencoded") {
      if (typeof globalThis.FormData !== "function") {
        throw new TypeError("FormData is not supported.");
      }
      const str = encodingBinding.utf8Decode(bytes);
      const pairs = urlBinding.urlencodedParse(str);
      const fd = new globalThis.FormData();
      for (var i = 0; i < pairs.length; i++) {
        fd.append(pairs[i][0], pairs[i][1]);
      }
      return fd;
    }
    if (parsedMime.essence === "multipart/form-data" && parsedMime.params.boundary) {
      return parseMultipartFormData(bytes, parsedMime.params.boundary);
    }
    throw new TypeError("Unsupported Content-Type for formData(): " + ct);
  }
  throw new TypeError("Unknown body consumption type: " + kind);
}

function consumeBody(obj, kind) {
  if (isBodyUnusable(obj[kBody])) {
    return Promise.reject(new TypeError("Body has already been used or locked."));
  }
  if (obj[kBody] === null) {
    return new Promise(function (resolve, reject) {
      try {
        resolve(convertConsumedBytes(obj, kind, new Uint8Array(0)));
      } catch (e) {
        reject(e);
      }
    });
  }
  return new Promise(function (resolve, reject) {
    internalBinding.readAllBytes(
      obj[kBody].stream,
      function (bytes) {
        try {
          resolve(convertConsumedBytes(obj, kind, bytes));
        } catch (e) {
          reject(e);
        }
      },
      reject
    );
  });
}

function installBodyMixin(Ctor) {
  Object.defineProperty(Ctor.prototype, "body", {
    get: function () {
      if (!isBodyObject(this)) {
        throw new TypeError("Illegal invocation");
      }
      return this[kBody] === null ? null : this[kBody].stream;
    },
    enumerable: true,
    configurable: true,
  });

  Object.defineProperty(Ctor.prototype, "bodyUsed", {
    get: function () {
      if (!isBodyObject(this)) {
        throw new TypeError("Illegal invocation");
      }
      return this[kBody] !== null &&
        internalBinding.isReadableStreamDisturbed(this[kBody].stream);
    },
    enumerable: true,
    configurable: true,
  });

  Ctor.prototype.arrayBuffer = function () {
    if (!isBodyObject(this)) {
      return Promise.reject(new TypeError("Illegal invocation"));
    }
    return consumeBody(this, "arrayBuffer");
  };

  Ctor.prototype.bytes = function () {
    if (!isBodyObject(this)) {
      return Promise.reject(new TypeError("Illegal invocation"));
    }
    return consumeBody(this, "bytes");
  };

  Ctor.prototype.text = function () {
    if (!isBodyObject(this)) {
      return Promise.reject(new TypeError("Illegal invocation"));
    }
    return consumeBody(this, "text");
  };

  Ctor.prototype.json = function () {
    if (!isBodyObject(this)) {
      return Promise.reject(new TypeError("Illegal invocation"));
    }
    return consumeBody(this, "json");
  };

  Ctor.prototype.blob = function () {
    if (!isBodyObject(this)) {
      return Promise.reject(new TypeError("Illegal invocation"));
    }
    return consumeBody(this, "blob");
  };

  Ctor.prototype.formData = function () {
    if (!isBodyObject(this)) {
      return Promise.reject(new TypeError("Illegal invocation"));
    }
    return consumeBody(this, "formData");
  };
}

// ======================================================================
// Request class
// ======================================================================

const VALID_MODES = new Set(["navigate", "same-origin", "no-cors", "cors"]);
const VALID_CREDENTIALS = new Set(["omit", "same-origin", "include"]);
const VALID_CACHE = new Set([
  "default",
  "no-store",
  "reload",
  "no-cache",
  "force-cache",
  "only-if-cached",
]);
const VALID_REDIRECTS = new Set(["follow", "error", "manual"]);
const VALID_REFERRER_POLICIES = new Set([
  "",
  "no-referrer",
  "no-referrer-when-downgrade",
  "same-origin",
  "origin",
  "strict-origin",
  "origin-when-cross-origin",
  "strict-origin-when-cross-origin",
  "unsafe-url",
]);

function isAbortSignalObj(obj) {
  if (obj === null || typeof obj !== "object") {
    return false;
  }
  if (typeof globalThis.AbortSignal === "function") {
    if (globalThis.AbortSignal.brandSymbol && obj[globalThis.AbortSignal.brandSymbol]) {
      return true;
    }
    if (obj instanceof globalThis.AbortSignal) {
      return true;
    }
  }
  return false;
}

function isRequest(object) {
  return object !== null && typeof object === "object" && object[kRequestState] !== undefined;
}

function Request(input, init) {
  if (!(this instanceof Request)) {
    throw new TypeError("Failed to construct 'Request': Please use the 'new' operator.");
  }
  if (arguments.length < 1) {
    throw new TypeError("Failed to construct 'Request': 1 argument required.");
  }

  if (init !== undefined && init !== null &&
      typeof init !== "object" && typeof init !== "function") {
    throw new TypeError("Failed to construct 'Request': init must be an object.");
  }
  if (init === undefined || init === null) {
    init = {};
  }

  var signal = null;
  var request;
  var fallbackMode = null;

  if (isRequest(input)) {
    const inputState = input[kRequestState];
    if (init.body === undefined && isBodyUnusable(input[kBody])) {
      throw new TypeError("Cannot construct a Request from a Request whose body is unusable.");
    }
    request = {
      method: inputState.method,
      url: inputState.url,
      headerList: cloneHeaderList(input[kHeaders][kHeaderList]),
      destination: inputState.destination,
      referrer: inputState.referrer,
      referrerPolicy: inputState.referrerPolicy,
      mode: inputState.mode === "navigate" ? "same-origin" : inputState.mode,
      credentials: inputState.credentials,
      cache: inputState.cache,
      redirect: inputState.redirect,
      integrity: inputState.integrity,
      keepalive: inputState.keepalive,
    };
    signal = inputState.signal;
  } else {
    const inputStr = toUSVString(input);
    const parsedURL = parseURLWithBase(inputStr);
    if (parsedURL.username !== "" || parsedURL.password !== "") {
      throw new TypeError("Request cannot be constructed from a URL that includes credentials.");
    }
    request = {
      method: "GET",
      url: parsedURL.href,
      headerList: [],
      destination: "",
      referrer: "about:client",
      referrerPolicy: "",
      mode: "cors",
      credentials: "same-origin",
      cache: "default",
      redirect: "follow",
      integrity: "",
      keepalive: false,
    };
    fallbackMode = "cors";
  }

  // Window
  if ("window" in init && init.window !== undefined && init.window !== null) {
    throw new TypeError("Failed to construct 'Request': window must be null.");
  }

  // Referrer & referrerPolicy
  if (init.referrer !== undefined) {
    const refStr = toUSVString(init.referrer);
    if (refStr === "") {
      request.referrer = "no-referrer";
    } else {
      const refURL = parseURLWithBase(refStr);
      request.referrer = refURL.href;
    }
  }
  if (init.referrerPolicy !== undefined) {
    const rp = String(init.referrerPolicy);
    if (!VALID_REFERRER_POLICIES.has(rp)) {
      throw new TypeError("Invalid referrerPolicy: " + rp);
    }
    request.referrerPolicy = rp;
  }

  // Mode
  var mode = init.mode !== undefined ? String(init.mode) : fallbackMode;
  if (mode === "navigate") {
    throw new TypeError("Cannot construct a Request with mode 'navigate'.");
  }
  if (mode !== null) {
    if (!VALID_MODES.has(mode)) {
      throw new TypeError("Invalid RequestMode: " + mode);
    }
    request.mode = mode;
  }

  // Credentials
  if (init.credentials !== undefined) {
    const creds = String(init.credentials);
    if (!VALID_CREDENTIALS.has(creds)) {
      throw new TypeError("Invalid RequestCredentials: " + creds);
    }
    request.credentials = creds;
  }

  // Cache
  if (init.cache !== undefined) {
    const cache = String(init.cache);
    if (!VALID_CACHE.has(cache)) {
      throw new TypeError("Invalid RequestCache: " + cache);
    }
    request.cache = cache;
  }
  if (request.cache === "only-if-cached" && request.mode !== "same-origin") {
    throw new TypeError("'only-if-cached' can be set only with 'same-origin' mode.");
  }

  // Redirect
  if (init.redirect !== undefined) {
    const redirect = String(init.redirect);
    if (!VALID_REDIRECTS.has(redirect)) {
      throw new TypeError("Invalid RequestRedirect: " + redirect);
    }
    request.redirect = redirect;
  }

  // Integrity
  if (init.integrity !== undefined) {
    request.integrity = String(init.integrity);
  }

  // Keepalive
  if (init.keepalive !== undefined) {
    request.keepalive = Boolean(init.keepalive);
  }

  // Priority (validated per Fetch spec, not exposed on Request.prototype)
  if (init.priority !== undefined) {
    const priority = String(init.priority);
    if (priority !== "high" && priority !== "low" && priority !== "auto") {
      throw new TypeError("Invalid RequestPriority: " + priority);
    }
  }

  // Duplex
  var duplex = undefined;
  if (init.duplex !== undefined) {
    duplex = String(init.duplex);
    if (duplex !== "half") {
      throw new TypeError("Invalid RequestDuplex: " + duplex);
    }
  }

  // Method
  if (init.method !== undefined) {
    var m = toByteString(init.method);
    if (!isHeaderName(m)) {
      throw new TypeError("Invalid HTTP method: " + m);
    }
    if (isForbiddenMethod(m)) {
      throw new TypeError("Forbidden HTTP method: " + m);
    }
    request.method = normalizeMethod(m);
  }

  if (request.mode === "no-cors" &&
      request.method !== "GET" && request.method !== "HEAD" && request.method !== "POST") {
    throw new TypeError("Request mode 'no-cors' only supports GET, HEAD, and POST methods.");
  }

  // Signal
  if ("signal" in init) {
    if (init.signal === null || init.signal === undefined) {
      signal = null;
    } else if (isAbortSignalObj(init.signal)) {
      signal = init.signal;
    } else {
      throw new TypeError("Failed to construct 'Request': signal is not an AbortSignal.");
    }
  }
  request.signal = signal;

  // Headers
  const headersGuard = request.mode === "no-cors" ? "request-no-cors" : "request";
  const headers = createHeaders(
    init.headers !== undefined ? [] : request.headerList,
    headersGuard
  );
  if (init.headers !== undefined) {
    headersFill(headers, init.headers);
  } else if (request.mode === "no-cors") {
    const filtered = [];
    for (var i = 0; i < request.headerList.length; i++) {
      const pair = request.headerList[i];
      if (isCorsSafelistedRequestHeader(pair[0], pair[1])) {
        filtered.push(pair);
      }
    }
    headers[kHeaderList] = filtered;
  }

  // Body
  var body = null;
  var proxyInputBody = false;
  if (isRequest(input) && input[kBody] !== null && init.body === undefined) {
    proxyInputBody = true;
  }
  if (init.body !== undefined && init.body !== null) {
    if (request.method === "GET" || request.method === "HEAD") {
      throw new TypeError("Request with GET/HEAD method cannot have body.");
    }
    if (internalBinding.isReadableStream(init.body) && duplex === undefined) {
      throw new TypeError("RequestInit: duplex option is required when sending a body stream.");
    }
    const extracted = extractBody(init.body, request.keepalive);
    body = extracted.body;
    if (extracted.contentType !== null && !headers.has("Content-Type")) {
      headersAppend(headers, "Content-Type", extracted.contentType);
    }
  }

  if ((request.method === "GET" || request.method === "HEAD") &&
      (body !== null || proxyInputBody)) {
    throw new TypeError("Request with GET/HEAD method cannot have body.");
  }

  if (isRequest(input) && input[kBody] !== null) {
    if (proxyInputBody) {
      body = {
        stream: internalBinding.proxyStream(input[kBody].stream),
        source: input[kBody].source,
        length: input[kBody].length,
      };
    } else {
      internalBinding.disturbStream(input[kBody].stream);
    }
  }

  this[kRequestState] = request;
  this[kHeaders] = headers;
  this[kBody] = body;
}

installBodyMixin(Request);

Object.defineProperty(Request.prototype, "method", {
  get: function () {
    if (!isRequest(this)) throw new TypeError("Illegal invocation");
    return this[kRequestState].method;
  },
  enumerable: true,
  configurable: true,
});

Object.defineProperty(Request.prototype, "url", {
  get: function () {
    if (!isRequest(this)) throw new TypeError("Illegal invocation");
    return this[kRequestState].url;
  },
  enumerable: true,
  configurable: true,
});

Object.defineProperty(Request.prototype, "headers", {
  get: function () {
    if (!isRequest(this)) throw new TypeError("Illegal invocation");
    return this[kHeaders];
  },
  enumerable: true,
  configurable: true,
});

Object.defineProperty(Request.prototype, "destination", {
  get: function () {
    if (!isRequest(this)) throw new TypeError("Illegal invocation");
    return this[kRequestState].destination;
  },
  enumerable: true,
  configurable: true,
});

Object.defineProperty(Request.prototype, "referrer", {
  get: function () {
    if (!isRequest(this)) throw new TypeError("Illegal invocation");
    return this[kRequestState].referrer;
  },
  enumerable: true,
  configurable: true,
});

Object.defineProperty(Request.prototype, "referrerPolicy", {
  get: function () {
    if (!isRequest(this)) throw new TypeError("Illegal invocation");
    return this[kRequestState].referrerPolicy;
  },
  enumerable: true,
  configurable: true,
});

Object.defineProperty(Request.prototype, "mode", {
  get: function () {
    if (!isRequest(this)) throw new TypeError("Illegal invocation");
    return this[kRequestState].mode;
  },
  enumerable: true,
  configurable: true,
});

Object.defineProperty(Request.prototype, "credentials", {
  get: function () {
    if (!isRequest(this)) throw new TypeError("Illegal invocation");
    return this[kRequestState].credentials;
  },
  enumerable: true,
  configurable: true,
});

Object.defineProperty(Request.prototype, "cache", {
  get: function () {
    if (!isRequest(this)) throw new TypeError("Illegal invocation");
    return this[kRequestState].cache;
  },
  enumerable: true,
  configurable: true,
});

Object.defineProperty(Request.prototype, "redirect", {
  get: function () {
    if (!isRequest(this)) throw new TypeError("Illegal invocation");
    return this[kRequestState].redirect;
  },
  enumerable: true,
  configurable: true,
});

Object.defineProperty(Request.prototype, "integrity", {
  get: function () {
    if (!isRequest(this)) throw new TypeError("Illegal invocation");
    return this[kRequestState].integrity;
  },
  enumerable: true,
  configurable: true,
});

Object.defineProperty(Request.prototype, "keepalive", {
  get: function () {
    if (!isRequest(this)) throw new TypeError("Illegal invocation");
    return this[kRequestState].keepalive;
  },
  enumerable: true,
  configurable: true,
});

Object.defineProperty(Request.prototype, "signal", {
  get: function () {
    if (!isRequest(this)) throw new TypeError("Illegal invocation");
    return this[kRequestState].signal;
  },
  enumerable: true,
  configurable: true,
});

Object.defineProperty(Request.prototype, "duplex", {
  get: function () {
    if (!isRequest(this)) throw new TypeError("Illegal invocation");
    return "half";
  },
  enumerable: true,
  configurable: true,
});

Object.defineProperty(Request.prototype, "isReloadNavigation", {
  get: function () {
    if (!isRequest(this)) throw new TypeError("Illegal invocation");
    return false;
  },
  enumerable: true,
  configurable: true,
});

Object.defineProperty(Request.prototype, "isHistoryNavigation", {
  get: function () {
    if (!isRequest(this)) throw new TypeError("Illegal invocation");
    return false;
  },
  enumerable: true,
  configurable: true,
});

Request.prototype.clone = function () {
  if (!isRequest(this)) {
    throw new TypeError("Illegal invocation");
  }
  if (isBodyUnusable(this[kBody])) {
    throw new TypeError("Cannot clone a Request whose body is unusable.");
  }
  const srcState = this[kRequestState];
  const cloned = Object.create(Request.prototype);
  cloned[kRequestState] = {
    method: srcState.method,
    url: srcState.url,
    headerList: cloneHeaderList(this[kHeaders][kHeaderList]),
    destination: srcState.destination,
    referrer: srcState.referrer,
    referrerPolicy: srcState.referrerPolicy,
    mode: srcState.mode,
    credentials: srcState.credentials,
    cache: srcState.cache,
    redirect: srcState.redirect,
    integrity: srcState.integrity,
    keepalive: srcState.keepalive,
    signal: srcState.signal,
  };
  cloned[kHeaders] = createHeaders(
    cloneHeaderList(this[kHeaders][kHeaderList]),
    this[kHeaders][kGuard]
  );
  cloned[kBody] = cloneBody(this[kBody]);
  return cloned;
};

// ======================================================================
// Response class
// ======================================================================

const NULL_BODY_STATUSES = new Set([101, 103, 204, 205, 304]);
const REDIRECT_STATUSES = new Set([301, 302, 303, 307, 308]);

function isResponse(object) {
  return object !== null && typeof object === "object" && object[kResponseState] !== undefined;
}

function initializeResponse(response, init, bodyResult) {
  var status = 200;
  if (init.status !== undefined) {
    status = Number(init.status);
    if (!Number.isInteger(status)) {
      status = Math.trunc(status);
      if (isNaN(status)) {
        status = 0;
      }
    }
    if (status < 200 || status > 599) {
      throw new RangeError("Invalid response status: " + status);
    }
  }

  var statusText = "";
  if (init.statusText !== undefined) {
    statusText = toByteString(init.statusText);
    if (!isReasonPhrase(statusText)) {
      throw new TypeError("Invalid statusText.");
    }
  }

  const headers = createHeaders([], "response");
  if (init.headers !== undefined) {
    headersFill(headers, init.headers);
  }

  var body = null;
  if (bodyResult !== null) {
    if (NULL_BODY_STATUSES.has(status)) {
      throw new TypeError("Response with null body status cannot have a body.");
    }
    body = bodyResult.body;
    if (bodyResult.contentType !== null && !headers.has("Content-Type")) {
      headerListAppend(headers[kHeaderList], "Content-Type", bodyResult.contentType);
    }
  }

  response[kResponseState] = {
    type: "default",
    urlList: [],
    status: status,
    statusText: statusText,
  };
  response[kHeaders] = headers;
  response[kBody] = body;
}

function Response(body, init) {
  if (!(this instanceof Response)) {
    throw new TypeError("Failed to construct 'Response': Please use the 'new' operator.");
  }
  if (init !== undefined && init !== null &&
      typeof init !== "object" && typeof init !== "function") {
    throw new TypeError("Failed to construct 'Response': init must be an object.");
  }
  if (init === undefined || init === null) {
    init = {};
  }
  var bodyResult = null;
  if (body !== undefined && body !== null) {
    bodyResult = extractBody(body, false);
  }
  initializeResponse(this, init, bodyResult);
}

installBodyMixin(Response);

Response.error = function () {
  const r = Object.create(Response.prototype);
  r[kResponseState] = {
    type: "error",
    urlList: [],
    status: 0,
    statusText: "",
  };
  r[kHeaders] = createHeaders([], "immutable");
  r[kBody] = null;
  return r;
};

Response.redirect = function (url, status) {
  if (arguments.length < 1) {
    throw new TypeError("Failed to execute 'redirect' on 'Response': 1 argument required.");
  }
  const parsedURL = parseURLWithBase(toUSVString(url));
  const code = status === undefined ? 302 : Number(status);
  if (!REDIRECT_STATUSES.has(code)) {
    throw new RangeError("Invalid redirect status: " + code);
  }
  const r = Object.create(Response.prototype);
  r[kResponseState] = {
    type: "default",
    urlList: [],
    status: code,
    statusText: "",
  };
  r[kHeaders] = createHeaders([["location", parsedURL.href]], "immutable");
  r[kBody] = null;
  return r;
};

Response.json = function (data, init) {
  const string = JSON.stringify(data);
  if (string === undefined) {
    throw new TypeError("Data cannot be serialized to JSON.");
  }
  if (init !== undefined && init !== null &&
      typeof init !== "object" && typeof init !== "function") {
    throw new TypeError("Failed to execute 'json' on 'Response': init must be an object.");
  }
  if (init === undefined || init === null) {
    init = {};
  }
  const bytes = encodingBinding.utf8Encode(string);
  const bodyResult = {
    body: {
      stream: makeByteStreamFromBytes(bytes),
      source: bytes,
      length: bytes.byteLength,
    },
    contentType: "application/json",
  };
  const r = Object.create(Response.prototype);
  initializeResponse(r, init, bodyResult);
  return r;
};

Object.defineProperty(Response.prototype, "type", {
  get: function () {
    if (!isResponse(this)) throw new TypeError("Illegal invocation");
    return this[kResponseState].type;
  },
  enumerable: true,
  configurable: true,
});

Object.defineProperty(Response.prototype, "url", {
  get: function () {
    if (!isResponse(this)) throw new TypeError("Illegal invocation");
    const list = this[kResponseState].urlList;
    if (list.length === 0) {
      return "";
    }
    const u = new URL(list[list.length - 1]);
    u.hash = "";
    return u.href;
  },
  enumerable: true,
  configurable: true,
});

Object.defineProperty(Response.prototype, "redirected", {
  get: function () {
    if (!isResponse(this)) throw new TypeError("Illegal invocation");
    return this[kResponseState].urlList.length > 1;
  },
  enumerable: true,
  configurable: true,
});

Object.defineProperty(Response.prototype, "status", {
  get: function () {
    if (!isResponse(this)) throw new TypeError("Illegal invocation");
    return this[kResponseState].status;
  },
  enumerable: true,
  configurable: true,
});

Object.defineProperty(Response.prototype, "ok", {
  get: function () {
    if (!isResponse(this)) throw new TypeError("Illegal invocation");
    const s = this[kResponseState].status;
    return s >= 200 && s <= 299;
  },
  enumerable: true,
  configurable: true,
});

Object.defineProperty(Response.prototype, "statusText", {
  get: function () {
    if (!isResponse(this)) throw new TypeError("Illegal invocation");
    return this[kResponseState].statusText;
  },
  enumerable: true,
  configurable: true,
});

Object.defineProperty(Response.prototype, "headers", {
  get: function () {
    if (!isResponse(this)) throw new TypeError("Illegal invocation");
    return this[kHeaders];
  },
  enumerable: true,
  configurable: true,
});

Response.prototype.clone = function () {
  if (!isResponse(this)) {
    throw new TypeError("Illegal invocation");
  }
  if (isBodyUnusable(this[kBody])) {
    throw new TypeError("Cannot clone a Response whose body is unusable.");
  }
  const srcState = this[kResponseState];
  const cloned = Object.create(Response.prototype);
  cloned[kResponseState] = {
    type: srcState.type,
    urlList: srcState.urlList.slice(),
    status: srcState.status,
    statusText: srcState.statusText,
  };
  cloned[kHeaders] = createHeaders(
    cloneHeaderList(this[kHeaders][kHeaderList]),
    this[kHeaders][kGuard]
  );
  cloned[kBody] = cloneBody(this[kBody]);
  return cloned;
};

// ======================================================================
// data: URL & fetch() algorithm
// ======================================================================

function decodeBase64(input) {
  var cleaned = input.replace(/[\t\n\f\r ]+/g, "");
  if (cleaned.length % 4 === 0) {
    if (cleaned.endsWith("==")) {
      cleaned = cleaned.substring(0, cleaned.length - 2);
    } else if (cleaned.endsWith("=")) {
      cleaned = cleaned.substring(0, cleaned.length - 1);
    }
  }
  if (cleaned.length % 4 === 1) {
    return null;
  }
  const alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
  const bytes = [];
  var buffer = 0;
  var bits = 0;
  for (var i = 0; i < cleaned.length; i++) {
    const val = alphabet.indexOf(cleaned.charAt(i));
    if (val === -1) {
      return null;
    }
    buffer = (buffer << 6) | val;
    bits += 6;
    if (bits >= 8) {
      bits -= 8;
      bytes.push((buffer >> bits) & 0xff);
    }
  }
  return new Uint8Array(bytes);
}

function isHttpQuotedStringTokenCodePoint(c) {
  return c === 0x09 || (c >= 0x20 && c <= 0x7e) || (c >= 0x80 && c <= 0xff);
}

function parseAndSerializeMimeType(input) {
  const trimmed = normalizeHeaderValue(input);
  const slashIdx = trimmed.indexOf("/");
  if (slashIdx <= 0) {
    return null;
  }
  const type = trimmed.substring(0, slashIdx);
  if (!isHeaderName(type)) {
    return null;
  }
  var pos = slashIdx + 1;
  var semiIdx = trimmed.indexOf(";", pos);
  var rawSubtype = semiIdx === -1 ? trimmed.substring(pos) : trimmed.substring(pos, semiIdx);
  var subEnd = rawSubtype.length;
  while (subEnd > 0 && isHttpWhitespace(rawSubtype.charCodeAt(subEnd - 1))) {
    subEnd--;
  }
  const subtype = rawSubtype.substring(0, subEnd);
  if (!isHeaderName(subtype)) {
    return null;
  }
  const essence = asciiLowercase(type) + "/" + asciiLowercase(subtype);
  const params = new Map();
  if (semiIdx !== -1) {
    pos = semiIdx;
    while (pos < trimmed.length) {
      pos++; // skip ';'
      while (pos < trimmed.length && isHttpWhitespace(trimmed.charCodeAt(pos))) {
        pos++;
      }
      var nameStart = pos;
      while (pos < trimmed.length && trimmed.charAt(pos) !== ";" && trimmed.charAt(pos) !== "=") {
        pos++;
      }
      const paramName = asciiLowercase(trimmed.substring(nameStart, pos));
      if (pos < trimmed.length && trimmed.charAt(pos) === ";") {
        continue;
      }
      if (pos >= trimmed.length) {
        break;
      }
      pos++; // skip '='
      var paramValue = "";
      var wasQuoted = false;
      if (pos < trimmed.length && trimmed.charAt(pos) === "\"") {
        wasQuoted = true;
        pos++; // skip opening '"'
        while (pos < trimmed.length) {
          const ch = trimmed.charAt(pos);
          if (ch === "\"") {
            pos++;
            break;
          }
          if (ch === "\\" && pos + 1 < trimmed.length) {
            pos++;
            paramValue += trimmed.charAt(pos);
            pos++;
            continue;
          }
          if (ch === "\\") {
            paramValue += "\\";
            pos++;
            break;
          }
          paramValue += ch;
          pos++;
        }
        while (pos < trimmed.length && trimmed.charAt(pos) !== ";") {
          pos++;
        }
      } else {
        var valStart = pos;
        while (pos < trimmed.length && trimmed.charAt(pos) !== ";") {
          pos++;
        }
        var valEnd = pos;
        while (valEnd > valStart && isHttpWhitespace(trimmed.charCodeAt(valEnd - 1))) {
          valEnd--;
        }
        paramValue = trimmed.substring(valStart, valEnd);
      }
      if (paramName.length === 0 || (!wasQuoted && paramValue.length === 0) ||
          !isHeaderName(paramName) || params.has(paramName)) {
        continue;
      }
      var validVal = true;
      for (var k = 0; k < paramValue.length; k++) {
        if (!isHttpQuotedStringTokenCodePoint(paramValue.charCodeAt(k))) {
          validVal = false;
          break;
        }
      }
      if (!validVal) {
        continue;
      }
      params.set(paramName, paramValue);
    }
  }
  var serialized = essence;
  params.forEach(function (val, name) {
    var needsQuotes = val.length === 0 || !isHeaderName(val);
    var outVal = needsQuotes
      ? "\"" + val.replace(/\\/g, "\\\\").replace(/"/g, "\\\"") + "\""
      : val;
    serialized += ";" + name + "=" + outVal;
  });
  return serialized;
}

function percentDecodeBytes(str) {
  const bytes = [];
  for (var i = 0; i < str.length; i++) {
    const c = str.charCodeAt(i);
    if (c === 0x25 && i + 2 < str.length) {
      const h1 = str.charAt(i + 1);
      const h2 = str.charAt(i + 2);
      if (/^[0-9a-fA-F]$/.test(h1) && /^[0-9a-fA-F]$/.test(h2)) {
        bytes.push(parseInt(h1 + h2, 16));
        i += 2;
        continue;
      }
    }
    if (c < 0x80) {
      bytes.push(c);
    } else {
      const encoded = encodingBinding.utf8Encode(str.charAt(i));
      for (var j = 0; j < encoded.length; j++) {
        bytes.push(encoded[j]);
      }
    }
  }
  return new Uint8Array(bytes);
}

function parseDataURL(urlObj) {
  const raw = urlObj.href;
  if (!raw.startsWith("data:")) {
    return null;
  }
  var rest = raw.substring(5);
  const hashIdx = rest.indexOf("#");
  if (hashIdx !== -1) {
    rest = rest.substring(0, hashIdx);
  }
  const commaIdx = rest.indexOf(",");
  if (commaIdx === -1) {
    return null;
  }
  var mimeType = normalizeHeaderValue(rest.substring(0, commaIdx));
  const bodyStr = rest.substring(commaIdx + 1);
  var isBase64 = false;
  if (mimeType.length >= 6 && asciiLowercase(mimeType.substring(mimeType.length - 6)) === "base64") {
    var idx = mimeType.length - 7;
    while (idx >= 0 && mimeType.charCodeAt(idx) === 0x20) {
      idx--;
    }
    if (idx >= 0 && mimeType.charAt(idx) === ";") {
      isBase64 = true;
      mimeType = mimeType.substring(0, idx);
    }
  }
  if (mimeType.startsWith(";")) {
    mimeType = "text/plain" + mimeType;
  }
  var parsedMime = mimeType === "" ? null : parseAndSerializeMimeType(mimeType);
  if (parsedMime === null) {
    parsedMime = "text/plain;charset=US-ASCII";
  }
  var bytes;
  if (isBase64) {
    const percentDecoded = encodingBinding.utf8Decode(percentDecodeBytes(bodyStr));
    bytes = decodeBase64(percentDecoded);
    if (bytes === null) {
      return null;
    }
  } else {
    bytes = percentDecodeBytes(bodyStr);
  }
  return { mimeType: parsedMime, bytes: bytes };
}

const BLOCKED_PORTS = new Set([
  0, 1, 7, 9, 11, 13, 15, 17, 19, 20, 21, 22, 23, 25, 37, 42, 43, 53, 69, 77,
  79, 87, 95, 101, 102, 103, 104, 109, 110, 111, 113, 115, 117, 119, 123, 135,
  137, 139, 143, 161, 179, 389, 427, 465, 512, 513, 514, 515, 526, 530, 531,
  532, 540, 548, 554, 556, 563, 587, 601, 636, 989, 990, 993, 995, 1719, 1720,
  1723, 2049, 3659, 4045, 4190, 5060, 5061, 6000, 6566, 6665, 6666, 6667, 6668,
  6669, 6679, 6697, 10080,
]);

function isBlockedPort(urlObj) {
  if (urlObj.port === "") {
    return false;
  }
  const p = Number(urlObj.port);
  return BLOCKED_PORTS.has(p);
}

function getRequestBodyForSend(request) {
  const body = request[kBody];
  if (body === null) {
    return null;
  }
  if (body.source instanceof Uint8Array) {
    return body.source;
  }
  if (body.source !== null && typeof globalThis.Blob === "function" &&
      body.source instanceof globalThis.Blob && body.source._bytes) {
    return body.source._bytes;
  }
  return internalBinding.openStreamPuller(body.stream);
}

function fetchHTTP(method, urlStr, headerList, bodyPayload, signal, urlList, redirectMode, redirectCount) {
  return new Promise(function (resolve, reject) {
    if (signal !== null && signal.aborted) {
      reject(signal.reason);
      return;
    }

    var settled = false;
    var streamController = null;
    var streamClosed = false;
    var cancelled = false;
    var handle = null;

    function onAbort() {
      cancelled = true;
      if (bodyPayload !== null && typeof bodyPayload.cancel === "function") {
        bodyPayload.cancel(signal.reason);
      }
      if (handle !== null) {
        handle.cancel();
      }
      const err = signal.reason;
      if (!settled) {
        settled = true;
        reject(err);
      } else if (streamController !== null && !streamClosed) {
        streamClosed = true;
        streamController.error(err);
      }
    }

    if (signal !== null) {
      signal.addEventListener("abort", onAbort);
    }

    function cleanupAbort() {
      if (signal !== null) {
        signal.removeEventListener("abort", onAbort);
      }
    }

    const callbacks = {
      onResponse: function (status, statusText, respHeaders, finalUrl) {
        if (cancelled) {
          return;
        }
        if (REDIRECT_STATUSES.has(status)) {
          if (redirectMode === "manual") {
            handle.cancel();
            cleanupAbort();
            const opaqueResp = Object.create(Response.prototype);
            opaqueResp[kResponseState] = {
              type: "opaqueredirect",
              urlList: urlList.slice(),
              status: 0,
              statusText: "",
            };
            opaqueResp[kHeaders] = createHeaders([], "immutable");
            opaqueResp[kBody] = null;
            settled = true;
            resolve(opaqueResp);
            return;
          }
          handle.cancel();
          if (redirectMode === "error") {
            cleanupAbort();
            if (!settled) {
              settled = true;
              reject(new TypeError("Fetch redirected with redirect mode 'error'."));
            }
            return;
          }
          if (redirectCount >= 20) {
            cleanupAbort();
            if (!settled) {
              settled = true;
              reject(new TypeError("Too many redirects."));
            }
            return;
          }
          const locationVal = headerListGet(respHeaders, "location");
          if (locationVal === null) {
            // Not an actual redirect if Location header is absent; surface response.
          } else if (locationVal === "") {
            cleanupAbort();
            if (!settled) {
              settled = true;
              reject(new TypeError("Empty redirect location."));
            }
            return;
          } else {
            cleanupAbort();
            var nextURL;
            var nextParsed;
            try {
              nextParsed = new URL(locationVal, urlStr);
              nextURL = nextParsed.href;
            } catch (e) {
              if (!settled) {
                settled = true;
                reject(new TypeError("Invalid redirect location: " + locationVal));
              }
              return;
            }
            if ((nextParsed.protocol !== "http:" && nextParsed.protocol !== "https:") ||
                isBlockedPort(nextParsed)) {
              if (!settled) {
                settled = true;
                reject(new TypeError("Disallowed redirect URL: " + nextURL));
              }
              return;
            }
            var nextMethod = method;
            var nextBody = bodyPayload;
            const nextHeaders = cloneHeaderList(headerList);
            if (((status === 301 || status === 302) && method === "POST") ||
                (status === 303 && method !== "GET" && method !== "HEAD")) {
              nextMethod = "GET";
              nextBody = null;
              headerListDelete(nextHeaders, "content-encoding");
              headerListDelete(nextHeaders, "content-language");
              headerListDelete(nextHeaders, "content-location");
              headerListDelete(nextHeaders, "content-type");
            } else if (nextBody !== null && !(nextBody instanceof Uint8Array)) {
              if (!settled) {
                settled = true;
                reject(new TypeError("Cannot follow redirect with a streaming request body."));
              }
              return;
            }
            const oldOrigin = new URL(urlStr).origin;
            const newOrigin = new URL(nextURL).origin;
            if (oldOrigin !== newOrigin) {
              headerListDelete(nextHeaders, "authorization");
              headerListDelete(nextHeaders, "cookie");
            }
            urlList.push(nextURL);
            settled = true;
            resolve(
              fetchHTTP(
                nextMethod,
                nextURL,
                nextHeaders,
                nextBody,
                signal,
                urlList,
                redirectMode,
                redirectCount + 1
              )
            );
            return;
          }
        }

        var responseBody = null;
        if (!NULL_BODY_STATUSES.has(status) && method !== "HEAD") {
          const stream = new ReadableStream({
            type: "bytes",
            start: function (c) {
              streamController = c;
            },
            pull: function () {
              if (handle !== null && !cancelled && !streamClosed) {
                handle.pull();
              }
            },
            cancel: function () {
              cancelled = true;
              streamClosed = true;
              cleanupAbort();
              if (handle !== null) {
                handle.cancel();
              }
            },
          });
          responseBody = { stream: stream, source: null, length: null };
        } else {
          if (handle !== null) {
            handle.cancel();
          }
          cleanupAbort();
        }

        const resp = Object.create(Response.prototype);
        resp[kResponseState] = {
          type: "basic",
          urlList: urlList.slice(),
          status: status,
          statusText: statusText || "",
        };
        resp[kHeaders] = createHeaders(respHeaders, "immutable");
        resp[kBody] = responseBody;
        settled = true;
        resolve(resp);
      },

      onData: function (chunk) {
        if (cancelled || streamClosed || streamController === null) {
          return;
        }
        streamController.enqueue(chunk);
      },

      onEnd: function () {
        cleanupAbort();
        if (!cancelled && !streamClosed && streamController !== null) {
          streamClosed = true;
          streamController.close();
        }
      },

      onError: function (message) {
        cleanupAbort();
        const err = new TypeError(message || "Network error");
        if (!settled) {
          settled = true;
          reject(err);
        } else if (!cancelled && !streamClosed && streamController !== null) {
          streamClosed = true;
          streamController.error(err);
        }
      },
    };

    try {
      handle = fetchBinding.send(method, urlStr, headerList, bodyPayload, callbacks);
    } catch (e) {
      cleanupAbort();
      if (!settled) {
        settled = true;
        reject(e);
      }
    }
  });
}

function fetch(input, init) {
  if (arguments.length < 1) {
    return Promise.reject(new TypeError("Failed to execute 'fetch': 1 argument required."));
  }
  var request;
  try {
    request = new Request(input, init);
  } catch (e) {
    return Promise.reject(e);
  }

  const reqState = request[kRequestState];
  const signal = reqState.signal;
  if (signal !== null && signal.aborted) {
    return Promise.reject(signal.reason);
  }

  const parsedURL = new URL(reqState.url);
  if (parsedURL.protocol === "data:") {
    const parsedData = parseDataURL(parsedURL);
    if (parsedData === null) {
      return Promise.reject(new TypeError("Invalid data: URL."));
    }
    const resp = Object.create(Response.prototype);
    resp[kResponseState] = {
      type: "basic",
      urlList: [reqState.url],
      status: 200,
      statusText: "OK",
    };
    resp[kHeaders] = createHeaders([["content-type", parsedData.mimeType]], "immutable");
    resp[kBody] = reqState.method === "HEAD"
      ? null
      : {
          stream: makeByteStreamFromBytes(parsedData.bytes),
          source: parsedData.bytes,
          length: parsedData.bytes.byteLength,
        };
    return Promise.resolve(resp);
  }

  if (parsedURL.protocol !== "http:" && parsedURL.protocol !== "https:") {
    return Promise.reject(new TypeError("Fetch API cannot load " + reqState.url +
        ": unsupported URL scheme."));
  }

  if (isBlockedPort(parsedURL)) {
    return Promise.reject(new TypeError("Fetch API cannot load " + reqState.url +
        ": blocked port."));
  }

  var bodyPayload;
  try {
    bodyPayload = getRequestBodyForSend(request);
  } catch (e) {
    return Promise.reject(e);
  }
  return fetchHTTP(
    reqState.method,
    reqState.url,
    cloneHeaderList(request[kHeaders][kHeaderList]),
    bodyPayload,
    signal,
    [reqState.url],
    reqState.redirect,
    0
  );
}

exports.Headers = Headers;
exports.Request = Request;
exports.Response = Response;
exports.fetch = fetch;
