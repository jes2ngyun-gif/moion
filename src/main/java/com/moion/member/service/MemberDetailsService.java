package com.moion.member.service;

import com.moion.member.domain.MemberStatus;
import com.moion.member.repository.MemberRepository;
import java.util.List;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

// Spring Security가 로그인할 때 호출하는 회원 조회 담당
// DaoAuthenticationProvider가 이 클래스로 회원을 찾고, 돌려받은 해시와 입력 비밀번호를 비교한다
@Service
public class MemberDetailsService implements UserDetailsService {

    private final MemberRepository members;

    public MemberDetailsService(MemberRepository members) {
        this.members = members;
    }

    // 인자 이름은 username이지만 모이온에서는 이메일이 들어온다
    // 읽기 전용 트랜잭션은 조회가 끝나면 닫힌다. 시간이 걸리는 BCrypt 비교는 DB 연결을 잡지 않은 채 진행된다
    @Override
    @Transactional(readOnly = true)
    public UserDetails loadUserByUsername(String email) {
        // ACTIVE 회원만 찾는다. 미가입과 탈퇴는 똑같이 "없음"으로 처리해 바깥에서 구분할 수 없게 한다
        var account = members.findByEmailAndStatus(email, MemberStatus.ACTIVE)
                .orElseThrow(() -> new UsernameNotFoundException("LOGIN_FAILED"));
        // 권한 목록은 비워 둔다. 매장 직원·예약자 권한은 세션에 담지 않고 요청마다 DB에서 확인한다
        // 로그인 입력은 이메일이다. 인증 후에는 불변인 회원 번호를 이름으로 쓴다.
        return new User(account.getId().toString(), account.getPasswordHash(), List.of());
    }
}
