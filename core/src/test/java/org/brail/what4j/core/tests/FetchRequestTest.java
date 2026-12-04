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
    value = "wpt/fetch/api/request",
    suffixes = {".any.js"},
    exclude = {
      // HTTP cache semantics & wptserve cache.py are not implemented yet.
      "request-cache-default-conditional.any.js",
      "request-cache-default.any.js",
      "request-cache-force-cache.any.js",
      "request-cache-no-cache.any.js",
      "request-cache-no-store.any.js",
      "request-cache-only-if-cached.any.js",
      "request-cache-reload.any.js",
      // Uses /common/get-host-info.sub.js.
      "request-keepalive.any.js",
    })
public class FetchRequestTest extends BaseTest {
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
              server.setLocationScript("/fetch/api/request/test.html"),
              "set_location.js",
              1,
              null);
        });
  }
}
