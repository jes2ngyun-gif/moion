package com.moion.member.repository;

import com.moion.member.domain.Member;
import com.moion.member.domain.MemberStatus;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

// 회원 저장소. 메서드 이름을 규칙대로 지으면 Spring Data JPA가 조회 쿼리를 만들어 준다
public interface MemberRepository extends JpaRepository<Member, Long> {

    // 로그인용 조회: 이메일이 같고 상태가 일치하는 회원 한 명. 없으면 Optional.empty()
    // 이메일 비교는 회원가입 중복 검사와 같은 MySQL 컬레이션을 사용한다.
    Optional<LoginAccount> findByEmailAndStatus(String email, MemberStatus status);

    // 회원이 지금 그 상태인지만 확인한다. 비밀번호 해시·DI·프로필은 읽지 않는다
    boolean existsByIdAndStatus(Long id, MemberStatus status);

    // 로그인에 필요한 두 열(id, password_hash)만 읽는 조회 전용 인터페이스
    // 엔티티 전체를 읽지 않으므로 이름·생년월일·DI 해시가 로그인 과정에 올라오지 않는다
    interface LoginAccount {
        Long getId();
        String getPasswordHash();
    }
}
