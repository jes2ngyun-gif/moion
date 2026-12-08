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