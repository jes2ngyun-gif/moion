package com.moion.gathering.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.moion.gathering.domain.AmountConfirmation;
import com.moion.gathering.domain.ShareExclusion;
import com.moion.gathering.repository.CartRepository.MenuRow;
import com.moion.gathering.repository.ConfirmationRepository.MemberConfirmation;
import com.moion.gathering.repository.GatheringRepository.LockedGathering;
import com.moion.gathering.repository.ParticipationRepository.CurrentMember;
import com.moion.gathering.service.OrderSheetDraft.Checked;
import com.moion.gathering.service.OrderSheetDraft.Item;
import com.moion.gathering.service.OrderSheetDraft.Payer;
import com.moion.global.api.ErrorDetails.UnavailableMenu;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

// 주문서로 저장하기 전의 계산과 확인 대조. DB와 HTTP 없이 본다
class StoreRequestPolicyTest {

    private static final long GATHERING = 42;
    private static final long STORE = 1;
    private static final long SLOT = 5;
    // 예약자의 회원 번호가 가장 작지 않아도 나머지는 예약자가 낸다
    private static final long HOST = 44;
    private static final int REVISION = 7;
    private static final LockedGathering GATHERING_ROW =
            new LockedGathering(GATHERING, HOST, SLOT, "EDITING", REVISION, 1, null);
    private static final List<CurrentMember> SIX = members(41, 42, 43, 44, 45, 46);

    @Test
    @DisplayName("두 품목 100,000원을 6명이 나누면 예약자 16,670원, 나머지는 16,666원이고 합계가 모두 같다")
    void calculatesItemsAndShares() {
        OrderSheetDraft draft = OrderSheetDraft.calculate(GATHERING_ROW, SIX, Map.of(1L, 4, 2L, 2),
                List.of(menu(1, 20_000), menu(2, 10_000)), STORE);

        assertThat(draft.totalAmount()).isEqualTo(100_000);
        assertThat(draft.items()).extracting(Item::lineAmount).containsExactly(80_000L, 20_000L);
        assertThat(draft.amounts()).containsEntry(HOST, 16_670L).containsEntry(41L, 16_666L);
        assertThat(draft.amounts().values().stream().mapToLong(Long::longValue).sum()).isEqualTo(100_000);
        assertThat(List.of(draft.visitorCount(), draft.shareCount())).containsExactly(6, 6);
    }

    @Test
    @DisplayName("5원을 6명이 나누면 예약자만 5원이라 나머지 5명은 결제할 수 없다")
    void findsMembersWithZeroAmount() {
        assertThat(draft(5).ineligibleMemberIds(null)).containsExactly(41L, 42L, 43L, 45L, 46L);
        assertThat(draft(0).ineligibleMemberIds(null)).hasSize(6);
        assertThat(draft(6).ineligibleMemberIds(null)).isEmpty();
    }

    @Test
    @DisplayName("최소 금액이 정해지면 그 금액까지는 결제할 수 있고, 총액이 1원 모자라면 예약자만 통과한다")
    void comparesMinimumAmount() {
        assertThat(draft(600).ineligibleMemberIds(100L)).isEmpty();
        // 599원: 예약자 99 + 나머지 5원 = 104원, 다른 5명은 99원
        assertThat(draft(599).ineligibleMemberIds(100L)).containsExactly(41L, 42L, 43L, 45L, 46L);
    }

    @Test
    @DisplayName("0원 메뉴가 섞여 있어도 각자 낼 금액이 있으면 계산한다")
    void acceptsFreeItemWithPaidItem() {
        OrderSheetDraft draft = OrderSheetDraft.calculate(GATHERING_ROW, SIX, Map.of(1L, 1, 2L, 6),
                List.of(menu(1, 0), menu(2, 10_000)), STORE);

        assertThat(draft.items()).hasSize(2);
        assertThat(draft.ineligibleMemberIds(null)).isEmpty();
    }

    @Test
    @DisplayName("판매 중지, 선주문 제외, 주류 메뉴는 번호와 이름을 번호순으로 모두 찾는다. 하나라도 있으면 빼고 계산하지 않는다")
    void findsEveryUnavailableMenu() {
        Map<Long, Integer> quantities = Map.of(1L, 1, 2L, 1, 3L, 1, 4L, 1);
        List<MenuRow> menus = List.of(menu(1, 20_000),
                new MenuRow(2, STORE, "육회", 10_000, "SOLD_OUT", true, false),
                new MenuRow(3, STORE, "냉면", 10_000, "ON_SALE", false, false),
                new MenuRow(4, STORE, "소주", 10_000, "ON_SALE", false, true));

        assertThat(OrderSheetDraft.findUnavailableMenus(GATHERING, quantities, menus, STORE))
                .containsExactly(new UnavailableMenu(2, "육회"), new UnavailableMenu(3, "냉면"),
                        new UnavailableMenu(4, "소주"));
        assertThat(OrderSheetDraft.findUnavailableMenus(GATHERING, Map.of(1L, 1), menus.subList(0, 1), STORE))
                .isEmpty();
        assertBroken(quantities, menus);
    }

    @Test
    @DisplayName("없어진 메뉴, 다른 매장 메뉴, 음수 단가, long을 넘는 금액이면 계산을 멈춘다")
    void stopsOnBrokenCart() {
        assertBroken(Map.of(1L, 1, 2L, 1), List.of(menu(1, 20_000)));
        assertBroken(Map.of(1L, 1), List.of(menu(2, 20_000)));
        assertBroken(Map.of(1L, 1), List.of(new MenuRow(1, STORE + 1, "메뉴", 20_000, "ON_SALE", true, false)));
        assertBroken(Map.of(1L, 1), List.of(menu(1, -1)));
        // 다른 매장의 품절 메뉴는 손님에게 이름을 알려 줄 메뉴가 아니라 잘못된 데이터다
        assertThatThrownBy(() -> OrderSheetDraft.findUnavailableMenus(GATHERING, Map.of(1L, 1),
                List.of(new MenuRow(1, STORE + 1, "메뉴", 20_000, "SOLD_OUT", true, false)), STORE))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> OrderSheetDraft.calculate(GATHERING_ROW, SIX, Map.of(1L, 2),
                List.of(menu(1, Long.MAX_VALUE)), STORE)).isInstanceOf(ArithmeticException.class);
        assertThatThrownBy(() -> OrderSheetDraft.calculate(GATHERING_ROW, SIX, Map.of(1L, 1, 2L, 1),
                List.of(menu(1, Long.MAX_VALUE), menu(2, 1)), STORE)).isInstanceOf(ArithmeticException.class);
    }

    @Test
    @DisplayName("전원이 확인했으면 회원 번호순으로 본인의 확인 번호를 붙인다. 필요 없는 동의는 붙이지 않는다")
    void linksOwnConfirmation() {
        OrderSheetDraft draft = draft(100_000);
        List<MemberConfirmation> rows = confirmedRows(draft);
        // 예전 버전에서 동의까지 했지만 지금은 분담에서 빠진 사람이 없다
        rows.set(0, row(41, confirmation(3, 16_666, new ShareExclusion(15_000, 16_666, "동반인 1명 분담 제외")),
                141L, 900L, 1));

        Checked checked = draft.checkConfirmations(rows);

        assertThat(checked.missingMemberIds()).isEmpty();
        assertThat(checked.payers()).extracting(Payer::memberId).containsExactly(41L, 42L, 43L, 44L, 45L, 46L);
        assertThat(checked.payers()).extracting(Payer::confirmationId)
                .containsExactly(141L, 142L, 143L, 144L, 145L, 146L);
        assertThat(checked.payers()).extracting(Payer::consentId).containsOnlyNulls();
        assertThat(checked.payers()).filteredOn(Payer::host).extracting(Payer::memberId).containsExactly(HOST);
    }

    @Test
    @DisplayName("확인이 없거나 금액·몫·회차가 다르거나 재확인 기준보다 앞서면 그 사람만 빠진다. 결제자 목록은 비운다")
    void findsMissingConfirmation() {
        OrderSheetDraft draft = draft(100_000);
        List<MemberConfirmation> rows = confirmedRows(draft);
        rows.set(0, row(41, null, null, null, 1));
        rows.set(1, row(42, confirmation(7, 16_667, null), 142L, null, 1));
        rows.set(2, row(43, new AmountConfirmation(7, SLOT, 16_666, 2, null), 143L, null, 1));
        rows.set(3, row(44, new AmountConfirmation(7, SLOT + 1, 16_670, 1, null), 144L, null, 1));
        rows.set(4, row(45, confirmation(4, 16_666, null), 145L, null, 5));

        Checked checked = draft.checkConfirmations(rows);

        assertThat(checked.missingMemberIds()).containsExactly(41L, 42L, 43L, 44L, 45L);
        assertThat(checked.payers()).isEmpty();
    }

    @Test
    @DisplayName("분담 제외로 더 내는 사람은 같은 금액 변화와 사유에 동의했어야 한다")
    void requiresMatchingConsent() {
        // 예약자의 동반인 2명 중 1명이 0몫: 방문 4명 15,000원씩에서 3몫 20,000원씩
        List<CurrentMember> family = List.of(new CurrentMember(1, 41, SLOT, SLOT, 1, 1),
                new CurrentMember(2, HOST, SLOT, SLOT, 3, 2));
        OrderSheetDraft draft = OrderSheetDraft.calculate(GATHERING_ROW, family, Map.of(1L, 3),
                List.of(menu(1, 20_000)), STORE);
        String reason = "동반인 1명 분담 제외";
        MemberConfirmation host = row(HOST, new AmountConfirmation(7, SLOT, 40_000, 2, null), 144L, null, 1);

        assertThat(List.of(draft.visitorCount(), draft.shareCount())).containsExactly(4, 3);
        Checked agreed = draft.checkConfirmations(List.of(
                row(41, confirmation(7, 20_000, new ShareExclusion(15_000, 20_000, reason)), 141L, 241L, 1), host));
        assertThat(agreed.payers()).extracting(Payer::consentId).containsExactly(241L, null);

        for (ShareExclusion wrong : List.of(new ShareExclusion(14_000, 20_000, reason),
                new ShareExclusion(15_000, 20_001, reason), new ShareExclusion(15_000, 20_000, "다른 사유"))) {
            assertThat(draft.checkConfirmations(List.of(
                    row(41, confirmation(7, 20_000, wrong), 141L, 241L, 1), host)).missingMemberIds())
                    .containsExactly(41L);
        }
        assertThat(draft.checkConfirmations(List.of(row(41, confirmation(7, 20_000, null), 141L, null, 1), host))
                .missingMemberIds()).containsExactly(41L);
    }

    @Test
    @DisplayName("명단과 확인 기록의 회원이 다르거나, 기록은 있는데 번호가 없으면 멈춘다")
    void stopsOnBrokenRecord() {
        OrderSheetDraft draft = draft(100_000);
        List<MemberConfirmation> fine = confirmedRows(draft);
        assertStops(draft, fine.subList(0, 5));
        assertStops(draft, with(fine, row(46, confirmation(7, 16_666, null), null, null, 1)));
        assertStops(draft, with(fine, row(46, null, 146L, null, 1)));
        assertStops(draft, with(fine, row(46, confirmation(7, 16_666, null), 146L, 246L, 1)));
        assertStops(draft, with(fine, row(46, confirmation(7, 16_666, null), 146L, null, 0)));
        assertStops(draft, with(fine, row(46, confirmation(7, 16_666, null), 146L, null, 8)));
    }

    private static void assertStops(OrderSheetDraft draft, List<MemberConfirmation> rows) {
        assertThatThrownBy(() -> draft.checkConfirmations(rows)).isInstanceOf(IllegalStateException.class);
    }

    private static void assertBroken(Map<Long, Integer> quantities, List<MenuRow> menus) {
        assertThatThrownBy(() -> OrderSheetDraft.calculate(GATHERING_ROW, SIX, quantities, menus, STORE))
                .isInstanceOf(IllegalStateException.class);
    }

    // 마지막 회원의 기록만 바꾼다
    private static List<MemberConfirmation> with(List<MemberConfirmation> rows, MemberConfirmation last) {
        List<MemberConfirmation> changed = new ArrayList<>(rows);
        changed.set(5, last);
        return changed;
    }

    // 한 품목으로 총액을 맞춘 6명의 주문서
    private static OrderSheetDraft draft(long total) {
        return OrderSheetDraft.calculate(GATHERING_ROW, SIX, Map.of(1L, 1), List.of(menu(1, total)), STORE);
    }

    private static List<MemberConfirmation> confirmedRows(OrderSheetDraft draft) {
        List<MemberConfirmation> rows = new ArrayList<>();
        for (CurrentMember member : SIX) {
            long id = member.memberId();
            rows.add(row(id, confirmation(REVISION, draft.amounts().get(id), null), 100 + id, null, 1));
        }
        return rows;
    }

    private static AmountConfirmation confirmation(int revision, long amount, ShareExclusion agreed) {
        return new AmountConfirmation(revision, SLOT, amount, 1, agreed);
    }

    private static MemberConfirmation row(long memberId, AmountConfirmation latest, Long confirmationId,
                                          Long consentId, int reconfirmFrom) {
        return new MemberConfirmation(memberId, null, null, reconfirmFrom, latest, confirmationId, consentId);
    }

    private static MenuRow menu(long id, long price) {
        return new MenuRow(id, STORE, "메뉴 " + id, price, "ON_SALE", true, false);
    }

    private static List<CurrentMember> members(long... ids) {
        List<CurrentMember> members = new ArrayList<>();
        for (long id : ids) {
            members.add(new CurrentMember(id, id, SLOT, SLOT, 1, 1));
        }
        return members;
    }
}
