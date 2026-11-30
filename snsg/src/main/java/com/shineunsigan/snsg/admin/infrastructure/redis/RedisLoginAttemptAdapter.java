package com.shineunsigan.snsg.admin.infrastructure.redis;

import java.time.Duration;
import java.util.List;
import java.util.OptionalInt;
import java.util.function.Consumer;

import org.springframework.data.redis.core.RedisOperations;
import org.springframework.data.redis.core.SessionCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

import com.shineunsigan.snsg.admin.application.port.out.LoginAttemptPort;

/**
 * 어드민 로그인 시도를 Redis에 센다.
 * <p>
 * {@code admin-login-fail:{loginId}}에 시도 횟수(INCR)를, 잠기면 {@code admin-login-lock:{loginId}}를 둔다.
 * 두 키 모두 TTL이 잠금 시간이라 정리 작업이 없다. 시도 사이가 잠금 시간보다 벌어지면 횟수가 사라진다.
 * <p>
 * 시도 시작은 "잠금 확인 → 횟수 확인 → INCR → TTL"을 Lua 스크립트 하나로 원자적으로 한다. 조건 분기가 있어
 * MULTI/EXEC로는 묶을 수 없다. 키 두 개를 함께 바꾸며 TTL을 거는 잠금은 MULTI/EXEC로 묶어 TTL 없는 키가 남지 않게 한다.
 */
@Component
public class RedisLoginAttemptAdapter implements LoginAttemptPort {

    private static final String FAILURE_KEY_PREFIX = "admin-login-fail:";
    private static final String LOCK_KEY_PREFIX = "admin-login-lock:";
    private static final String LOCKED = "1";
    private static final long REJECTED = 0L;

    /**
     * KEYS[1] 횟수 키, KEYS[2] 잠금 키, ARGV[1] 최대 횟수, ARGV[2] TTL(ms). 잠겼거나 횟수가 최대면 키를 바꾸지 않고 0,
     * 아니면 INCR·PEXPIRE 뒤 이번 시도 번호를 돌려준다.
     */
    private static final RedisScript<Long> TRY_START_SCRIPT = new DefaultRedisScript<>("""
            if redis.call('EXISTS', KEYS[2]) == 1 then return 0 end
            local attempts = tonumber(redis.call('GET', KEYS[1]) or '0')
            if attempts >= tonumber(ARGV[1]) then return 0 end
            attempts = redis.call('INCR', KEYS[1])
            redis.call('PEXPIRE', KEYS[1], ARGV[2])
            return attempts
            """, Long.class);

    private final StringRedisTemplate redisTemplate;

    public RedisLoginAttemptAdapter(StringRedisTemplate redisTemplate) {
        this.redisTemplate = redisTemplate;
    }

    @Override
    public OptionalInt tryStart(String loginId, int maxFailures, Duration lockDuration) {
        Long attempt = redisTemplate.execute(TRY_START_SCRIPT, List.of(failureKey(loginId), lockKey(loginId)),
                String.valueOf(maxFailures), String.valueOf(lockDuration.toMillis()));
        if (attempt == null || attempt == REJECTED) {
            return OptionalInt.empty();
        }
        return OptionalInt.of(attempt.intValue());
    }

    @Override
    public boolean recordFailure(String loginId, int attempt, int maxFailures, Duration lockDuration) {
        if (attempt < maxFailures) {
            return false;
        }
        lock(loginId, lockDuration);
        return true;
    }

    @Override
    public void reset(String loginId) {
        redisTemplate.delete(failureKey(loginId));
    }

    /** 잠금 키를 만들고 횟수를 지운다. 잠금이 풀리면 처음부터 다시 센다. */
    private void lock(String loginId, Duration lockDuration) {
        executeInTransaction(operations -> {
            operations.opsForValue().set(lockKey(loginId), LOCKED, lockDuration);
            operations.delete(failureKey(loginId));
        });
    }

    private List<Object> executeInTransaction(Consumer<RedisOperations<String, String>> commands) {
        return redisTemplate.execute(new SessionCallback<List<Object>>() {
            @Override
            @SuppressWarnings("unchecked")
            public <K, V> List<Object> execute(RedisOperations<K, V> operations) {
                RedisOperations<String, String> stringOperations = (RedisOperations<String, String>) operations;
                stringOperations.multi();
                commands.accept(stringOperations);
                return stringOperations.exec();
            }
        });
    }

    private String failureKey(String loginId) {
        return FAILURE_KEY_PREFIX + loginId;
    }

    private String lockKey(String loginId) {
        return LOCK_KEY_PREFIX + loginId;
    }
}
