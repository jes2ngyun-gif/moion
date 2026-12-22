package com.moion.gathering.repository;

// 초대 링크 저장 실패. DB 오류 원문에는 토큰이 들어 있을 수 있어 작업 이름과 오류 번호만 남긴다
public class InviteLinkStorageException extends RuntimeException {

    public InviteLinkStorageException(String operation, int databaseErrorCode) {
        super("초대 링크 저장 실패: " + operation + ", DB 오류 번호 " + databaseErrorCode);
    }
}
