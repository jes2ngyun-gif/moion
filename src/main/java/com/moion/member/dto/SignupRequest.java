package com.moion.member.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

// 실명·생년월일·DI·인증 경로는 받지 않는다. 서버가 인증 결과에서 얻는다
public record SignupRequest(
        @NotBlank(message = "이메일을 입력해 주세요.")
        @Email(message = "이메일 형식이 아닙니다.")
        @Size(max = 254, message = "이메일은 254자 이하입니다.")
        String email,

        @NotBlank(message = "비밀번호를 입력해 주세요.")
        String password,

        @NotBlank(message = "본인인증 요청 ID가 필요합니다.")
        String identityVerificationId) {
}
