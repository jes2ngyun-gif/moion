# 모이온(MOION) 검산 사례
최종 갱신: 2027-01-03 (26장 매장 수락 요청 추가, 1·7·11·12장 실행 근거 연결) / 2027-01-01 (25장 동반인 등록과 재확인 기준 추가) / 2026-12-31 (24장 금액 확인과 분담 제외 동의 추가) / 2026-12-29 (23장 최종 확인 화면 조회 추가) / 2026-12-28 (22장 장바구니 메뉴 삭제 추가) / 2026-12-27 (21장 장바구니 수량 지정 추가) / 2026-12-26 (20장 초대 링크로 참여 추가) / 2026-12-25 (19장 초대 링크 미리보기 추가) / 2026-12-23 (18장 모임 상세 조회 추가) / 2026-12-22 (17장 모임 생성 추가) / 2026-12-18 (16장 예약 회차 조회 추가, 7장 실행 근거 연결) / 2026-12-17 (15장 내 정보 조회 추가) / 2026-12-16 (14장 세션 로그인과 로그아웃 추가) / 2026-12-14 (13장 자동 테스트 추가 행: 실제 PortOne 조회 코드 통합 테스트, 운영 프로필 시연 화면 차단. 같은 날 13-1·13-3 브라우저 시연 기록 추가. 2026-12-09: 13장 실행 근거 추가. 2026-11-24: 13-4 수정, 13-5~13-9 추가. 2026-11-23: 1-4·1-5·9-10·11-13·11-14·12-1~12-4·13-1~13-4 추가, 1단계 API 명세 확정안 37개 연결) / 기준: 확정 정책 문서 v32

새 규칙을 내거나 문구·불변식을 고칠 때 아래 사례를 모두 넣어 계산하고, 기대값과 다르면 규칙을 다시 본다. 백엔드 단위·통합 테스트의 기준값으로도 쓴다.

> 1~12장의 값은 구현 전에 계산한 **기대 결과**다. 아직 단위·통합 테스트로 실행하지 않았다. 테스트를 실행하면 해당 사례 옆에 실행 근거(커밋·테스트 이름)를 따로 적는다. 13~16장에는 자동 테스트의 실행 근거를 적었고, 7장 중 회차 조회로 확인한 사례는 16장에 연결했다.

## 1. 금액 분담 (POL-001)

| # | 입력 | 기대값 | 확인 포인트 |
|---|---|---|---|
| 1-1 | 선주문 100,000원, 6몫 | 예약자 16,670원, 나머지 5명 각 16,666원, 합계 100,000원 | 원 단위 나머지는 예약자 몫에만 더한다 |
| 1-2 | 선주문 120,000원, 결제자 5명, C가 동반인 3명(배우자·아이 둘), 모두 1몫 | 8몫, 1몫 15,000원. C 60,000원, 나머지 4명 각 15,000원 | 방문 인원 8명 |
| 1-3 | 1-2에서 아이 둘을 0몫으로, 나머지 4명이 15,000원 → 20,000원에 동의 | 6몫, 1몫 20,000원. C 40,000원, 나머지 4명 각 20,000원 | 방문 인원은 그대로 8명, 동의 기록 4건 |
| 1-4 | 채널 하한 미확인(minimumChargeAmount null), 선주문 총액 5원, 결제자 6명 각 1몫, 매장 수락 요청(API 4-1) | 1몫 0원, 예약자 5원, 나머지 5명 0원 → PAYER_AMOUNT_TOO_LOW, ineligibleMemberIds 5명. 새 주문서·매장 요청·업무함·좌석 확보 각 0건 | 하한을 모르더라도 0원은 항상 거부. 최종 확인 화면(API 3-4)의 myAmountEligible도 같은 판정 |
| 1-5 | 채널 하한 M이 확인된 경우, 결제자 6명 각 1몫(M은 확인된 값, 임의 숫자 금지) | 총액 6M: 6명 모두 M원 → 통과. 총액 6M − 1: 1몫 M − 1원, 예약자 M + 4원, 나머지 5명 M − 1원 → 5명 거부, 0건 생성 | 하한과 같은 금액은 통과, 1원이라도 작으면 거부. 0몫 동반인은 방문 인원에만 포함하고 판정 대상 결제자가 아니다 |

1-4는 매장 수락 요청(4-1) 테스트로 확인했다. 1-5는 임의의 최소 금액 100원으로 판정 계산만 확인했다. 실제 결제사의 값이 아니다. 근거는 [26장](#26-매장-수락-요청-pol-001-pol-002-pol-003-pol-005-pol-006-pol-016-pol-017)이다.

## 2. 예약자 취소 위약금 15% (POL-009)

| # | 입력 | 기대값 |
|---|---|---|
| 2-1 | 19:00 회차, 18:00:00 취소 | 결제 건별 100% 환불 |
| 2-2 | 19:00 회차, 18:00:01 취소, 결제 20,000원 | 위약금 3,000원, 환불 17,000원 |
| 2-3 | 18:00:01 취소, 결제 16,667원 | 위약금 2,500원(2,500.05 버림), 환불 14,167원 |
| 2-4 | 17:59:59에 미리보기, 18:00:01에 확정 | 바뀐 환불액 재확인 요구 |
| 2-5 | 19:00:00 이후 일반 취소 | 거부 |

## 3. 일행 전원 노쇼 20% (POL-012)

| # | 입력 | 기대값 |
|---|---|---|
| 3-1 | 6명 각 20,000원, 노쇼 확정 | 위약금 각 4,000원, 환불 각 16,000원. 매장 몫 24,000원, 환불 합계 96,000원 |
| 3-2 | 결제 16,667원 | 위약금 3,333원(3,333.4 버림), 환불 13,334원 |
| 3-3 | 노쇼 위약금 확인 기록이 없는 예약 | 전액 환불, 매장 지급 0원 |
| 3-4 | 한 예약에 직전 취소와 노쇼 | 둘 중 하나만 적용 |

## 4. 금액 정정 배분 (POL-011)
기본: 고기 2만 원 × 6인분 = 선결제 120,000원, 4인분 제공 → 정정 총액 40,000원

| # | 입력 | 기대값 | 확인 포인트 |
|---|---|---|---|
| 4-1 | 6명 각 20,000원 | 4명 6,667원, 2명 6,666원, 합계 40,000원 | 나머지가 모두 같아 예약자 → 결제 완료 순 → 결제 ID 순으로 1원 |
| 4-2 | C 60,000원, 나머지 4명 각 15,000원 | C 20,000원, 4명 각 5,000원, 합계 40,000원 | 남는 원 없음 |
| 4-3 | 4-2에서 정정 총액 1원 | C 1원, 나머지 0원 | 정수 나머지가 가장 큰 결제 건부터 1원 |
| 4-4 | 4-1에서 매장이 A에게 현장에서 5,000원을 이미 반환(A 정정액 6,667원) | A 앱 환불 1,667원, 나머지 5명 자기 정정액 그대로. 앱 환불 합계 35,000원, 정정 총액 40,000원, 매장 지급 대상 85,000원, 매장 최종 몫 80,000원 | 선결제 120,000 = 지급 대상 85,000 + 앱 환불 35,000. 정정 총액 40,000 = 앱 환불 35,000 + 현장 반환 5,000. 현장 반환을 선결제 식에 다시 넣으면 125,000원이 되어 틀린다 |
| 4-5 | 앱 환불액 0원인 결제 건 | PG 요청 없음 | |

금지 반례: 몫 기준으로 다시 나누고 나머지를 예약자에게 몰아주면, 2만 원 × 6명·정정 총액 119,999원에서 1몫 19,999원 + 나머지 5원 → 예약자 환불 20,004원으로 결제액 20,000원을 넘는다.

## 5. 정정 시 추가 환불 (POL-011)

| # | 입력 | 기대값 |
|---|---|---|
| 5-1 | 20,000원 결제를 노쇼로 16,000원 환불, 이후 매장 귀책 전부 미제공 정정 승인 | 추가 환불 4,000원, 누적 20,000원, 매장 지급 대상 0원 |
| 5-2 | 5-1의 PG 요청 | amount 4,000원, currentCancellableAmount 4,000원 |
| 5-3 | 두 번째 4,000원 취소가 PG에서 성공했는데 저장 전 재배포 | 복구 후 PG 취소 성공 2건(16,000원·4,000원), 추가 중복 환불 0건, 누적 20,000원, 매장 지급 대상 0원 |
| 5-4 | 같은 정정 ID 재시도 | 누적 20,000원 유지 |

## 6. 현장 잔액·중복 수납·매장 귀책 (POL-010, POL-013, POL-014, POL-015)

| # | 입력 | 기대값 |
|---|---|---|
| 6-1 | 최종 식사비 155,000원, 선결제 120,000원 | 현장 수납 35,000원(코드 확인·현장 접수 모두 같음) |
| 6-2 | 현장에서 155,000원 전부 수납, 현장·모이온 환불 없음 | 원결제 건마다 앱 선결제 전액(합계 120,000원) 환불 접수, 매장 지급 0원 |
| 6-3 | 매장이 현장에서 120,000원을 이미 반환(실수납 35,000원) | 이미 해소, 일반 사후 이용 확인·이의 절차 |
| 6-4 | 6명 각 20,000원, 18:45 현장 접수, 18:46 예약자 취소, 손님 사정·제공 전 | 결제 건별 위약금 3,000원, 환불 합계 102,000원 |
| 6-5 | 6-4와 같은 시각, 매장 설비 고장으로 전부 미제공 | 위약금 0원, 환불 합계 120,000원, 매장 지급 0원 |
| 6-6 | 6-5에서 직원 두 명 동시 매장 취소 요청 → 운영자 한 번 확인 → 환불 도중 재배포 | 좌석 해제 1회, 매장 지급 0원, 6명에게 총 120,000원, 중복 환불 0건 |

## 7. 시각 경계

| # | 규칙 | 허용 | 거부 |
|---|---|---|---|
| 7-1 | 결제 시작 마감(19:30 마감) | 19:24:59 | 19:25:00 |
| 7-2 | 결제 완료 마감 | 19:29:59 기록 | 19:30:00 기록(만료) |
| 7-3 | 방문 확인(19:00~20:30 회차) | 18:30:00, 20:29:59 | 18:29:59, 20:30:00 |
| 7-4 | 18:00 회차 수락 요청 마감 | 16:00:00 | 16:00:01 |
| 7-5 | 23:00 영업 종료 시 요청 | 22:00:00 | 22:00:01 |
| 7-6 | 낮 12시 회차 초대 링크 참여 | 전날 22:00:00 | 전날 22:00:01 |
| 7-7 | 이의 마감(알림함 기록 + 72시간) | 마감 1초 전 | 마감 정각 |
| 7-8 | 예약 가능 기간 | 요청일 + 30일 | 요청일 + 31일 |
| 7-9 | 낮 12시 회차 매장 수락 요청(API 2-1 표시·4-1 검사, 같은 계산) | 전날 22:00:00 | 전날 22:00:01, 당일 09:30(영업시간 밖) |
| 7-10 | 16:00 요청의 직원 수락(API 4-4, 응답 기한 17:00) | 16:59:59 | 17:00:00(STORE_REQUEST_EXPIRED) |

7-4·7-5·7-8은 회차 조회(API 2-1)의 `lastRequestAt`·`requestableNow`와 기간 검사로 확인했다. 7-6은 초대 참여(2-5)에서 확인했다(20-4). 7-4와 7-9는 매장 수락 요청(4-1)의 서버 검사로도 확인했다([26장](#26-매장-수락-요청-pol-001-pol-002-pol-003-pol-005-pol-006-pol-016-pol-017)). 근거는 [16장](#16-예약-회차-조회-pol-005-pol-002-pol-016)과 [20장](#20-초대-링크로-참여-pol-001-pol-003-pol-005-pol-006-pol-016).

## 8. 정원·인원

| # | 입력 | 기대값 |
|---|---|---|
| 8-1 | 회차 정원 20명, 14명 확보, 정원 변경 | 20→16 허용, 20→13 거부 |
| 8-2 | 정원 20명 중 14명 결제 대기·확정 | 8명 모임 수락 거부, 6명 모임 수락 허용. 거절은 정원과 관계없이 가능 |
| 8-3 | 1건당 1~10명 매장 | 1명 허용, 동반인 포함 11명 거부 |
| 8-4 | 마지막 한 자리에 두 사람 동시 참여 | 한 명만 성공 |
| 8-5 | 정원 20명, 14석 확보, 서로 다른 6명 모임 둘이 동시에 수락(API 4-4) | 정확히 하나만 수락, 최종 확보 20석, 다른 하나는 정원 초과로 거부. 둘 다 거부되면 틀린다 |
| 8-6 | 1-2 구성(결제자 5명, 방문 인원 8명) 예약이 결제 기한 만료 | 좌석 8석 해제. 결제자 수(5)로 해제하면 3석이 묶여 틀린다 |
| 8-7 | 정원 20명, 14석 확보 회차에서 6명 예약 수락 → 같은 수락 재시도 → 결제 기한 만료 → 만료 재실행 | 확보 인원 14 → 20 → 20 → 14 → 14. 만료 재실행에서 다시 빼 8이 되면 틀린다(CHECK는 통과하므로 전이 트랜잭션에서 한 번만 해제) |
| 8-8 | 6명 중 4명 결제 후 결제 기한 만료, 환불 1건을 일부러 미완료로 둠 | 모임 종료. 종료된 모임의 재요청은 거부, 초대 링크가 유효하고 참여 마감 전인 같은 회차 새 모임 참여는 성공(POL-002·003) |
| 8-9 | A가 속한 모임 G1이 매장 거절(또는 60분 응답 만료)로 메뉴 편집에 돌아간 상태에서 A가 같은 회차 G2 참여 시도 | 거부(G1이 진행 중으로 집계됨). G1이 결제 기한 만료로 종료된 경우라면 허용(POL-003) |
| 8-10 | 14석 확보 회차, 6명 모임이 수락 요청한 뒤 매장이 1건당 최대 인원을 5명으로 변경, 직원이 수락(API 4-4) | 수락 거부(PARTY_SIZE_OUT_OF_RANGE), 예약 0건, 확보 인원 14 그대로, 요청은 응답 대기 유지(직원은 거절 가능). 요청 당시 범위로 수락하면 틀린다 |

## 9. 재배포 복구

| # | 입력 | 기대값 |
|---|---|---|
| 9-1 | 6명 중 4명 결제 → 만료 → 4건 중 2건 환불 후 재배포 | 남은 2건만 완료, 환불 완료 4건, 중복 0건, 알림 1번씩 |
| 9-2 | 매장 24시간 무응답(방문 미확인 예약) 4건 중 2건 환불 후 재배포 | 남은 2건만 완료, 중복 0건 |
| 9-3 | 1-1 금액(100,000원, 6명), 5명 결제 완료 후 여섯 번째 결제 완료 기록 19:30:00 | 만료. 늦게 확인된 여섯 번째 건도 환불해 전액 환불 6건, 합계 100,000원. 손님 알림 만료 6 + 환불 접수 6 + 환불 완료 6 = 18건. 같은 결제가 19:29:59 기록이면 확정 1건, 환불 0건 |
| 9-4 | 6명 중 4명 결제 후 만료 저장 중 만료 알림 한 건 저장 실패 | 트랜잭션 전체 취소: 예약 결제 대기, 6석 확보 유지, 환불 접수 0건, 만료 알림 0건, PG 취소 호출 0건. 재시도 성공 시 환불 접수 4건, 알림은 11-2와 같은 수로 한 번만 |
| 9-5 | 환불 4건 중 1건에 PG가 취소 실패를 명시 | 실패 사유 저장, 그 건은 미완료 유지, 그 손님의 환불 완료 알림 0건, 재처리 또는 운영 확인 대상. 나머지 3건은 정상 완료 |
| 9-6 | 첫 예약에서 A가 20,000원 결제 시작 → 예약자 조기 종료(좌석 즉시 해제, 모임은 메뉴 편집 복귀) → 메뉴 변경으로 A의 새 결제액 18,000원 → 첫 결제 성공이 뒤늦게 확인 | 첫 결제는 결제 시작 때 연결한 첫 주문서의 결제자별 몫과 첫 예약으로 찾아가 20,000원 환불. 끝난 첫 예약은 다시 확정하지 않음. 새 결제 18,000원은 새 예약에 따로 반영. 모임 1개, 예약 2건. 최신 주문서 금액(18,000원)으로 환불하면 틀린다. API 5-2·5-3은 원결제로 원예약을 상태와 관계없이 찾는다. 조기 종료로 분담안(주문 내용) 버전이 7 → 8로 오르므로, 예전 화면의 4-1 재전송(버전 7)은 첫 수락 요청을 돌려받고 새 화면의 요청(버전 8)은 새 주문서·새 수락 요청이 된다 |
| 9-7 | 6명 결제 대기 예약에서 A의 같은 몫에 서로 다른 PG 결제 2건 성공, B 미결제, 나머지 4명 결제 | 결제 완료 몫 5/6(A는 한 명으로 셈), 예약 확정 안 됨. 성공 결제 수(6)로 세면 확정돼서 틀린다. A의 중복 승인 1건은 별도로 추적한다 |
| 9-8 | SR1(OS1) 요청으로 R1을 만들면서 order_sheet_id에 OS2를 저장 | 복합 FK 위반으로 저장 거부. R1 예약에 OS2 몫을 붙이는 결제도 거부 |
| 9-9 | 결제자 몫 하나에 서로 다른 PG 결제 A·B가 각 20,000원 승인, 다른 참여자 미결제로 이후 결제 기한 만료 | 결제 완료 인원 1명(A 반영 인정). 먼저 B 20,000원 DUPLICATE_APPROVAL 환불 → 만료 때 A만 추가 환불(B는 누적 한도로 제외). 최종 A·B 각 20,000원, 총 40,000원, 재실행 시 추가 환불 0건 |
| 9-10 | 6명 중 4명 결제 반영 후 결제 기한 만료, 다섯 번째 결제자의 20,000원이 PG에서는 승인됐지만 웹훅·브라우저 통보가 모두 누락 | 종료 예약의 미확정 원결제 대조 작업이 발견. 당시 주문서·금액 확인 후 그 원결제 20,000원만 환불 접수. 예약 재확정 0건. 운영 조회(API 7-1)에서 미완료 환불 건수와 미확정 결제 건수는 따로 센다. 재실행 시 추가 환불 0건 |

## 10. 지급 가능 전환 (POL-014)

| # | 입력 | 기대값 |
|---|---|---|
| 10-1 | 코드 확인 후 72시간 경과, 미해결 이의·정정 0건 | 지급 가능 |
| 10-2 | 72시간 중 첫날 운영자가 이의 하나를 결론, 다른 결제자 기간 남음 | 지급 가능으로 바뀌지 않음 |
| 10-3 | 지급 가능(송금 전) 뒤 사후 정정, 매장 귀책 전부 미제공 확인 | 보류 → 0원 확정 |

## 11. 필수 알림 건수 (POL-017)
중복 방지 키 = 업무 사건 ID(환불은 환불 건 ID)·알림 종류·수신자

| # | 입력 | 기대값 |
|---|---|---|
| 11-1 | 16,000원 환불 후 정정으로 4,000원 추가 환불 | 해당 손님의 환불 알림 4건(16,000원 접수·완료, 4,000원 접수·완료). 예약 기준 키였다면 2건으로 줄어 틀린다 |
| 11-2 | 6명 중 4명 결제 후 만료 | 손님 기준 예약 만료 6건(미결제자 포함) + 환불 접수·완료 8건, 재배포 뒤에도 같은 수 |
| 11-3 | 6명 모두 결제, 직원 두 명이 동시에 매장 사정 취소 | 손님 기준 취소 6건 + 환불 접수·완료 12건 = 18건, 재시도·재배포 뒤에도 같은 수 |
| 11-4 | 19:00 매장 수락 | 결제 예정자 전원에게 "19:25 전에 결제 시작, 19:30 전에 결제 완료" |
| 11-5 | 응답 기한 1초 전 매장 제출, 저장 성공 후 응답 끊김 | 자동 환불 제외, 재시도 시 기존 결과 |
| 11-6 | 응답 기한 1초 전 매장 제출, 저장 실패 | "응답이 접수되지 않았어요", 재시도가 기한 뒤면 무응답 처리·운영자 정정 경로 |
| 11-7 | 6명 모임 수락 요청 접수 | 참여자 응답 마감 안내 6건, 매장 업무함 새 요청 1건 |
| 11-8 | 11-7 이후 60분 무응답으로 요청 만료 | 참여자 만료 안내 6건, 매장 업무함 새 알림 0건(기존 요청 1건은 만료로 표시하고 수락·거절을 닫음), 모임은 메뉴 편집으로 복귀. 수락 후 결제 기한 만료와는 다른 사건이라 같은 만료 알림이 중복 생성되지 않는다 |
| 11-9 | 매장이 사유 없이 수락 전 거절 | 회차와 거절 결과를 요청 당시 참여자 전원에게 알림(사유 칸 없음). 사유를 입력했으면 함께 표시 |
| 11-10 | 16:20 수락 저장 후 응답만 끊김, 17:00 이후 같은 수락 재시도(API 4-4) | 200, 처음 만든 예약 ID, 결제 시작 마감 16:45·완료 마감 16:50 그대로. 결제 시작 알림 추가 0건. 재시도 시각으로 마감을 다시 계산하면 틀린다 |
| 11-11 | 6명 중 2명 미확인 상태에서 예약자가 같은 분담안(주문 내용)으로 매장 수락 요청 두 번(API 4-1) | 두 번 모두 CONFIRMATION_INCOMPLETE. 주문서 0장, 수락 요청 0건, 매장 업무함 0건, 확인 요청 알림은 미확인 2명에게 총 2건 |
| 11-12 | 전원 확인 상태에서 같은 분담안(주문 내용)으로 매장 수락 요청 동시 두 번(API 4-1) | 주문서 1장, 수락 요청 1건, 매장 업무함 1건, 참여자 응답 마감 안내 6건. 두 번째 응답은 200으로 같은 요청 |
| 11-13 | 환불 1건이 비동기 취소로 처리: CancelPending 웹훅 수신 → PG 재조회 결과 REQUESTED → 재조회 SUCCEEDED → 늦게 온 CancelPending 재수신(API 5-3) | 접수 단계 환불 완료 알림 0건. SUCCEEDED 확인 때 환불 완료 1건·완료 알림 1건을 한 번에 저장. 재수신 뒤 상태 되돌림 0건, 추가 알림 0건 |
| 11-14 | 6명 전원이 결제 마감 전에 결제(API 5-2·5-3), 이후 같은 승인 웹훅 재전송 | 예약 확정 1건, 손님 확정 알림 6건, 매장 준비 확정 결과 1건. 재전송 뒤 추가 0건 |

11-7·11-11·11-12는 매장 수락 요청(4-1) 테스트로 확인했다. 근거는 [26장](#26-매장-수락-요청-pol-001-pol-002-pol-003-pol-005-pol-006-pol-016-pol-017)이다. 나머지는 실행 전이다.

## 12. 권한과 접근 (POL-016)

| # | 입력 | 기대값 |
|---|---|---|
| 12-1 | 운영자가 요청 A로 직원 권한 부여(201, 부여 이력 61) → 다른 요청 B가 같은 회원·매장으로 부여(200, 활성인 61 반환, A·B 모두 61에 연결) → 61 회수 → B 재전송(API 7-2·7-3) | B 재전송은 200 / 61 / REVOKED. 활성 권한 0건, 새 부여 이력 0건, 그 직원 세션의 다음 매장 업무함 요청 403 |
| 12-2 | 예약자 전용 처리(예: 참여자 내보내기, 결제 대기 조기 종료)를 미참여자·없는 자원·일반 참여자가 각각 요청 | 미참여자와 없는 자원은 같은 404 코드·메시지. 접근 자격이 있는 일반 참여자는 403. 좌석·환불·업무 알림 변화 0건. 조기 종료는 당시 예약의 결제 예정 명단으로 판정 |
| 12-3 | 권한이 없는 상태에서 같은 회원·매장에 부여 요청 A·B가 동시에 들어옴(API 7-2) | 201 1건, 200 1건, 두 응답의 storeStaffId 같음(61). 활성 권한 1건, A·B 모두 61에 연결. 연결이 커밋되기 전에는 성공을 반환하지 않는다. 유일 키 충돌만 보고 200을 주면 틀린다 |
| 12-4 | 12-3 이후 요청 B를 다른 회원이나 다른 매장으로 재사용(API 7-2) | 409 GRANT_REQUEST_CONFLICT. 기존 연결과 권한은 그대로 |

## 13. 가입과 본인인증 (POL-004)

시연 절차는 [가입 시연 절차](signup-demo.md)를 따른다.

| # | 입력 | 기대값 |
|---|---|---|
| 13-1 | 시연 환경에서 MOCK 선택, 서버가 정한 서로 다른 테스트 신원 5개로 각각 본인인증 시작 → 같은 세션에서 가입(API 1-1·1-2) | 회원 5명 생성, 각 auth_route=MOCK, DI 해시 5개 모두 다름 |
| 13-2 | 13-1의 테스트 신원 하나로 새 인증을 마치고 다른 이메일로 두 번째 가입 | 409 MEMBER_ALREADY_EXISTS, 새 회원 0건. 이미 사용한 identityVerificationId를 다시 보내면 409 IDENTITY_VERIFICATION_INVALID로 먼저 거부되므로, DI 중복 검사를 보려면 반드시 새 인증으로 시도한다 |
| 13-3 | 같은 시연 DB에서 설정을 TEST_CHANNEL로 바꾸고 KCP 인증창 완료 후 가입 | 서버가 PortOne 단건 조회로 VERIFIED·DI·이름·생년월일 확인 후 여섯 번째 회원 생성(auth_route=TEST_CHANNEL) |
| 13-4 | 운영 설정에서 MOCK 선택 / TEST_CHANNEL에서 외부 인증 결과 조회 실패 | 운영+MOCK은 기동 실패. TEST_CHANNEL에는 모의 어댑터가 등록되지 않으며 조회 장애 시 503 IDENTITY_PROVIDER_UNAVAILABLE, 신규 회원 0명 |
| 13-5 | 같은 브라우저 세션에서 인증 A로 가입을 제출하고, 외부 조회가 끝나기 전에 인증 B를 새로 발급. 이후 A 조회가 ① 성공 ② 시간 초과로 끝남 | ①② 모두 A는 409 IDENTITY_VERIFICATION_INVALID, 신규 회원 0명. B는 유효하며 정상 가입 가능 |
| 13-6 | 같은 브라우저 세션에서 유효한 인증 요청 ID 하나로 가입을 동시에 두 번 제출 | 201 한 건, 409 IDENTITY_VERIFICATION_INVALID 한 건, 회원 한 명 |
| 13-7 | 서로 다른 브라우저 세션에서 같은 사람이 각각 새 인증을 마치고 다른 이메일로 동시에 가입 | 201 한 건, 409 MEMBER_ALREADY_EXISTS 한 건, 해당 DI의 회원 한 명 |
| 13-8 | TEST_CHANNEL 조회 결과가 VERIFIED이지만 다른 채널 키·다른 제공자·LIVE 채널로 인증됨 | 409 IDENTITY_VERIFICATION_INVALID, 신규 회원 0명 |
| 13-9 | TEST_CHANNEL 조회 결과에 채널 정보가 없거나 모자라 인증 채널을 특정할 수 없음 | 503 IDENTITY_PROVIDER_UNAVAILABLE, 신규 회원 0명. 시연에서는 여섯 번째 가입을 미확인으로 기록 |

### 13장 실행 근거

MySQL 8.4.13 Testcontainers, 2026-12-09 실행, 전체 테스트 64개 통과. 2026-12-14 시연 화면 테스트로 71개, 이어서 실제 PortOne 조회 코드 통합 테스트와 운영 프로필 차단 테스트를 더해 전체 79개 통과(아래 "(추가)" 행). 테스트 클래스는 `src/test/java/com/moion` 아래에 있다. 13-1·13-3의 시연 결과는 표 아래 "13장 시연 기록"에 따로 적었다. 로컬 HTTP 응답 서버를 쓴 자동 테스트는 실제 KCP 시연으로 합산하지 않는다.

| # | 결과 | 테스트 |
|---|---|---|
| 13-1 | 통과(가입 API 자동 테스트). 시연 통과(2026-12-14): 가입 201 5건, DB `MOCK 5 5` | `MockSignupDemoTest.createsFiveDemoMembers`. 시연은 수동 실행 |
| 13-2 | 통과 | `MemberSignupApiTest.rejectsDuplicateDiOrEmail`, `MemberSignupApiTest.rejectsResubmitOfConsumedId` |
| 13-3 | 시연 통과(2026-12-14): KCP 테스트 인증창 완료 후 가입 201, DB `TEST_CHANNEL 1 1`. 테스트 채널 연동 확인이며 실제 명의 확인은 아니다 | 자동 테스트 없음. 시연은 수동 실행(시연 화면 `/demo/signup.html`) |
| 13-4 | 통과 | `IdentityVerificationConfigTest.rejectsMockInProduction`, `IdentityVerificationConfigTest.createsOnlyPortOneForTestChannel`, `PortOneIdentityVerificationProviderTest.mapsProviderFailures`, `MemberSignupApiTest.recoversAfterProviderOutage` |
| 13-5 | 통과 | ① `MemberSignupConcurrencyTest.newAttemptDuringLookupInvalidatesOldOne`, ② `MemberSignupConcurrencyTest.newAttemptDuringFailedLookupInvalidatesOldOne` |
| 13-6 | 통과 | `MemberSignupConcurrencyTest.sameAttemptSubmittedTwiceAtOnce` |
| 13-7 | 통과 | `MemberSignupConcurrencyTest.samePersonFromTwoSessionsAtOnce` |
| 13-8 | 통과 | 응답 판정 `PortOneIdentityVerificationProviderTest.checksChannelUsedForVerification`, 409일 때 신규 회원 0명 `MemberSignupApiTest.rejectsInvalidVerificationResult` |
| 13-9 | 통과 | 응답 판정 `PortOneIdentityVerificationProviderTest.checksChannelUsedForVerification`, 503일 때 신규 회원 0명 `MemberSignupApiTest.recoversAfterProviderOutage` |
| 13-3 (추가) | 통과(자동, 로컬 HTTP 응답 서버). 가입 API → 실제 PortOne 조회 코드 → MySQL 저장. 시작 때 조회 0회, 가입 때 GET 1회, 요청 ID·storeId 쿼리·인증 헤더 일치. 사용한 요청 ID 재전송은 추가 조회 없이 409, DI 누락은 409·회원 0명 | `PortOneSignupIntegrationTest.verifiesThroughPortOneAndCommitsMember`, `PortOneSignupIntegrationTest.rejectsReusedVerificationWithoutLookup`, `PortOneSignupIntegrationTest.rejectsMissingDi` |
| 13-4 (추가) | 통과. `demo`와 `prod`가 함께 켜지면 TEST_CHANNEL에서도 시연 화면·스크립트·스타일 403, MOCK은 기동 실패 | `DemoPageBlockedInProdTest.blocksDemoPathWhenProdIsActive`, `IdentityVerificationConfigTest.rejectsMockWithDemoAndProduction` |
| 13-9 (추가) | 통과(자동, 로컬 HTTP 응답 서버). 채널 키가 빠진 응답이면 503·회원 0명, 정상 응답으로 돌아오면 같은 요청 ID로 다시 제출해 201 | `PortOneSignupIntegrationTest.recoversAfterChannelKeyIsMissing` |

### 13장 시연 기록

2026-12-14, `demo` 프로필, 시연 DB `mysql:8.4.13`(포트 3307). 두 단계 모두 같은 DB와 같은 DI 해시 키를 썼다. 기록에는 HTTP 상태, 경로별 회원 수, 필수값 존재 여부, 날짜 형식만 남긴다.

| # | 실행 | 결과 |
|---|---|---|
| 13-1 | MOCK 경로. 시연 화면으로 3명, [가입 시연 절차](signup-demo.md) 2단계 curl로 2명 | 가입 201 5건. DB 조회 `MOCK 5 5`(회원 5명, 서로 다른 DI 해시 5개) |
| 13-2 | 시연에서 실행하지 않음 | 자동 테스트 결과만 있다(위 표) |
| 13-3 | 같은 DB에서 TEST_CHANNEL로 재기동. 시연 화면에서 KCP 테스트 인증창(testcert) 완료 후 가입 | 가입 201. 서버의 PortOne 단건 조회 통과. DB 조회 `MOCK 5 5` + `TEST_CHANNEL 1 1` |

TEST_CHANNEL 회원 1명의 저장 값 확인(값 원문은 조회하지 않고 존재 여부와 형식만 조회):

| 항목 | 결과 |
|---|---|
| 이름 | 있음(NULL·빈 값 0건) |
| DI 해시 | 있음, 소문자 16진수 64자 형식 일치 |
| 생년월일 | 있음(NULL 0건), `YYYY-MM-DD` 형식 일치, 미래 날짜 아님 |
| 이메일 | 있음 |
| 비밀번호 해시 | `{bcrypt}` 형식 |
| 회원 상태 | ACTIVE |

MOCK 회원 5명도 같은 조회에서 모든 항목이 같은 결과다.

확인 범위와 관찰:

- 13-3은 테스트 채널 연동 확인이다. KCP 테스트 인증창에는 가짜 이름·번호를 넣었고 테스트 서버가 통과시켰다. 실제 명의 확인 여부는 이 시연으로 판단하지 않는다.
- 인증창은 팝업이라 사람이 직접 누른 클릭에서만 열린다. 자동화 클릭에서는 팝업이 막혀 시연 화면에 `SDK_ERROR`가 표시됐다. 13-3은 사람이 직접 눌러 진행했다.
- 시연 전에 PortOne 기본 주소의 오타(`https//`)를 고쳤다. 고치지 않았다면 TEST_CHANNEL 가입은 서버 조회 단계에서 실패했을 것이다(고치기 전 상태로는 실행하지 않았다). 기본값은 `IdentityPropertiesDefaultTest.defaultBaseUrlIsAbsoluteHttpsUri`로 확인한다.
- 13-4~13-9는 시연 대상이 아니다. 자동 테스트 결과만 있다.

## 14. 세션 로그인과 로그아웃 (POL-004, POL-016)

| 번호 | 재현 조건 | 기대 결과 | 확인한 테스트 |
|---|---|---|---|
| 14-1 | 가입한 브라우저로 로그인하고 로그인 전 쿠키를 재사용 | 가입 직후 익명, 로그인 200, 새 쿠키로 본인 확인, 이전 쿠키 401 | rotatesAndPersists |
| 14-2 | 미가입·탈퇴·비밀번호 불일치, 입력 오류 | 자격 증명 실패는 동일한 401, 입력 형식 오류는 400 | hidesAccountState, validatesJson |
| 14-3 | NFC 동등 입력과 공백, UTF-8 72바이트 경계 | 공백 보존, 정규화 후 72바이트 허용, 초과 401 | normalizesButNeverTrimsPasswords, neverTruncates |
| 14-4 | 로그인 전 토큰, 잘못된 로그아웃 경로, 정상 로그아웃 후 쿠키 재사용 | 이전 토큰 403, 잘못된 경로로 세션 유지, 정상 종료 뒤 이전 쿠키 401 | logoutInvalidatesBoth, rejectsLogoutBypasses |
| 14-5 | 로그아웃 후 재로그인, 같은 회원의 다른 브라우저 | 새 CSRF 필요, 다른 세션 유지 | refreshAfterLogout, logoutIsPerSession |
| 14-6 | 가입 인증 결과 조회 중 로그인 또는 로그인 후 로그아웃 | 늦은 가입 409, 추가 저장 0건 | loginCancelsPendingSignup, logoutAlsoCancelsPendingSignup |
| 14-7 | 두 로그인의 인증 완료 순서가 뒤바뀜 | 먼저 완료한 회원 번호 유지 | neverOverwritesAnotherLogin |
| 14-8 | 인증 조회 장애 또는 미지원 해시 방식 | 내부 오류, 로그인 상태 저장 없음 | serviceFailureIsNotBadCredentials, unsupportedHashIsInternalError |

### 14장 실행 근거

2026-12-16 · 이슈 #11 · 테스트 커밋 `9406f4c` · MySQL 8.4.13 Testcontainers에서 전체 98개 통과, 실패·건너뜀 0개.

- `MemberSessionApiTest` 16개는 내장 서버와 테스트용 MySQL을 쓴다. 가입 본인인증 조회는 테스트 대역이다. 보호 경로는 테스트에서만 등록한다.
- `MemberSessionServiceTest` 3개는 세션 상태와 인증 완료 순서, 조회 장애를 확인하는 단위 테스트다.
- 내 정보 조회 API, 실명 인증, HTTPS 배포 환경, 실제 30분 대기는 확인 범위에서 제외했다.

## 15. 내 정보 조회 (POL-003, POL-004, POL-016)

| 번호 | 재현 조건 | 기대 결과 | 확인한 테스트 |
|---|---|---|---|
| 15-1 | 세션 없음·익명·가입 직후·로그아웃한 쿠키·비활성 회원 | 401 AUTH_REQUIRED, 개인 정보 미반환 | requiresLogin, restoresIdsAfterRelogin, rejectsWithdrawnMember |
| 15-2 | 로그인 후 소속 없이 조회 | 200, 본인 6필드, 빈 배열 2개, no-store | returnsOnlyMyFields |
| 15-3 | 다른 회원 번호를 쿼리에 지정 | 본인만 조회, 다른 사용자의 모임·직원 소속 미반환 | ignoresRequestedMemberId |
| 15-4 | 참여 모임 2개와 직원 소속 2개 | 각 2건, ID 오름차순, 중복 없음 | returnsIndependentSortedLists |
| 15-5 | 나감·내보내기·모임 종료·편집 복귀·회차 변경 | 현재 참여가 유효한 모임과 회차만 표시 | excludesFormerParticipation, distinguishesEditingFromClosed, followsCurrentSlot |
| 15-6 | 직원 권한 회수와 재부여, 운영자 단독 자격 | 회수 후 소속 0건, 재부여 후 1건, 운영자만으로는 소속 없음 | refreshesStaffWithoutRelogin, requiresValidStaffGrant |
| 15-7 | 같은 세션 반복 조회와 재로그인 | 상태 유지, 유효한 모임·회차·매장 ID 복원 | doesNotChangeState, restoresIdsAfterRelogin |
| 15-8 | 조회 중 다른 연결에서 직원 권한 회수 커밋 | 진행 중인 조회는 기존 소속, 다음 조회는 빈 배열 | readsOneSnapshotPerRequest |
| 15-9 | 활성 회원 없음·여러 소속·조회 장애 | 후속 조회 중단, 각 목록 한 번만 요청, 장애 전파 | stopsBeforeMembershipQueries, readsEachListOnce, propagatesQueryFailure |

### 15장 실행 근거

2026-12-17 · 이슈 #13 · 테스트 커밋 `82e4cb8` · MySQL 8.4.13 Testcontainers에서 전체 114개 통과, 실패·건너뜀 0개.

- `MyInfoApiTest` 12개와 `MyInfoSnapshotTest` 1개는 실제 내장 서버와 MySQL, `MyInfoServiceTest` 3개는 서비스 단위 테스트다.
- 가입 전 본인인증 조회는 기존 테스트 대역을 썼다. 모임과 직원 데이터는 SQL로 준비했다. 매장 권한 부여·회수 API, 모임 생성 API 및 실제 브라우저 시연은 이번 검증 범위 밖이다.

## 16. 예약 회차 조회 (POL-005, POL-002, POL-016)

영업 11:00~23:00 매장, 서울 시각 기준이다.

| 번호 | 재현 조건 | 기대 결과 | 확인한 테스트 |
|---|---|---|---|
| 16-1 | 세션 없음·익명·가입 직후·로그아웃한 쿠키(잘못된 날짜 포함), 로그인 뒤 탈퇴 | 401 AUTH_REQUIRED, errors 빈 배열 | requiresLogin, rejectsWithdrawnMember |
| 16-2 | date 누락·빈 값·같은 값 두 개·2026-2-03·2026-02-29·앞뒤 공백·시각이 붙은 값·0000-01-01 | 400 INVALID_INPUT, errors에 date 사유 1건 | rejectsInvalidDates |
| 16-3 | 오늘−1일·오늘·오늘+30일·오늘+31일(7-8), UTC 2026-12-19 15:00 = 서울 12-20, 윤년 2028-02-29·2028-02-30 | 422·200·200·422, 19일 422·20일 200, 200·400 | limitsDateRange, usesSeoulDate, acceptsLeapDay, dateRangeIncludesBothEnds |
| 16-4 | 16:00에 12시·18시(14석 확보)·20시 회차 조회, 다른 날·다른 매장 회차 존재 | 시작 순 3건, 9개 필드, +09:00 오프셋, no-store. 12시는 마감 전날 22:00·false, 18시는 6석·마감 16:00·true, 20시는 마감 18:00·true | returnsDaySlotsInOrder |
| 16-5 | 당일 18시 회차 16:00:00·16:00:01(7-4) | true·false | sixPmClosesAtFour |
| 16-6 | 당일 19시 회차 09:30·10:59:59·11:00·17:00·17:00:01·19:30 | false·false·true·true·false·false | followsOpeningAndDeadline, waitsForOpening, startedSlotIsClosed |
| 16-7 | 다음 날 19시 회차 오늘 22:00:00·22:00:01·다음 날 11:00(7-5) | true·false·true, 최종 마감은 계속 다음 날 17:00 | handlesNextDaySlots, nextEveningReopensNextMorning |
| 16-8 | 다음 날 12시 회차 오늘 22:00:00·22:00:01·다음 날 09:30(7-6·7-9 표시) | 마감 오늘 22:00, true·false·false | handlesNextDaySlots, noonSlotClosesPreviousNight |
| 16-9 | 13시 회차 11:00:00·11:00:00.000001 | true·false | openingEqualsDeadline |
| 16-10 | 만석 회차 16:00, 6석 남은 회차 17:00:01 | 0석·true, 6석·false | judgesTimeApartFromSeats |
| 16-11 | 매장은 있고 그날 회차 없음 / 설정 매장 없음 / 회차 없는 날 영업시간 11:00~11:30 | 200·items 빈 배열 / 500 / 500, 내부 사유 비노출 | returnsEmptyItems, failsWhenStoreIsMissing, failsOnInvalidHours |
| 16-12 | 반복 조회 뒤 확보 좌석·예약 건수, 다른 연결이 14→20으로 바꾼 뒤 조회 | 변화 없음, 다음 조회 0석 | readsWithoutChangingState |
| 16-13 | 다른 연결이 14→20으로 바꾸고 커밋 전에 두 회원 조회, 커밋 뒤 조회, 롤백 뒤 조회 | 기다리지 않고 각 6석, 커밋 뒤 0석, 롤백 뒤 6석 | readsCommittedValueWithoutWaiting, ignoresRolledBackWrite |
| 16-14 | 회원 확인 직후 다른 연결이 14→20 커밋, 이어서 회차 조회 | 진행 중인 응답 6석, 다음 응답 0석 | keepsOneSnapshotPerRequest |
| 16-15 | 매장 ID 설정 0·-1 | 기동 실패 | rejectsNonPositiveId |

### 16장 실행 근거

2026-12-18 · 이슈 #17 · 테스트 커밋 `b44c7b7` · MySQL 8.4.13 Testcontainers에서 전체 162개 통과, 실패·건너뜀 0개.

- `RequestWindowTest` 18개와 `TimeSlotQueryServiceTest` 9개, `StorePropertiesTest` 4개는 단위 테스트다. `TimeSlotApiTest` 14개와 `TimeSlotSnapshotTest` 3개는 실제 내장 서버와 MySQL이다.
- 가입 전 본인인증 조회는 기존 테스트 대역을 썼다. 매장과 회차는 SQL로 준비했고, 테스트 매장 ID는 900001로 고정해 검산 fixture의 매장 1과 분리했다. 16-13·16-14는 같은 테스트 DB의 별도 연결로 순서를 제어했다.
- 초대 참여(2-5)와 매장 수락 요청(4-1)의 서버 검사, 실제 브라우저 시연은 이번 검증 범위 밖이다.

## 17. 모임 생성 (POL-003, POL-005, POL-016)

영업 11:00~23:00 매장, 서울 시각 기준이다. 마감 계산은 7장·16장과 같다.

| 번호 | 재현 조건 | 기대 결과 | 확인한 테스트 |
|---|---|---|---|
| 17-1 | CSRF 토큰 없음·틀린 토큰 / 올바른 토큰의 익명 세션 / 로그인 뒤 탈퇴 | 403 CSRF_INVALID / 401 / 401, 모임 0건 | checksCsrfBeforeLogin, rejectsInactiveMemberFirst |
| 17-2 | timeSlotId 누락·null / 문자열·실수·boolean·0·-1·Long 초과 / 추가 필드(회원 번호 지정 포함) / 배열·숫자 본문 | 400 INVALID_INPUT, 필드와 사유 1건. 추가 필드는 그 필드 이름 | rejectsInvalidBody |
| 17-3 | 없는 회차 / 다른 매장의 회차 / 설정 매장 없음 / 영업시간 11:00~11:30 | 같은 404 TIME_SLOT_NOT_FOUND / 500 / 500, 내부 사유 비노출 | hidesOtherStoreSlot, failsWhenStoreIsMissing, distinguishesMissingStoreAndSlot, failsOnInvalidHours |
| 17-4 | 16:00:00.123456789에 14석 확보된 19시 회차로 생성 | 201, data 6개 필드, no-store. 모임 EDITING·분담안(주문 내용) 버전 1·주문서 버전 1, 참여 JOINED·활성 회차 = 선택 회차, 링크 버전 1·VALID. 세 시각 모두 16:00:00.123456 | createsGatheringWithHostAndFirstLink, savesThreeRowsWithOneTimestamp |
| 17-5 | 생성 뒤 좌석·주문서·수락 요청·예약·알림·업무함 | 확보 14석 그대로, 나머지 건수 변화 없음. 내 정보의 모임 1건 | createsGatheringWithHostAndFirstLink |
| 17-6 | 당일 19시 회차 09:30(개점 전)·17:00:00·17:00:00.000001 | 201·201·422 REQUEST_WINDOW_CLOSED | allowsUntilDeadlineOfEveningSlot, appliesRequestWindowOnly |
| 17-7 | 낮 12시 회차 전날 22:00:00·22:00:00.000001·당일 09:30(7-6 계산) | 201·422·422 | usesPreviousNightDeadlineForNoonSlot |
| 17-8 | 오늘+30일 회차·오늘+31일 회차, 만석(20/20) 회차 | 201·422, 만석도 201이고 확보 20석 그대로 | limitsBookingRange, appliesRequestWindowOnly |
| 17-9 | 같은 회차에서 다시 생성, 마감(17:00) 뒤 18:00에 다시 생성 | 둘 다 409, details.conflictingGatheringId = 처음 만든 모임. 모임·참여·링크 각 1건 | reportsExistingGathering, reportsExistingGatheringBeforeDeadlineCheck |
| 17-10 | 같은 회원이 두 세션에서 같은 회차에 동시 생성(5회 반복) | 201 한 번·409 한 번. 성공 ID = 충돌 ID = 내 정보의 모임 ID, 모임·참여·링크 각 1건 | createsOnlyOneForSameMemberAndSlot |
| 17-11 | 다른 두 회원이 같은 회차에 동시 생성, 같은 회원이 다른 회차에 생성 | 모두 201, 서로 다른 모임 | allowsOtherMembersAndOtherSlots |
| 17-12 | 다른 회원이 이미 쓴 토큰을 다시 발급하게 한 뒤 생성(링크 INSERT 실패) | 500 INTERNAL_ERROR(409 아님). 새 모임·참여·링크 0건, 기존 링크 유지, 응답과 서버 로그에 토큰 없음. 다시 요청하면 201 | rollsBackAllRowsWhenLinkInsertFails |
| 17-13 | 유일 키(회원·활성 회차)에서 막힌 뒤 재조회 / 승자가 이미 나감 / 다른 유일 키·잠금 시간 초과 | 본인의 모임 ID로 409 / 한 번만 재시도, 그래도 불명이면 500 / 409로 바꾸지 않음 | resolvesWinnerAfterUniqueKeyConflict, retriesOnceWhenWinnerIsGone, keepsOtherDatabaseFailures, detectsOnlyActiveSlotKey |
| 17-14 | 공유 주소 설정: https 일반 주소·끝 슬래시 / http 일반 주소·경로·쿼리 / 운영 프로필에서 localhost | 허용·슬래시 제거 / 기동 실패 / 기동 실패 | acceptsBaseUrl, rejectsBaseUrl, rejectsLocalBaseUrlInProd, failsStartupOnInvalidBaseUrl, appliesProdRuleWithOtherProfiles |
| 17-15 | 토큰 100개 발급, 응답 객체를 문자열로 변환 | 모두 43자 URL 안전 문자·서로 다름, 문자열에 토큰과 주소 없음 | generatesUrlSafeToken, hidesTokenInToString |
| 17-16 | 일반 오류·입력 오류 응답과 409 응답의 키 | details 키는 409에만 있고 값은 conflictingGatheringId 하나 | omitsDetailsForOtherErrors, writesConflictingGatheringId |

### 17장 실행 근거

2026-12-22 · 이슈 #19 · 테스트 커밋 `33f749e` · MySQL 8.4.13 Testcontainers에서 전체 215개 통과, 실패·건너뜀 0개.

- `InviteLinkTest`, `ActiveSlotConflictDetectorTest`, `ApiErrorResponseTest`, `GatheringCreateServiceTest`는 단위 테스트다. `GatheringCreateApiTest` 7개와 `GatheringCreationConcurrencyTest` 2개, `GatheringCreationRollbackTest` 1개는 실제 내장 서버와 MySQL이다.
- 가입 전 본인인증 조회는 기존 테스트 대역을 썼다. 매장과 회차는 SQL로 준비했다. 17-12는 토큰 발급만 대역으로 바꿔 실제 유일 키 충돌을 일으켰다. 17-13의 재조회 경로는 회원 행 잠금 때문에 HTTP로는 재현되지 않아 단위 테스트로 확인했다.
- 모임 상세(2-3)의 링크 복구, 초대 미리보기·참여(2-4·2-5), 매장 수락 요청(4-1)의 영업시간·좌석 검사, 실제 브라우저 시연은 이번 검증 범위 밖이다.

## 18. 모임 상세 조회 (POL-003, POL-006, POL-016)

19시 회차(최종 요청 17:00), 서울 시각 기준이다.

| 번호 | 재현 조건 | 기대 결과 | 확인한 테스트 |
|---|---|---|---|
| 18-1 | 쿠키 없음 / 로그인 뒤 탈퇴 / 모임 번호 0·-1·+1·01·1.0·문자·Long 초과 | 401 / 401 / 400 INVALID_INPUT, gatheringId 사유 1건 | checksLoginAndPath, rejectsInactiveMemberFirst |
| 18-2 | 없는 모임 / 무관한 회원 / 그 매장의 직원이지만 참여자가 아님 / 나감 / 내보냄 / 종료된 모임의 예약자 | 모두 같은 404 GATHERING_NOT_FOUND와 같은 문구. 메뉴·링크·주문서는 읽지 않음 | hidesGatheringFromOutsiders, stopsWhenNotAccessible |
| 18-3 | 생성 응답을 놓친 예약자가 내 정보에서 찾은 모임 ID로 두 번 조회 | 200, 생성 때와 같은 링크 주소. 링크 1건 그대로, 모임·참여·좌석·주문서·알림·금액 확인 변화 없음, no-store | recoversLinkWithoutIssuing |
| 18-4 | 예약자 1명, 참여자 1명과 동반인 2명(0몫 1명·1몫 1명), 나간 사람 1명, 메뉴 3개·장바구니 3줄 | 방문 인원 4, 결제 예정자 2 | countsVisitorsOnce |
| 18-5 | 판매 중 메뉴 / 판매 중지 메뉴 / 현장 전용 / 주류 / 다른 매장 메뉴 | 판매 중 메뉴 1개만 현재 가격으로 표시. 판매 중지 메뉴도 담아 둔 수량 2는 유지 | showsOrderableMenusAndCart |
| 18-6 | 고기 20,000원 × 6 = 120,000원 확정 뒤 현재 단가를 22,000원으로 변경 | 주문서 단가 20,000원·총액 120,000원 그대로, 메뉴·장바구니는 빈 배열 | showsConfirmedOrderSheet |
| 18-7 | 첫 시도가 예약까지 갔다가 무효, 두 번째 주문서로 확정. 계정 2명이 분담 몫 6 | 두 번째 주문서와 그 요청만 표시, 예약은 생성 전 null. 방문 인원 6, 결제 예정자 2 | showsConfirmedOrderSheet, readsOnlyOrderSheetWhenLocked |
| 18-8 | 확정으로 닫힌 뒤 거절되어 편집 복귀 / 버전 2 새로 발급 / 폐기 | 링크 null·마지막 버전 1 / 버전 2 링크 / 링크 null·마지막 버전 2 | keepsClosedLinkClosed, neverRevivesClosedLink |
| 18-9 | 유효한 링크를 17:00:00과 17:00:00.000001에 조회 | 링크 표시 / null, 마지막 버전 유지 | keepsClosedLinkClosed, hidesLinkAfterDeadline |
| 18-10 | 차단 1명·해제 1명이 있는 모임을 예약자와 일반 참여자가 조회 | 예약자는 차단 1명만, 일반 참여자는 blockedMembers 키 없음. 차단이 없는 예약자는 빈 배열 | showsBlockedMembersOnlyToHost, readsBlockedMembersOnlyForHost |
| 18-11 | 12:00:00.000001에 참여, 나간 뒤 13:30:00.123456에 재참여 | 2026-12-20T12:00:00.000001+09:00 → 2026-12-20T13:30:00.123456+09:00 | showsMyCurrentJoinTime |
| 18-12 | 권한 확인 뒤 인원을 세기 전에 다른 연결에서 본인의 나가기를 커밋 | 진행 중인 응답은 200·방문 인원 2, 다음 조회는 404. 예약자의 다음 조회는 방문 인원 1 | keepsOneSnapshotWhenMemberLeaves |
| 18-13 | 장바구니·주문서에 다른 매장 메뉴 / 확정 상태에 유효한 주문서 0장·2장 / 링크 이력 없음 | 일부만 보여 주지 않고 500 INTERNAL_ERROR | stopsOnBrokenData, failsUnlessExactlyOneValidSheet, neverRevivesClosedLink |

### 18장 실행 근거

2026-12-23 · 이슈 #21 · 테스트 커밋 `090ebd3` · MySQL 8.4.13 Testcontainers에서 전체 233개 통과, 실패·건너뜀 0개.

- `GatheringDetailServiceTest` 7개는 단위 테스트다. `GatheringDetailApiTest` 10개와 `GatheringDetailSnapshotTest` 1개는 실제 내장 서버와 MySQL이다.
- 모임은 실제 생성 API로 만들었다. 아직 API가 없는 참여·나가기·차단·장바구니·주문서·요청·예약은 SQL로 준비했다. 18-12는 서버 스레드를 인원 조회 직전에 멈춰 순서를 제어했다.
- 초대 미리보기·참여(2-4·2-5), 장바구니 편집(3-1·3-2), 매장 수락 요청(4-1), 실제 브라우저 시연은 이번 검증 범위 밖이다.

## 19. 초대 링크 미리보기 (POL-003, POL-005, POL-016)

19시 회차(최종 요청 17:00), 1건당 최대 8명 매장, 서울 시각 기준이다.

| 번호 | 재현 조건 | 기대 결과 | 확인한 테스트 |
|---|---|---|---|
| 19-1 | 유효한 링크를 쿠키 없이 / 로그인 뒤 탈퇴한 회원이 / 참여하지 않은 로그인 회원이 조회 | 401 / 401 / 200 | requiresLogin, rejectsInactiveMemberFirst |
| 19-2 | 초대받은 회원이 같은 링크를 두 번 조회 | 필드 6개, no-store. 참여 0건, 모임·링크·분담안(주문 내용) 버전·확보 좌석 14석·알림 변화 없음. 응답과 서버 로그에 토큰 없음 | showsMinimumWithoutChangingAnything |
| 19-3 | 발급한 적 없는 토큰 / 한 글자의 대소문자만 다름 / 한 글자 부족 / 앞에 공백 | 모두 같은 404 INVITE_UNAVAILABLE | hidesWhyInviteIsUnavailable, rejectsMalformedTokenWithoutQuery |
| 19-4 | 교체된 버전 1 / 폐기한 버전 2 / 버전 2 폐기 뒤 버전 1만 유효로 남은 잘못된 데이터 | 모두 같은 404. 새로 발급한 버전은 200 | hidesWhyInviteIsUnavailable |
| 19-5 | 편집이 잠긴 모임 / 종료된 모임 / 확정으로 닫힌 뒤 편집으로 복귀 / 다른 매장의 모임 | 모두 같은 404 | hidesWhyInviteIsUnavailable |
| 19-6 | 차단된 회원 / 차단되지 않은 회원 / 차단 해제 뒤 | 차단 사실을 알리지 않는 같은 404 / 200 / 200과 canJoin true | hidesBlock |
| 19-7 | 19시 회차를 17:00:00과 17:00:00.000001에, 낮 12시 회차를 전날 22:00:00과 22:00:00.000001에 조회 | 200 / 404 / 200 / 404 | closesAfterDeadline, closesAtLastRequestTime |
| 19-8 | 예약자 본인 / 같은 회차의 다른 모임 참여자 / 그 모임에서 나간 뒤 / 다른 회차의 링크 | 200과 canJoin false / false / true / true. 충돌 모임 ID와 이유 없음 | disallowsMemberAlreadyInSlot, disallowsWhenAlreadyInSlot |
| 19-9 | 예약자 1명·참여자 1명·동반인 5명(0몫 포함) / 0몫 동반인 1명 추가 | 방문 인원 7, canJoin true / 방문 인원 8, canJoin false | countsCompanionsButIgnoresSeats, allowsUntilPartyIsFull |
| 19-10 | 정원이 다 찬 회차를 영업 전 09:30에 조회 | 200과 canJoin true. 좌석과 영업 여부는 매장 수락 요청에서 본다 | countsCompanionsButIgnoresSeats |

### 19장 실행 근거

2026-12-25 · 이슈 #23 · 테스트 커밋 `b91918b` · MySQL 8.4.13 Testcontainers에서 전체 246개 통과, 실패·건너뜀 0개.

- `InvitePreviewServiceTest` 6개는 단위 테스트다. `InvitePreviewApiTest` 7개는 실제 내장 서버와 MySQL이다.
- 모임과 첫 초대 토큰은 실제 생성 API로 만들었다. 아직 API가 없는 참여·나가기·차단·링크 교체와 폐기·확정은 SQL로 준비했다.
- 실제 참여 처리(2-5)와 메신저의 링크 미리보기 연동은 이번 검증 범위 밖이다.

## 20. 초대 링크로 참여 (POL-001, POL-003, POL-005, POL-006, POL-016)

19시 회차(최종 요청 17:00), 20석 중 14석 확보, 1건당 최대 8명 매장, 서울 시각 기준이다.

| 번호 | 재현 조건 | 기대 결과 | 확인한 테스트 |
|---|---|---|---|
| 20-1 | CSRF 없음·틀림 / 유효한 CSRF로 비로그인·탈퇴 회원 | 403 / 401. 모임 변화 없음 | requiresCsrfThenLogin |
| 20-2 | 본문에 예약자 번호를 넣고 참여 / 30분 뒤 같은 요청 | 201, 본인만 참여, 인원 2·버전 2 / 200, 참여 시각·인원·버전 그대로. 좌석·링크·주문서 버전·알림 변화 없음 | joinsOnceAndAnswersRepeat |
| 20-3 | 틀린·교체된·종료된 모임·다른 매장의 링크 / 차단된 회원 / 편집 종료 | 404 / 403 / 409. 이미 참여 중인 예약자도 교체된 링크로는 404 | rejectsByReason, answersFirstReason |
| 20-4 | 낮 12시 회차에 전날 22:00:00과 22:00:00.000001에 참여(7-6) | 201 / 422 | closesAtLastRequestTime |
| 20-5 | 방문 인원 7명(0몫 동반인 포함)에서 한 명 참여 / 8명에서 새 회원 / 8명에서 이미 참여한 회원 | 201 / 422 / 200. 만석 회차와 영업 전은 막지 않음 | limitsVisitorsIncludingCompanions |
| 20-6 | 같은 회차의 다른 모임이 진행 중 / 편집으로 복귀 / 종료 | 409와 그 모임 ID / 409 / 201 | preventsSecondGatheringInSameSlot |
| 20-7 | 나간 회원과 차단이 풀린 회원의 재참여 | 201, 같은 참여 행, 이전보다 늦은 참여 시각. 옛 동반인 0명, 옛 금액 확인은 남지만 효력 없음 | reusesOldParticipation |
| 20-8 | 장바구니 10,000원 / 10원, 3명에서 4명으로 | 3,334·3,333·3,333 → 2,500원씩, 기존 3명 재확인 / 4·3·3 → 4·2·2·2, 예약자는 그대로(정수 나눗셈 검산용) | requiresReconfirmOnlyForChangedAmount, showsWhoseAmountChanges |
| 20-9 | 같은 회원이 같은 링크를 동시에 두 번 | 201과 200, 참여 1건, 버전 1회 증가 | joinsOnceForSameMember |
| 20-10 | 마지막 한 자리에 두 명 동시 | 201과 422, 방문 인원 8명 이하, 확보 좌석 14석 그대로 | letsOnlyOneTakeLastPlace |
| 20-11 | 같은 회원이 같은 회차의 두 모임에 동시 참여 / 모임 생성과 참여 동시 | 201과 409, 409가 성공한 모임을 안내. 실패한 생성의 모임·링크 0건 | joinsOnlyOneGatheringInSlot, separatesCreateAndJoin |
| 20-12 | 모임 잠금을 기다리는 사이 링크 폐기 / 차단 / 마감 경과 | 404 / 403 / 422, 참여 0건 | rechecksAfterWaiting |
| 20-13 | 재참여 도중 마지막 버전 저장 실패 | 500, 참여·동반인·재확인 기준·버전 모두 원래대로. 다시 요청하면 201 | rollsBackEverythingWhenRevisionUpdateFails |

### 20장 실행 근거

2026-12-26 · 이슈 #25 · 테스트 커밋 `e5db599` · MySQL 8.4.13 Testcontainers에서 전체 272개 통과, 실패·건너뜀 0개.

- `ShareCalculatorTest` 5개와 `InviteJoinServiceTest` 6개는 단위 테스트다. `InviteJoinApiTest` 9개와 `InviteJoinConcurrencyTest` 6개는 실제 내장 서버와 MySQL이다.
- `ShareCalculatorTest`가 1-1~1-3의 분담 금액을 함께 확인했다. 분담 제외 동의 기록은 이번 범위 밖이다.
- 모임 생성과 참여는 실제 API로 보냈다. 아직 API가 없는 나가기·내보내기·차단·링크 교체와 폐기·동반인·장바구니·확정은 SQL로 준비했다.
- 동시 요청은 두 요청이 잠금 직전에 모인 뒤 함께 출발하게 했다.

## 21. 장바구니 수량 지정 (POL-001, POL-005, POL-006, POL-016)

19시 회차, 고기 1인분 20,000원, 서울 시각 기준이다. 1원 메뉴는 나눗셈 경계를 보기 위한 검산용이다.

| 번호 | 재현 조건 | 기대 결과 | 확인한 테스트 |
|---|---|---|---|
| 21-1 | CSRF 없음·틀림 / 유효한 CSRF로 비로그인·탈퇴 회원 | 403 / 401. 변화 없음 | requiresCsrfThenLogin |
| 21-2 | 없는 모임, 무관한 계정, 나간·내보낸 회원, 다른 매장, 종료 모임 | 메뉴나 버전이 틀려도 모두 같은 404 | hidesGatheringFromOthers |
| 21-3 | 메뉴를 확정한 모임 / 편집으로 복귀한 뒤 참여 마감이 지나고 만석 | 버전이 틀려도 409 편집 종료 / 200 | rejectsLockedGathering |
| 21-4 | 경로 번호와 본문의 형식 오류, 추가 필드 | 400과 틀린 필드, 저장 0건 | rejectsInvalidInput |
| 21-5 | 없는 메뉴·다른 매장 메뉴 / 주류·판매 중지·선주문 제외 | 404 / 422. 담아 둔 수량을 그대로 보내도 422 | rejectsMenusThatCannotBeOrdered |
| 21-6 | 예약자가 담은 고기 5개를 참여자가 6개로, 다른 메뉴 10,000원 | 고기 한 줄에 6개, 합계 130,000원. 다른 메뉴·다른 모임·주문서 버전·링크·좌석·알림은 그대로 | replacesQuantityOnSharedLine |
| 21-7 | 같은 수량을 최신 버전 / 옛 버전으로 재전송 | 200 / 409. 두 경우 모두 수정자·시각·버전·기준 그대로 | keepsEverythingForSameQuantity |
| 21-8 | 3명이 60,000원에 1원 추가 / 60,002원에 1원 추가 | 20,001·20,000·20,000원, 예약자만 재확인 / 20,001원씩, 1원 줄어든 예약자까지 전원 재확인. 기존 확인·동의 기록 보존 | requiresReconfirmOnlyForChangedAmount |
| 21-9 | 합계가 long 최댓값 / 1원 초과 / 저장된 합계가 이미 초과 | 200 / 400 / 500 | rejectsTotalBeyondRange |
| 21-10 | 참여자의 회차가 모임과 다름, 다른 매장 메뉴가 담겨 있음 | 일부만 계산하지 않고 500, 변화 없음 | stopsOnBrokenData |
| 21-11 | 같은 버전으로 같은 메뉴 5개와 6개를 동시에 / 서로 다른 메뉴를 동시에 | 200과 409, 한 줄, 버전 1회 증가 | savesOnlyOneForSameMenu, savesOnlyOneForDifferentMenus |
| 21-12 | 초대 참여가 먼저 저장 / 편집이 먼저 저장 | 참여 201·편집 409 / 편집 200·참여 201, 참여는 새 합계로 분담 | rejectsEditAfterJoin, joinsWithNewTotalAfterEdit |
| 21-13 | 모임 잠금을 기다리는 사이 나가기·종료 / 메뉴 확정 / 탈퇴 | 404 / 409 / 401, 담긴 메뉴 0건 | rechecksAfterWaiting |
| 21-14 | 금액을 계산하는 동안 다른 연결이 메뉴 가격 잠금을 요청 | 저장이 끝나기 전에는 얻지 못하고, 끝나면 얻음 | keepsPriceWhileCalculating |
| 21-15 | 새 줄·기존 줄 저장 뒤 마지막 버전 저장 실패 | 500, 줄·수량·수정자·시각·재확인 기준·버전 모두 원래대로. 다시 요청하면 200 | rollsBackEverythingWhenRevisionUpdateFails |

### 21장 실행 근거

2026-12-27 · 이슈 #27 · 테스트 커밋 `fcd4116` · MySQL 8.4.13 Testcontainers에서 전체 318개 통과, 실패·건너뜀 0개.

- `DraftAmountsTest` 4개, `CartItemQuantityRequestTest` 19개, `CartItemServiceTest` 6개는 단위 테스트다. `CartItemApiTest` 10개와 `CartItemConcurrencyTest` 7개는 실제 내장 서버와 MySQL이다.
- 모임 생성, 참여, 수량 지정은 실제 API로 보냈다. 메뉴, 기존 확인·동의 기록, 나가기, 확정, 종료는 SQL로 준비했다.
- 동시 요청은 한 서버에 두 요청을 보낸 결과다. 서버 두 대의 경합은 금액 확인을 구현할 때 검증한다.
- 메뉴 삭제(3-2), 최종 확인 화면(3-4), 금액 확인 저장(3-5)은 이번 검증 범위 밖이다.

## 22. 장바구니 메뉴 삭제 (POL-001, POL-006, POL-016)

19시 회차, 고기 1인분 20,000원, 서울 시각 기준이다. 1원 메뉴는 나눗셈 경계를 보기 위한 검산용이다.

| 번호 | 재현 조건 | 기대 결과 | 확인한 테스트 |
|---|---|---|---|
| 22-1 | CSRF 없음·틀림 / 유효한 CSRF로 비로그인·탈퇴 회원 | 403 / 401. 변화 없음 | requiresCsrfThenLogin |
| 22-2 | 없는 모임, 무관한 계정, 나간 회원, 종료 모임 / 메뉴를 확정한 모임 | 모두 같은 404 / 버전이 틀려도 409 편집 종료 | hidesGatheringFromOthersAndRejectsLocked |
| 22-3 | 경로 번호 형식 오류, 쿼리 버전 누락·빈 값·중복·형식 오류 | 400과 틀린 필드, 삭제 0건 | rejectsInvalidInput, DraftRevisionQueryTest |
| 22-4 | 본문에만 최신 버전 / 쿼리는 옛 버전, 폼 본문은 최신 버전 / 쿼리는 최신 버전, 폼 본문은 틀린 버전 | 400 / 409 / 200. 쿼리만 사용 | readsRevisionOnlyFromUrl |
| 22-5 | 예약자가 담은 20,000원 3개를 참여자가 삭제, 10,000원 2개가 남음 | 합계 20,000원. 다른 메뉴·다른 모임의 같은 메뉴·주문서 버전·링크·좌석·알림은 그대로 | removesOneSharedLine |
| 22-6 | 담은 뒤 판매 중지·선주문 제외·주류로 바뀐 메뉴 | 모두 200으로 삭제 | removesMenusThatCanNoLongerBeOrdered |
| 22-7 | 마지막 메뉴 삭제 → 옛 버전 재전송 → 최신 버전 재전송 → 다시 담기 | 200과 0원, 편집 중 유지 → 409 → 200과 변화 없음 → 200. 주문서·수락 요청 0건 | keepsEditingAfterLastItem |
| 22-8 | 담겨 있지 않은 다른 매장 메뉴 번호 / 없는 메뉴 번호 | 같은 형식의 200, 합계·버전·기준 그대로. 이어지는 삭제도 같은 버전으로 200 | keepsEverythingForMissingItem |
| 22-9 | 3명이 60,001원에서 1원 메뉴 삭제 | 예약자만 20,001원 → 20,000원으로 재확인. 두 사람의 기준과 확인·동의 기록 보존 | requiresReconfirmOnlyForChangedAmount |
| 22-10 | 다른 매장 메뉴가 담겨 있음 | 일부만 계산하지 않고 500, 변화 없음 | stopsOnBrokenData |
| 22-11 | 같은 버전으로 삭제 두 건을 동시에 / 수량 지정과 삭제를 동시에 | 200과 409, 버전 1회 증가, 먼저 저장한 결과만 남음 | removesOnlyOnce, savesOnlyOneOfChangeAndRemoval |
| 22-12 | 삭제가 먼저 저장된 뒤 옛 화면의 수량 지정 | 409. 뺀 메뉴가 되살아나지 않음 | keepsRemovedMenuAfterStaleChange |
| 22-13 | 삭제 뒤 재확인 기준 저장 실패 / 버전 저장 실패 | 500, 지운 줄의 번호·수량·수정자·시각과 재확인 기준·버전 모두 원래대로. 다시 요청하면 200 | restoresRemovedLineWhenLaterSaveFails |

### 22장 실행 근거

2026-12-28 · 이슈 #33 · 테스트 커밋 `2e63661` · MySQL 8.4.13 Testcontainers에서 전체 363개 통과, 실패·건너뜀 0개.

- `DraftRevisionQueryTest` 28개와 `CartItemServiceTest`에 더한 3개는 단위 테스트다. `CartItemRemovalApiTest` 10개와 `CartItemConcurrencyTest`에 더한 4개는 실제 내장 서버와 MySQL이다.
- 폼 본문은 실제 `application/x-www-form-urlencoded` DELETE 요청으로 보냈다.
- 모임 생성, 참여, 수량 지정, 삭제는 실제 API로 보냈다. 메뉴 상태 변경, 기존 확인·동의 기록, 나가기, 확정, 종료는 SQL로 준비했다.
- 동시 요청은 한 서버에 두 요청을 보낸 결과다. 서버 두 대의 경합은 금액 확인을 구현할 때 검증한다.

## 23. 최종 확인 화면 조회 (POL-001, POL-006, POL-009, POL-012, POL-016)

19시 회차, 고기 1인분 20,000원, 서울 시각 기준이다. 1원 메뉴는 나눗셈 경계를 보기 위한 검산용이고, 최소 금액 700원은 판정 경계를 보기 위한 값이다. 실제 결제사의 최소 금액이 아니다.

| 번호 | 재현 조건 | 기대 결과 | 확인한 테스트 |
|---|---|---|---|
| 23-1 | 비로그인·탈퇴 회원 / 모임 번호 형식 오류 / CSRF 토큰 없이 조회 | 401 / 400 / 200 | checksLoginAndPath |
| 23-2 | 없는 모임, 무관한 계정, 나간 회원, 종료 모임 / 참여 중인 모임의 메뉴 확정 | 모두 같은 404 / 409 편집 종료 | hidesGatheringFromOthersAndRejectsLocked |
| 23-3 | 100,000원을 6명이 분담 | 예약자 16,670원, 나머지 16,666원. 16,666원의 노쇼 위약금 3,333원, 환불 13,333원. 일반 참여자의 응답에는 명단과 미달자 키가 없음 | showsAmountAndRefundTerms |
| 23-4 | 동반인 1명을 데려온 참여자가 확인을 마친 모임을 예약자가 조회 | 본인 포함 2명의 이름·동반인 수·확인 여부·마이크로초까지의 참여 시각. 다른 사람의 금액은 없음 | showsRosterToHost |
| 23-5 | 3명이 60,000원 확인 → 1원 추가 → 1원 삭제 → 버전만 증가 | 예약자는 1원 추가부터 미확인이고 20,000원으로 돌아와도 미확인. 나머지는 계속 확인 완료 | keepsConfirmationOnlyWhileUnchanged |
| 23-6 | 확인 뒤 나갔다가 재참여 / 다른 회차에서 한 확인 / 회차 왕복 | 금액이 같아도 모두 미확인 | ignoresConfirmationBeforeRejoinOrSlotChange |
| 23-7 | 3명 중 1명이 나감 / 같은 회원이 다른 모임에서 같은 버전·금액으로 확인 | 남은 2명으로 분담 / 이 모임에서는 미확인 | readsOnlyCurrentMembersOfThisGathering |
| 23-8 | 120,000원, 계정 5명, C의 동반인 3명 중 2명 분담 제외 | 방문 8명·6몫. C 40,000원과 동의 null, 나머지 4명은 15,000원 → 20,000원과 이유 | showsExclusionOnlyToMembersWhoPayMore |
| 23-9 | 23-8에서 금액만 확인 / 이유가 다른 동의 / 같은 동의 / 다른 버전의 동의 | 미확인 / 미확인 / 확인 완료 / 미확인 | showsExclusionOnlyToMembersWhoPayMore, ConfirmationPolicyTest |
| 23-10 | 조회가 버전을 읽고 멈춘 사이 고기 2개 → 3개 저장 | 진행 중인 응답은 이전 버전·20,000원·확인 완료, 다음 응답은 새 버전·30,000원·미확인 | keepsOneSnapshotWhileCartChanges |
| 23-11 | 빈 장바구니 / 5원을 6명이 분담 | 0원, 6명 모두 결제 불가 / 예약자 5원만 가능, 0원인 5명이 미달자 | marksMembersWhoCannotPay |
| 23-12 | 최소 금액 700원일 때 699원 / 700원, 미확인일 때 0원 / 1원 | 불가 / 가능, 불가 / 가능 | checksChargeableAmount |
| 23-13 | 메뉴 추가로 20,000원 → 30,000원, 여러 번 조회 | 분담 제외 동의 null. 장바구니·버전·확인·동의·좌석·알림 변화 없음 | changesNothingWhenRead |
| 23-14 | 참여자의 회차가 모임과 다름, 다른 매장 메뉴가 담겨 있음 | 일부만 계산하지 않고 500 | stopsOnBrokenData |

### 23장 실행 근거

2026-12-29 · 이슈 #35 · 테스트 커밋 `8ee92c6` · MySQL 8.4.13 Testcontainers에서 전체 394개 통과, 실패·건너뜀 0개.

- `ConfirmationPolicyTest` 14개, `DraftAmountsTest`에 더한 2개, `FinalCheckServiceTest` 3개는 단위 테스트다. `FinalCheckApiTest` 8개와 `FinalCheckConsistencyTest` 4개는 실제 내장 서버와 MySQL이다.
- 모임 생성, 참여, 재참여, 수량 지정, 삭제는 실제 API로 보냈다. 금액 확인과 분담 제외 동의 기록, 동반인, 나가기, 회차 변경, 확정, 종료는 SQL로 준비했다. 동반인 등록부터 화면까지 이어서 확인한 결과는 아니다.
- 동의 조건만 바뀌었다 돌아오는 경우(총액 120,007원 → 120,008원 → 120,007원)는 확인하지 않았다. 동반인을 등록하는 기능(3-3)을 공개하기 전에 재확인 기준과 함께 검증한다. 이후 결과는 [25장](#25-동반인-등록과-재확인-기준-pol-001-pol-003-pol-005-pol-006-pol-016)에 있다.
- 카드 결제사의 최소 결제 금액은 아직 확인하지 못해 응답의 `minimumChargeAmount`는 null이다.

## 24. 금액 확인과 분담 제외 동의 (POL-001, POL-006, POL-009, POL-012, POL-016)

19시 회차, 고기 1인분 20,000원, 서울 시각 기준이다.

| 번호 | 재현 조건 | 기대 결과 | 확인한 테스트 |
|---|---|---|---|
| 24-1 | CSRF 토큰 없음 / 비로그인·탈퇴 회원 / 모임 번호·금액 형식 오류, 회원 번호를 함께 보냄 | 403 / 401 / 400과 필드 이름. 저장 0건 | checksCsrfLoginAndInput, AmountConfirmationRequestTest |
| 24-2 | 없는 모임, 무관한 계정, 나간 회원, 종료 모임 / 메뉴를 확정한 모임에 옛 버전으로 보냄 | 모두 같은 404 / 409 편집 종료 | hidesGatheringFromOthersAndRejectsLocked |
| 24-3 | 100,000원을 6명이 분담, 참여자 한 명이 16,666원 확인 | 201. 회차·금액·1몫과 60분·15%·20%를 저장. 모임·참여자·좌석·주문서·알림 변화 없음, 예약자는 미확인 | savesFirstConfirmation |
| 24-4 | 버전 ±1 / 다른 회차 / 금액 ±1원 / 확인 미선택 | 409 / 409 / 409 / 422 `CONFIRMATION_REQUIRED`. 저장 0건 | rejectsStaleScreenAndUncheckedAmount |
| 24-5 | 같은 확인 재전송 / 버전만 증가한 뒤 옛 버전 / 새 버전 | 200과 기존 ID / 409 / 200과 기존 ID. 확인 시각과 행 수 그대로 | returnsExistingConfirmation |
| 24-6 | 20,000원 확인 → 30,000원 → 20,000원 / 나갔다가 재참여 / 회차 왕복 | 각각 새로 확인해 201과 새 ID. 이전 기록은 그대로 | requiresNewConfirmationAfterChange, requiresNewConfirmationAfterSlotChange |
| 24-7 | 120,000원, 계정 5명, C의 동반인 3명 중 2명 분담 제외. 동의 생략·false / 5명 모두 true | 422 `CONSENT_REQUIRED`, 확인도 0건 / 확인 5건, 동의 4건(15,000원 → 20,000원). C의 동의 ID는 null | savesConsentOnlyForMembersWhoPayMore |
| 24-8 | 버전을 올리지 않고 단가만 변경 / 같은 버전에 금액은 같고 필요한 동의가 없는 기록 | 409 / 500. 기존 기록 그대로 | stopsWhenSavedRecordConflicts |
| 24-9 | 빈 장바구니에서 0원 확인 | 201. 확인 완료, 결제 불가 | confirmsZeroAmount |
| 24-10 | 같은 회원이 두 브라우저에서 동시에 확인 / 서로 다른 회원이 동시에 확인 | 201과 200, 같은 확인·동의 ID, 각 1건 / 둘 다 201, 버전 그대로 | savesOnceForSameMember, savesBothMembers |
| 24-11 | 확인 저장 뒤 메뉴 변경 / 메뉴 변경 저장 뒤 옛 화면의 확인 | 201·200, 기록은 남고 화면은 미확인 / 200·409, 기록 0건 | invalidatesConfirmationByLaterEdit, rejectsConfirmationAfterEdit |
| 24-12 | 금액 확인 저장 뒤 동의 저장 실패 → 장애 해제 → 재전송 두 번 | 500과 두 기록 모두 0건 → 201 → 200 | rollsBackConfirmationWhenConsentFails |
| 24-13 | 서버 두 대에서 서로 다른 수량을 동시에 지정, 같은 회원이 동시에 확인(5회 반복) → 한 대 재시작 | 매번 200·409와 버전 +1, 201·200과 같은 ID → 다시 로그인해 보내면 200과 같은 ID | sharesLockAndRecordsThroughDatabase |

### 24장 실행 근거

2026-12-31 · 이슈 #37 · 테스트 커밋 `78edb8b` · MySQL 8.4.13 Testcontainers에서 전체 431개 통과, 실패·건너뜀 0개.

- `AmountConfirmationRequestTest` 20개는 단위 테스트다. `AmountConfirmationApiTest` 10개, `AmountConfirmationConcurrencyTest` 6개, `TwoServersTest` 1개는 실제 내장 서버와 MySQL이다.
- 24-10~24-12는 서버 한 대, 24-13은 서버 두 대의 결과다. 서버 두 대는 한 테스트 프로세스 안에서 포트, 연결 풀, 세션 저장소가 서로 다른 애플리케이션 두 개를 띄워 같은 DB에 연결한 것이다. 서로 다른 컴퓨터나 로드 밸런서를 거친 결과는 아니다.
- 모임 생성, 참여, 재참여, 수량 지정, 금액 확인은 실제 API로 보냈다. 동반인, 나가기, 회차 왕복, 버전만 증가, 확정, 종료는 SQL로 준비했다. 24-8의 비정상 기록도 SQL로 만들었다.
- 동의 조건만 바뀌었다 돌아오는 경우(총액 120,007원 → 120,008원 → 120,007원)에는 옛 동의가 다시 유효해질 수 있다. 동반인을 등록하는 기능(3-3)을 공개하기 전에 재확인 기준을 함께 고치고 검증한다. 이후 결과는 [25장](#25-동반인-등록과-재확인-기준-pol-001-pol-003-pol-005-pol-006-pol-016)에 있다.

## 25. 동반인 등록과 재확인 기준 (POL-001, POL-003, POL-005, POL-006, POL-016)

19시 회차, 1건당 최대 방문 인원 8명, 서울 시각 기준이다. 1원 메뉴는 나눗셈 경계를 보기 위한 검산용이다.

| 번호 | 재현 조건 | 기대 결과 | 확인한 테스트 |
|---|---|---|---|
| 25-1 | CSRF 토큰 없음 / 비로그인·탈퇴 회원 / 모임 번호·몫의 형식 오류, 회원 번호를 함께 보냄 | 403 / 401 / 400과 오류 위치. 저장 0건 | checksCsrfLoginAndInput, CompanionRequestTest |
| 25-2 | 없는 모임, 무관한 계정, 나간 회원, 내보낸 회원, 다른 매장, 종료 모임 | 버전이나 몫이 틀려도 모두 같은 404 | hidesGatheringFromOthers |
| 25-3 | 메뉴 확정 뒤 옛 버전 / 옛 버전과 초과 인원 / 몫 -1·2·4294967297 | 409 편집 종료 / 409 버전 불일치 / 422 `INVALID_SHARE_UNITS` | answersInFixedOrder |
| 25-4 | 예약자 혼자 1몫 동반인 7명 등록 → 8명 등록 시도 → 6명으로 줄임 | 200, 방문 8명·결제 예정자 1명, 초대 참여 불가 → 422 → 초대 참여 가능. 좌석·주문서·알림 변화 없음 | registersFamilyForOneHost |
| 25-5 | 25-4에서 16,000원 메뉴 8인분 확인 → 6인분으로 변경 | 128,000원, 확인 1건, 동의 null → 방문 8명 그대로 96,000원, 미확인 | confirmsWholeOrderAlone |
| 25-6 | 혼자 128,000원을 확인한 뒤 1몫 동반인 7명 등록 | 금액은 같아도 1몫에서 8몫이 되어 미확인. 예전 확인 기록은 유지 | reconfirmsWhenOnlyUnitsChange |
| 25-7 | 최대 10명, 세 회원이 1몫 동반인 3·2·2명 등록, 200,000원 | 방문 10명, 80,000원·60,000원·60,000원. 다른 회원의 동반인은 그대로 | splitsByFamily |
| 25-8 | 6명 중 한 명이 0몫 1명 → 1몫 1명 → 0명 | (내 동반인, 내 몫, 방문) = (1, 1, 7) → (1, 2, 7) → (0, 1, 6). 버전은 매번 +1 | countsExcludedCompanionAsVisitor |
| 25-9 | `[0,1]`을 `[1,0]`으로 다시 보냄 / 빈 구성 두 번 / 저장된 구성을 옛 버전으로 재전송 | 200과 쓰기 0건 / 두 번째는 쓰기 0건 / 409 | writesNothingForSameComposition |
| 25-10 | 120,000원, 계정 5명, C의 1몫 동반인 3명 중 2명을 0몫으로 변경 | C는 60,000원 → 40,000원, 동의 없음. 나머지 4명은 15,000원 → 20,000원과 새 동의 | asksConsentFromMembersWhoPayMore |
| 25-11 | 6명과 0몫 2명, 총액 120,007원 → 120,008원 → 120,007원(수량 변경 / 추가 뒤 삭제) | 낼 금액이 20,001원 그대로인 사람도 매번 재확인 대상. 동의 없이 보내면 422, 동의하면 201과 새 ID, 반복하면 200과 같은 ID. 예전 기록 유지 | requiresNewConsentAfterQuantityRoundTrip, requiresNewConsentAfterRemoval |
| 25-12 | 0몫 2명 → 없음 → 0몫 2명, 낼 금액과 몫은 그대로 | 없는 동안 확인 유지, 동의 ID null → 다시 넣으면 미확인, 새 동의 필요 | dropsOldConsentWhenExclusionReturns |
| 25-13 | 총액 5원, 두 회원 중 참여자가 0몫 2명을 데려온 모임에 한 명이 새로 참여 | 예약자는 3원 그대로지만 비교 금액이 2원 → 1원이 되어 재확인 대상 | requiresNewConsentAfterJoin |
| 25-14 | 0몫이 없는 6명, 120,007원 → 120,008원 / 전후 금액은 같고 0몫만 3명 → 4명 | 예약자만 재확인 / 이유가 달라진 사람만 재확인 | includesMemberWhoseUnitsChanged, includesMemberWhenOnlyReasonChanged |
| 25-15 | 예약자와 일반 참여자가 각각 0명 / 1몫 3명 / 0몫 2명 / 1몫 1명과 0몫 2명 등록 | (`myCompanionCount`, `myShareUnits`, 계산한 0몫) = (0, 1, 0) / (3, 4, 0) / (2, 1, 2) / (3, 2, 2). 일반 참여자에게 명단 없음 | showsMyCompanionCount |
| 25-16 | 한 회원의 두 기기가 같은 버전에서 서로 다른 구성을 보냄 → 늦은 쪽이 재조회 | 200·409 → 먼저 저장한 구성을 복원하고 수정 가능 | restoresCompositionAfterConflict |
| 25-17 | 최종 확인 화면을 조회하는 도중 동반인 변경 | 진행 중인 응답은 버전·인원·몫·금액이 모두 이전 값, 다음 응답은 모두 새 값 | keepsOneSnapshotWhileCompanionsChange |
| 25-18 | 지운 뒤 하나도 넣지 못함 / 일부만 넣고 실패 / 버전 저장 실패 → 장애 해제 | 500과 동반인·재확인 기준·버전·기록 모두 이전 그대로 → 200 | restoresEverythingWhenSavingFails |
| 25-19 | 다른 회원 또는 같은 회원이 동시에 등록 / 등록과 수량 변경·삭제가 동시 | 200·409, 버전 +1, 먼저 저장한 내용만 남음 | savesOnlyOneMember, savesOnceForSameMember, savesOnlyOneOfCompanionAndCart |
| 25-20 | 7명인 모임의 마지막 한 자리에 등록 먼저 / 초대 참여 먼저 | 참여 422 / 등록 409. 어느 쪽이든 8명 | fillsLastSeatOnlyOnce |
| 25-21 | 금액 확인 저장 뒤 등록 / 등록 뒤 옛 화면의 확인 / 잠금을 기다리는 사이 나감 | 둘 다 성공하고 미확인 / 409 / 404 | ordersConfirmationAndCompanion, rechecksParticipationAfterWaiting |
| 25-22 | 참여자의 회차가 모임과 다름, 다른 매장 메뉴, 음수 단가 | 일부만 계산하지 않고 500. 저장 0건 | stopsOnBrokenData |
| 25-23 | 서버 두 대에서 동시에 등록(5회) / 마지막 한 자리에 등록과 초대 참여(5회) | 매번 200·409 / 200·422 또는 409·201이고 항상 8명 | sharesCompanionLockThroughDatabase |

### 25장 실행 근거

2027-01-01 · 이슈 #40 · 테스트 커밋 `1a0e15b` · MySQL 8.4.13 Testcontainers에서 전체 490개 통과, 실패·건너뜀 0개.

- `CompanionRequestTest` 21개, `CompanionServiceTest` 4개, `DraftAmountsTest`에 더한 5개, `InviteJoinServiceTest`에 더한 1개는 단위 테스트다. `CompanionApiTest` 15개, `CompanionConcurrencyTest` 7개, `ReconfirmAfterRoundTripTest` 3개, `CompanionRollbackTest` 1개와 `FinalCheckConsistencyTest`·`TwoServersTest`에 더한 1개씩은 실제 내장 서버와 MySQL이다.
- 모임 생성, 참여, 동반인 등록, 수량 지정, 삭제, 금액 확인은 실제 API로 보냈다. 나가기, 메뉴 확정, 종료, 판매 중지, 매장의 최대 인원 변경, 잘못된 데이터는 SQL로 준비했다.
- 서버 두 대는 한 테스트 프로세스 안에서 포트, 연결 풀, 세션 저장소가 서로 다른 애플리케이션 두 개를 띄워 같은 DB에 연결한 것이다.
- 버전을 올리지 않고 DB에서 메뉴 단가만 바꿨다가 되돌린 경우는 저장된 값만으로 알 수 없다. 첫 배포에는 가격 변경 API가 없고, 그 기능을 만들 때 버전과 재확인 기준을 함께 올려야 한다.
- 매장 수락 요청과 겹치는 경우는 [26장](#26-매장-수락-요청-pol-001-pol-002-pol-003-pol-005-pol-006-pol-016-pol-017)에 있다.

## 26. 매장 수락 요청 (POL-001, POL-002, POL-003, POL-005, POL-006, POL-016, POL-017)

19시 회차, 영업 11~23시, 1건당 2~8명, 20석 중 14석 확보, 고기 1인분 20,000원, 서울 시각 기준이다.

| 번호 | 재현 조건 | 기대 결과 | 확인한 테스트 |
|---|---|---|---|
| 26-1 | CSRF 토큰 없음·틀림·파라미터로만 전달 / 비로그인·탈퇴 회원 / 모임 번호·버전 형식 오류, 총액을 함께 보냄 / `text/plain` | 403 / 401 / 400과 필드 이름 / 415. 저장 0건 | checksCsrfLoginAndInput, CreateStoreRequestTest |
| 26-2 | 이미 접수한 모임을 무관한 회원, 나간 회원, 내보낸 회원, 나간 예약자가 요청 / 일반 참여자가 요청 | 없는 모임과 같은 404 / 403 `NOT_GATHERING_HOST`. 기존 결과를 보여 주지 않음 | hidesResultFromOthers |
| 26-3 | 6명이 확인한 100,000원을 16:00:00.123456789에 접수 | 201. 주문서 1장, 응답 대기 요청 1건, 업무함 1건, 알림 6건. 요청 16:00:00.123456, 기한 17:00:00.123456 | issuesOrderSheetOnce |
| 26-4 | 20,000원 4개와 10,000원 2개 | 80,000 + 20,000 = 주문서 100,000 = 예약자 16,670 + 16,666 x 5. 각 금액은 본인의 확인 기록과 일치 | linksAmountsToOwnConfirmation |
| 26-5 | 26-3 직후 모임, 링크, 장바구니, 좌석 | 편집 잠김, 링크 닫힘, 주문서 번호 1 → 2. 분담안(주문 내용) 버전 7과 확보 14석 그대로 | locksEditingOnly |
| 26-6 | 접수 뒤 메뉴 이름·가격·판매 상태를 바꾸고 23:30에 같은 버전 재전송 | 200과 처음 결과. 추가 저장 0건, 주문서의 이름과 단가 그대로 | replaysSameRequest |
| 26-7 | 거절·철회·응답 만료로 버전 3 → 4 | 버전 3은 200과 옛 결과, 버전 4는 확인을 다시 받지 않고 201과 두 번째 주문서. 닫힌 링크는 그대로 | keepsOldResultAfterReopen |
| 26-8 | 수락 뒤 결제 만료로 종료된 모임에 옛 버전 / 새 버전 / 모임 상세 | 200 `ACCEPTED` / 409 / 404 | replaysOnlyForClosedGathering |
| 26-9 | 편집 중인데 응답 대기 요청이나 결제 대기 예약이 남음 / 유효한 주문서만 남음 | 409 `ACTIVE_REQUEST_EXISTS`(버전 오류보다 먼저) / 500 | stopsWhenActiveRequestRemains |
| 26-10 | 버전 ±1 / 빈 장바구니 | 409 / 422 `EMPTY_CART`. 알림 0건 | rejectsOldScreen |
| 26-11 | 참여자 2명이 같은 회차의 다른 진행 모임에 있음 | 409와 이 모임의 회원 번호 2개. 다른 모임 번호는 없음 | rejectsMemberInOtherGathering |
| 26-12 | 12시 회차를 전날 22:00:00 / 22:00:00.000000001 / 22:00:01 / 당일 09:30. 18시 회차를 16:00:00 / 16:00:01, 11:00:00 / 10:59:59, 30일 전 / 31일 전 | 정각과 30일은 통과, 나머지는 422와 마지막 요청 가능 시각. 회차 목록의 값과 같음 | followsRequestWindow, checksHoursAndDateBeforePartySize |
| 26-13 | 방문 1명 / 동반인 포함 2명, 8명 / 8명이 모인 뒤 매장이 최대 인원을 7명으로 줄임. 좌석은 20석 모두 확보된 상태 | 422 / 201 / 422. 좌석 20석 그대로 | checksHoursAndDateBeforePartySize, countsCompanionsInPartySize |
| 26-14 | 담은 메뉴가 판매 중지·선주문 제외·주류로 바뀜 / 총액 5원을 6명이 분담 / 0원 메뉴만 담음 | 422 `MENU_NOT_PREORDERABLE`와 그 메뉴의 번호·이름 / 422와 0원인 5명, 최소 금액 null / 422와 6명. 미확인자가 있어도 알림 0건 | rejectsMenuNoLongerOrderable, rejectsZeroAmount |
| 26-15 | 6명 중 2명 미확인으로 두 번 요청 → 1명 확인 뒤 요청 → 마저 확인 뒤 요청 → 재전송 | 409, 409 → 409 → 201 → 200. 확인 요청 알림은 2건뿐이고 읽은 표시와 시각 그대로. 전체 알림 8건, 사건 2건 | remindsOnlyMissingMembers |
| 26-16 | 120,000원, 계정 5명, 방문 8명, 동반인 2명 분담 제외 | 5명 중 더 내는 4명의 동의만 연결. 알림 5건. 동의 내용이 다르면 그 사람만 미확인 | linksConsentForExcludedCompanions |
| 26-17 | 서로의 모임에 참여한 두 예약자가 동시에 요청 | 교착 없이 둘 다 201 | doesNotDeadlockWhenHostsJoinEachOther |
| 26-18 | 같은 요청을 두 브라우저에서 동시에 / 2명 미확인으로 동시에 | 201과 200, 같은 요청 1건 / 둘 다 409, 알림 2건 | issuesOnceForSimultaneousRequests, remindsOnceForSimultaneousRequests |
| 26-19 | 수량 변경·삭제, 동반인 등록, 초대 참여, 마지막 확인이 요청보다 먼저 / 나중 | 먼저면 옛 버전 409(확인은 201), 나중이면 편집 409·참여 404. 주문서가 장바구니, 방문 인원과 일치 | rejectsRequestAfterEdit, rejectsEditAfterRequest, ordersRequestAndJoin, ordersRequestAndLastConfirmation |
| 26-20 | 모임 잠금을 기다리는 동안 탈퇴 / 이탈 / 예약자 변경 / 마감 경과. 메뉴를 잠근 뒤 마감 경과 | 401 / 404 / 403 / 422 / 422 | checksRequesterAgainAfterLock, checksDeadlineAfterWaiting |
| 26-21 | 접수 중 다른 연결에서 단가와 매장 인원 기준 변경 | 접수가 끝날 때까지 대기. 주문서는 접수 당시 단가 | holdsPriceAndStoreUntilCommit |
| 26-22 | 여섯 번째 알림 / 미확인 안내의 두 번째 알림 / 업무함 / 링크 닫기 실패, 저장한 결제자 금액이 1원 다름 | 500이고 이번에 쓴 행 0건. 앞서 커밋한 안내는 유지. 복구 뒤 한 번만 저장 | StoreRequestRollbackTest |
| 26-23 | 서버 두 대에 같은 요청을 동시에(5회 반복) → 한 대 재시작 | 매번 201·200과 같은 요청 1건 → 다시 로그인해 보내면 200과 같은 요청 | issuesOneStoreRequestAcrossServers |
| 26-24 | 접수 기록에 요청이 없음 / 다른 모임의 요청을 가리킴 / 주문서 번호가 최댓값 / 참여자의 활성 회차가 비어 있음 | 모두 500, 새 주문서 0건. 다른 모임의 주문 내용은 보이지 않음 | stopsOnBrokenData |
| 26-25 | 예약자 혼자 1몫 동반인 7명을 등록하고 16,000원 메뉴 8개 / 6개를 확인한 뒤 요청 | 방문 8명, 결제자 1명 8몫, 128,000원 / 96,000원. 주문서 1장에 품목 1줄, 손님 알림 1건, 업무함 1건. 확보 14석 그대로 | issuesOneShareForFamily |
| 26-26 | 메뉴 3개 중 2개가 품절. 번호가 큰 메뉴를 먼저 담음. 담지 않은 품절 메뉴도 있음 / 같은 상태에서 일반 참여자, 무관한 회원이 요청 / 품절 메뉴를 3-1로 다시 담음 | 422와 담은 품절 메뉴 2개를 번호순으로 안내, 저장·알림·좌석 변화 0건 / 403, 404이고 메뉴 정보 없음 / 기존 문구의 422, `details` 없음 | listsEveryUnavailableMenu, rejectsMenuNoLongerOrderable |

### 26장 실행 근거

2027-01-03 · 이슈 #39 · 테스트 커밋 `30cad1f` · MySQL 8.4.13 Testcontainers에서 전체 569개 통과, 실패·건너뜀 0개.

- `CreateStoreRequestTest` 14개와 `StoreRequestPolicyTest` 10개는 단위 테스트다. `StoreRequestRepositoryTest` 6개와 `OrderSheetRepositoryTest` 6개는 저장소를 직접 불러 MySQL에서 확인했다. `StoreRequestApiTest` 23개, `StoreRequestConcurrencyTest` 10개, `StoreRequestRollbackTest` 5개, `TwoServersTest`에 더한 1개는 실제 내장 서버와 MySQL이다.
- 26-23만 서버 두 대의 결과다. 한 테스트 프로세스 안에서 포트, 연결 풀, 세션이 다른 애플리케이션 두 개를 띄워 같은 DB에 연결했다. 서로 다른 컴퓨터나 로드 밸런서를 거친 결과는 아니다.
- 모임 생성, 참여, 동반인 등록, 수량 지정, 삭제, 금액 확인, 매장 요청은 실제 API로 보냈다. 매장의 수락·거절, 철회, 응답 만료, 결제 만료는 아직 API가 없어 결과만 SQL로 만들었다. 이탈, 탈퇴, 예약자 변경, 같은 회차 중복, 매장의 최대 인원 변경, 메뉴 상태 변경도 SQL로 준비했다.
- 60분 동안 응답이 없을 때 요청을 만료시키는 작업은 구현하지 않았다. 직원 응답(4-4·4-5) 전에 따로 만든다.
