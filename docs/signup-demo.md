# 가입 시연 절차: 모의 회원 5명 + KCP 테스트 채널 1명

[POL-004] 본인인증 기반 1인 1계정을 같은 DB에서 두 인증 경로로 확인한다. 검산 사례 13-1~13-3·13-9의 기대 결과를 따른다.

- 순서: 모의 인증(MOCK)으로 가입 API를 호출해 5명 생성 → DB와 DI 해시 키를 그대로 두고 TEST_CHANNEL로 재기동 → 실제 KCP 인증창과 서버 조회를 거쳐 1명 추가
- 공개 기록에는 HTTP 상태, 경로별 회원 수, 필수값 존재 여부·날짜 형식만 남긴다. DI 원문, 비밀번호, API 시크릿, 채널 키는 남기지 않는다.
- 테스트 채널 인증은 실제 명의 확인이 아니다. 연동 성공과 실제 명의 확인 여부는 따로 기록한다.

## 1. 준비

| 항목 | 값 |
|---|---|
| 시연 DB | `mysql:8.4.13` 컨테이너, 시연 내내 같은 볼륨 사용 |
| DI 해시 키 | 32자 이상. 두 단계에서 같은 값 사용 |
| PortOne | 상점 ID, KCP 본인인증 테스트 채널 키, API 시크릿(서버 환경 변수로만 전달) |
| 인증창 화면 | PortOne 브라우저 SDK의 `requestIdentityVerification`을 호출하는 화면. 서버의 `storeId`·`identityVerificationId`·`channelKey`를 그대로 넘긴다 |

```bash
docker run -d --name moion-demo-mysql -e MYSQL_ROOT_PASSWORD=moion-demo -e MYSQL_DATABASE=moion \
  -p 3307:3306 -v moion-demo-data:/var/lib/mysql mysql:8.4.13
```

## 2. 모의 회원 5명 (MOCK)

```bash
export SPRING_DATASOURCE_URL=jdbc:mysql://localhost:3307/moion
export SPRING_DATASOURCE_USERNAME=root
export SPRING_DATASOURCE_PASSWORD=moion-demo
export SPRING_PROFILES_ACTIVE=demo
export MOION_IDENTITY_ROUTE=MOCK
export MOION_DI_HASH_KEY=<32자 이상, 3단계에서도 같은 값>
./gradlew bootRun
```

다른 터미널에서 세션 하나당 쿠키 파일 하나로 5번 반복한다(`N`=1~5).

```bash
N=1
curl -s -c s$N.txt -b s$N.txt http://localhost:8080/api/auth/csrf > csrf$N.json
TOKEN=$(sed -E 's/.*"token":"([^"]+)".*/\1/' csrf$N.json)
curl -s -c s$N.txt -b s$N.txt -X POST -H "X-XSRF-TOKEN: $TOKEN" http://localhost:8080/api/identity-verifications > start$N.json
IV=$(sed -E 's/.*"identityVerificationId":"([^"]+)".*/\1/' start$N.json)
curl -s -w '\nHTTP %{http_code}\n' -c s$N.txt -b s$N.txt -X POST -H "X-XSRF-TOKEN: $TOKEN" \
  -H "Content-Type: application/json" \
  -d "{\"email\":\"demo$N@example.com\",\"password\":\"moion-demo-password\",\"identityVerificationId\":\"$IV\"}" \
  http://localhost:8080/api/members
```

기대 결과: 5번 모두 `HTTP 201`. 서버를 멈추고 DB를 확인한다.

```bash
docker exec moion-demo-mysql mysql -uroot -pmoion-demo moion \
  -e "SELECT auth_route, COUNT(*), COUNT(DISTINCT di_hash) FROM member GROUP BY auth_route"
```

기대 결과: `MOCK 5 5`

## 3. KCP 테스트 채널 회원 1명 (TEST_CHANNEL)

DB 컨테이너와 `MOION_DI_HASH_KEY`는 그대로 두고 경로만 바꿔 재기동한다.

```bash
export MOION_IDENTITY_ROUTE=TEST_CHANNEL
export PORTONE_STORE_ID=<상점 ID>
export PORTONE_IDENTITY_CHANNEL_KEY=<KCP 본인인증 테스트 채널 키>
export PORTONE_API_SECRET=<API 시크릿>
./gradlew bootRun
```

1. 새 브라우저 세션에서 CSRF 토큰 받기 → 본인인증 시작(`201`, `authRoute=TEST_CHANNEL`, `storeId`·`channelKey` 확인)
2. 인증창 화면에서 KCP 인증 완료
3. 같은 세션으로 회원가입 제출. 서버가 PortOne 단건 조회로 상태·채널·고객 정보를 확인한다
4. 2단계의 DB 조회를 다시 실행

| 관찰 | 기대 결과 | 기록할 것 |
|---|---|---|
| 조회 성공, 채널 일치, 필수값 있음 | 가입 `201`, DB `MOCK 5 5` + `TEST_CHANNEL 1 1` | HTTP 상태, 경로별 회원 수, 생년월일 형식 |
| 필수 고객 정보 누락 | 가입 `409 IDENTITY_VERIFICATION_INVALID`, 회원 5명 유지 | 누락된 항목 이름 |
| 채널 정보가 모자람 | 가입 `503 IDENTITY_PROVIDER_UNAVAILABLE`, 회원 5명 유지 | 응답에 없던 채널 항목. 여섯 번째 가입은 미확인으로 기록 |
| 조회 장애 | 가입 `503 IDENTITY_PROVIDER_UNAVAILABLE`, 회원 5명 유지 | 시각과 HTTP 상태 |

필요한 값이 없을 때 테스트 데이터를 채워 여섯 번째 가입을 성공으로 기록하지 않는다.

## 4. 브라우저 시연

curl 대신 시연 화면에서 같은 흐름을 눈으로 확인한다. 화면은 `demo` 프로필에서만 열린다. `demo` 프로필이 아니면 `/demo/**`는 403이다. PC 브라우저만 지원한다(모바일 리디렉션 제외).

### 4-1. 실행

환경 변수는 이름만 적는다. 값은 문서·코드·화면에 남기지 않는다.

| 환경 변수 | MOCK | TEST_CHANNEL |
|---|---|---|
| `SPRING_PROFILES_ACTIVE` (`demo`) | 필요 | 필요 |
| `SPRING_DATASOURCE_URL`, `SPRING_DATASOURCE_USERNAME`, `SPRING_DATASOURCE_PASSWORD` | 필요 | 필요 |
| `MOION_IDENTITY_ROUTE` | `MOCK` | `TEST_CHANNEL` |
| `MOION_DI_HASH_KEY` | 필요 | 필요(같은 값) |
| `PORTONE_STORE_ID`, `PORTONE_IDENTITY_CHANNEL_KEY`, `PORTONE_API_SECRET` | 없음 | 필요 |

1. 1단계의 DB 컨테이너를 띄우고 위 환경 변수를 넣는다.
2. `./gradlew bootRun`
3. PC 브라우저에서 `http://localhost:8080/demo/signup.html`을 연다.

### 4-2. MOCK 시연 순서

1. `MOION_IDENTITY_ROUTE=MOCK`으로 실행하고 화면을 연다. CSRF 배지가 `✓ CSRF 200`이 된다.
2. 본인인증 전에 "가입하기"를 누른다. "본인인증을 먼저 해 주세요"가 보이고 로그에 새 줄이 생기지 않는다.
3. "본인인증 시작"을 누른다. 경로 배지가 `MOCK`, 인증 요청 배지가 `✓ 인증 요청 201`, 본인인증 배지가 `MOCK 생략`이 된다. 인증창은 뜨지 않는다.
4. 이메일과 15자 이상 비밀번호를 넣고 "가입하기"를 누른다. 가입 배지가 `✓ 가입 201`, 안내가 "가입 완료"가 된다.
5. 오류도 확인한다.
   - 비밀번호를 15자 미만으로 넣으면 `가입 400`, "입력값을 확인해 주세요(password) [INVALID_INPUT]"
   - 가입에 성공한 창에서 다시 본인인증하고 다른 이메일로 가입하면 `가입 409`, "이미 가입한 사람이에요 [MEMBER_ALREADY_EXISTS]"

같은 브라우저 세션은 다시 인증해도 같은 시연 신원을 받는다. "처음부터 다시"는 화면과 로그만 비우고 세션은 그대로 둔다. 다른 사람으로 가입하려면 새 시크릿 창을 연다. 시연 신원은 A~E 다섯 개가 서버 기동 뒤 새 세션 순서대로 돌아가며 배정된다. 이미 가입한 신원을 다시 받으면 409다.

### 4-3. TEST_CHANNEL(KCP) 시연 순서

1. DB와 `MOION_DI_HASH_KEY`는 그대로 두고 `MOION_IDENTITY_ROUTE=TEST_CHANNEL`과 PortOne 환경 변수 세 개를 넣어 재기동한다.
2. 새 시크릿 창에서 화면을 연다. "본인인증 시작"을 누르면 경로 배지가 `TEST_CHANNEL`이 되고 KCP 인증창이 뜬다.
3. 인증창을 닫거나 취소하면 본인인증 배지가 `본인인증 실패`가 되고 로그에 PortOne 오류 code만 남는다. "본인인증 시작"을 다시 누르면 새 요청 ID로 다시 시작한다.
4. 인증을 마치면 본인인증 배지가 `✓ 본인인증`이 된다. 이메일·비밀번호를 넣고 "가입하기"를 누른다.
5. 결과는 3단계의 표와 같다. 화면 문구는 아래와 같다.

| 응답 | 화면 문구 | 다음 행동 |
|---|---|---|
| `201` | 가입 완료 | 2단계의 DB 조회로 `TEST_CHANNEL 1 1` 확인 |
| `400 INVALID_INPUT` | 입력값을 확인해 주세요(필드명) | 입력을 고쳐 다시 "가입하기" |
| `403 CSRF_INVALID` | 보안 토큰이 만료됐어요. 처음부터 다시 해 주세요 | "처음부터 다시" |
| `409 MEMBER_ALREADY_EXISTS` | 이미 가입한 사람이에요 | 없음 |
| `409 IDENTITY_VERIFICATION_INVALID` | 본인인증을 다시 해 주세요 | 본인인증 배지가 실패로 바뀐다. "본인인증 시작"부터 다시 |
| `500 INTERNAL_ERROR` | 서버 오류가 났어요. 잠시 뒤 다시 시도해 주세요 | 서버 로그 확인 |
| `503 IDENTITY_PROVIDER_UNAVAILABLE` | 본인인증 확인이 잠시 안 돼요. 다시 시도해 주세요 | 다시 "가입하기" |

### 4-4. 화면에서 확인할 것

- 단계 배지 네 개(CSRF / 인증 요청 / 본인인증 / 가입)의 상태와 상태 코드. 배지는 두 줄이다(첫 줄 단계 이름, 둘째 줄 상태 코드나 상태 문구). 이 문서의 `✓ CSRF 200`은 두 줄을 이어 쓴 것이다
- 경로 배지가 서버 설정과 같은지(`MOCK` 또는 `TEST_CHANNEL`)
- 로그 한 줄의 형식: `시각 메서드 경로 → 상태 코드 오류코드`. 인증창 결과는 `시각 SDK requestIdentityVerification → 성공` 또는 `실패 code`
- 오류 안내 끝에 `[오류 code]`가 함께 보이는지
- 비밀번호, CSRF 토큰 값, 상점 ID, 채널 키, PortOne 응답 원문, 서버 message 원문이 화면과 로그에 없는지. 본인인증 요청 ID는 앞 8자만 보인다
