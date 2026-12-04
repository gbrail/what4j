package org.brail.what4j.bindings.fetch;

/** Handle for controlling an in-flight {@link FetchTransport} request from the JS stream layer. */
public interface FetchHandle {
  /** Requests the next response body chunk (backpressure signal from ReadableStream.pull). */
  void requestMore();

  /** Cancels the in-flight request or response body stream (AbortSignal or stream cancel). */
  void cancel();
}
