package com.moion.infra.identity;

import com.moion.member.domain.AuthRoute;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.security.core.parameters.P;

import java.time.Duration;

// moion.identity.* 설정. 시크릿은 환경 변수로만 받는다
@ConfigurationProperties("moion.identity")
public record IdentityProperties(AuthRoute route, @DefaultValue PortOne portone) {

    public record PortOne(@DefaultValue("https://api.portone.io") String baseUrl,
                          String storeId,
                          String channelKey,
                          String apiSecret,
                          @DefaultValue("3s") Duration connectTimeout,
                          @DefaultValue("5s") Duration readTimeout) {

    }
}
