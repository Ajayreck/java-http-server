import java.util.ArrayDeque;
import java.util.Queue;

/** Fixed number of worker threads taking tasks from a bounded queue (producer-consumer). */
public class ThreadPool {
    private final Queue<Runnable> queue = new ArrayDeque<>();
    private final int capacity;
    private final Thread[] workers;
    private boolean stopped = false;

    public ThreadPool(int threads, int capacity) {
        this.capacity = capacity;
        workers = new Thread[threads];
        for (int i = 0; i < threads; i++) {
            workers[i] = new Thread(this::workLoop, "worker-" + i);
            workers[i].start();
        }
    }

    /** Returns false if the queue is full or the pool is stopped, so the caller can reject the work. */
    public synchronized boolean submit(Runnable task) {
        if (stopped || queue.size() >= capacity) return false;
        queue.add(task);
        notify();                       // wake one sleeping worker
        return true;
    }

    private synchronized Runnable take() throws InterruptedException {
        while (queue.isEmpty()) {       // "while", not "if": a thread can wake up with no work
            if (stopped) return null;
            wait();                     // releases the lock while sleeping
        }
        return queue.remove();
    }

    private void workLoop() {
        try {
            Runnable task;
            while ((task = take()) != null) {
                try {
                    task.run();         // runs outside the lock, so tasks run in parallel
                } catch (RuntimeException e) {
                    System.err.println("task failed: " + e);   // one bad task must not kill the worker
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** Lets queued tasks finish, then waits for all workers to exit. */
    public void shutdown() throws InterruptedException {
        synchronized (this) {
            stopped = true;
            notifyAll();
        }
        for (Thread t : workers) t.join();
    }
}
