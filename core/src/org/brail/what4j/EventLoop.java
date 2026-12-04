package org.brail.what4j;

import org.mozilla.javascript.Context;
import org.mozilla.javascript.ScriptableObject;
import org.mozilla.javascript.VarScope;

import java.util.ArrayDeque;
import java.util.PriorityQueue;
import java.util.Queue;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * Single-threaded event loop for a Rhino {@link VarScope}, bridging background Java async
 * operations (such as HTTP responses) and scheduled timers onto the Rhino thread.
 *
 * <p>Background threads enqueue callbacks via {@link #post(Consumer)} and track in-flight work via
 * {@link #beginAsync()} / {@link #endAsync()}. Each call to {@link #runTurn(Context)} runs at most
 * one ready task or expired timer and then drains the engine's microtask queue.
 */
public final class EventLoop {
  private static final Object SCOPE_KEY = new Object();

  private final Object lock = new Object();
  private final Queue<Consumer<Context>> readyTasks = new ArrayDeque<>();
  private final PriorityQueue<ScheduledTask> timers = new PriorityQueue<>();
  private long nextSeq = 0;
  private int activeAsyncOps = 0;

  /** Handle for cancelling a scheduled timer before it fires. */
  public interface TimerHandle {
    void cancel();
  }

  private static final class ScheduledTask implements Comparable<ScheduledTask>, TimerHandle {
    final long deadlineMs;
    final long seq;
    final Consumer<Context> task;
    boolean cancelled;

    ScheduledTask(long deadlineMs, long seq, Consumer<Context> task) {
      this.deadlineMs = deadlineMs;
      this.seq = seq;
      this.task = task;
    }

    @Override
    public void cancel() {
      cancelled = true;
    }

    @Override
    public int compareTo(ScheduledTask other) {
      int cmp = Long.compare(deadlineMs, other.deadlineMs);
      return cmp != 0 ? cmp : Long.compare(seq, other.seq);
    }
  }

  /**
   * Returns the {@link EventLoop} associated with the top-level scope of {@code scope}, creating
   * and associating one if absent.
   */
  public static EventLoop getOrCreate(VarScope scope) {
    var top = ScriptableObject.getTopLevelScope(scope);
    Object existing = top.getAssociatedValue(SCOPE_KEY);
    if (existing instanceof EventLoop loop) {
      return loop;
    }
    var created = new EventLoop();
    Object raced = top.associateValue(SCOPE_KEY, created);
    return (EventLoop) raced;
  }

  /** Enqueues a callback from any thread to execute on the Rhino thread in a future turn. */
  public void post(Consumer<Context> task) {
    synchronized (lock) {
      readyTasks.add(task);
      lock.notifyAll();
    }
  }

  /** Schedules a callback to run after {@code delayMs} milliseconds. */
  public TimerHandle schedule(long delayMs, Consumer<Context> task) {
    long clamped = Math.max(0L, delayMs);
    long deadline = System.currentTimeMillis() + clamped;
    synchronized (lock) {
      var scheduled = new ScheduledTask(deadline, nextSeq++, task);
      timers.add(scheduled);
      lock.notifyAll();
      return scheduled;
    }
  }

  /** Marks an in-flight asynchronous background operation as started. */
  public void beginAsync() {
    synchronized (lock) {
      activeAsyncOps++;
    }
  }

  /** Marks an in-flight asynchronous background operation as finished. */
  public void endAsync() {
    synchronized (lock) {
      if (activeAsyncOps > 0) {
        activeAsyncOps--;
      }
      lock.notifyAll();
    }
  }

  /** Returns true if any tasks, non-cancelled timers, or async operations remain. */
  public boolean hasPendingWork() {
    synchronized (lock) {
      pruneCancelledTimersLocked();
      return !readyTasks.isEmpty() || !timers.isEmpty() || activeAsyncOps > 0;
    }
  }

  /**
   * Runs one event-loop turn: executes the next ready task or expired timer (waiting if needed for
   * a pending timer or async operation), then processes microtasks.
   *
   * @return {@code true} if a task or timer ran, {@code false} if the loop is idle (or interrupted)
   */
  public boolean runTurn(Context cx) {
    Consumer<Context> nextTask;
    synchronized (lock) {
      while (true) {
        if (!readyTasks.isEmpty()) {
          nextTask = readyTasks.poll();
          break;
        }
        pruneCancelledTimersLocked();
        ScheduledTask head = timers.peek();
        long now = System.currentTimeMillis();
        if (head != null && head.deadlineMs <= now) {
          timers.poll();
          nextTask = head.task;
          break;
        }
        if (head == null && activeAsyncOps == 0) {
          return false;
        }
        try {
          if (head != null) {
            long waitMs = Math.max(1L, head.deadlineMs - now);
            lock.wait(waitMs);
          } else {
            lock.wait();
          }
        } catch (InterruptedException e) {
          Thread.currentThread().interrupt();
          return false;
        }
      }
    }

    nextTask.accept(cx);
    cx.processMicrotasks();
    return true;
  }

  /**
   * Drains microtasks and runs turns until no pending tasks, timers, or async operations remain.
   */
  public void runUntilIdle(Context cx) {
    cx.processMicrotasks();
    while (runTurn(cx)) {}
  }

  /** Runs turns until {@code done} returns {@code true} or the loop becomes idle. */
  public void runUntil(Context cx, BooleanSupplier done) {
    while (!done.getAsBoolean() && runTurn(cx)) {}
  }

  private void pruneCancelledTimersLocked() {
    while (!timers.isEmpty() && timers.peek().cancelled) {
      timers.poll();
    }
  }
}
