package com.moion.gathering.dto;

// 공유할 초대 링크. 주소에 토큰이 들어 있으므로 로그에 찍히지 않게 toString에서 뺀다
public record InviteLinkResponse(int version, String url) {

    @Override
    public String toString() {
        return "InviteLinkResponse[version=" + version + "]";
    }
}
