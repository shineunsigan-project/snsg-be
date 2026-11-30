package com.shineunsigan.snsg.admin.application;

import java.util.Optional;

import org.springframework.stereotype.Service;

import com.shineunsigan.snsg.admin.application.dto.command.AdminLoginCommand;
import com.shineunsigan.snsg.admin.application.dto.result.AdminCredentialResult;
import com.shineunsigan.snsg.admin.application.dto.result.AdminTokenResult;
import com.shineunsigan.snsg.admin.application.port.out.LoginAttemptPort;
import com.shineunsigan.snsg.admin.application.port.out.PasswordHashPort;
import com.shineunsigan.snsg.admin.domain.constants.AdminStatus;
import com.shineunsigan.snsg.admin.domain.exception.AdminErrorCode;
import com.shineunsigan.snsg.admin.domain.model.Admin;
import com.shineunsigan.snsg.common.exception.BusinessException;

import lombok.RequiredArgsConstructor;

/**
 * 어드민 로그인. 시도 시작 → 아이디로 조회 → 비밀번호 대조 → 시도 횟수 초기화 → 상태 확인 → 발급 순서다.
 * <p>
 * 시도는 대조 전에 센다. 잠겼거나, 마지막 성공·잠금 뒤 시작된 시도(진행 중인 요청 포함)가 이미 설정 횟수에 닿았으면
 * 대조 없이 잠김이다. 동시 요청이 몇 개든 틀린 비밀번호 대조는 한 잠금 기간에 설정 횟수를 넘지 않는다(성공은 횟수를
 * 지워 이후 새로 센다). 처리 중 서버 오류로 끝난 시도도 횟수에 들어, 쌓이면 잠금 키 없이도 마지막 시도부터 잠금 시간
 * 동안 잠김이 될 수 있다. 비밀번호가 맞아도 이미 걸린 잠금은 풀지 않는다.
 * <p>
 * 아이디가 없는 것과 비밀번호가 틀린 것은 같은 오류다. 아이디가 없어도 더미 해시와 대조해 응답 시간으로도
 * 계정이 있는지 드러나지 않게 한다. 승인 대기·거절·이용 중지 여부는 비밀번호가 맞은 뒤에만 알려준다.
 */
@Service
@RequiredArgsConstructor
public class AdminLoginFacade {

    private final LoginAttemptPort loginAttemptPort;
    private final PasswordHashPort passwordHashPort;
    private final AdminQueryService adminQueryService;
    private final AdminTokenIssuer adminTokenIssuer;
    private final AdminProperties adminProperties;

    public AdminTokenResult login(AdminLoginCommand command) {
        String loginId = command.loginId();
        int attempt = startAttempt(loginId);

        Optional<AdminCredentialResult> credential = adminQueryService.findCredential(loginId);
        if (!passwordMatches(command.password(), credential)) {
            throw failure(loginId, attempt);
        }
        loginAttemptPort.reset(loginId);

        AdminCredentialResult admin = credential.orElseThrow();
        validateApproved(admin.status());
        return adminTokenIssuer.issue(admin.id());
    }

    /**
     * 시도 번호를 받는다. 잠겼거나 마지막 성공·잠금 뒤 시작된 시도(진행 중인 요청 포함)가 이미 설정 횟수에 닿아
     * 받지 못하면, 비밀번호를 대조하지 않고 횟수·잠금 시간도 늘리지 않는다.
     */
    private int startAttempt(String loginId) {
        return loginAttemptPort.tryStart(loginId, adminProperties.loginMaxFailures(),
                        adminProperties.loginLockDuration())
                .orElseThrow(() -> new BusinessException(AdminErrorCode.ADMIN_LOGIN_LOCKED));
    }

    private boolean passwordMatches(String rawPassword, Optional<AdminCredentialResult> credential) {
        if (!Admin.isComparablePassword(rawPassword)) {
            return false;
        }
        String passwordHash = credential.map(AdminCredentialResult::passwordHash).orElse(null);
        return passwordHashPort.matches(rawPassword, passwordHash);
    }

    /** 이번 실패로 잠기면 잠김을, 아니면 아이디·비밀번호 불일치를 알린다. */
    private BusinessException failure(String loginId, int attempt) {
        boolean locked = loginAttemptPort.recordFailure(loginId, attempt, adminProperties.loginMaxFailures(),
                adminProperties.loginLockDuration());
        return new BusinessException(
                locked ? AdminErrorCode.ADMIN_LOGIN_LOCKED : AdminErrorCode.INVALID_ADMIN_CREDENTIALS);
    }

    /** 승인된 어드민만 발급한다. 아니면 상태별로 원인을 알려준다. */
    private void validateApproved(AdminStatus status) {
        AdminErrorCode error = switch (status) {
            case APPROVED -> null;
            case PENDING -> AdminErrorCode.ADMIN_PENDING_APPROVAL;
            case REJECTED -> AdminErrorCode.ADMIN_REJECTED;
            case SUSPENDED -> AdminErrorCode.ADMIN_SUSPENDED;
        };
        if (error != null) {
            throw new BusinessException(error);
        }
    }
}
