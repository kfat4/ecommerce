package com.ecommerce.common.idempotency;

import org.springframework.data.redis.core.StringRedisTemplate;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.util.Optional;

/**
 * Redis is shared by all instances of a service, so a retry that lands on a different replica
 * (round-robin load balancing) still sees the first attempt – a prerequisite for horizontal scaling.
 */
public class RedisIdempotencyStore implements IdempotencyStore {

    private final StringRedisTemplate stringRedisTemplate;
    private final ObjectMapper objectMapper;

    public RedisIdempotencyStore(StringRedisTemplate stringRedisTemplate, ObjectMapper objectMapper) {
        this.stringRedisTemplate = stringRedisTemplate;
        this.objectMapper = objectMapper;
    }

    @Override
    public Optional<IdempotencyRecord> find(String key) {
        String json = stringRedisTemplate.opsForValue().get(key);
        return json == null ? Optional.empty() : Optional.of(objectMapper.readValue(json, IdempotencyRecord.class));
    }

    @Override
    public boolean tryAcquire(String key, IdempotencyRecord inProgress, Duration ttl) {
        Boolean acquired = stringRedisTemplate.opsForValue().setIfAbsent(key,
                objectMapper.writeValueAsString(inProgress), ttl);
        return Boolean.TRUE.equals(acquired);
    }

    @Override
    public void complete(String key, IdempotencyRecord completed, Duration ttl) {
        stringRedisTemplate.opsForValue().set(key, objectMapper.writeValueAsString(completed), ttl);
    }

    @Override
    public void release(String key) {
        stringRedisTemplate.delete(key);
    }
}
