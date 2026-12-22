package com.moion.gathering.service;

import com.moion.gathering.config.InviteProperties;
import java.net.URI;
import java.util.Set;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;

// 공유 주소 = 설정한 기준 주소 + "/i/" + 토큰. 기준 주소가 규칙에 맞지 않으면 서버가 기동하지 않는다
@Component
public class InviteLinkUrlFactory {

    private static final Set<String> LOCAL_HOSTS = Set.of("localhost", "127.0.0.1");

    private final String baseUrl;

    public InviteLinkUrlFactory(InviteProperties properties, Environment environment) {
        this.baseUrl = normalize(properties.publicBaseUrl(), environment.acceptsProfiles(Profiles.of("prod")));
    }

    public String urlOf(String token) {
        return baseUrl + "/i/" + token;
    }

    // 일반 주소는 https만, http는 로컬 주소에서만. 운영 프로필은 https이면서 로컬 주소가 아니어야 함
    static String normalize(URI uri, boolean prod) {
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase();
        String host = uri.getHost();
        if (host == null || uri.getRawUserInfo() != null || uri.getRawQuery() != null
                 || uri.getRawFragment() != null) {
            throw invalid("호스트만 있는 주소여야 한다");
        }
        boolean local = LOCAL_HOSTS.contains(host.toLowerCase());
        if (!scheme.equals("https") && !(scheme.equals("http") && local)) {
            throw invalid("https 주소여야 한다(http는 localhost·127.0.0.1만)");
        }
        if (prod && (!scheme.equals("https") || local)) {
            throw invalid("운영 프로필에서는 로컬 주소를 쓸 수 없다");
        }
        // 경로는 비었거나 "/"하나만 허용. 인코딩된 경로도 그대로 비교한다
        String path = uri.getRawPath();
        if (path != null && !path.isEmpty() && !path.equals("/")) {
            throw invalid("경로를 붙일 수 없다");
        }
        int port = uri.getPort();
        if (port == 0 || port > 65535) {
            throw invalid("포트는 1~65535여야 한다");
        }
        // 끝의 "/"를 데고 scheme·host·port만 남긴다
        return scheme + "://" + host + (port == -1 ? "" : ":" + port);
    }

    // 설정값 원문은 메세지에 넣지 않는다
    private static IllegalStateException invalid(String reason) {
        return new IllegalStateException("moion.invite.public-base-url 설정이 올바르지 않습니다: " + reason);
    }
}
