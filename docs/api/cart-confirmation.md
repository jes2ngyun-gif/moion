# 3. 장바구니와 금액 확인

[API 명세](../api.md)의 공통 계약(응답 형식·인증·공통 오류·값 형식)을 함께 적용한다. 정책 ID는 [비즈니스 정책](../policy.md), 테이블은 [ERD](../erd.md)를 따른다.

<a id="api-3-1"></a>

## API · 장바구니 수량 지정

`PUT /api/gatherings/{gatheringId}/cart-items/{menuId}`

### 인증

현재 참여자 · CSRF

### Request

Path gatheringId, menuId. quantity, draftRevision 필수. 두 값 모두 1~2,147,483,647의 JSON 정수다. 문자열 숫자, 소수, 0과 회원 번호·단가 같은 추가 필드는 받지 않는다. 수정하는 회원은 세션에서, 단가는 DB에서 정한다.

```json
{
  "quantity": 6,
  "draftRevision": 6
}
```

### Response

**200 OK**. 새로 담아도, 수량을 바꿔도 200이다. quantity는 최종 수량, unitPrice는 현재 단가, totalAmount는 전체 공동 장바구니 합계다. 응답에 `Cache-Control: no-store`를 적용한다. 아래는 `data` 예시다.

```json
{
  "gatheringId": 10,
  "menuId": 8,
  "quantity": 6,
  "unitPrice": 20000,
  "totalAmount": 120000,
  "draftRevision": 7
}
```

### 예외처리

| HTTP Status | Error Code | 발생 조건 |
|---|---|---|
| 403 | `CSRF_INVALID` | CSRF 토큰이 없거나 틀림. 로그인 여부보다 먼저 본다 |
| 401 | `AUTH_REQUIRED` | 세션 없음·만료, 로그인 뒤 탈퇴 등으로 활성 회원이 아님 |
| 400 | `INVALID_INPUT` | 경로 번호·본문 형식 오류. 합계가 표현할 수 있는 금액을 넘는 수량도 `quantity` 오류로 답한다 |
| 404 | `GATHERING_NOT_FOUND` | 없는 모임, 종료된 모임, 다른 매장의 모임, 현재 참여자가 아닌 계정. 모두 같은 응답 |
| 409 | `GATHERING_NOT_EDITABLE` | 편집 종료 |
| 409 | `DRAFT_REVISION_MISMATCH` | 분담안(주문 내용) 변경 |
| 404 | `MENU_NOT_FOUND` | 매장에 없는 메뉴 |
| 422 | `MENU_NOT_PREORDERABLE` | 주류·판매 중지·선주문 제외 메뉴 |
| 500 | `INTERNAL_ERROR` | 참여자의 회차가 모임과 다르거나 다른 매장의 메뉴가 담긴 잘못된 데이터, DB 처리 실패. 원인은 서버 로그에만 남긴다 |

표의 위에서부터 적용한다. 다만 탈퇴 여부는 입력 형식을 통과한 뒤, 금액 범위 초과는 메뉴를 확인한 뒤에 판정한다.

### 비즈니스 규칙

- 로그인한 참여자의 모임과 메뉴의 매장을 대조하고 서버 가격으로 다시 계산한다. 같은 수량을 반복해도 누적 합산하지 않는다. 금액이 달라진 사람은 다시 확인한다.

- `draftRevision`은 모임 상세 또는 최종 확인 화면에서 읽은 정수다. 옛 버전은 409와 함께 재조회를 안내한다. 현재 버전에서 실제 변경이 없으면 기존 버전을 반환하고 재확인 기준도 유지한다.
- 모임 행을 먼저 잠그고 본인 회원 행을 잠근 뒤 참여 관계·편집 상태·버전을 다시 확인한다. 같은 버전으로 들어온 실제 변경 두 건은 메뉴가 달라도 하나만 저장한다.
- 실제로 바뀌면 분담안(주문 내용) 버전은 1 오른다. 변경 전후로 본인 금액이 달라진 사람만 재확인 기준을 새 버전으로 올린다. 금액이 줄어든 사람도 포함한다. 예: 3명이 60,000원에서 60,001원이 되면 예약자만 20,001원으로 바뀌어 다시 확인한다. 기존 금액 확인과 동의 기록은 지우지 않는다.
- 같은 수량이면 수정한 사람과 시각도 바꾸지 않는다. 담아 둔 뒤 판매가 중지된 메뉴는 같은 수량을 보내도 422다.
- 저장하는 동안 담긴 메뉴의 단가를 공유 잠금으로 고정한다. 다른 모임이 같은 메뉴를 담는 일은 막지 않는다. 메뉴 가격을 바꾸는 작업은 그 메뉴가 담긴 편집 중인 모임의 버전과 재확인 기준을 같은 트랜잭션에서 올려야 한다. 첫 배포에는 가격 변경 API가 없다.
- 수량, 수정한 사람과 시각, 재확인 기준, 버전은 한 트랜잭션에 저장하며 하나라도 실패하면 모두 되돌린다. 초대 링크 유효 여부, 참여 마감, 남은 좌석으로 편집을 막지 않고, 주문서 버전·초대 링크·확보 좌석·알림은 바꾸지 않는다.

<a id="api-3-2"></a>

## API · 장바구니 메뉴 삭제

`DELETE /api/gatherings/{gatheringId}/cart-items/{menuId}`

### 인증

현재 참여자 · CSRF

### Request

Path gatheringId, menuId. Query draftRevision 필수. 본문 없음.

예: `DELETE /api/gatherings/10/cart-items/8?draftRevision=7`

draftRevision은 주소의 쿼리에 정확히 한 번, 1~2,147,483,647의 정수를 숫자로만 적는다. `+7`처럼 부호를 붙이거나 `07`처럼 앞에 0을 붙이면 거부한다. 없거나 비었거나 두 번 이상이면 값이 같아도 거부한다. 본문을 보내도 읽지 않으므로 폼이나 JSON 본문의 버전은 쿼리를 대신하거나 덮어쓰지 못한다.

### Response

**200 OK**. removedMenuId는 요청한 메뉴 번호, totalAmount는 남은 공동 장바구니의 합계다. 마지막 품목을 지우면 0원이고 빈 장바구니를 계속 편집할 수 있다. 응답에 `Cache-Control: no-store`를 적용한다. 아래는 `data` 예시다.

```json
{
  "gatheringId": 10,
  "removedMenuId": 8,
  "totalAmount": 0,
  "draftRevision": 8
}
```

### 예외처리

| HTTP Status | Error Code | 발생 조건 |
|---|---|---|
| 403 | `CSRF_INVALID` | CSRF 토큰이 없거나 틀림. 로그인 여부보다 먼저 본다 |
| 401 | `AUTH_REQUIRED` | 세션 없음·만료, 로그인 뒤 탈퇴 등으로 활성 회원이 아님 |
| 400 | `INVALID_INPUT` | 경로 번호 또는 쿼리의 draftRevision 누락·중복·형식 오류 |
| 404 | `GATHERING_NOT_FOUND` | 없는 모임, 종료된 모임, 다른 매장의 모임, 현재 참여자가 아닌 계정. 모두 같은 응답 |
| 409 | `GATHERING_NOT_EDITABLE` | 편집 종료 |
| 409 | `DRAFT_REVISION_MISMATCH` | 낡은 편집 |
| 500 | `INTERNAL_ERROR` | 참여자의 회차가 모임과 다르거나 다른 매장의 메뉴가 담긴 잘못된 데이터, DB 처리 실패. 원인은 서버 로그에만 남긴다 |

표의 위에서부터 적용한다. 다만 탈퇴 여부는 입력 형식을 통과한 뒤에 판정한다.

### 비즈니스 규칙

- 항목 삭제와 재계산을 함께 저장한다. 낡은 화면의 재시도는 재조회로 안내하고 삭제·금액 변경을 중복 적용하지 않는다. 빈 주문서는 확정할 수 없다.
- 품목 1개 이상이고 참여자별 확정액 합과 주문서 총액이 맞을 때만 매장 수락을 요청한다.

- `draftRevision`은 모임 상세 또는 최종 확인 화면에서 읽은 정수다. 옛 버전은 409와 함께 재조회를 안내한다. 현재 버전에서 실제 변경이 없으면 기존 버전을 반환하고 재확인 기준도 유지한다.
- 누가 담았든 현재 참여자가 그 줄 전체를 뺄 수 있다. 담은 뒤 판매가 중지되거나 선주문에서 빠진 메뉴도 뺄 수 있다.
- 담겨 있지 않은 메뉴 번호는 최신 버전이면 200이고 아무것도 바꾸지 않는다. 그 번호의 메뉴가 실제로 있는지, 다른 매장 것인지는 알려 주지 않는다.
- 모임 → 회원 잠금, 버전 검사, 재확인 기준은 수량 지정과 같다. 예: 3명이 60,001원에서 1원 메뉴를 빼면 예약자만 20,001원에서 20,000원으로 바뀌어 다시 확인한다. 기존 금액 확인과 동의 기록은 지우지 않는다.
- 같은 버전으로 들어온 삭제 두 건, 또는 수량 지정과 삭제는 하나만 저장한다. 삭제가 먼저 저장되면 옛 화면의 수량 지정이 메뉴를 되살리지 못한다.
- 삭제, 재확인 기준, 버전은 한 트랜잭션에 저장하며 하나라도 실패하면 지운 줄까지 모두 되돌린다. 주문서 버전, 초대 링크, 확보 좌석, 알림은 바꾸지 않는다.

<a id="api-3-3"></a>

## API · 내 동반인 구성

`PUT /api/gatherings/{gatheringId}/participants/me/companions`

### 인증

현재 참여자 본인 · CSRF

### Request

Path gatheringId. draftRevision과 companions 배열 필수. 각 shareUnits는 0 또는 1. 빈 배열은 동반인 0명.

```json
{
  "draftRevision": 7,
  "companions": [
    {
      "shareUnits": 0
    }
  ]
}
```

### Response

**200 OK**. 예시에서는 계정 6명에 0몫 동반인 1명을 추가한다. 본인의 1몫은 유지된다.

```json
{
  "gatheringId": 10,
  "memberId": 42,
  "companionCount": 1,
  "myShareUnits": 1,
  "visitorCount": 7,
  "draftRevision": 8
}
```

### 예외처리

| HTTP Status | Error Code | 발생 조건 |
|---|---|---|
| 422 | `INVALID_SHARE_UNITS` | 동반인 몫이 0·1 밖 |
| 422 | `PARTY_SIZE_OUT_OF_RANGE` | 최대 방문 인원 초과 |
| 409 | `DRAFT_REVISION_MISMATCH` | 옛 분담안(주문 내용) |
| 409 | `GATHERING_NOT_EDITABLE` | 편집 종료 |

### 비즈니스 규칙

- 로그인 회원이 데려올 동반인 구성을 통째로 지정한다. 0몫도 방문 인원 1명이며 이름·나이로 분담 제외를 자동 판정하지 않는다.
- 분담 제외로 부담이 늘어나는 사람에게 변경 전후 금액·이유를 보여 주고 별도 동의를 받는다.

- `draftRevision`은 모임 상세 또는 최종 확인 화면에서 읽은 정수다. 옛 버전은 409와 함께 재조회를 안내한다. 현재 버전에서 실제 변경이 없으면 기존 버전을 반환하고 재확인 기준도 유지한다.

<a id="api-3-4"></a>

## API · 최종 확인 화면 조회

`GET /api/gatherings/{gatheringId}/final-check`

### 인증

현재 참여자. 예약자는 최종 참여자 명단과 동반인 수도 조회한다.

### Request

Path gatheringId. 본문 없음. 조회이므로 CSRF 헤더가 필요 없다.

### Response

**200 OK**. 아래는 일반 참여자가 받는 `data` 예시다. 예약자 응답에는 participants와 ineligibleMemberIds를 추가한다. 일반 참여자의 응답에는 이 두 키가 없다. 동의가 필요하면 exclusionConsent={beforeAmount,afterAmount,reason}이고, 필요 없으면 null이다. 응답에 `Cache-Control: no-store`를 적용한다.

```json
{
  "gatheringId": 10,
  "draftRevision": 7,
  "timeSlotId": 5,
  "startsAt": "2026-11-28T19:00:00+09:00",
  "visitorCount": 6,
  "shareCount": 6,
  "totalAmount": 120000,
  "myShareUnits": 1,
  "myAmount": 20000,
  "confirmed": false,
  "exclusionConsent": null,
  "refundTerms": {
    "freeUntilMinutesBefore": 60,
    "latePenaltyPercent": 15,
    "noShowPercent": 20,
    "noShowPenalty": 4000,
    "noShowRefund": 16000
  },
  "notice": "예약 확정 후 한 사람만 불참해도 그 사람의 결제만 따로 취소할 수 없어요. 예약 전체 취소는 예약자만 신청할 수 있어요.",
  "myAmountEligible": true,
  "minimumChargeAmount": null
}
```

### 예외처리

| HTTP Status | Error Code | 발생 조건 |
|---|---|---|
| 400 | `INVALID_INPUT` | 모임 번호가 1 이상의 정수가 아님 |
| 401 | `AUTH_REQUIRED` | 로그인하지 않았거나 활성 회원이 아님 |
| 404 | `GATHERING_NOT_FOUND` | 없는 모임, 종료된 모임, 현재 참여 중이 아닌 모임. 같은 코드와 문구로 답한다 |
| 409 | `GATHERING_NOT_EDITABLE` | 메뉴를 확정한 모임. 확정 이후에는 당시 주문서·예약 결과를 조회한다 |

### 비즈니스 규칙

- 조회로 확인·동의를 기록하지 않는다. 개별 취소 제한은 단순 불참에 적용한다. 중복 결제나 매장 오처리에 대한 문의는 접수할 수 있다. 본인 금액, 방문 일시·인원, 분담 몫, 확정 후 환불·노쇼 기준을 화면 하나에서 보여 준다.
- 12만원을 6명이 각 2만원씩 부담하면 시연용 노쇼 20%는 4천원, 환불 예정액은 1만6천원이다. 위약금 수치는 모이온 가상 매장 기준이다.

### 부담이 늘어나는 결제자의 예

120,000원을 8몫으로 나누면 1몫 15,000원이다. 동반인 2명의 몫을 제외해 6몫이 되면 1몫은 20,000원이다. 이 변경으로 부담이 늘어난 결제자의 화면에는 `exclusionConsent: {"beforeAmount":15000,"afterAmount":20000,"reason":"동반인 2명 분담 제외"}`를 표시한다. 금액 확인 시 그 사람이 동의했는지 따로 기록한다.

- 예약자용 `participants`에는 `memberId`, `name`, `companionCount`, `confirmed`, `joinedAt`을 제공한다. `joinedAt`은 현재 참여 이력을 식별하는 시각이다. 개인 화면에는 본인의 청구액 판정 `myAmountEligible`를, 예약자 화면에는 금액 조정이 필요한 현재 참여자 ID 목록 `ineligibleMemberIds`도 표시한다. `minimumChargeAmount`는 해당 채널에서 확인된 양수 하한(원)이며 미확인 시 `null`이다. 이때도 최종 청구액 0원은 거부한다.
- `confirmed`는 저장된 마지막 확인이 지금도 유효한지다. 본인의 재확인 기준부터 현재 버전까지의 확인 중 마지막 기록을 고르고, 회차·금액·분담 몫이 지금과 같아야 한다. 분담 제외 동의가 필요하면 같은 버전에서 한 동의의 전후 금액과 이유까지 같아야 한다. 버전만 올라간 확인은 유지하고, 금액이 바뀌었다 돌아오거나 다시 참여하면 그 전의 확인을 쓰지 않는다.
- `exclusionConsent`는 현재 총액을 모든 방문자가 1몫씩 나눈 금액과 실제 몫으로 나눈 금액을 비교해, 실제 금액이 더 큰 본인에게만 준다. 메뉴를 더 담아 오른 금액은 분담 제외가 아니다. 확인을 마친 뒤에도 같은 내용을 보여 주며, 완료 여부는 `confirmed`로 구분한다.
- 확인 여부와 결제 가능 여부는 별개다. `confirmed`가 true여도 `myAmountEligible`은 false일 수 있고, 매장 수락 요청에서 두 조건을 각각 검사한다.
- 빈 장바구니도 조회할 수 있다. 금액·위약금·환불액은 0원이고 `myAmountEligible`은 false다.
- 버전, 금액, 확인 여부는 한 조회 시점의 값이다. 조회 도중 다른 참여자가 장바구니를 바꾸면 이번 응답은 모두 바뀌기 전 값이고, 다음 조회부터 모두 바뀐 값이다.

<a id="api-3-5"></a>

## API · 금액 확인·분담 제외 동의

`POST /api/gatherings/{gatheringId}/confirmations`

### 인증

현재 참여자 본인 · CSRF

### Request

Path gatheringId. draftRevision·timeSlotId·amount(화면에 표시된 원화)·confirmAmount 필수. 부담 증가 시 agreeToShareExclusion=true도 필수. 동의가 필요 없으면 agreeToShareExclusion을 생략할 수 있다. 0원도 보낼 수 있다. 문자열 숫자, 소수, 명시적 null, 명세에 없는 필드는 거부한다.

```json
{
  "draftRevision": 7,
  "timeSlotId": 5,
  "amount": 20000,
  "confirmAmount": true,
  "agreeToShareExclusion": false
}
```

### Response

**201 Created · 최초 / 200 OK · 이미 같은 확인**. 제외 동의가 필요 없는 사람의 shareExclusionConsentId는 null. draftRevision은 현재 버전이다. 응답에 `Cache-Control: no-store`를 적용한다.

```json
{
  "amountConfirmationId": 51,
  "shareExclusionConsentId": null,
  "draftRevision": 7,
  "confirmed": true
}
```

### 예외처리

| HTTP Status | Error Code | 발생 조건 |
|---|---|---|
| 400 | `INVALID_INPUT` | 모임 번호나 본문의 형식 오류. errors에 필드 이름을 준다 |
| 401 | `AUTH_REQUIRED` | 로그인하지 않았거나 활성 회원이 아님 |
| 403 | `CSRF_INVALID` | CSRF 토큰 누락 또는 불일치 |
| 404 | `GATHERING_NOT_FOUND` | 없는 모임, 종료된 모임, 현재 참여 중이 아닌 모임. 같은 코드와 문구로 답한다 |
| 409 | `GATHERING_NOT_EDITABLE` | 메뉴를 확정한 모임. 버전 불일치보다 먼저 판정한다 |
| 409 | `DRAFT_REVISION_MISMATCH` | 버전·회차·금액 중 하나라도 서버가 지금 계산한 값과 다름. 금액은 1원 차이도 거부한다 |
| 422 | `CONFIRMATION_REQUIRED` | 본인 확인 미선택(confirmAmount=false) |
| 422 | `CONSENT_REQUIRED` | 필요한 동의를 보내지 않았거나 false로 보냄 |

### 비즈니스 규칙

- 모임 잠금 안에서 서버가 금액·회차·분담 제외 필요 여부를 다시 계산한다. 확인 금액·회차·환불 기준 사본과 별도의 동의 기록을 연결해 저장한다.
- 이미 유효한 확인을 같은 내용으로 보내도 행이 늘지 않는다. 편집 복귀로 버전만 바뀌었고 재확인 대상이 아닌 사람의 유효한 확인은 다시 사용한다. 메뉴 확정과 요청 생성은 매장 수락 요청에서 한다.

- 확인 대상은 현재 서버가 계산한 금액과 회차다. 분담 제외로 부담이 늘어나는 사람은 이번 변경 전후 금액과 이유에 동의해야 한다. 이 내용이 바뀐 뒤에는 과거 동의를 재사용하지 않는다. 0몫 동반인도 방문 인원 1명으로 계산한다.
- 확인과 동의는 한 트랜잭션에 같은 버전·같은 시각으로 저장하며, 하나라도 실패하면 둘 다 남지 않는다. 동의가 필요 없는 사람이 agreeToShareExclusion=true를 보내도 동의 기록을 만들지 않는다.
- 다시 보낸 요청은 기존 기록의 ID와 현재 버전을 돌려주고 확인 시각을 바꾸지 않는다. 이미 확인했더라도 옛 버전으로 보내면 409다.
- 확인은 모임 버전, 다른 참여자의 확인, 좌석, 주문서, 알림을 바꾸지 않는다.
- 0원도 화면의 금액과 같으면 확인할 수 있다. 결제할 수 있는 금액인지는 매장 수락 요청에서 따로 검사한다.
- 같은 버전에 다른 금액의 확인이 이미 있으면 덮어쓰지 않고 409로 멈추고 서버 로그에 남긴다. 버전을 올리지 않고 메뉴 단가만 바꾼 데이터에서 생기며, 다시 조회해도 풀리지 않는다. 금액은 같은데 필요한 동의 기록이 없거나 다르면 500이다.
