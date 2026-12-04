package org.brail.what4j.core.tests;

import org.brail.what4j.What4J;
import org.brail.what4j.testrunner.BaseTest;
import org.brail.what4j.testrunner.TestBaseDir;
import org.brail.what4j.testrunner.WPTTestLauncher;
import org.brail.what4j.testrunner.WptHttpServer;

@TestBaseDir(
    value = "wpt/fetch/api/headers",
    suffixes = {".any.js"},
    exclude = {
      // Uses generator syntax (`function *()`), which Babel leaves untranspiled
      // and the pinned Rhino build cannot parse.
      "headers-basic.any.js",
      // Need live wptserve header-value/no-cors handling or full Request/Response features.
      "header-values.any.js",
      "header-values-normalize.any.js",
    })
public class FetchHeadersTest extends BaseTest {
  private static WptHttpServer server;

  @org.junit.jupiter.api.BeforeAll
  public static void startServer() throws java.io.IOException {
    server = new WptHttpServer();
  }

  @org.junit.jupiter.api.AfterAll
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
              "location.href = '" + server.baseUrl("/fetch/api/headers/test.html") + "';",
              "set_location.js",
              1,
              null);
        });
  }
}
