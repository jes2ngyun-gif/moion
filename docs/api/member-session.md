# 1. 회원과 세션

[API 명세](../api.md)의 공통 계약(응답 형식·인증·공통 오류·값 형식)을 함께 적용한다. 정책 ID는 [비즈니스 정책](../policy.md), 테이블은 [ERD](../erd.md)를 따른다.

<a id="api-1-0"></a>

## API · CSRF 토큰 받기

`GET /api/auth/csrf`

### 인증

비로그인 및 로그인 브라우저

### Request

입력 없음. 같은 사이트의 세션 쿠키를 유지한다.

### Response

**200 OK**. headerName과 token은 문자열. 브라우저가 다음 상태 변경 요청의 헤더에 넣는다.

```json
{
  "headerName": "X-XSRF-TOKEN",
  "token": "example-csrf-token"
}
```

### 예외처리

이 API에는 별도 업무 오류를 추가하지 않는다. 적용되는 인증·입력 실패는 공통 계약을 따른다.

### 비즈니스 규칙

- 첫 POST 전에 호출한다. 서버에서 CSRF 토큰을 발행해도 회원 로그인으로 처리하지 않는다.
- 로그인 성공과 로그아웃 성공 후 재조회한다. 응답은 개인별이며 Cache-Control: no-store를 사용한다.

<a id="api-1-1"></a>

## API · 본인인증 시작

`POST /api/identity-verifications`

### 인증

비로그인 브라우저 · CSRF

### Request

본문 없음. 채널·어댑터는 서버 환경 설정에서 결정한다.

### Response

**201 Created**. 본인인증창용 공개 식별 정보다. MOCK 경로에서는 storeId와 channelKey가 모두 null이다.

```json
{
  "identityVerificationId": "ivExample01",
  "authRoute": "TEST_CHANNEL",
  "storeId": "store-example",
  "channelKey": "channel-key-example"
}
```

### 예외처리

| HTTP Status | Error Code | 발생 조건 |
|---|---|---|
| 503 | `IDENTITY_PROVIDER_UNAVAILABLE` | 설정된 인증 경로를 시작할 수 없음 |

현재 구현은 인증 요청 ID를 서버에서 발급하고 세션에 저장한다. 외부 인증 결과는 회원가입을 제출할 때 조회한다.

### 비즈니스 규칙

- 서버가 추측하기 어려운 식별자를 발급하고 가입 전 세션에 묶는다. 새 시도를 시작하면 이 세션의 이전 미사용 시도는 만료시킨다. 인증 요청의 기본 유효시간은 발급 후 10분이며, 서버 시각이 만료 시각에 도달하면 사용할 수 없다.
- 클라이언트가 인증 성공·DI·인증 경로를 지정할 수 없다. MOCK은 테스트·시연 설정에서 명시적으로 선택한다.

- KCP 경로의 `identityVerificationId`는 서버에서 영문·숫자 1~40자로 생성한다. `TEST_CHANNEL`에는 `storeId`, `channelKey`가 필수다. `MOCK`에서는 두 필드에 `null`을 반환하고 서버의 시연용 인증 결과를 사용한다.

<a id="api-1-2"></a>

## API · 회원 가입

`POST /api/members`

### 인증

본인인증을 시작한 동일한 비로그인 세션 · CSRF

### Request

email, password, identityVerificationId는 필수 JSON 문자열이다. 이메일은 최대 254자다. 실명·생년월일·동일인 식별값(DI)은 서버가 조회한 인증 결과에서 얻는다.

서버는 비밀번호를 NFC로 정규화한 뒤 길이를 검사한다. 정규화한 비밀번호는 유니코드 코드 포인트 기준 15자 이상이고 UTF-8 기준 72바이트 이하여야 한다. 범위를 벗어나면 `400 INVALID_INPUT`을 반환한다.

- 최소 15자 근거 — 모이온은 가입 시 본인인증을 거치지만, 이후 로그인에서는 비밀번호를 단일 인증 요소로 사용한다. 이에 따라 [NIST SP 800-63B-4](https://pages.nist.gov/800-63-4/sp800-63b.html) §3.1.1.2의 최소 15자 기준을 적용한다.
- 최대 72바이트 근거 — 모이온이 비밀번호 저장에 사용하는 BCrypt의 입력 한도는 72바이트다. 서버는 NFC 정규화 후 UTF-8 기준으로 72바이트를 초과하는 비밀번호를 해시 전에 거부한다.

```json
{
  "email": "member@example.com",
  "password": "example-password-only",
  "identityVerificationId": "ivExample01"
}
```

### Response

**201 Created**. 계정 생성 결과. 로그인은 별도 요청이다.

```json
{
  "memberId": 42,
  "identityVerified": true
}
```

### 예외처리

| HTTP Status | Error Code | 발생 조건 |
|---|---|---|
| 409 | `MEMBER_ALREADY_EXISTS` | 이메일 또는 동일인 식별값이 이미 등록됨 |
| 409 | `IDENTITY_VERIFICATION_INVALID` | 세션 불일치·이미 사용·만료·미완료·요청한 인증 건 없음·필수 본인 정보 누락 |
| 503 | `IDENTITY_PROVIDER_UNAVAILABLE` | 외부 서비스 자격 증명·권한 오류, 통신 장애 또는 응답 해석 실패로 단건 조회 결과를 확인할 수 없음 |

### 비즈니스 규칙

- 서버는 가입 전 세션에 연결된 현재 인증 요청을 외부 조회 전과 회원 저장 직전에 확인한다. 외부 조회가 실패한 경우에도 다시 확인한다. 조회 중 같은 세션에서 새 인증을 시작했다면 조회 결과가 성공이든 실패든 이전 요청은 `409 IDENTITY_VERIFICATION_INVALID`로 거부하고 새 요청은 유지한다. 요청이 여전히 유효하면 외부 조회의 오류(409 또는 503)를 그대로 반환한다.
- KCP 테스트 채널에서는 서버가 설정한 storeId로 PortOne에서 해당 인증 건을 직접 조회한다. 응답 ID가 일치하고 상태가 `VERIFIED`이며, 인증에 쓰인 채널이 `type=TEST`, `pgProvider=KCP_V2`, 설정한 채널 키와 같고, 인증된 고객 정보에 DI·이름(50자 이하)·유효한 생년월일이 있어야 회원을 생성한다. 조회 장애 시 모의 인증으로 자동 전환하지 않는다.
- PortOne 조회 결과의 처리는 다음과 같다.

| PortOne 결과 | 모이온 응답 |
|---|---|
| `READY`·`FAILED`, 응답 ID 불일치, 필수 고객 정보 누락·잘못된 날짜 | `409 IDENTITY_VERIFICATION_INVALID` |
| 다른 채널 키·다른 제공자·`LIVE` 채널이 명시됨 | `409 IDENTITY_VERIFICATION_INVALID` |
| HTTP 404이고 오류 유형이 `IDENTITY_VERIFICATION_NOT_FOUND` | `409 IDENTITY_VERIFICATION_INVALID` |
| 채널을 특정할 정보 부족, 상태 누락·알 수 없는 상태, 해석할 수 없는 응답 | `503 IDENTITY_PROVIDER_UNAVAILABLE` |
| 유형을 알 수 없는 404, 그 밖의 4xx, 5xx, 시간 초과 | `503 IDENTITY_PROVIDER_UNAVAILABLE` |

- 서버는 회원 저장의 커밋 성공을 확인한 뒤 해당 인증 요청을 소비한다. 가입 성공 응답을 받지 못한 사용자는 먼저 로그인을 시도할 수 있다. 이미 소비된 인증 요청 ID를 다시 제출하면 `409 IDENTITY_VERIFICATION_INVALID`를 반환한다.
- 새 본인인증을 마쳤어도 이메일 또는 DI가 기존 회원과 같으면 `409 MEMBER_ALREADY_EXISTS`를 반환한다. 서로 다른 세션에서 동시에 제출해도 해당 DI의 회원은 한 명만 생성된다.
- 회원 저장에서 예외가 발생하면 현재 인증 요청은 원래 만료 시각까지 유지된다. 같은 세션에서 새 인증을 시작하면 이전 요청은 만료된다. DB에 회원이 저장됐지만 서버가 커밋 성공을 확인하지 못한 경우, 아직 유효한 요청으로 재시도하면 `409 MEMBER_ALREADY_EXISTS`가 될 수 있다. 이때도 추가 회원은 생성되지 않는다.

<a id="api-1-3"></a>

## API · 로그인

`POST /api/auth/login`

### 인증

비로그인 브라우저 · CSRF

### Request

email·password는 필수 JSON 문자열이다. 이메일은 최대 254자다. 비밀번호는 가입 때처럼 NFC로 정규화하고 앞뒤 공백을 유지한다.

```json
{
  "email": "member@example.com",
  "password": "example-password-only"
}
```

### Response

**200 OK**. 세션 ID를 교체하고 `Set-Cookie`로 새 `JSESSIONID`를 전달한다. 응답은 `Cache-Control: no-store`다.

```json
{
  "memberId": 42
}
```

### 예외처리

| HTTP Status | Error Code | 발생 조건 |
|---|---|---|
| 400 | `INVALID_INPUT` | 필수값 누락, 잘못된 형식·타입, 공백뿐인 입력 |
| 401 | `LOGIN_FAILED` | 미가입, 로그인 불가 계정, 비밀번호 불일치 또는 정규화 후 UTF-8 72바이트 초과 |

### 비즈니스 규칙

- ACTIVE 회원만 로그인한다. 로그인 실패 응답으로 이메일 등록 여부와 계정 상태를 구분할 수 없다.
- 성공하면 가입 준비 정보와 이전 CSRF 토큰을 지운다. 다음 쓰기 전에 같은 브라우저에서 `GET /api/auth/csrf`를 다시 호출한다. 세션의 기본 유휴 만료 시간은 30분이다.
- 직원 권한은 세션에 고정하지 않는다. 권한 회수는 다음 직원 요청부터 반영한다.

<a id="api-1-4"></a>

## API · 로그아웃

`POST /api/auth/logout`

### 인증

로그인 회원 · CSRF

### Request

본문 없음.

### Response

**200 OK**. 현재 세션을 종료하고 `JSESSIONID` 쿠키를 만료시킨다. 응답은 `Cache-Control: no-store`다.

```json
{
  "loggedOut": true
}
```

### 예외처리

이 API에는 별도 업무 오류를 추가하지 않는다. 적용되는 인증·입력 실패는 공통 계약을 따른다.

### 비즈니스 규칙

- 유효한 CSRF가 없으면 `403 CSRF_INVALID`, 토큰은 유효하나 익명이면 `401 AUTH_REQUIRED`다.
- 이전 로그인 쿠키로 보호 자원을 조회하면 `401 AUTH_REQUIRED`다. 다른 브라우저의 로그인은 유지한다. 다음 가입·로그인 POST 전에 비로그인 상태에서 CSRF 토큰을 다시 받는다.

<a id="api-1-5"></a>

## API · 내 정보 조회

`GET /api/members/me`

### 인증

로그인 회원 본인

### Request

입력 없음. 로그인 세션의 회원 번호로만 조회한다. 쿼리에 다른 회원 번호를 넣어도 조회 대상이 바뀌지 않는다.

### Response

**200 OK**. 화면에 필요한 본인 정보만 반환한다. 응답에 `Cache-Control: no-store`를 적용한다. 아래는 `data` 예시다.

```json
{
  "memberId": 42,
  "email": "member@example.com",
  "name": "예시회원",
  "identityVerified": true,
  "activeGatherings": [
    {
      "gatheringId": 10,
      "timeSlotId": 5
    }
  ],
  "staffStores": [
    {
      "storeId": 7
    }
  ]
}
```

### 예외처리

세션이 없거나 만료된 경우, 세션의 회원을 활성 상태로 확인할 수 없는 경우에는 `401 AUTH_REQUIRED`를 반환한다. 데이터베이스 장애에는 공통 `500 INTERNAL_ERROR`를 적용한다.

### 비즈니스 규칙

- 현재 회원은 가입 전 본인인증 결과 확인이 필수이므로 `identityVerified`는 true다. 모의 인증과 KCP 테스트 채널은 실명의 실제 확인을 보장하지 않는다.
- 비밀번호 해시·DI·DI 해시·생년월일·세션 식별자·PG 자격 증명·내부 권한 플래그는 응답에서 제외한다. 조회로 회원이나 참여·권한 상태를 바꾸지 않는다.
- `activeGatherings`는 예약자를 포함해 본인이 참여 중인 모임이다. 참여 상태가 JOINED이고 이탈 시각이 없으며 참여 회차와 활성 회차가 모두 현재 모임 회차와 같아야 한다. 모임은 EDITING 또는 EDIT_LOCKED이며 종료 시각이 없어야 한다. 모임 ID 오름차순으로 모임과 회차의 숫자 ID만 제공한다.
- `staffStores`는 본인에게 ACTIVE로 부여돼 회수자와 회수 시각이 없는 소속이다. 매장 ID 오름차순으로 숫자 `storeId`만 제공한다. 권한을 회수한 뒤 시작하는 다음 조회부터 반영한다. 매장 업무 요청은 그때 권한을 다시 확인한다.
- 소속이 없으면 각 목록은 빈 배열이다. 재로그인 후에도 현재 유효한 모임·회차·매장 ID를 조회할 수 있다.
