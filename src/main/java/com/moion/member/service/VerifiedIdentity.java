package com.moion.member.service;

import java.time.LocalDate;

// 서버가 인증 경로에서 확인한 본인 정보(DI·이름·생년월일). 브라우저가 보낸 값은 들어가지 않는다
public record VerifiedIdentity(String di, String name, LocalDate birthDate) {
}
