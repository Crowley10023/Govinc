package com.govinc.process.engine;

import jakarta.annotation.PreDestroy;
import org.springframework.stereotype.Component;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * The bounded executor of the process engine: two workers and a queue of 100 events. When the queue is full the event
 * is rejected (and logged by the caller) instead of blocking the thread that committed the user's change. It is a
 * wrapper and not an {@code Executor} bean so Spring Boot's default task executor stays untouched.
 */
@Component
public class ProcessExecutor {

    private final ThreadPoolExecutor executor = new ThreadPoolExecutor(2, 2, 30, TimeUnit.SECONDS, new ArrayBlockingQueue<>(100),
            runnable -> {
                Thread thread = new Thread(runnable, "process-engine");
                thread.setDaemon(true);
                return thread;
            }, new ThreadPoolExecutor.AbortPolicy());

    public ProcessExecutor() {
        executor.allowCoreThreadTimeOut(true);
    }

    /** @throws RejectedExecutionException when the queue is full */
    public void execute(Runnable task) {
        executor.execute(task);
    }

    @PreDestroy
    void shutdown() {
        executor.shutdownNow();
    }
}
