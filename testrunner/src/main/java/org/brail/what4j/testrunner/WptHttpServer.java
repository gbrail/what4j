package org.brail.what4j.testrunner;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Embedded {@link com.sun.net.httpserver.HttpServer} for Fetch tests, serving static WPT fixtures
 * from {@code wpt/fetch/} alongside Java implementations of common WPT {@code .py} test endpoints.
 */
public final class WptHttpServer implements AutoCloseable {
  private final HttpServer server;
  private final Path wptFetchRoot;
  private final Map<String, AtomicInteger> stashCounts = new ConcurrentHashMap<>();

  public WptHttpServer() throws IOException {
    this.wptFetchRoot =
        Utils.findPath("wpt/fetch/api/resources/data.json").getParent().getParent().getParent();
    this.server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    this.server.setExecutor(Executors.newCachedThreadPool());
    this.server.createContext("/fetch/", this::handleFetch);
    this.server.start();
  }

  public int getPort() {
    return server.getAddress().getPort();
  }

  public String baseUrl(String subPath) {
    return "http://127.0.0.1:" + getPort() + subPath;
  }

  public String setLocationScript(String subPath) {
    String url = baseUrl(subPath);
    return "location.href = '"
        + url
        + "';"
        + "location.protocol = 'http:';"
        + "location.hostname = '127.0.0.1';"
        + "location.port = '"
        + getPort()
        + "';"
        + "location.host = '127.0.0.1:"
        + getPort()
        + "';"
        + "location.origin = 'http://127.0.0.1:"
        + getPort()
        + "';"
        + "location.pathname = '"
        + subPath
        + "';";
  }

  @Override
  public void close() {
    server.stop(0);
  }

  private void handleFetch(HttpExchange exchange) throws IOException {
    String rawPath = exchange.getRequestURI().getPath();
    String rel = rawPath.substring("/fetch/".length());
    var query = parseQuery(exchange.getRequestURI().getRawQuery());

    if (rel.equals("api/resources/trickle.py")) {
      handleTrickle(exchange, query);
      return;
    }
    if (rel.equals("api/resources/inspect-headers.py")) {
      handleInspectHeaders(exchange, query);
      return;
    }
    if (rel.equals("api/resources/status.py")) {
      handleStatus(exchange, query, exchange.getRequestURI().getRawQuery());
      return;
    }
    if (rel.equals("api/resources/redirect.py")) {
      handleRedirect(exchange, query);
      return;
    }
    if (rel.equals("api/resources/redirect-empty-location.py")) {
      exchange.getRequestBody().readAllBytes();
      exchange.getResponseHeaders().set("Location", "");
      exchange.sendResponseHeaders(302, -1);
      exchange.getResponseBody().close();
      return;
    }
    if (rel.equals("api/resources/clean-stash.py")) {
      String tok = query.get("token");
      if (tok != null) {
        stashCounts.remove(tok);
      }
      exchange.sendResponseHeaders(200, -1);
      exchange.getResponseBody().close();
      return;
    }
    if (rel.equals("api/resources/echo-content.py")) {
      handleEchoContent(exchange);
      return;
    }
    if (rel.equals("api/request/hello.txt")) {
      byte[] msg = "hello".getBytes(StandardCharsets.UTF_8);
      exchange.getResponseHeaders().set("Content-Type", "text/plain");
      exchange.sendResponseHeaders(200, msg.length);
      try (OutputStream os = exchange.getResponseBody()) {
        os.write(msg);
      }
      return;
    }

    Path file = wptFetchRoot.resolve(rel).normalize();
    if (!file.startsWith(wptFetchRoot) || !Files.isRegularFile(file)) {
      byte[] msg = ("Not found: " + rawPath).getBytes(StandardCharsets.UTF_8);
      exchange.sendResponseHeaders(404, msg.length);
      try (OutputStream os = exchange.getResponseBody()) {
        os.write(msg);
      }
      return;
    }
    String ct = contentTypeFor(file.getFileName().toString());
    exchange.getResponseHeaders().set("Content-Type", ct);
    byte[] data = Files.readAllBytes(file);
    exchange.sendResponseHeaders(200, data.length);
    try (OutputStream os = exchange.getResponseBody()) {
      os.write(data);
    }
  }

  private static void handleTrickle(HttpExchange exchange, Map<String, String> query)
      throws IOException {
    exchange.getRequestBody().readAllBytes();
    long delayMs =
        query.containsKey("ms")
            ? Long.parseLong(query.get("ms"))
            : (query.containsKey("delay") ? Long.parseLong(query.get("delay")) : 50L);
    int count = query.containsKey("count") ? Integer.parseInt(query.get("count")) : 5;
    if (!query.containsKey("notype")) {
      exchange.getResponseHeaders().set("Content-Type", "text/plain");
    }
    exchange.sendResponseHeaders(200, 0);
    byte[] chunk = "TEST_TRICKLE\n".getBytes(StandardCharsets.UTF_8);
    try (OutputStream os = exchange.getResponseBody()) {
      sleepQuietly(delayMs);
      for (int i = 0; i < count; i++) {
        os.write(chunk);
        os.flush();
        sleepQuietly(delayMs);
      }
    }
  }

  private static void handleInspectHeaders(HttpExchange exchange, Map<String, String> query)
      throws IOException {
    exchange.getRequestBody().readAllBytes();
    String headersParam = query.get("headers");
    if (headersParam != null) {
      for (String name : headersParam.split("\\|")) {
        if (name.isEmpty()) {
          continue;
        }
        var vals = exchange.getRequestHeaders().get(name);
        if (vals != null && !vals.isEmpty()) {
          exchange.getResponseHeaders().set("x-request-" + name, String.join(", ", vals));
        }
      }
    }
    exchange.getResponseHeaders().set("Content-Type", "text/plain");
    exchange.sendResponseHeaders(200, 0);
    exchange.getResponseBody().close();
  }

  private static void handleStatus(
      HttpExchange exchange, Map<String, String> query, String rawQuery) throws IOException {
    exchange.getRequestBody().readAllBytes();
    int code = query.containsKey("code") ? Integer.parseInt(query.get("code")) : 200;
    byte[] bytes = extractRawQueryBytes(rawQuery, "content");
    if (query.containsKey("type")) {
      exchange.getResponseHeaders().set("Content-Type", query.get("type"));
    }
    boolean nullBody =
        code == 204 || code == 205 || code == 304 || "HEAD".equals(exchange.getRequestMethod());
    exchange.sendResponseHeaders(code, (nullBody || bytes.length == 0) ? -1 : bytes.length);
    if (!nullBody && bytes.length > 0) {
      try (OutputStream os = exchange.getResponseBody()) {
        os.write(bytes);
      }
    } else {
      exchange.getResponseBody().close();
    }
  }

  private void handleRedirect(HttpExchange exchange, Map<String, String> query) throws IOException {
    exchange.getRequestBody().readAllBytes();
    String token = query.get("token");
    if (token != null && query.containsKey("max_count")) {
      int maxCount = Integer.parseInt(query.get("max_count"));
      int current = stashCounts.computeIfAbsent(token, k -> new AtomicInteger(0)).getAndIncrement();
      if (current >= maxCount) {
        byte[] body = String.valueOf(current).getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "text/plain");
        exchange.sendResponseHeaders(200, body.length);
        try (OutputStream os = exchange.getResponseBody()) {
          os.write(body);
        }
        return;
      }
    }
    int status =
        query.containsKey("redirect_status") ? Integer.parseInt(query.get("redirect_status")) : 302;
    String loc = query.getOrDefault("location", "/fetch/api/resources/data.json");
    if (token != null && query.containsKey("max_count")) {
      loc +=
          (loc.contains("?") ? "&" : "?")
              + "token="
              + token
              + "&redirect_status="
              + status
              + "&max_count="
              + query.get("max_count")
              + "&location="
              + java.net.URLEncoder.encode(loc, StandardCharsets.UTF_8);
    }
    exchange.getResponseHeaders().set("Location", loc);
    exchange.sendResponseHeaders(status, -1);
    exchange.getResponseBody().close();
  }

  private static byte[] extractRawQueryBytes(String rawQuery, String key) {
    if (rawQuery == null || rawQuery.isEmpty()) {
      return new byte[0];
    }
    for (String pair : rawQuery.split("&")) {
      int eq = pair.indexOf('=');
      if (eq > 0 && pair.substring(0, eq).equals(key)) {
        String rawVal = pair.substring(eq + 1);
        var out = new ByteArrayOutputStream();
        for (int i = 0; i < rawVal.length(); i++) {
          char c = rawVal.charAt(i);
          if (c == '%' && i + 2 < rawVal.length()) {
            int hi = Character.digit(rawVal.charAt(i + 1), 16);
            int lo = Character.digit(rawVal.charAt(i + 2), 16);
            if (hi >= 0 && lo >= 0) {
              out.write((hi << 4) | lo);
              i += 2;
              continue;
            }
          }
          if (c == '+') {
            out.write(' ');
          } else {
            out.write(c & 0xFF);
          }
        }
        return out.toByteArray();
      }
    }
    return new byte[0];
  }

  private static void handleEchoContent(HttpExchange exchange) throws IOException {
    byte[] body = exchange.getRequestBody().readAllBytes();
    String ct = exchange.getRequestHeaders().getFirst("Content-Type");
    if (ct != null) {
      exchange.getResponseHeaders().set("Content-Type", ct);
    }
    exchange.sendResponseHeaders(200, body.length == 0 ? -1 : body.length);
    if (body.length > 0) {
      try (OutputStream os = exchange.getResponseBody()) {
        os.write(body);
      }
    } else {
      exchange.getResponseBody().close();
    }
  }

  private static void sleepQuietly(long ms) {
    if (ms <= 0) {
      return;
    }
    try {
      Thread.sleep(ms);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }

  private static Map<String, String> parseQuery(String rawQuery) {
    var map = new HashMap<String, String>();
    if (rawQuery == null || rawQuery.isEmpty()) {
      return map;
    }
    for (String pair : rawQuery.split("&")) {
      int eq = pair.indexOf('=');
      if (eq == -1) {
        map.put(URLDecoder.decode(pair, StandardCharsets.UTF_8), "");
      } else {
        map.put(
            URLDecoder.decode(pair.substring(0, eq), StandardCharsets.UTF_8),
            URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8));
      }
    }
    return map;
  }

  private static String contentTypeFor(String name) {
    if (name.endsWith(".json")) return "application/json";
    if (name.endsWith(".js")) return "application/javascript";
    if (name.endsWith(".html")) return "text/html";
    return "text/plain";
  }
}
