package com.ticketing.integration;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.IntFunction;

/** Dispara N tarefas no mesmo instante (largada sincronizada) e devolve o resultado de cada uma. */
final class Concurrent {

    /** Resultado de uma tarefa: o valor retornado ou o erro lançado. */
    record Outcome<T>(T value, Throwable error) {
        boolean succeeded() {
            return error == null;
        }
    }

    private Concurrent() {
    }

    /**
     * @param threads quantidade de threads — todas são criadas e ficam prontas antes da largada
     * @param task    recebe o índice da thread (0..threads-1) e devolve o que ela deve executar
     */
    static <T> List<Outcome<T>> run(int threads, IntFunction<Callable<T>> task) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            CountDownLatch ready = new CountDownLatch(threads);
            CountDownLatch start = new CountDownLatch(1);
            List<Future<Outcome<T>>> futures = new ArrayList<>();

            for (int i = 0; i < threads; i++) {
                Callable<T> work = task.apply(i);
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    start.await();
                    try {
                        return new Outcome<>(work.call(), null);
                    } catch (Throwable error) {
                        return new Outcome<>(null, error);
                    }
                }));
            }

            assertThat(ready.await(10, TimeUnit.SECONDS)).as("todas as threads prontas").isTrue();
            start.countDown();

            List<Outcome<T>> outcomes = new ArrayList<>();
            for (Future<Outcome<T>> future : futures) {
                outcomes.add(future.get(60, TimeUnit.SECONDS));
            }
            return outcomes;
        } finally {
            pool.shutdownNow();
        }
    }
}
