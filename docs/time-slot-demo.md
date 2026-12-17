# 회차 시연 데이터 절차: 가상 매장 1곳과 회차 3개

예약 가능 회차 조회(API 2-1)를 시연 DB에서 보기 위한 수동 입력 절차다. [POL-005] 서비스 기본 정책의 영업시간(11:00~23:00)과 요청 마감을 회차 3개로 확인한다.

- 전용 시연 DB에서 한 사람이 직접 실행한다. 운영 DB에는 실행하지 않는다. 서버 기동 시 자동 입력, Flyway, `data.sql`과 분리한다.
- 기존 매장·회원·회차 행을 갱신하거나 지우지 않는다. 같은 날짜로 다시 실행해도 회차가 늘지 않고 기존 확보 좌석(`secured_count`)도 그대로다.
- 동시 실행용 절차가 아니다. 실제 예약이 없는 상태로 시작하며, 14석 확보·만석은 자동 테스트 데이터에서만 재현한다.

## 1. 준비

| 항목 | 값 |
|---|---|
| 시연 DB | [가입 시연 절차](signup-demo.md)의 `moion-demo-mysql`(MySQL 8.4.13) |
| 매장 ID | 서버 환경 변수 `MOION_STORE_ID`. 넣지 않으면 1 |
| 방문 날짜 | 서울 기준 시연일의 다음 날 하나를 정한다. 다시 실행할 때도 같은 값을 쓴다 |

```bash
docker exec -it moion-demo-mysql mysql -uroot -p moion
```

아래 SQL의 `@store_id`와 `@visit_date`는 위에서 정한 값으로 바꾼다.

## 2. 매장 확인과 생성

```sql
SET @store_id = 1;

INSERT INTO store (id, name, open_time, close_time, min_party, max_party, created_at)
SELECT @store_id, '모이온 시연 매장', '11:00:00', '23:00:00', 2, 8, NOW(6)
FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM store WHERE id = @store_id);

SELECT id, name, open_time, close_time, min_party, max_party FROM store WHERE id = @store_id;
```

결과가 `모이온 시연 매장`, `11:00:00`, `23:00:00`, `2`, `8`이 아니면 이미 다른 매장이 그 ID를 쓰고 있다. 여기서 멈추고 다른 `MOION_STORE_ID`를 정한다. 기존 매장을 고치지 않는다.

## 3. 회차 입력과 검증

한 트랜잭션에서 회차 3개를 넣는다. 같은 매장에 겹치는 회차(기존 시작 < 새 종료이고 기존 종료 > 새 시작)가 있으면 그 회차는 넣지 않는다.

| 회차 | 정원 | 최초 확보 | 확인할 마감 |
|---|---|---|---|
| 12:00~13:30 | 20 | 0 | 전날 22:00 |
| 18:00~19:30 | 20 | 0 | 당일 16:00 |
| 20:00~21:30 | 20 | 0 | 당일 18:00 |

```sql
SET @store_id = 1;
SET @visit_date = '2026-12-21';
START TRANSACTION;

INSERT INTO time_slot (store_id, starts_at, ends_at, capacity, secured_count)
SELECT @store_id, TIMESTAMP(@visit_date, '12:00:00'), TIMESTAMP(@visit_date, '13:30:00'), 20, 0
FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM time_slot
                  WHERE store_id = @store_id
                    AND starts_at < TIMESTAMP(@visit_date, '13:30:00')
                    AND ends_at > TIMESTAMP(@visit_date, '12:00:00'));

INSERT INTO time_slot (store_id, starts_at, ends_at, capacity, secured_count)
SELECT @store_id, TIMESTAMP(@visit_date, '18:00:00'), TIMESTAMP(@visit_date, '19:30:00'), 20, 0
FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM time_slot
                  WHERE store_id = @store_id
                    AND starts_at < TIMESTAMP(@visit_date, '19:30:00')
                    AND ends_at > TIMESTAMP(@visit_date, '18:00:00'));

INSERT INTO time_slot (store_id, starts_at, ends_at, capacity, secured_count)
SELECT @store_id, TIMESTAMP(@visit_date, '20:00:00'), TIMESTAMP(@visit_date, '21:30:00'), 20, 0
FROM DUAL
WHERE NOT EXISTS (SELECT 1 FROM time_slot
                  WHERE store_id = @store_id
                    AND starts_at < TIMESTAMP(@visit_date, '21:30:00')
                    AND ends_at > TIMESTAMP(@visit_date, '20:00:00'));

SELECT
  (SELECT COUNT(*) FROM time_slot WHERE store_id = @store_id
     AND starts_at = TIMESTAMP(@visit_date, '12:00:00') AND ends_at = TIMESTAMP(@visit_date, '13:30:00') AND capacity = 20) AS slot_1200,
  (SELECT COUNT(*) FROM time_slot WHERE store_id = @store_id
     AND starts_at = TIMESTAMP(@visit_date, '18:00:00') AND ends_at = TIMESTAMP(@visit_date, '19:30:00') AND capacity = 20) AS slot_1800,
  (SELECT COUNT(*) FROM time_slot WHERE store_id = @store_id
     AND starts_at = TIMESTAMP(@visit_date, '20:00:00') AND ends_at = TIMESTAMP(@visit_date, '21:30:00') AND capacity = 20) AS slot_2000,
  (SELECT COUNT(*) FROM time_slot WHERE store_id = @store_id
     AND starts_at < TIMESTAMP(@visit_date + INTERVAL 1 DAY, '00:00:00')
     AND ends_at > TIMESTAMP(@visit_date, '00:00:00')) AS day_total;
```

`slot_1200`, `slot_1800`, `slot_2000`, `day_total`이 모두 `1`, `1`, `1`, `3`이면 `COMMIT;`을 실행한다. 하나라도 다르면 겹치는 다른 회차가 있거나 입력이 빠졌다. `ROLLBACK;`을 실행하고 원인을 확인한다.

## 4. 다시 실행 확인

같은 `@visit_date`로 3장을 한 번 더 실행한다. 검증 결과가 다시 `1`, `1`, `1`, `3`이고 아래 조회의 `secured_count`가 실행 전과 같으면 정상이다.

```sql
SELECT id, starts_at, ends_at, capacity, secured_count
FROM time_slot
WHERE store_id = @store_id
  AND starts_at >= TIMESTAMP(@visit_date, '00:00:00')
  AND starts_at < TIMESTAMP(@visit_date + INTERVAL 1 DAY, '00:00:00')
ORDER BY starts_at, id;
```

## 5. 실행 기록

| 날짜 | 환경 | 결과 |
|---|---|---|
| 2026-12-17 | 별도 MySQL 8.0 테스트 DB(Flyway V1 스키마) | 2장 두 번 실행 시 매장 1건. 3장 첫 실행 `1 1 1 3` 커밋. 18시 회차 확보 수를 6으로 바꾼 뒤 3장 재실행 `1 1 1 3`, 회차 3건 그대로, 확보 수 6 유지 |

시연 DB(`moion-demo-mysql`)에는 아직 입력하지 않았다. 입력하면 이 표에 날짜·환경·결과를 추가한다.
