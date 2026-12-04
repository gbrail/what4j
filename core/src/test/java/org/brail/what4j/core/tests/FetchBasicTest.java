package org.brail.what4j.core.tests;

import org.brail.what4j.What4J;
import org.brail.what4j.testrunner.BaseTest;
import org.brail.what4j.testrunner.TestBaseDir;
import org.brail.what4j.testrunner.WPTTestLauncher;
import org.brail.what4j.testrunner.WptHttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;

import java.io.IOException;

@TestBaseDir(
    value = "wpt/fetch/api/basic",
    suffixes = {".any.js"},
    exclude = {
      // Need .sub.js / host-info / HTTP/2 / Blob URLs / SRI / CORS / cookies / referrer policy.
      "integrity.sub.any.js",
      "mode-no-cors.sub.any.js",
      "response-url.sub.any.js",
      "scheme-blob.sub.any.js",
      "request-upload.h2.any.js",
      "status.h2.any.js",
      "accept-header.any.js",
      "conditional-get.any.js",
      "error-after-response.any.js",
      "gc.any.js",
      "header-value-combining.any.js",
      "header-value-null-byte.any.js",
      "http-response-code.any.js",
      "keepalive.any.js",
      "mode-same-origin.any.js",
      "referrer.any.js",
      "request-forbidden-headers.any.js",
      "request-head.any.js",
      "request-headers-case.any.js",
      "request-headers-nonascii.any.js",
      "request-headers.any.js",
      "request-referrer.any.js",
      "request-upload-421.any.js",
      "request-upload.any.js",
      "response-null-body.any.js",
      "stream-safe-creation.any.js",
    })
public class FetchBasicTest extends BaseTest {
  private static WptHttpServer server;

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

  @Override
  protected void initializeLauncher(WPTTestLauncher launcher) {
    launcher.addSetupCallback(
        (cx, s) -> {
          var w = new What4J(cx, s);
          w.load(cx, s, "Fetch");
          cx.evaluateString(
              s,
              server.setLocationScript("/fetch/api/basic/test.html"),
              "set_location.js",
              1,
              null);
        });
  }
}
