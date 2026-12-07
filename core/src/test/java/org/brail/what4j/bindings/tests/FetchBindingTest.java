package org.brail.what4j.bindings.tests;

import static org.junit.jupiter.api.Assertions.*;

import org.brail.what4j.What4J;
import org.brail.what4j.testrunner.WptHttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mozilla.javascript.Context;
import org.mozilla.javascript.VarScope;

import java.io.IOException;

/** Integration tests for Fetch + HttpClientFetchTransport + EventLoop against WptHttpServer. */
public class FetchBindingTest {
  private static WptHttpServer server;
  private Context cx;
  private VarScope scope;
  private What4J what4j;

  @BeforeAll
  public static void startServer() throws IOException {
    server = new WptHttpServer();
  }

  @AfterAll
  public static void stopServer() {
    if (server != null) {
      server.close();
    }
  }

  @BeforeEach
  public void init() {
    cx = Context.enter();
    scope = cx.initSafeStandardObjects();
    what4j = new What4J(cx, scope);
    what4j.load(cx, scope, "Fetch");
  }

  @AfterEach
  public void close() {
    Context.exit();
  }

  @Test
  public void fetchJsonOverHttp() {
    String url = server.baseUrl("/fetch/api/resources/data.json");
    cx.evaluateString(
        scope,
        "var result = null; var error = null;"
            + "fetch('"
            + url
            + "').then(function(r) {"
            + "  if (!r.ok || r.status !== 200) throw new Error('bad status: ' + r.status);"
            + "  return r.json();"
            + "}).then(function(d) { result = d; }, function(e) { error = e; });",
        "test.js",
        1,
        null);
    what4j.getEventLoop().runUntilIdle(cx);
    Object err = scope.get("error", scope);
    assertTrue(
        err == null || org.mozilla.javascript.Undefined.isUndefined(err), String.valueOf(err));
    Object res = cx.evaluateString(scope, "result && result.key", "check.js", 1, null);
    assertEquals("value", Context.toString(res));
  }

  @Test
  public void fetchPostEchoesBodyAndHeaders() {
    String url = server.baseUrl("/fetch/api/resources/echo-content.py");
    cx.evaluateString(
        scope,
        "var echoed = null; var ct = null; var err = null;"
            + "fetch('"
            + url
            + "', { method: 'POST', body: 'hello-what4j', headers: { 'X-Custom': '42' } })"
            + "  .then(function(r) { ct = r.headers.get('content-type'); return r.text(); })"
            + "  .then(function(t) { echoed = t; }, function(e) { err = e; });",
        "test.js",
        1,
        null);
    what4j.getEventLoop().runUntilIdle(cx);
    assertTrue(
        org.mozilla.javascript.Undefined.isUndefined(scope.get("err", scope))
            || scope.get("err", scope) == null);
    assertEquals("hello-what4j", Context.toString(scope.get("echoed", scope)));
    assertEquals("text/plain;charset=UTF-8", Context.toString(scope.get("ct", scope)));
  }

  @Test
  public void fetchStreamingTrickleWithByobReader() {
    String url = server.baseUrl("/fetch/api/resources/trickle.py?count=3&ms=10");
    cx.evaluateString(
        scope,
        "var totalBytes = 0; var outText = ''; var err = null;"
            + "fetch('"
            + url
            + "').then(function(r) {"
            + "  var reader = r.body.getReader({ mode: 'byob' });"
            + "  var decoder = new TextDecoder();"
            + "  function pump() {"
            + "    return reader.read(new Uint8Array(64)).then(function(res) {"
            + "      if (res.done) return;"
            + "      totalBytes += res.value.byteLength;"
            + "      outText += decoder.decode(res.value, { stream: true });"
            + "      return pump();"
            + "    });"
            + "  }"
            + "  return pump();"
            + "}).catch(function(e) { err = e; });",
        "test.js",
        1,
        null);
    what4j.getEventLoop().runUntilIdle(cx);
    Object err = scope.get("err", scope);
    assertTrue(
        err == null || org.mozilla.javascript.Undefined.isUndefined(err), String.valueOf(err));
    assertEquals(39, (int) Context.toNumber(scope.get("totalBytes", scope)));
    assertEquals(
        "TEST_TRICKLE\nTEST_TRICKLE\nTEST_TRICKLE\n",
        Context.toString(scope.get("outText", scope)));
  }

  @Test
  public void fetchPostStreamingRequestBodyWithDuplexHalf() {
    String url = server.baseUrl("/fetch/api/resources/echo-content.py");
    cx.evaluateString(
        scope,
        "var echoed = null; var err = null;"
            + "var stream = new ReadableStream({"
            + "  start: function(c) {"
            + "    var enc = new TextEncoder();"
            + "    c.enqueue(enc.encode('chunk1-'));"
            + "    c.enqueue(enc.encode('chunk2'));"
            + "    c.close();"
            + "  }"
            + "});"
            + "fetch('"
            + url
            + "', { method: 'POST', body: stream, duplex: 'half' })"
            + "  .then(function(r) { return r.text(); })"
            + "  .then(function(t) { echoed = t; }, function(e) { err = e; });",
        "test.js",
        1,
        null);
    what4j.getEventLoop().runUntilIdle(cx);
    Object err = scope.get("err", scope);
    assertTrue(
        err == null || org.mozilla.javascript.Undefined.isUndefined(err), String.valueOf(err));
    assertEquals("chunk1-chunk2", Context.toString(scope.get("echoed", scope)));
  }

  @Test
  public void fetchPostArrayBufferExactSizeBody() {
    String url = server.baseUrl("/fetch/api/resources/echo-content.py");
    cx.evaluateString(
        scope,
        "var echoed = null; var err = null;"
            + "var buf = new ArrayBuffer(12);"
            + "var view = new Uint8Array(buf);"
            + "var payload = 'hello-what4j';"
            + "for (var i = 0; i < payload.length; i++) view[i] = payload.charCodeAt(i);"
            + "fetch('"
            + url
            + "', { method: 'POST', body: buf })"
            + "  .then(function(r) { return r.text(); })"
            + "  .then(function(t) { echoed = t; }, function(e) { err = e; });",
        "test.js",
        1,
        null);
    what4j.getEventLoop().runUntilIdle(cx);
    Object err = scope.get("err", scope);
    assertTrue(
        err == null || org.mozilla.javascript.Undefined.isUndefined(err), String.valueOf(err));
    assertEquals("hello-what4j", Context.toString(scope.get("echoed", scope)));
  }

  @Test
  public void fetchPostTypedArrayBody() {
    String url = server.baseUrl("/fetch/api/resources/echo-content.py");
    cx.evaluateString(
        scope,
        "var echoed = null; var err = null;"
            + "var payload = 'typed-array-body';"
            + "var bytes = new Uint8Array(payload.length);"
            + "for (var i = 0; i < payload.length; i++) bytes[i] = payload.charCodeAt(i);"
            + "fetch('"
            + url
            + "', { method: 'POST', body: bytes })"
            + "  .then(function(r) { return r.text(); })"
            + "  .then(function(t) { echoed = t; }, function(e) { err = e; });",
        "test.js",
        1,
        null);
    what4j.getEventLoop().runUntilIdle(cx);
    Object err = scope.get("err", scope);
    assertTrue(
        err == null || org.mozilla.javascript.Undefined.isUndefined(err), String.valueOf(err));
    assertEquals("typed-array-body", Context.toString(scope.get("echoed", scope)));
  }

  @Test
  public void fetchFollowsRedirectAndSetsRedirected() {
    String url =
        server.baseUrl("/fetch/api/resources/redirect.py?location=/fetch/api/resources/data.json");
    cx.evaluateString(
        scope,
        "var redirected = false; var finalUrl = ''; var dataKey = ''; var err = null;"
            + "fetch('"
            + url
            + "').then(function(r) {"
            + "  redirected = r.redirected;"
            + "  finalUrl = r.url;"
            + "  return r.json();"
            + "}).then(function(d) { dataKey = d.key; }, function(e) { err = e; });",
        "test.js",
        1,
        null);
    what4j.getEventLoop().runUntilIdle(cx);
    assertTrue(
        org.mozilla.javascript.Undefined.isUndefined(scope.get("err", scope))
            || scope.get("err", scope) == null);
    assertTrue(Context.toBoolean(scope.get("redirected", scope)));
    assertTrue(
        Context.toString(scope.get("finalUrl", scope)).endsWith("/fetch/api/resources/data.json"));
    assertEquals("value", Context.toString(scope.get("dataKey", scope)));
  }
}
