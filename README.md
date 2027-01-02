# 모이온 (MOION)

> 예약은 하나로, 결제는 각자.
> 단체 모임에서 메뉴를 함께 고르고, 각자 자기 몫만 미리 결제하는 식당 예약 서비스

5년 동안 음식점을 운영하며 겪은 단체 예약 문제에서 시작했다. 20명까지 들어가는 방을 비워 뒀는데 8명만 오거나, 다른 단체를 거절하고 잡아 둔 자리가 연락 한 통으로 취소되기도 했다. 모이온에서는 올 사람이 직접 참여해 메뉴를 고르고, 모두 결제해야 예약이 확정된다.

- **기간·인원**: 2026.11 ~ 개발 중 · 1인 (기획·설계·백엔드·시연 화면)
- **프로젝트 소개**: [노션에서 보기](https://caring-morocco-3c6.notion.site/41ed4f2792ea8049a61df66d3f4e84a5) (기획 배경, 기술적 의사결정, 트러블슈팅)
- **배포 주소**: 첫 배포 후 추가

## 진행 상황

첫 배포 API 25개 중 **17개를 구현했다.** 실제 MySQL을 띄운 테스트를 포함해 전체 569개가 통과한다. (2027.01.03 기준)

| 기능 | API | 상태 |
|---|---|---|
| 본인인증 회원가입, 로그인·로그아웃, 내 정보 | 6개 | 완료 |
| 예약 회차 조회, 모임 만들기, 초대 링크로 참여 | 5개 | 완료 |
| 공동 장바구니, 내 금액 확인 | 4개 | 완료 |
| 한 명이 일행 몫까지 선주문하는 동반인 등록 | 1개 | 완료 |
| 매장에 수락 요청, 직원의 수락·거절, 매장 업무함 | 4개 | 진행 중 (수락 요청 완료) |
| 각자 결제, 예약 확정·만료, 전액 환불, 알림함 | 5개 | 예정 |

설계한 API는 37개이고, 나머지 12개는 다음 배포로 미뤘다. ([첫 배포 범위](docs/api.md#첫-배포-범위))

## 핵심 성과

**1. 마지막 한 자리에 두 명이 동시에 참여해도 한 명만 들어온다**

모임을 DB에서 잠근 뒤 남은 자리를 다시 확인한다. 기다리는 사이 링크가 폐기되거나 마감이 지난 경우도 거부한다.
([코드](src/main/java/com/moion/gathering/service/InviteJoinTx.java) · [테스트](src/test/java/com/moion/gathering/controller/InviteJoinConcurrencyTest.java))

**2. 한 사람이 이메일만 바꿔 동시에 가입해도 계정은 하나만 생긴다**

본인인증으로 같은 사람인지 확인하고, DB 유일 키로 한 번 더 막는다.
([코드](src/main/java/com/moion/member/service/MemberSignupFacade.java) · [테스트](src/test/java/com/moion/member/controller/MemberSignupConcurrencyTest.java))

**3. 한 명이 새로 참여하면 금액이 달라진 사람만 재확인 대상으로 표시한다**

각자 낼 금액을 다시 나눠 누가 달라졌는지 찾고, 그 표시를 참여 기록과 함께 저장한다. 도중에 실패하면 모두 되돌린다.
([코드](src/main/java/com/moion/gathering/service/InviteJoinTx.java) · [금액 테스트](src/test/java/com/moion/gathering/controller/InviteJoinApiTest.java) · [롤백 테스트](src/test/java/com/moion/gathering/controller/InviteJoinConcurrencyTest.java))

**첫 배포에서 이어서 증명할 것**: 6명 중 4명만 결제한 채 예약이 만료되고, 환불하는 도중 서버가 꺼져도 결제마다 한 번씩만 환불한다. (구현 전)

## 시스템 아키텍처

![개발 환경의 시스템 아키텍처: 브라우저, Spring Boot 서버, MySQL, PortOne](docs/architecture/moion-architecture.png)

- 로그인한 회원은 세션 쿠키로 확인하고, 저장하거나 바꾸는 요청은 CSRF 토큰도 확인한다.
- 본인인증 결과는 브라우저가 보낸 값을 믿지 않고, 서버가 PortOne에서 직접 조회한다.

## 기술 스택

| 구분 | 기술 | 쓰는 곳 |
|---|---|---|
| Backend | Java 21, Spring Boot 4.1.3 | REST API 서버 |
| Security | Spring Security, BCrypt | 세션 로그인, CSRF 확인, 비밀번호 저장 |
| Database | MySQL 8.4, Flyway | 테이블 25개를 SQL 파일로 만들고 버전으로 관리 |
| 데이터 접근 | Spring Data JPA, JdbcClient | 회원 저장은 JPA, 모임의 잠금과 조회는 SQL을 직접 작성 |
| Test | JUnit Jupiter 6, Mockito, Testcontainers | 동시 요청과 저장 실패를 실제 MySQL에서 확인 |
| 외부 연동 | PortOne V2 | KCP 본인인증 테스트 채널 연결 완료, 카드 결제는 구현 전 |

## 실행 방법

Java 21과 Docker가 필요하다. 아래 명령은 Git Bash, macOS, Linux 터미널 기준이다.

**테스트**

MySQL 컨테이너는 테스트가 직접 띄운다. 따로 설정할 값은 없다.

```bash
./gradlew test
```

**회원가입 시연 화면**

실제 본인인증 대신 서버가 만든 가짜 신원을 쓰므로 PortOne 계정이 없어도 된다.

```bash
docker run -d --name moion-demo-mysql -e MYSQL_ROOT_PASSWORD=moion-demo -e MYSQL_DATABASE=moion \
  -p 3307:3306 -v moion-demo-data:/var/lib/mysql mysql:8.4.13

export SPRING_DATASOURCE_URL=jdbc:mysql://localhost:3307/moion
export SPRING_DATASOURCE_USERNAME=root
export SPRING_DATASOURCE_PASSWORD=moion-demo
export SPRING_PROFILES_ACTIVE=demo
export MOION_IDENTITY_ROUTE=MOCK
export MOION_DI_HASH_KEY=<32자 이상의 임의 문자열>
./gradlew bootRun
```

MySQL이 처음 켜질 때는 20~30초쯤 기다린 뒤 서버를 실행한다. 서버가 켜지면 `http://localhost:8080/demo/signup.html`을 연다. 테스트는 이 환경 변수를 넣지 않은 새 터미널에서 실행한다. 자세한 순서는 [가입 시연 절차](docs/signup-demo.md)에 있다.

## 문서

| 문서 | 내용 |
|---|---|
| [비즈니스 정책](docs/policy.md) | 금액 분담, 결제 기한, 환불 기준 등 정책 17개 |
| [역할별 권한](docs/permissions.md) | 예약자·참여자·매장 직원·운영자가 할 수 있는 일 |
| [상태 전이표](docs/state-transitions.md) | 예약·결제·환불 상태가 바뀌는 조건 |
| [ERD](docs/erd.md) | 테이블 25개의 관계와 제약 ([그림](docs/erd/moion-erd-v0.4.svg)) |
| [API 명세](docs/api.md) | 공통 규칙과 API 37개 |
| [개발 컨벤션](docs/convention.md) | 코드, 트랜잭션, 테스트, 이슈·PR 규칙 |
| [검산 사례](docs/verification-cases.md) | 금액·시각·동시 요청의 기대 결과와 테스트 기록 |

읽는 순서와 문서별 구현 상태는 [문서 목차](docs/README.md)에 있다.
