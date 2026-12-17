package com.moion.member.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.moion.global.api.BusinessException;
import com.moion.member.dto.MyInfoResponse.ActiveGathering;
import com.moion.member.dto.MyInfoResponse.StaffStore;
import com.moion.member.repository.MyInfoQueryRepository;
import com.moion.member.repository.MyInfoQueryRepository.Profile;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;

class MyInfoServiceTest {

    private final MyInfoQueryRepository queries = mock(MyInfoQueryRepository.class);
    private final MyInfoService service = new MyInfoService(queries);
    private final Profile profile = new Profile(42, "me@example.com", "회원");

    @Test
    @DisplayName("활성 회원이 없으면 인증 오류로 끝내고 소속을 조회하지 않는다")
    void stopsBeforeMembershipQueries() {
        when(queries.findActiveProfile(42)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.getMyInfo(42))
                .isInstanceOf(BusinessException.class).hasMessage("AUTH_REQUIRED");

        verify(queries).findActiveProfile(42);
        verifyNoMoreInteractions(queries);
    }

    @Test
    @DisplayName("여러 모임과 매장이 있어도 같은 회원 번호로 각 조회를 한 번만 요청한다")
    void readsEachListOnce() {
        when(queries.findActiveProfile(42)).thenReturn(Optional.of(profile));
        when(queries.findActiveGatherings(42)).thenReturn(List.of(
                new ActiveGathering(10, 1), new ActiveGathering(11, 2)));
        when(queries.findStaffStores(42)).thenReturn(List.of(new StaffStore(4), new StaffStore(9)));

        var result = service.getMyInfo(42);

        assertThat(result.activeGatherings()).hasSize(2);
        assertThat(result.staffStores()).hasSize(2);
        assertThat(result.toString()).doesNotContain(profile.email(), profile.name());
        verify(queries).findActiveProfile(42);
        verify(queries).findActiveGatherings(42);
        verify(queries).findStaffStores(42);
        verifyNoMoreInteractions(queries);
    }

    @Test
    @DisplayName("매장 조회 장애를 소속이 없는 정상 응답으로 바꾸지 않는다")
    void propagatesQueryFailure() {
        when(queries.findActiveProfile(42)).thenReturn(Optional.of(profile));
        when(queries.findActiveGatherings(42)).thenReturn(List.of());
        var failure = new DataAccessResourceFailureException("test");
        when(queries.findStaffStores(42)).thenThrow(failure);

        assertThatThrownBy(() -> service.getMyInfo(42)).isSameAs(failure);
    }
}
