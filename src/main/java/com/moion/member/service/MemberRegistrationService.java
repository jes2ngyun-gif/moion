package com.moion.member.service;

import com.moion.member.domain.AuthRoute;
import com.moion.member.domain.Member;
import com.moion.member.repository.MemberRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;

// 회원 한 행을 저장하는 짧은 트랜잭션. 메서드가 정상 반환하면 커밋까지 끝난 상태다
@Service
public class MemberRegistrationService {

    private final MemberRepository memberRepository;
    private final Clock clock;

    public MemberRegistrationService(MemberRepository memberRepository, Clock clock) {
        this.memberRepository = memberRepository;
        this.clock = clock;
    }

    @Transactional
    public Long register(String email, String passwordHash, VerifiedIdentity identity,
                         String diHash, AuthRoute authRoute) {
        Member member = Member.signUp(email, passwordHash, identity.name(), diHash,
                identity.birthDate(), authRoute, LocalDateTime.now(clock));
        memberRepository.save(member);
        return member.getId();
    }
}
