package com.shineunsigan.snsg.admin.application.port.out;

import java.time.Duration;
import java.util.OptionalInt;

/**
 * 어드민 로그인 시도 횟수와 잠금. 아이디는 입력한 문자열 그대로 묶는다.
 * 계정이 없는 아이디도 똑같이 센다. 그래야 잠금 응답으로 계정이 있는지 드러나지 않는다.
 * <p>
 * 시도는 비밀번호를 대조하기 <b>전에</b> 센다. 동시 요청이 몇 개든 틀린 비밀번호 대조는 한 잠금 기간에
 * {@code maxFailures}번을 넘지 않는다(성공은 {@link #reset}으로 횟수를 지워 이후 새로 센다).
 * 잠금 정책(횟수·시간)은 호출하는 쪽이 넘긴다. 구현은 infrastructure의 Redis 어댑터다.
 */
public interface LoginAttemptPort {

    /**
     * 시도를 하나 시작한다. 잠겨 있거나 센 시도가 이미 {@code maxFailures}이면 빈 값을 돌려주고 횟수·TTL을 바꾸지 않는다.
     * 아니면 횟수를 하나 늘리고 {@code lockDuration} TTL을 건 뒤 이번 시도의 번호(1..{@code maxFailures})를 돌려준다.
     * 확인과 증가는 원자적이다. 시도 사이가 {@code lockDuration}보다 벌어지면 횟수는 사라진다.
     */
    OptionalInt tryStart(String loginId, int maxFailures, Duration lockDuration);

    /**
     * {@code attempt}번째 시도의 실패를 알린다. 횟수는 시작할 때 이미 셌다.
     * 번호가 {@code maxFailures} 이상이면 지금부터 {@code lockDuration} 동안 잠그고 참을 돌려준다.
     */
    boolean recordFailure(String loginId, int attempt, int maxFailures, Duration lockDuration);

    /** 시도 횟수만 지운다. 잠금은 지우지 않는다. 비밀번호가 맞았을 때 부른다. */
    void reset(String loginId);
}
