package org.brail.what4j.bindings.fetch;

import java.nio.ByteBuffer;
import java.util.List;
import java.util.concurrent.Flow;

/**
 * Immutable representation of an outgoing HTTP request passed to a {@link FetchTransport}.
 *
 * <p>Exactly one of {@code bodyBuffer} or {@code bodyPublisher} is non-null, representing a {@link
 * ByteBuffer} (either zero-copy for ArrayBuffer sources or a wrapped copy for other types) or a
 * streaming publisher, respectively.
 */
public record FetchRequest(
    String method,
    String url,
    List<Header> headers,
    ByteBuffer bodyBuffer,
    Flow.Publisher<ByteBuffer> bodyPublisher) {
  public record Header(String name, String value) {}
}
