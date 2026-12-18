package com.moion.gathering.config;

import jakarta.validation.constraints.NotNull;
import java.net.URI;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

// moion.invite.* 설정. 초대 링크 공유 주소의 앞부분을 서버 설정으로만 정한다(요청의 Host를 쓰지 않는다)
// 주소 형식과 운영 프로필 규칙은 InviteLinkUrlFactory가 기동할 때 검사한다
@Validated
@ConfigurationProperties("moion.invite")
public record InviteProperties(@NotNull URI publicBaseUrl) {
}
