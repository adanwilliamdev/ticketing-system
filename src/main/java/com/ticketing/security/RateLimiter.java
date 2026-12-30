package com.ticketing.security;

import java.time.Duration;
import java.util.List;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

/** Contador de janela fixa no Redis, compartilhado entre instâncias. */
@Component
public class RateLimiter {

    private static final DefaultRedisScript<Long> INCREMENT = new DefaultRedisScript<>(
            """
            local n = redis.call("incr", KEYS[1])
            if n == 1 then
              redis.call("expire", KEYS[1], ARGV[1])
            end
            return n
            """,
            Long.class);

    private static final DefaultRedisScript<Long> REFUND = new DefaultRedisScript<>(
            """
            if tonumber(redis.call("get", KEYS[1]) or "0") > 0 then
              return redis.call("decr", KEYS[1])
            end
            return 0
            """,
            Long.class);

    private final StringRedisTemplate redis;

    public RateLimiter(StringRedisTemplate redis) {
        this.redis = redis;
    }

    /** Conta um evento e diz se ainda está dentro do limite. */
    public boolean tryAcquire(String key, int limit, long windowSeconds) {
        return increment(key, windowSeconds) <= limit;
    }

    public long increment(String key, long windowSeconds) {
        Long count = redis.execute(INCREMENT, List.of("rate:" + key), String.valueOf(windowSeconds));
        return count == null ? 0 : count;
    }

    /** Marca uma chave como conhecida por um tempo. */
    public void remember(String key, Duration ttl) {
        redis.opsForValue().set("rate:" + key, "1", ttl);
    }

    public boolean isKnown(String key) {
        return Boolean.TRUE.equals(redis.hasKey("rate:" + key));
    }

    /** Devolve uma tentativa contada (ex.: login bem-sucedido), sem criar chave nem renovar a janela. */
    public void refund(String key) {
        redis.execute(REFUND, List.of("rate:" + key));
    }
}
