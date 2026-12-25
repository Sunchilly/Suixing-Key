package com.changan.carctrl;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 后台任务入口。一次性任务统一走这里的线程池，长驻循环用 {@link #daemon} 造有名字的守护线程。
 *
 * <p>统一到一处是为了三件事：任务异常有兜底、线程名可辨认、不再每个调用点各自 new Thread
 * 导致线程数随功能增加而失控。确实需要循环 + 阻塞语义的场景（心跳、看门狗）仍用独立线程，
 * 因为线程池里的任务是短暂执行的，长驻循环会长期占住池内线程。
 */
public final class SxTask {

    private SxTask() {}

    private static final ExecutorService WORK = Executors.newCachedThreadPool(new ThreadFactory() {
        private final AtomicInteger seq = new AtomicInteger();

        @Override public Thread newThread(Runnable r) {
            Thread t = new Thread(r, "sx-task-" + seq.incrementAndGet());
            t.setDaemon(true);
            return t;
        }
    });

    /** 提交一次性后台任务；异常只进统一降噪日志，不打断调用方。 */
    public static Future<?> run(final String tag, final Runnable body) {
        return WORK.submit(new Runnable() {
            @Override public void run() {
                try {
                    body.run();
                } catch (Throwable t) {
                    SxLog.quiet(tag, t);
                }
            }
        });
    }

    /** 造一个带名字的守护线程，供确实需要长驻循环的场景使用；调用方自行 start。 */
    public static Thread daemon(String name, Runnable body) {
        Thread t = new Thread(body, name);
        t.setDaemon(true);
        return t;
    }
}
