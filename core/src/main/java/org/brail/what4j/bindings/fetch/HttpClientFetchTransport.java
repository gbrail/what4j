package org.brail.what4j.bindings.fetch;

import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Flow;

/**
 * Default {@link FetchTransport} backed by {@link java.net.http.HttpClient}.
 *
 * <p>Redirects are NOT followed automatically ({@link HttpClient.Redirect#NEVER}) so that the JS
 * Fetch layer can implement WHATWG redirect modes ({@code follow}, {@code error}, {@code manual}),
 * method rewriting, cross-origin header stripping, and {@code Response.redirected}.
 */
public final class HttpClientFetchTransport implements FetchTransport {
  private static final Set<String> RESTRICTED_HEADERS =
      Set.of("connection", "content-length", "expect", "host", "upgrade");

  private static final HttpClientFetchTransport SHARED = new HttpClientFetchTransport();

  private final HttpClient client;

  public HttpClientFetchTransport() {
    this(HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build());
  }

  public HttpClientFetchTransport(HttpClient client) {
    this.client = client;
  }

  public static HttpClientFetchTransport shared() {
    return SHARED;
  }

  @Override
  public FetchHandle send(FetchRequest request, FetchListener listener) {
    var builder = HttpRequest.newBuilder().uri(URI.create(request.url()));
    for (var h : request.headers()) {
      if (!RESTRICTED_HEADERS.contains(h.name().toLowerCase(Locale.ROOT))) {
        builder.header(h.name(), h.value());
      }
    }
    HttpRequest.BodyPublisher publisher;
    if (request.bodyPublisher() != null) {
      publisher = HttpRequest.BodyPublishers.fromPublisher(request.bodyPublisher());
    } else if (request.bodyBuffer() != null) {
      publisher =
          HttpRequest.BodyPublishers.fromPublisher(new SingleBufferPublisher(request.bodyBuffer()));
    } else {
      publisher = HttpRequest.BodyPublishers.noBody();
    }
    builder.method(request.method(), publisher);

    var state = new ExchangeState(listener);
    CompletableFuture<HttpResponse<Flow.Publisher<List<ByteBuffer>>>> future =
        client.sendAsync(builder.build(), HttpResponse.BodyHandlers.ofPublisher());
    state.setFuture(future);

    future.whenComplete(
        (response, error) -> {
          if (error != null) {
            Throwable cause = error instanceof CompletionException ce ? ce.getCause() : error;
            state.fail(cause);
            return;
          }
          if (state.isCancelled()) {
            response.body().subscribe(new CancellingSubscriber());
            return;
          }
          var respHeaders = new ArrayList<FetchRequest.Header>();
          response
              .headers()
              .map()
              .forEach(
                  (name, values) -> {
                    for (var val : values) {
                      respHeaders.add(new FetchRequest.Header(name, val));
                    }
                  });
          listener.onResponse(response.statusCode(), "", respHeaders, response.uri().toString());
          response.body().subscribe(state);
        });

    return state;
  }

  private static final class CancellingSubscriber implements Flow.Subscriber<List<ByteBuffer>> {
    @Override
    public void onSubscribe(Flow.Subscription subscription) {
      subscription.cancel();
    }

    @Override
    public void onNext(List<ByteBuffer> item) {}

    @Override
    public void onError(Throwable throwable) {}

    @Override
    public void onComplete() {}
  }

  private static final class ExchangeState
      implements FetchHandle, Flow.Subscriber<List<ByteBuffer>> {
    private final FetchListener listener;
    private final Object lock = new Object();
    private CompletableFuture<?> future;
    private Flow.Subscription subscription;
    private int pendingRequests = 0;
    private boolean cancelled = false;
    private boolean terminated = false;

    ExchangeState(FetchListener listener) {
      this.listener = listener;
    }

    void setFuture(CompletableFuture<?> future) {
      CompletableFuture<?> toCancel = null;
      synchronized (lock) {
        this.future = future;
        if (cancelled) {
          toCancel = future;
        }
      }
      if (toCancel != null) {
        toCancel.cancel(true);
      }
    }

    boolean isCancelled() {
      synchronized (lock) {
        return cancelled;
      }
    }

    void fail(Throwable error) {
      synchronized (lock) {
        if (cancelled || terminated) {
          return;
        }
        terminated = true;
      }
      listener.onError(error);
    }

    @Override
    public void requestMore() {
      Flow.Subscription sub;
      synchronized (lock) {
        if (cancelled || terminated) {
          return;
        }
        if (subscription == null) {
          pendingRequests++;
          return;
        }
        sub = subscription;
      }
      sub.request(1);
    }

    @Override
    public void cancel() {
      CompletableFuture<?> f;
      Flow.Subscription sub;
      synchronized (lock) {
        if (cancelled) {
          return;
        }
        cancelled = true;
        f = future;
        sub = subscription;
      }
      if (sub != null) {
        sub.cancel();
      }
      if (f != null) {
        f.cancel(true);
      }
    }

    @Override
    public void onSubscribe(Flow.Subscription subscription) {
      int toRequest = 0;
      boolean cancelNow;
      synchronized (lock) {
        this.subscription = subscription;
        cancelNow = cancelled;
        if (!cancelNow && pendingRequests > 0) {
          toRequest = pendingRequests;
          pendingRequests = 0;
        }
      }
      if (cancelNow) {
        subscription.cancel();
      } else if (toRequest > 0) {
        subscription.request(toRequest);
      }
    }

    @Override
    public void onNext(List<ByteBuffer> items) {
      if (isCancelled()) {
        return;
      }
      var out = new ByteArrayOutputStream();
      for (var buf : items) {
        var dup = buf.duplicate();
        if (dup.hasRemaining()) {
          byte[] bytes = new byte[dup.remaining()];
          dup.get(bytes);
          out.writeBytes(bytes);
        }
      }
      if (out.size() == 0) {
        requestMore();
        return;
      }
      listener.onData(out.toByteArray());
    }

    @Override
    public void onError(Throwable throwable) {
      fail(throwable);
    }

    @Override
    public void onComplete() {
      synchronized (lock) {
        if (cancelled || terminated) {
          return;
        }
        terminated = true;
      }
      listener.onEnd();
    }
  }

  /** A {@link Flow.Publisher} that emits a single {@link ByteBuffer} then completes. */
  private static final class SingleBufferPublisher implements Flow.Publisher<ByteBuffer> {
    private final ByteBuffer buffer;

    SingleBufferPublisher(ByteBuffer buffer) {
      this.buffer = buffer;
    }

    @Override
    public void subscribe(Flow.Subscriber<? super ByteBuffer> subscriber) {
      subscriber.onSubscribe(
          new Flow.Subscription() {
            private boolean emitted = false;

            @Override
            public void request(long n) {
              if (n > 0 && !emitted) {
                emitted = true;
                subscriber.onNext(buffer);
                subscriber.onComplete();
              }
            }

            @Override
            public void cancel() {}
          });
    }
  }
}
