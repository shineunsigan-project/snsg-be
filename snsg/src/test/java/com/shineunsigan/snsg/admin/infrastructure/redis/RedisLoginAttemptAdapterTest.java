package com.shineunsigan.snsg.admin.infrastructure.redis;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;

import com.shineunsigan.snsg.admin.application.port.out.LoginAttemptPort;

/**
 * 실제 Redis에 붙어 시도 횟수·잠금 키와 TTL을 본다. 공유 Redis라 고정 아이디를 쓰고, 만든 키는 이름으로 지운다.
 */
@SpringBootTest
class RedisLoginAttemptAdapterTest {

    private static final String LOGIN_ID = "testlockfixed01";
    private static final String FAILURE_KEY = "admin-login-fail:" + LOGIN_ID;
    private static final String LOCK_KEY = "admin-login-lock:" + LOGIN_ID;
    private static final int MAX_FAILURES = 3;
    private static final Duration LOCK_DURATION = Duration.ofMinutes(7);

    @Autowired
    private LoginAttemptPort loginAttemptPort;

    @Autowired
    private StringRedisTemplate redisTemplate;

    @AfterEach
    void clear() {
        redisTemplate.delete(List.of(FAILURE_KEY, LOCK_KEY));
    }

    @Test
    @DisplayName("시도를 시작하면 번호가 1부터 늘고 횟수 키에 TTL이 걸린다. 설정 횟수 전의 실패는 잠그지 않는다")
    void countsFailuresWithTtl() {
        assertThat(loginAttemptPort.tryStart(LOGIN_ID, MAX_FAILURES, LOCK_DURATION)).hasValue(1);
        assertThat(loginAttemptPort.recordFailure(LOGIN_ID, 1, MAX_FAILURES, LOCK_DURATION)).isFalse();
        assertThat(loginAttemptPort.tryStart(LOGIN_ID, MAX_FAILURES, LOCK_DURATION)).hasValue(2);
        assertThat(loginAttemptPort.recordFailure(LOGIN_ID, 2, MAX_FAILURES, LOCK_DURATION)).isFalse();

        assertThat(redisTemplate.opsForValue().get(FAILURE_KEY)).isEqualTo("2");
        assertThat(redisTemplate.getExpire(FAILURE_KEY, TimeUnit.SECONDS))
                .isPositive()
                .isLessThanOrEqualTo(LOCK_DURATION.toSeconds());
        assertThat(redisTemplate.hasKey(LOCK_KEY)).isFalse();
    }

    @Test
    @DisplayName("설정 횟수번째 시도가 실패하면 잠기고 잠금 키의 TTL은 잠금 시간 이하다. 이후 시도는 시작되지 않는다")
    void locksAtMaxFailures() {
        failUntilLocked();

        assertThat(redisTemplate.getExpire(LOCK_KEY, TimeUnit.SECONDS))
                .isPositive()
                .isLessThanOrEqualTo(LOCK_DURATION.toSeconds());
        assertThat(loginAttemptPort.tryStart(LOGIN_ID, MAX_FAILURES, LOCK_DURATION)).isEmpty();
    }

    @Test
    @DisplayName("잠기지 않은 상태에서 초기화하면 횟수 키가 없고 다음 시도 번호가 1이다")
    void reset() {
        loginAttemptPort.tryStart(LOGIN_ID, MAX_FAILURES, LOCK_DURATION);
        loginAttemptPort.tryStart(LOGIN_ID, MAX_FAILURES, LOCK_DURATION);

        loginAttemptPort.reset(LOGIN_ID);

        assertThat(redisTemplate.hasKey(FAILURE_KEY)).isFalse();
        assertThat(loginAttemptPort.tryStart(LOGIN_ID, MAX_FAILURES, LOCK_DURATION)).hasValue(1);
    }

    @Test
    @DisplayName("초기화해도 이미 걸린 잠금은 지우지 않는다. 다음 시도는 시작되지 않는다")
    void resetKeepsLock() {
        failUntilLocked();

        loginAttemptPort.reset(LOGIN_ID);

        assertThat(redisTemplate.hasKey(LOCK_KEY)).isTrue();
        assertThat(loginAttemptPort.tryStart(LOGIN_ID, MAX_FAILURES, LOCK_DURATION)).isEmpty();
    }

    @Test
    @DisplayName("잠금 키가 있으면 시도를 시작하지 않고 횟수 키의 값과 TTL을 늘리지 않는다")
    void rejectedWhileLockedKeepsCount() {
        loginAttemptPort.tryStart(LOGIN_ID, MAX_FAILURES, LOCK_DURATION);
        redisTemplate.opsForValue().set(LOCK_KEY, "1", LOCK_DURATION);
        long ttlBefore = shortenFailureTtl();

        assertThat(loginAttemptPort.tryStart(LOGIN_ID, MAX_FAILURES, LOCK_DURATION)).isEmpty();

        assertThat(redisTemplate.opsForValue().get(FAILURE_KEY)).isEqualTo("1");
        assertThat(redisTemplate.getExpire(FAILURE_KEY, TimeUnit.MILLISECONDS)).isLessThanOrEqualTo(ttlBefore);
    }

    @Test
    @DisplayName("응답 전 시도가 이미 설정 횟수면 시도를 시작하지 않고 횟수 키의 값과 TTL을 늘리지 않는다")
    void rejectedAtMaxAttemptsKeepsCount() {
        for (int i = 0; i < MAX_FAILURES; i++) {
            loginAttemptPort.tryStart(LOGIN_ID, MAX_FAILURES, LOCK_DURATION);
        }
        long ttlBefore = shortenFailureTtl();

        assertThat(loginAttemptPort.tryStart(LOGIN_ID, MAX_FAILURES, LOCK_DURATION)).isEmpty();

        assertThat(redisTemplate.opsForValue().get(FAILURE_KEY)).isEqualTo(String.valueOf(MAX_FAILURES));
        assertThat(redisTemplate.getExpire(FAILURE_KEY, TimeUnit.MILLISECONDS)).isLessThanOrEqualTo(ttlBefore);
        assertThat(redisTemplate.hasKey(LOCK_KEY)).isFalse();
    }

    /** 설정 횟수만큼 시도하고 모두 실패를 알린다. 마지막 실패에서 잠긴다. */
    private void failUntilLocked() {
        for (int attempt = 1; attempt <= MAX_FAILURES; attempt++) {
            assertThat(loginAttemptPort.tryStart(LOGIN_ID, MAX_FAILURES, LOCK_DURATION)).hasValue(attempt);
            assertThat(loginAttemptPort.recordFailure(LOGIN_ID, attempt, MAX_FAILURES, LOCK_DURATION))
                    .isEqualTo(attempt == MAX_FAILURES);
        }
    }

    /**
     * 횟수 키의 TTL을 잠금 시간보다 짧게(1분) 줄이고 그 값을 돌려준다. 거부된 시도가 TTL을 다시 걸면
     * 잠금 시간(7분) 가까이로 늘어나 구분된다.
     */
    private long shortenFailureTtl() {
        redisTemplate.expire(FAILURE_KEY, Duration.ofMinutes(1));
        return redisTemplate.getExpire(FAILURE_KEY, TimeUnit.MILLISECONDS);
    }
}
