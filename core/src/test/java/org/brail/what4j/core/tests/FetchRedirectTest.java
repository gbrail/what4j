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
    value = "wpt/fetch/api/redirect",
    suffixes = {".any.js"},
    exclude = {
      // Need get-host-info.sub.js / HTTP/2 / referrer / CORS / keepalive / tentative specs.
      "redirect-back-to-original-origin.any.js",
      "redirect-keepalive.any.js",
      "redirect-keepalive.https.any.js",
      "redirect-location-escape.tentative.any.js",
      "redirect-location.any.js",
      "redirect-method.any.js",
      "redirect-mode.any.js",
      "redirect-origin.any.js",
      "redirect-referrer-override.any.js",
      "redirect-referrer.any.js",
      "redirect-schemes.any.js",
      "redirect-to-dataurl.any.js",
      "redirect-upload.h2.any.js",
    })
public class FetchRedirectTest extends BaseTest {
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
              server.setLocationScript("/fetch/api/redirect/test.html"),
              "set_location.js",
              1,
              null);
        });
  }
}
