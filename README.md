# 모이온 (MOION)

여러 사람이 하나의 음식점 예약에 함께 참여해 메뉴와 비용을 합의하고 각자 결제하면, 매장은 이를 하나의 예약과 조리 주문으로 받는 단체 모임 공동 선주문·참여자별 개별결제 서비스입니다.

설계 문서는 [문서 목차](docs/README.md)에서 확인할 수 있습니다.

## 현재 상태

| 구분 | 상태 |
|---|---|
| 1단계 설계 문서 | 확정: [비즈니스 정책](docs/policy.md) v31, [ERD](docs/erd.md) v0.4(25개 테이블, [DBML](docs/erd.dbml)), [API 명세](docs/api.md) 37개, [개발 컨벤션](docs/convention.md) v0.1 |
| 구현 | Flyway V1으로 업무 테이블 25개와 DB 제약 생성(PR #2). 본인인증을 거친 회원가입 API 3개(CSRF 토큰 받기·본인인증 시작·회원 가입)와 동일인 중복 가입 방지 구현(이슈 #3). 로그인과 나머지 API는 구현 전 | 업무 테이블 25개와 DB 제약 생성(PR #2). API·서비스는 아직 구현하지 않음 |
| 검증 | MySQL 8.4.13 Testcontainers에서 전체 테스트 64개 통과(실패·건너뜀 0). 실제 HTTP 요청으로 가입·CSRF·세션 경합·동일인 동시 가입을 확인. [검산 사례](docs/verification-cases.md) 13장은 KCP 테스트 채널 브라우저 시연(13-3)을 빼고 테스트로 확인했고, 나머지 장은 서비스 구현 전 기대 결과 | 스키마 구조·DB 제약 테스트 24개 통과(PR #2). [검산 사례](docs/verification-cases.md)는 서비스 구현 전 기대 결과 |

## 1단계에서 증명할 것

- 예약별 권한: 손님은 그 예약과의 관계로, 매장 직원은 요청마다 현재 소속 매장으로 판정합니다([역할별 권한](docs/permissions.md)).
- 다중 결제 정합성: 6명 중 4명이 결제한 뒤 예약이 만료되고, 환불 도중 서버가 중단돼도 원결제별 환불이 한 번씩만 완료되도록 복구합니다([상태 전이표](docs/state-transitions.md)).

## 기술

| 기술 | 버전 | 상태 |
|---|---|---|
| Java | 21 (Gradle toolchain) | 적용 |
| Spring Boot | 4.1.3 | 적용 |
| Gradle Wrapper | 9.7.1 | 적용 |
| Spring Data JPA, Flyway, MySQL Connector/J | Spring Boot 관리 버전 | 적용 |, MySQL Connector/J | Spring Boot 관리 버전 | 의존성 추가 |
| Testcontainers (MySQL) | Spring Boot 관리 버전 | 적용 | | Spring Boot 관리 버전 | 의존성 추가 |
| MySQL | 8.4.13 | 테스트 적용(Testcontainers) | | 예정 |
| Spring Security 세션·CSRF | Spring Boot 관리 버전 | 적용 |·CSRF | Spring Boot 관리 버전 | 예정 |
| PortOne V2 (카드 결제, KCP 본인인증 테스트 채널) | V2 | 본인인증 조회 적용(테스트 채널 시연 전), 카드 결제 예정 |, KCP 본인인증 테스트 채널) | V2 | 예정 |

정확한 의존성은 [build.gradle](build.gradle)을 따릅니다.

## 문서

- [문서 목차](docs/README.md)
- [비즈니스 정책](docs/policy.md) · [역할별 권한](docs/permissions.md) · [상태 전이표](docs/state-transitions.md)
- [ERD](docs/erd.md) · [API 명세](docs/api.md) · [개발 컨벤션](docs/convention.md) · [검산 사례](docs/verification-cases.md)
