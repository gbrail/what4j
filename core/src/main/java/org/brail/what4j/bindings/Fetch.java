package org.brail.what4j.bindings;

import org.brail.what4j.EventLoop;
import org.brail.what4j.bindings.fetch.FetchHandle;
import org.brail.what4j.bindings.fetch.FetchListener;
import org.brail.what4j.bindings.fetch.FetchRequest;
import org.brail.what4j.bindings.fetch.FetchTransport;
import org.brail.what4j.bindings.fetch.HttpClientFetchTransport;
import org.mozilla.javascript.Callable;
import org.mozilla.javascript.Context;
import org.mozilla.javascript.LambdaFunction;
import org.mozilla.javascript.ScriptRuntime;
import org.mozilla.javascript.Scriptable;
import org.mozilla.javascript.ScriptableObject;
import org.mozilla.javascript.Undefined;
import org.mozilla.javascript.VarScope;
import org.mozilla.javascript.typedarrays.NativeArrayBuffer;
import org.mozilla.javascript.typedarrays.NativeArrayBufferView;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Flow;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Native binding for the WHATWG Fetch standard's network transport. Bridges asynchronous HTTP
 * exchanges (including streaming request and response bodies) onto the scope's {@link EventLoop} so
 * all JS callbacks run on the Rhino thread.
 */
public final class Fetch {
  private static final Object TRANSPORT_KEY = new Object();

  /** Associates a custom {@link FetchTransport} with {@code scope}'s top-level scope. */
  public static void setTransport(VarScope scope, FetchTransport transport) {
    var top = ScriptableObject.getTopLevelScope(scope);
    top.associateValue(TRANSPORT_KEY, transport);
  }

  /**
   * Returns the {@link FetchTransport} for {@code scope}, defaulting to {@link
   * HttpClientFetchTransport}.
   */
  public static FetchTransport getTransport(VarScope scope) {
    Object val = ScriptableObject.getTopScopeValue(scope, TRANSPORT_KEY);
    return val instanceof FetchTransport t ? t : HttpClientFetchTransport.shared();
  }

  public static Scriptable init(Context cx, VarScope scope) {
    var o = cx.newObject(scope);
    o.put("send", o, new LambdaFunction(scope, "send", 5, Fetch::send));
    return o;
  }

  private static Object send(Context cx, VarScope scope, Object self, Object[] args) {
    if (args.length < 5) {
      throw ScriptRuntime.typeError("fetch.send requires 5 arguments");
    }
    String method = Context.toString(args[0]);
    String url = Context.toString(args[1]);
    List<FetchRequest.Header> headers = extractHeaders(args[2]);
    Scriptable callbacks = ScriptRuntime.toObject(scope, args[4]);

    var onResponse = getCallback(callbacks, "onResponse");
    var onData = getCallback(callbacks, "onData");
    var onEnd = getCallback(callbacks, "onEnd");
    var onError = getCallback(callbacks, "onError");

    var eventLoop = EventLoop.getOrCreate(scope);
    var transport = getTransport(scope);
    var ended = new AtomicBoolean(false);

    ByteBuffer bodyBuffer = null;
    StreamingRequestPublisher bodyPublisher = null;
    Object bodyArg = args[3];
    if (isStreamingBody(bodyArg)) {
      Scriptable streamCallbacks = (Scriptable) bodyArg;
      Callable pullCb = getCallback(streamCallbacks, "pull");
      Callable cancelCb = getCallback(streamCallbacks, "cancel");
      bodyPublisher = new StreamingRequestPublisher(cx, scope, eventLoop, pullCb, cancelCb);
    } else {
      bodyBuffer = extractBodyBuffer(bodyArg);
    }

    Runnable finishAsync =
        () -> {
          if (ended.compareAndSet(false, true)) {
            eventLoop.endAsync();
          }
        };

    eventLoop.beginAsync();
    var req = new FetchRequest(method, url, headers, bodyBuffer, bodyPublisher);
    FetchHandle handle;
    try {
      final StreamingRequestPublisher pubRef = bodyPublisher;
      handle =
          transport.send(
              req,
              new FetchListener() {
                @Override
                public void onResponse(
                    int status,
                    String statusText,
                    List<FetchRequest.Header> respHeaders,
                    String finalUrl) {
                  eventLoop.post(
                      c -> {
                        if (onResponse == null) {
                          return;
                        }
                        Object[] pairs = new Object[respHeaders.size()];
                        for (int i = 0; i < respHeaders.size(); i++) {
                          var h = respHeaders.get(i);
                          pairs[i] = c.newArray(scope, new Object[] {h.name(), h.value()});
                        }
                        var jsHeaders = c.newArray(scope, pairs);
                        onResponse.call(
                            c,
                            scope,
                            callbacks,
                            new Object[] {status, statusText, jsHeaders, finalUrl});
                      });
                }

                @Override
                public void onData(byte[] chunk) {
                  eventLoop.post(
                      c -> {
                        if (onData == null) {
                          return;
                        }
                        var ab = c.newObject(scope, "ArrayBuffer", new Object[] {chunk.length});
                        var u8 = c.newObject(scope, "Uint8Array", new Object[] {ab});
                        ByteBuffer bb = ((NativeArrayBuffer) ab).getByteBuffer();
                        bb.rewind();
                        bb.put(chunk);
                        bb.rewind();
                        onData.call(c, scope, callbacks, new Object[] {u8});
                      });
                }

                @Override
                public void onEnd() {
                  eventLoop.post(
                      c -> {
                        if (onEnd != null) {
                          onEnd.call(c, scope, callbacks, ScriptRuntime.emptyArgs);
                        }
                      });
                  finishAsync.run();
                }

                @Override
                public void onError(Throwable error) {
                  if (pubRef != null) {
                    pubRef.cancelFromTransport();
                  }
                  String message =
                      error != null && error.getMessage() != null
                          ? error.getMessage()
                          : (error != null ? error.getClass().getSimpleName() : "Network error");
                  eventLoop.post(
                      c -> {
                        if (onError != null) {
                          onError.call(c, scope, callbacks, new Object[] {message});
                        }
                      });
                  finishAsync.run();
                }
              });
    } catch (Throwable t) {
      if (bodyPublisher != null) {
        bodyPublisher.cancelFromTransport();
      }
      finishAsync.run();
      throw t;
    }

    if (bodyPublisher != null) {
      bodyPublisher.setHandle(handle);
    }

    var jsHandle = cx.newObject(scope);
    final StreamingRequestPublisher pubForCancel = bodyPublisher;
    jsHandle.put(
        "pull",
        jsHandle,
        new LambdaFunction(
            scope,
            "pull",
            0,
            (c, s, sl, a) -> {
              handle.requestMore();
              return Undefined.instance;
            }));
    jsHandle.put(
        "cancel",
        jsHandle,
        new LambdaFunction(
            scope,
            "cancel",
            0,
            (c, s, sl, a) -> {
              if (pubForCancel != null) {
                pubForCancel.cancelFromTransport();
              }
              handle.cancel();
              finishAsync.run();
              return Undefined.instance;
            }));
    return jsHandle;
  }

  private static boolean isStreamingBody(Object arg) {
    if (arg == null || Undefined.isUndefined(arg)) {
      return false;
    }
    if (arg instanceof NativeArrayBuffer || arg instanceof NativeArrayBufferView) {
      return false;
    }
    return arg instanceof Scriptable s && getCallback(s, "pull") != null;
  }

  private static Callable getCallback(Scriptable obj, String name) {
    Object val = ScriptableObject.getProperty(obj, name);
    if (val instanceof Callable c) {
      return c;
    }
    return null;
  }

  private static List<FetchRequest.Header> extractHeaders(Object arg) {
    var result = new ArrayList<FetchRequest.Header>();
    if (!(arg instanceof Scriptable arr)) {
      return result;
    }
    long len = ScriptRuntime.toUint32(ScriptableObject.getProperty(arr, "length"));
    for (long i = 0; i < len; i++) {
      Object entryObj = ScriptableObject.getProperty(arr, (int) i);
      if (entryObj instanceof Scriptable entry) {
        String name = Context.toString(ScriptableObject.getProperty(entry, 0));
        String value = Context.toString(ScriptableObject.getProperty(entry, 1));
        result.add(new FetchRequest.Header(name, value));
      }
    }
    return result;
  }

  /**
   * Extracts a {@link ByteBuffer} from a {@code BodyInit} argument. ArrayBuffer/TypedArray sources
   * are served zero-copy; other types trigger a copy wrapped in a heap-backed buffer.
   */
  private static ByteBuffer extractBodyBuffer(Object arg) {
    if (arg == null || Undefined.isUndefined(arg)) {
      return null;
    }
    if (arg instanceof NativeArrayBuffer buffer) {
      ByteBuffer bb = buffer.getByteBuffer();
      if (bb == null) {
        throw ScriptRuntime.typeError("Cannot send detached ArrayBuffer");
      }
      bb.rewind();
      return bb.duplicate();
    }
    if (arg instanceof NativeArrayBufferView view) {
      ByteBuffer bb = view.getBuffer().getByteBuffer();
      if (bb == null) {
        throw ScriptRuntime.typeError("Cannot send view of detached ArrayBuffer");
      }
      int offset = view.getByteOffset();
      int length = view.getByteLength();
      bb = bb.duplicate();
      bb.position(offset);
      bb.limit(offset + length);
      return bb;
    }
    throw ScriptRuntime.typeError("Request body must be an ArrayBuffer or ArrayBufferView");
  }

  /**
   * Bridges a JS {@code ReadableStream} request body to {@link java.net.http.HttpRequest}'s {@link
   * Flow.Publisher}. Pulls chunks on the Rhino {@link EventLoop} in response to downstream {@code
   * Subscription.request(n)} demand.
   */
  private static final class StreamingRequestPublisher implements Flow.Publisher<ByteBuffer> {
    private final VarScope scope;
    private final EventLoop eventLoop;
    private final Callable pullCb;
    private final Callable cancelCb;
    private final Callable jsPushFn;
    private final Callable jsCloseFn;
    private final Callable jsErrorFn;
    private final Object lock = new Object();

    private Flow.Subscriber<? super ByteBuffer> subscriber;
    private FetchHandle fetchHandle;
    private long demand = 0;
    private boolean pullInFlight = false;
    private boolean cancelled = false;
    private boolean completed = false;

    StreamingRequestPublisher(
        Context cx, VarScope scope, EventLoop eventLoop, Callable pullCb, Callable cancelCb) {
      this.scope = scope;
      this.eventLoop = eventLoop;
      this.pullCb = pullCb;
      this.cancelCb = cancelCb;
      this.jsPushFn = new LambdaFunction(scope, "push", 1, this::onJsPush);
      this.jsCloseFn = new LambdaFunction(scope, "close", 0, this::onJsClose);
      this.jsErrorFn = new LambdaFunction(scope, "error", 1, this::onJsError);
    }

    void setHandle(FetchHandle handle) {
      synchronized (lock) {
        this.fetchHandle = handle;
      }
    }

    void cancelFromTransport() {
      boolean shouldNotifyJs;
      synchronized (lock) {
        if (cancelled || completed) {
          return;
        }
        cancelled = true;
        shouldNotifyJs = true;
      }
      if (shouldNotifyJs && cancelCb != null) {
        eventLoop.post(c -> cancelCb.call(c, scope, null, ScriptRuntime.emptyArgs));
      }
    }

    @Override
    public void subscribe(Flow.Subscriber<? super ByteBuffer> subscriber) {
      synchronized (lock) {
        if (this.subscriber != null) {
          subscriber.onError(new IllegalStateException("Multiple subscribers not supported"));
          return;
        }
        this.subscriber = subscriber;
      }
      subscriber.onSubscribe(
          new Flow.Subscription() {
            @Override
            public void request(long n) {
              if (n <= 0) {
                failSubscriber(new IllegalArgumentException("Non-positive request: " + n));
                return;
              }
              boolean shouldPull = false;
              synchronized (lock) {
                if (cancelled || completed) {
                  return;
                }
                long updated = demand + n;
                demand = updated < 0 ? Long.MAX_VALUE : updated;
                if (!pullInFlight) {
                  pullInFlight = true;
                  shouldPull = true;
                }
              }
              if (shouldPull) {
                schedulePull();
              }
            }

            @Override
            public void cancel() {
              cancelFromTransport();
            }
          });
    }

    private void schedulePull() {
      eventLoop.post(
          c -> {
            synchronized (lock) {
              if (cancelled || completed) {
                return;
              }
            }
            pullCb.call(c, scope, null, new Object[] {jsPushFn, jsCloseFn, jsErrorFn});
          });
    }

    private Object onJsPush(Context cx, VarScope s, Object self, Object[] args) {
      ByteBuffer bb = extractBodyBuffer(args.length > 0 ? args[0] : Undefined.instance);
      Flow.Subscriber<? super ByteBuffer> sub;
      boolean needMore = false;
      synchronized (lock) {
        if (cancelled || completed) {
          return Undefined.instance;
        }
        sub = subscriber;
        boolean hasData = bb != null && bb.remaining() > 0;
        if (hasData) {
          if (demand > 0 && demand != Long.MAX_VALUE) {
            demand--;
          }
          pullInFlight = false;
          if (demand > 0) {
            pullInFlight = true;
            needMore = true;
          }
        } else {
          // Empty chunk: immediately pull again without consuming demand.
          needMore = true;
        }
      }
      if (bb != null && bb.remaining() > 0 && sub != null) {
        sub.onNext(bb);
      }
      if (needMore) {
        schedulePull();
      }
      return Undefined.instance;
    }

    private Object onJsClose(Context cx, VarScope s, Object self, Object[] args) {
      Flow.Subscriber<? super ByteBuffer> sub;
      synchronized (lock) {
        if (cancelled || completed) {
          return Undefined.instance;
        }
        completed = true;
        sub = subscriber;
      }
      if (sub != null) {
        sub.onComplete();
      }
      return Undefined.instance;
    }

    private Object onJsError(Context cx, VarScope s, Object self, Object[] args) {
      String msg = args.length > 0 ? Context.toString(args[0]) : "Request body stream error";
      failSubscriber(new IOException(msg));
      return Undefined.instance;
    }

    private void failSubscriber(Throwable error) {
      Flow.Subscriber<? super ByteBuffer> sub;
      FetchHandle h;
      synchronized (lock) {
        if (cancelled || completed) {
          return;
        }
        completed = true;
        sub = subscriber;
        h = fetchHandle;
      }
      if (sub != null) {
        sub.onError(error);
      }
      if (h != null) {
        h.cancel();
      }
    }
  }
}
