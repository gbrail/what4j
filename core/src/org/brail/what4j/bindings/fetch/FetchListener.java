package org.brail.what4j.bindings.fetch;

import java.util.List;

/**
 * Callback interface invoked by a {@link FetchTransport} as an HTTP exchange progresses.
 * Implementations may invoke these methods from any background thread; the {@code Fetch} binding
 * marshals them onto the Rhino {@link org.brail.what4j.EventLoop}.
 */
public interface FetchListener {
  void onResponse(
      int status, String statusText, List<FetchRequest.Header> headers, String finalUrl);

  void onData(byte[] chunk);

  void onEnd();

  void onError(Throwable error);
}
