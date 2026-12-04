package org.brail.what4j.testrunner;

import org.brail.what4j.EventLoop;
import org.mozilla.javascript.Callable;
import org.mozilla.javascript.Context;
import org.mozilla.javascript.LambdaFunction;
import org.mozilla.javascript.ScriptRuntime;
import org.mozilla.javascript.ScriptableObject;
import org.mozilla.javascript.Undefined;
import org.mozilla.javascript.VarScope;

import java.util.Arrays;
import java.util.HashMap;

/**
 * Implement setTimeout and clearTimeout for the test harness, backed by {@link EventLoop} so timers
 * interleave cleanly with asynchronous Java operations such as Fetch.
 *
 * <p>Timer IDs are positive integers, as in browsers: no timer can have ID 0, so the {@code
 * clearTimeout(null)} and {@code clearTimeout(undefined)} calls that testharness.js makes when a
 * test without a "timeout" property completes (both convert to 0) are safe no-ops.
 */
public class MinimalTimers {
  private final EventLoop eventLoop;
  private final HashMap<Integer, EventLoop.TimerHandle> timers = new HashMap<>();
  private int nextId = 1;

  public MinimalTimers() {
    this(new EventLoop());
  }

  public MinimalTimers(EventLoop eventLoop) {
    this.eventLoop = eventLoop;
  }

  /**
   * Register the "setTimeout" and "clearTimeout" functions in the specified scope for the current
   * context.
   */
  public void init(VarScope scope) {
    ScriptableObject.defineProperty(
        scope,
        "setTimeout",
        new LambdaFunction(scope, "setTimeout", 2, this::setTimeout),
        ScriptableObject.DONTENUM);
    ScriptableObject.defineProperty(
        scope,
        "clearTimeout",
        new LambdaFunction(scope, "clearTimeout", 1, this::clearTimeout),
        ScriptableObject.DONTENUM);
  }

  /**
   * Fire the next pending timer or event-loop task, sleeping until its deadline if needed.
   *
   * @return false if there is no pending work, true if a task or timer ran
   */
  public boolean run(Context cx, VarScope scope) {
    return eventLoop.runTurn(cx);
  }

  private Object setTimeout(Context cx, VarScope scope, Object thisObj, Object[] args) {
    if (args.length < 1) {
      throw ScriptRuntime.typeError("setTimeout requires a handler argument");
    }
    // The delay is optional and defaults to 0.
    long timeout = 0;
    int argOffset = 1;
    if (args.length >= 2) {
      timeout = (long) ScriptRuntime.toNumber(args[1]);
      argOffset = 2;
    }
    if (timeout < 0) {
      timeout = 0;
    }
    if (timeout > Integer.MAX_VALUE) {
      timeout = Integer.MAX_VALUE;
    }
    Object[] timerArgs =
        args.length > argOffset
            ? Arrays.copyOfRange(args, argOffset, args.length)
            : ScriptRuntime.emptyArgs;
    Callable callback;
    if (args[0] instanceof Callable function) {
      callback = function;
    } else {
      // Per the HTML spec, a non-function handler is stringified and compiled and
      // run as a classic script when the timer fires.
      String code = Context.toString(args[0]);
      callback = (c, s, t, a) -> c.evaluateString(s, code, "setTimeout", 1, null);
    }
    int id = nextId++;
    var handle =
        eventLoop.schedule(
            timeout,
            c -> {
              timers.remove(id);
              // Per the HTML spec, timer callbacks run with this value set to the global
              // object, so even strict-mode functions observe this === globalThis.
              var global = ScriptableObject.getTopLevelScope(scope).getGlobalThis();
              callback.call(c, scope, global, timerArgs);
            });
    timers.put(id, handle);
    return id;
  }

  private Object clearTimeout(Context cx, VarScope scope, Object thisObj, Object[] args) {
    // The ID argument is optional and defaults to 0; since no timer can have ID 0,
    // clearTimeout(), clearTimeout(null), and clearTimeout(undefined) are no-ops.
    if (args.length >= 1) {
      var handle = timers.remove(ScriptRuntime.toInt32(args[0]));
      if (handle != null) {
        handle.cancel();
      }
    }
    return Undefined.instance;
  }
}
