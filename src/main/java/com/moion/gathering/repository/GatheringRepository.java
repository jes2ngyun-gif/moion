package com.moion.gathering.repository;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;

// 모임 행과, 모임을 만들 때 확인하는 매장·회차
@Repository
public class GatheringRepository {

    private final JdbcClient jdbc;
    private final JdbcTemplate template;

    public GatheringRepository(JdbcClient jdbc, JdbcTemplate template) {
        this.jdbc = jdbc;
        this.template = template;
    }

    // 매장에서 시작하는 LEFT JOIN이라 결과로 세 경우를 구분한다
    // 결과 없음: 설정한 매장이 없다 / 회차 ID가 null: 그 매장에 그 회차가 없다(다른 매장의 회차 포함) / 그 밖: 회차 확인
    public Optional<SlotRow> findSlotForStore(long storeId, long slotId) {
        return jdbc.sql("""
                SELECT s.open_time, s.close_time, ts.id AS time_slot_id, ts.starts_at
                FROM store s
                LEFT JOIN time_slot ts ON ts.store_id = s.id AND ts.id = :slotId
                WHERE s.id = :storeId
                """)
                .param("storeId", storeId)
                .param("slotId", slotId)
                .query((rs, rowNum) -> new SlotRow(
                        rs.getObject("open_time", LocalTime.class),
                        rs.getObject("close_time", LocalTime.class),
                        // getLong은 NULL을 0으로 바꾸므로 회차 유무는 Long으로 읽어 확인한다
                        rs.getObject("time_slot_id", Long.class),
                        rs.getObject("starts_at", LocalDateTime.class)))
                .optional();
    }

    // 새 모임 ID를 INSERT한 연결에서 바로 받는다
    // next_version은 다음 주문서 버전이다. 최초 링크 발급이나 참여로 올리지 않는다
    public long insertGathering(long hostMemberId, long slotId, LocalDateTime createdAt) {
        var keys = new GeneratedKeyHolder();
        int inserted = template.update(connection -> {
            PreparedStatement statement = connection.prepareStatement("""
                    INSERT INTO gathering
                        (host_member_id, time_slot_id, status, draft_revision, next_version, created_at, closed_at)
                    VALUES (?, ?, 'EDITING', 1, 1, ?, NULL)
                    """, Statement.RETURN_GENERATED_KEYS);
            statement.setLong(1, hostMemberId);
            statement.setLong(2, slotId);
            statement.setObject(3, createdAt);
            return statement;
        }, keys);
        Number id = keys.getKey();
        if (inserted != 1 || id == null) {
            throw new IllegalStateException("모임을 저장하지 못했습니다.");
        }
        return id.longValue();
    }

    // 모임 행을 잠근다. 인원·메뉴·링크를 바꾸는 요청은 모두 이 행을 먼저 잠가 한 줄로 선다
    public Optional<LockedGathering> lockById(long gatheringId) {
        return jdbc.sql("""
                SELECT id, host_member_id, time_slot_id, status, draft_revision, next_version, closed_at
                FROM gathering
                WHERE id = :g
                FOR UPDATE
                """)
                .param("g", gatheringId)
                .query((rs, rowNum) -> new LockedGathering(
                        rs.getLong("id"),
                        rs.getLong("host_member_id"),
                        rs.getLong("time_slot_id"),
                        rs.getString("status"),
                        rs.getInt("draft_revision"),
                        rs.getInt("next_version"),
                        rs.getObject("closed_at", LocalDateTime.class)))
                .optional();
    }

    public Optional<Long> findSlotId(long gatheringId) {
        return jdbc.sql("SELECT time_slot_id FROM gathering WHERE id = :g")
                .param("g", gatheringId)
                .query(Long.class)
                .optional();
    }

    // 참여 마감과 최대 방문 인원을 계산할 회차·매장 정보. 다른 매장의 회차면 비어 있다
    public Optional<JoinSlot> findJoinSlot(long storeId, long slotId) {
        return jdbc.sql("""
                SELECT ts.starts_at, s.open_time, s.close_time, s.max_party
                FROM time_slot ts JOIN store s ON s.id = ts.store_id
                WHERE ts.id = :slotId AND s.id = :storeId
                """)
                .param("slotId", slotId)
                .param("storeId", storeId)
                .query((rs, rowNum) -> new JoinSlot(
                        rs.getObject("starts_at", LocalDateTime.class),
                        rs.getObject("open_time", LocalTime.class),
                        rs.getObject("close_time", LocalTime.class),
                        rs.getInt("max_party")))
                .optional();
    }

    // 잠글 때 읽은 버전에서만 올린다. 한 건이 아니면 전부 되돌리도록 예외를 던진다
    public void updateDraftRevision(long gatheringId, int oldRevision, int newRevision) {
        int updated = jdbc.sql("""
                UPDATE gathering SET draft_revision = :newRevision
                WHERE id = :g AND draft_revision = :oldRevision
                  AND status = 'EDITING' AND closed_at IS NULL
                """)
                .param("newRevision", newRevision)
                .param("g", gatheringId)
                .param("oldRevision", oldRevision)
                .update();
        if (updated != 1) {
            throw new IllegalStateException("분담안(주문 내용) 버전을 올리지 못했습니다. gatheringId=" + gatheringId);
        }
    }

    // 매장에 요청하면서 편집을 잠그고 다음 주문서 번호를 하나 올린다. 분담안(주문 내용) 버전은 그대로 둔다
    // 잠글 때 읽은 값이 모두 그대로일 때만 바꾼다
    public void lockEditingForRequest(LockedGathering gathering) {
        int updated = jdbc.sql("""
                UPDATE gathering SET status = 'EDIT_LOCKED', next_version = :next
                WHERE id = :g AND host_member_id = :host AND time_slot_id = :slot
                  AND status = 'EDITING' AND closed_at IS NULL
                  AND draft_revision = :revision AND next_version = :version
                """)
                .param("next", Math.incrementExact(gathering.nextVersion()))
                .param("g", gathering.id())
                .param("host", gathering.hostMemberId())
                .param("slot", gathering.timeSlotId())
                .param("revision", gathering.draftRevision())
                .param("version", gathering.nextVersion())
                .update();
        if (updated != 1) {
            throw new IllegalStateException("모임 편집을 잠그지 못했습니다. gatheringId=" + gathering.id());
        }
    }

    // 잠근 시점의 모임. 종료된 모임과 메뉴를 확정한 모임을 구분한다
    // nextVersion은 다음에 발행할 주문서 번호다. 분담안(주문 내용) 버전과 따로 오른다
    public record LockedGathering(long id, long hostMemberId, long timeSlotId, String status, int draftRevision,
                                  int nextVersion, LocalDateTime closedAt) {

        public boolean isEditing() {
            return !isClosed() && "EDITING".equals(status);
        }

        public boolean isClosed() {
            return closedAt != null || !("EDITING".equals(status) || "EDIT_LOCKED".equals(status));
        }
    }

    public record JoinSlot(LocalDateTime startsAt, LocalTime openTime, LocalTime closeTime, int maxParty) {
    }

    // 매장 영업시간과 선택적 회차. 그 매장에 회차가 없으면 timeSlotId와 startsAt이 null이다
    public record SlotRow(LocalTime openTime, LocalTime closeTime, Long timeSlotId, LocalDateTime startsAt) {
    }
}
