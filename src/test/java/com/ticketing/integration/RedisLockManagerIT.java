package com.ticketing.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.ticketing.integration.Concurrent.Outcome;
import com.ticketing.lock.LockOptions;
import com.ticketing.lock.LockResult;
import com.ticketing.lock.LockStore;
import com.ticketing.lock.RedisLockManager;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** O mesmo contrato do teste unitário (que usa um store em memória), agora contra um Redis de verdade. */
class RedisLockManagerIT extends AbstractIntegrationTest {

    @Autowired
    RedisLockManager locks;
    @Autowired
    LockStore store;

    private static String uniqueKey() {
        return "it:" + UUID.randomUUID();
    }

    @Test
    void lockProvidesMutualExclusionAcrossThreads() throws Exception {
        String key = uniqueKey();
        int[] counter = {0};

        // Leitura -> pausa -> escrita: sem exclusão mútua real, vários threads leriam o mesmo valor (lost update).
        List<Outcome<LockResult<Object>>> results = Concurrent.run(20, i -> () ->
                locks.<Object>tryWithLock(key, new LockOptions(15_000, 10_000), () -> {
                    int current = counter[0];
                    try {
                        Thread.sleep(5);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                    counter[0] = current + 1;
                    return null;
                }));

        assertThat(results).allSatisfy(o -> {
            assertThat(o.error()).isNull();
            assertThat(o.value().acquired()).isTrue();
        });
        assertThat(counter[0]).isEqualTo(20);
    }

    @Test
    void setIfAbsentOnlyAcceptsTheFirstOwner() {
        String key = uniqueKey();

        assertThat(store.setIfAbsent(key, "owner-a", 10_000)).isTrue();
        assertThat(store.setIfAbsent(key, "owner-b", 10_000)).isFalse();

        store.deleteIfEquals(key, "owner-a");
    }

    @Test
    void deleteIfEqualsOnlyReleasesTheLockForItsOwner() {
        String key = uniqueKey();
        store.setIfAbsent(key, "owner", 10_000);

        // Script Lua real: um token diferente não pode apagar o lock de outro.
        store.deleteIfEquals(key, "intruder");
        assertThat(store.setIfAbsent(key, "someone-else", 10_000)).as("lock continua ocupado").isFalse();

        store.deleteIfEquals(key, "owner");
        assertThat(store.setIfAbsent(key, "someone-else", 10_000)).as("lock liberado").isTrue();

        store.deleteIfEquals(key, "someone-else");
    }

    @Test
    void lockExpiresByItselfAfterTheLease() {
        String key = uniqueKey();
        assertThat(store.setIfAbsent(key, "crashed-process", 150)).isTrue();

        // Protege contra o processo que morreu segurando o lock: o TTL do Redis libera sozinho.
        await().atMost(Duration.ofSeconds(3)).until(() -> store.setIfAbsent(key, "new-owner", 10_000));

        store.deleteIfEquals(key, "new-owner");
    }

    @Test
    void lockIsNotAcquiredWhileAnotherOwnerHoldsIt() {
        String key = uniqueKey();
        // O manager prefixa a chave com "lock:" (ver RedisLockManagerTest).
        store.setIfAbsent("lock:" + key, "other-instance", 10_000);

        LockResult<String> result = locks.tryWithLock(key, new LockOptions(200, 1_000), () -> "never runs");

        assertThat(result.acquired()).isFalse();
        store.deleteIfEquals("lock:" + key, "other-instance");
    }
}
