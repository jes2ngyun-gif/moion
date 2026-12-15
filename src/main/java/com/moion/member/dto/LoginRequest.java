package com.moion.member.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

// 로그인 요청 본문. 검증 규칙은 가입 요청의 이메일·비밀번호와 같다
// 회원 번호나 역할은 받지 않는다. 누구로 로그인되는지는 서버가 DB에서 찾은 회원으로만 정한다
public record LoginRequest(
        @NotBlank(message = "이메일을 입력해 주세요.")
        @Email(message = "이메일 형식이 아닙니다.")
        @Size(max = 254, message = "이메일은 254자 이하입니다.")
        String email,
        @NotBlank(message = "비밀번호를 입력해 주세요.")
        String password
) {
    // record의 기본 toString()은 필드 값을 모두 출력한다. 로그에 이메일·비밀번호가 찍히지 않도록 바꾼다
    @Override
    public String toString() {
        return "LoginRequest[redacted]";
    }
}
