package com.moion.member.service;

import com.moion.global.api.BusinessException;
import com.moion.global.api.ErrorCode;
import com.moion.member.dto.MyInfoResponse;
import com.moion.member.repository.MyInfoQueryRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class MyInfoService {

    private final MyInfoQueryRepository queries;

    public MyInfoService(MyInfoQueryRepository queries) {
        this.queries = queries;
    }

    // 한 응답의 회원과 두 목록을 같은 시점의 데이터로 읽는다. 다음 요청에서는 다시 조회한다
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public MyInfoResponse getMyInfo(long memberId) {
        var profile = queries.findActiveProfile(memberId)
                .orElseThrow(() -> new BusinessException(ErrorCode.AUTH_REQUIRED));

        // 현재 가입 정책상 모든 회원은 가입 전에 서버에서 본인인증 결과를 검증한다.
        return new MyInfoResponse(profile.memberId(), profile.email(), profile.name(), true,
                queries.findActiveGatherings(memberId), queries.findStaffStores(memberId));
    }
}
