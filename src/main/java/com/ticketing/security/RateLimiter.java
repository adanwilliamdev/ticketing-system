package com.ticketing.security;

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

    public long current(String key) {
        String value = redis.opsForValue().get("rate:" + key);
        return value == null ? 0 : Long.parseLong(value);
    }
}
