package com.moion.member.domain;

// 회원 상태. DB member.status 열에 이름 그대로(문자열) 저장된다
// WITHDRAWN(탈퇴)은 ERD에 정해 둔 값이다. 탈퇴 처리 기능은 아직 없고, 로그인은 ACTIVE 회원만 허용한다
public enum MemberStatus {
    ACTIVE,
    WITHDRAWN
}
