package com.moion.gathering.repository;

import static org.assertj.core.api.Assertions.assertThat;

import com.moion.gathering.repository.StoreRequestRepository.CreatedRow;
import com.moion.gathering.repository.StoreRequestRepository.Progress;
import com.moion.gathering.support.CartItemTestSupport;
import java.time.LocalTime;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

// 새 요청을 받아도 되는지 판단하는 조회. 모임은 API로 만들고, 주문서와 요청은 SQL로 준비한다
class StoreRequestRepositoryTest extends CartItemTestSupport {

    @Autowired
    private StoreRequestRepository requests;

    @Autowired
    private ParticipationRepository participations;

    @Autowired
    private GatheringRepository gatheringRows;

    @Test
    @DisplayName("참여 중인 모임의 예약자 번호만 알려 준다. 나갔거나 무관하면 비어 있고, 결제 만료로 끝난 모임은 찾는다")
    void findsHostOnlyForParticipant() {
        User host = user("sr-host");
        User guest = user("sr-guest");
        User stranger = user("sr-stranger");
        Invite invite = create(host, slot);
        long gathering = invite.gatheringId();
        join(guest, invite.token());

        assertThat(hostOf(host, gathering)).contains(host.id());
        assertThat(hostOf(guest, gathering)).contains(host.id());
        assertThat(hostOf(stranger, gathering)).isEmpty();
        assertThat(hostOf(host, Long.MAX_VALUE)).isEmpty();
        assertThat(requests.findParticipantHostId(host.id(), gathering, configuredStoreId + 1)).isEmpty();

        rows.leave(gathering, guest.id(), "KICKED");
        assertThat(hostOf(guest, gathering)).isEmpty();

        // 종료 시각만 있고 참여자의 활성 회차가 풀리지 않았으면 정상 종료가 아니다
        jdbcTemplate.update("UPDATE gathering SET status = 'CLOSED', closed_at = NOW(6) WHERE id = ?", gathering);
        assertThat(hostOf(host, gathering)).isEmpty();
        jdbcTemplate.update("UPDATE participant SET active_slot_id = NULL WHERE gathering_id = ?", gathering);
        assertThat(hostOf(host, gathering)).contains(host.id());
        rows.leave(gathering, host.id(), "LEFT");
        assertThat(hostOf(host, gathering)).isEmpty();
    }

    @Test
    @DisplayName("접수 기록이 없으면 비어 있고, 다른 모임의 요청이나 빈 연결이 붙어 있으면 이 모임의 것으로 보지 않는다")
    void tellsMissingFromBrokenRecord() {
        User host = user("sr-link-host");
        long mine = create(host, slot).gatheringId();
        long otherSlot = slots.slot(configuredStoreId, DAY.atTime(20, 30), 20, 0);
        long other = create(host, otherSlot).gatheringId();
        long sheet = rows.orderSheet(mine, 1, slot, 2, 40_000);
        long request = rows.storeRequest(sheet, "REJECTED");
        assertThat(requests.findCreated(key(mine, 1))).isEmpty();

        rows.event("STORE_REQUEST_CREATED", key(mine, 1), mine, request);
        matchTimes();
        CreatedRow found = requests.findCreated(key(mine, 1)).orElseThrow();
        assertThat(found.belongsTo(key(mine, 1), mine, configuredStoreId)).isTrue();
        assertThat(found.result()).isEqualTo("REJECTED");
        assertThat(found.belongsTo(key(mine, 1), mine, configuredStoreId + 1)).isFalse();

        rows.event("STORE_REQUEST_CREATED", key(other, 1), other, request);
        rows.event("STORE_REQUEST_CREATED", key(mine, 2), mine, null);
        matchTimes();
        assertThat(belongs(other, 1)).isFalse();
        assertThat(belongs(mine, 2)).isFalse();

        // 응답 기한이 요청 시각부터 60분이 아니면 잘못 저장된 요청이다
        jdbcTemplate.update("UPDATE store_request SET response_deadline = response_deadline + INTERVAL 1 SECOND "
                + "WHERE id = ?", request);
        assertThat(belongs(mine, 1)).isFalse();
    }

    @Test
    @DisplayName("응답 대기 요청과 결제 대기·확정 예약은 진행 중이고, 조기 종료된 예약은 아니다")
    void findsActiveRequestOrReservation() {
        User host = user("sr-progress-host");
        long gathering = create(host, slot).gatheringId();
        assertThat(requests.findProgress(gathering)).isEqualTo(new Progress(false, false));

        long sheet = rows.orderSheet(gathering, 1, slot, 2, 40_000);
        long request = rows.storeRequest(sheet, "PENDING");
        assertThat(requests.findProgress(gathering)).isEqualTo(new Progress(true, true));

        jdbcTemplate.update("UPDATE store_request SET result = 'ACCEPTED' WHERE id = ?", request);
        long reservation = rows.reservation(request, sheet, 2);
        assertThat(requests.findProgress(gathering).hasActive()).isTrue();
        jdbcTemplate.update("UPDATE reservation SET status = 'CONFIRMED' WHERE id = ?", reservation);
        assertThat(requests.findProgress(gathering).hasActive()).isTrue();
        jdbcTemplate.update("UPDATE reservation SET status = 'EARLY_CLOSED' WHERE id = ?", reservation);
        assertThat(requests.findProgress(gathering)).isEqualTo(new Progress(false, true));
    }

    @Test
    @DisplayName("같은 회차의 다른 진행 모임에 있는 회원만 찾는다. 활성 회차가 잘못 비어 있어도 찾고, 종료·이탈·다른 회차는 뺀다")
    void findsMembersInOtherGathering() {
        User host = user("sr-conflict-host");
        User guest = user("sr-conflict-guest");
        User otherHost = user("sr-conflict-other");
        Invite invite = create(host, slot);
        long gathering = invite.gatheringId();
        join(guest, invite.token());
        long other = create(otherHost, slot).gatheringId();
        List<Long> members = List.of(guest.id(), host.id());

        // 정상으로는 만들 수 없는 상태다. 활성 회차를 비워 유일 키를 피한다
        rows.join(other, guest.id(), slot, DAY.atTime(16, 0), null);
        assertThat(conflicts(gathering, members)).containsExactly(guest.id());

        rows.leave(other, guest.id(), "LEFT");
        assertThat(conflicts(gathering, members)).isEmpty();
        jdbcTemplate.update("UPDATE participant SET status = 'JOINED', left_at = NULL WHERE gathering_id = ?", other);
        jdbcTemplate.update("UPDATE gathering SET status = 'CLOSED', closed_at = NOW(6) WHERE id = ?", other);
        assertThat(conflicts(gathering, members)).isEmpty();
        long nextSlot = slots.slot(configuredStoreId, DAY.atTime(20, 30), 20, 0);
        jdbcTemplate.update("UPDATE gathering SET status = 'EDITING', closed_at = NULL, time_slot_id = ? WHERE id = ?",
                nextSlot, other);
        assertThat(conflicts(gathering, members)).isEmpty();
    }

    @Test
    @DisplayName("회차와 매장 설정을 함께 읽고, 다른 매장의 회차는 비어 있다. 모임을 잠글 때 다음 주문서 번호도 읽는다")
    void readsSlotAndNextVersion() {
        var found = requests.findRequestSlot(configuredStoreId, slot).orElseThrow();
        assertThat(found.startsAt()).isEqualTo(DAY.atTime(19, 0));
        assertThat(found.endsAt()).isEqualTo(DAY.atTime(20, 30));
        assertThat(found.openTime()).isEqualTo(LocalTime.of(11, 0));
        assertThat(List.of(found.minParty(), found.maxParty())).containsExactly(2, 8);
        long otherSlot = slots.slot(slots.otherStore(), DAY.atTime(19, 0), 20, 0);
        assertThat(requests.findRequestSlot(configuredStoreId, otherSlot)).isEmpty();

        User host = user("sr-version-host");
        long gathering = create(host, slot).gatheringId();
        jdbcTemplate.update("UPDATE gathering SET next_version = 3 WHERE id = ?", gathering);
        assertThat(gatheringRows.lockById(gathering).orElseThrow().nextVersion()).isEqualTo(3);
    }

    @Test
    @DisplayName("활성 회원만 공유로 잡는다")
    void sharesActiveMemberOnly() {
        User host = user("sr-active-host");
        assertThat(participations.shareActiveMember(host.id())).isTrue();
        jdbcTemplate.update("UPDATE member SET status = 'WITHDRAWN' WHERE id = ?", host.id());
        assertThat(participations.shareActiveMember(host.id())).isFalse();
    }

    private Optional<Long> hostOf(User user, long gathering) {
        return requests.findParticipantHostId(user.id(), gathering, configuredStoreId);
    }

    private boolean belongs(long gathering, int revision) {
        return requests.findCreated(key(gathering, revision)).orElseThrow()
                .belongsTo(key(gathering, revision), gathering, configuredStoreId);
    }

    private List<Long> conflicts(long gathering, List<Long> members) {
        return participations.findConflictingMemberIds(gathering, slot, members);
    }

    private static String key(long gathering, int revision) {
        return "STORE_REQUEST_CREATED:" + gathering + ":" + revision;
    }

    // 픽스처는 요청과 사건을 따로 넣어 시각이 조금 다르다. 실제 접수처럼 같게 맞춘다
    private void matchTimes() {
        jdbcTemplate.update("""
                UPDATE business_event b JOIN store_request r ON r.id = b.store_request_id
                SET b.recorded_at = r.requested_at
                """);
    }
}
