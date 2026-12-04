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
    value = "wpt/fetch/api/response",
    suffixes = {".any.js"},
    exclude = {
      // Needs a DOM / HTML iframe (document.createElement('iframe')).
      "response-blob-realm.any.js",
    })
public class FetchResponseTest extends BaseTest {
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
              "location.href = '" + server.baseUrl("/fetch/api/response/test.html") + "';",
              "set_location.js",
              1,
              null);
        });
  }
}
