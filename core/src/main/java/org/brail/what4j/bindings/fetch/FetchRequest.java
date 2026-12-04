package org.brail.what4j.bindings.fetch;

import java.nio.ByteBuffer;
import java.util.List;
import java.util.concurrent.Flow;

/**
 * Immutable representation of an outgoing HTTP request passed to a {@link FetchTransport}.
 *
 * <p>Either {@code bodyBytes} (buffered body), {@code bodyPublisher} (streaming body), or neither
 * may be non-null.
 */
public record FetchRequest(
    String method,
    String url,
    List<Header> headers,
    byte[] bodyBytes,
    Flow.Publisher<ByteBuffer> bodyPublisher) {
  public record Header(String name, String value) {}

  public FetchRequest(String method, String url, List<Header> headers, byte[] bodyBytes) {
    this(method, url, headers, bodyBytes, null);
  }
}
