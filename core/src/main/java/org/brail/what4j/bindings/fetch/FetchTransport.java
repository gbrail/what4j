package org.brail.what4j.bindings.fetch;

/** Pluggable HTTP transport abstraction used by the {@code Fetch} binding. */
public interface FetchTransport {
  FetchHandle send(FetchRequest request, FetchListener listener);
}
