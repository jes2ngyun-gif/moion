package com.moion.member.service;

import com.moion.global.api.BusinessException;
import com.moion.global.api.ErrorCode;
import com.moion.member.dto.IdentityVerificationStartResponse;
import com.moion.member.dto.SignupRequest;
import jakarta.servlet.http.HttpSession;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

// 본인인증 시작과 회원가입의 순서를 조율한다. 이 클래스에는 트랜잭션을 두지 않는다
// 0) 비밀번호 정규화·길이 검사 → 1) 세션 잠금 안에서 요청 확인 → 2) 잠금 밖에서 외부 조회·해시 → 3) 같은 잠금으로 재확인 → 4) 저장·커밋 → 5) 소비
// 외부 조회가 실패해도 먼저 요청이 아직 유효한지 다시 확인한다
@Component
public class MemberSignupFacade {

    private final SessionIdentityAttempts attempts;
    private final IdentityVerificationProvider provider;
    private final MemberRegistrationService registrationService;
    private final DuplicateMemberDetector duplicateMemberDetector;
    private final PasswordEncoder passwordEncoder;
    private final DiHasher diHasher;
    private final PasswordPolicy passwordPolicy;

    public MemberSignupFacade(SessionIdentityAttempts attempts, IdentityVerificationProvider provider,
                              MemberRegistrationService registrationService,
                              DuplicateMemberDetector duplicateMemberDetector,
                              PasswordEncoder passwordEncoder, DiHasher diHasher,
                              PasswordPolicy passwordPolicy) {
        this.attempts = attempts;
        this.provider = provider;
        this.registrationService = registrationService;
        this.duplicateMemberDetector = duplicateMemberDetector;
        this.passwordEncoder = passwordEncoder;
        this.diHasher = diHasher;
        this.passwordPolicy = passwordPolicy;
    }

    public IdentityVerificationStartResponse start(HttpSession session) {
        IdentityAttempt attempt = attempts.start(session, provider);
        return new IdentityVerificationStartResponse(attempt.id(), attempt.route(),
                provider.storeId(), provider.channelKey());
    }

    public Long signup(HttpSession session, SignupRequest request) {
        // 0) 입력 검사. 실패하면 세션 요청을 건드리지 않고 400으로 끝난다. 검사한 값을 그대로 해시한다
        String password = passwordPolicy.validateForSignup(request.password());

        // 1) 이 세션의 현재 유효한 요청인지. 아니면 외부 조회 없이 끝낸다
        IdentityAttempt attempt = attempts.findUsable(session, request.identityVerificationId());
        if (attempt == null || attempt.route() != provider.route()) {
            throw new BusinessException(ErrorCode.IDENTITY_VERIFICATION_INVALID);
        }

        // 2) 세션 잠금·DB 트랜잭션 없이 외부 조회와 해시 계산. 이 사이 같은 세션에서 새 요청을 발급할 수 있다
        VerifiedIdentity identity;
        try {
            identity = provider.fetch(attempt);
        } catch (BusinessException e) {
            // 조회 중 교체·소비·만료됐으면 원래 오류보다 409가 먼저다. 여전히 유효하면 외부 조회의 오류를 그대로 돌려준다
            if (!attempts.isStillCurrent(session, attempt)) {
                throw new BusinessException(ErrorCode.IDENTITY_VERIFICATION_INVALID, e);
            }
            throw e;
        }
        String passwordHash = passwordEncoder.encode(password);
        String diHash = diHasher.hash(identity.di());

        synchronized (attempts.mutexOf(session)) {
            // 3) 조회 중 교체·소비·만료됐으면 이 요청만 거부한다
            if (!attempts.isStillCurrent(session, attempt)) {
                throw new BusinessException(ErrorCode.IDENTITY_VERIFICATION_INVALID);
            }

            // 4) 커밋까지 끝나야 반환된다. 실패하면 요청을 소비하지 않고 남긴다
            Long memberId;
            try {
                memberId = registrationService.register(request.email(), passwordHash, identity,
                        diHash, attempt.route());
            } catch (DataIntegrityViolationException e) {
                if (duplicateMemberDetector.isDuplicateMember(e)) {
                    throw new BusinessException(ErrorCode.MEMBER_ALREADY_EXISTS, e);
                }
                throw e;
            }

            // 5) 커밋 성공을 확인한 뒤 소비
            attempts.consume(session, attempt);
            return memberId;
        }
    }
}