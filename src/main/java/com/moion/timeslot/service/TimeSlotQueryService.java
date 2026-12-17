package com.moion.timeslot.service;

import com.moion.global.api.BusinessException;
import com.moion.global.api.ErrorCode;
import com.moion.member.domain.MemberStatus;
import com.moion.member.repository.MemberRepository;
import com.moion.timeslot.config.StoreProperties;
import com.moion.timeslot.domain.RequestWindow;
import com.moion.timeslot.dto.TimeSlotListResponse;
import com.moion.timeslot.dto.TimeSlotListResponse.Item;
import com.moion.timeslot.repository.TimeSlotQueryRepository;
import com.moion.timeslot.repository.TimeSlotQueryRepository.Slot;
import com.moion.timeslot.repository.TimeSlotQueryRepository.SlotRow;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class TimeSlotQueryService {

    private final MemberRepository members;
    private final TimeSlotQueryRepository slots;
    private final StoreProperties store;
    private final Clock clock;

    public TimeSlotQueryService(MemberRepository members, TimeSlotQueryRepository slots,
                                StoreProperties store, Clock clock) {
        this.members = members;
        this.slots = slots;
        this.store = store;
        this.clock = clock;
    }

    // 회원 확인과 회차 조회를 한 조회 시점에서 읽는다. 조회만 하므로 좌석을 잠그거나 바꾸지 않는다
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public TimeSlotListResponse getTimeSlots(long memberId, LocalDate date) {
        // 기준 시각은 한 번만 읽어 날짜 검사와 모든 회차 판정에 같은 값을 쓴다
        LocalDateTime now = LocalDateTime.now(clock);

        // 로그인 뒤 탈퇴한 회원의 세션은 여기서 막는다. 유효하지 않으면 회차를 읽지 않는다
        if (!members.existsByIdAndStatus(memberId, MemberStatus.ACTIVE)) {
            throw new BusinessException(ErrorCode.AUTH_REQUIRED);
        }
        // 기간 밖이면 회차 쿼리를 실행하지 않는다
        if (!RequestWindow.isDateInRange(date, now.toLocalDate())) {
            throw new BusinessException(ErrorCode.DATE_OUT_OF_RANGE);
        }

        List<SlotRow> rows = slots.findByStoreAndPeriod(
                store.id(), date.atStartOfDay(), date.plusDays(1).atStartOfDay());
        if (rows.isEmpty()) {
            // 설정 실수를 "회차 없음"으로 숨기지 않는다. 공통 처리기가 로그를 남기고 500으로 응답한다
            throw new IllegalStateException("설정한 매장이 없습니다. storeId=" + store.id());
        }
        // 회차가 없는 날에도 매장 영업시간을 먼저 확인한다
        SlotRow storeRow = rows.get(0);
        RequestWindow.validateHours(storeRow.openTime(), storeRow.closeTime());

        List<Item> items = new ArrayList<>();
        for (SlotRow row : rows) {
            if (row.slot() != null) {
                items.add(toItem(row, row.slot(), now));
            }
        }
        return new TimeSlotListResponse(date, items);
    }

    private Item toItem(SlotRow row, Slot slot, LocalDateTime now) {
        RequestWindow window = new RequestWindow(slot.startsAt(), row.openTime(), row.closeTime());
        return new Item(
                slot.id(),
                toOffset(slot.startsAt()),
                toOffset(slot.endsAt()),
                slot.capacity(),
                // 좌석이 0이어도 시간 조건은 따로 판정한다. 좌석은 매장이 수락할 때 확보한다
                slot.capacity() - slot.securedCount(),
                row.minParty(),
                row.maxParty(),
                toOffset(window.lastRequestAt()),
                window.isRequestableAt(now));
    }

    // DB의 서울 현지 시각에 서버 시계의 시간대(+09:00)를 붙인다
    private OffsetDateTime toOffset(LocalDateTime local) {
        return local.atZone(clock.getZone()).toOffsetDateTime();
    }
}
