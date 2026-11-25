package com.moion.member.repository;

import com.moion.member.domain.Member;
import org.springframework.data.jpa.repository.JpaRepository;

// 회원 저장소
public interface MemberRepository extends JpaRepository<Member, Long> {
}
