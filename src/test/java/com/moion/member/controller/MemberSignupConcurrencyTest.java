package com.moion.member.controller;

import static org.assertj.core.api.Assertions.assertThat;

import com.moion.global.api.BusinessException;
import com.moion.global.api.ErrorCode;
import com.moion.member.service.DiHasher;
import com.moion.member.support.BrowserSession;
import com.moion.member.support.BrowserSession.Result;
import com.moion.member.support.SignupApiTestSupport;
import com.moion.member.support.StubIdentityProvider;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

// 가입 경합 테스트. sleep 대신 latch로 순서를 고정하고, 응답 뒤 MySQL을 다시 읽는다
// 같은 세션 경합은 세션 잠금 객체가 필요하므로 실제 내장 서버로만 검증한다
class MemberSignupConcurrencyTest extends SignupApiTestSupport {

    @Autowired
    private DiHasher diHasher;

    // A의 외부 조회는 성공했는데, 그 사이 B가 발급됐다면 A를 받아 줘야 할까??
    @Test
    @DisplayName("같은 세션에서 A를 조회하는 동안 B를 새로 발급하면 A는 409, B는 그대로 가입할 수 있다")
    void newAttemptDuringLookupInvalidatesOldOne() throws Exception {
        BrowserSession browser = newSession();                                  // 브라우저 하나 (탭 두 개가 같은 세션을 쓴다)
        String idA = browser.startVerification();                              // 인증 A 발급
        CountDownLatch entered = new CountDownLatch(1);                         // "조회에 들어왔다" 신호를 1번 기다린다
        CountDownLatch release = new CountDownLatch(1);                         // "이제 조회 끝내라" 신호
        stub.pauseFetch(entered, release);                                      // 가짜 업체: 조회에 들어오면 entered 체크 후 release까지 멈춰라
        ExecutorService executor = Executors.newSingleThreadExecutor();         // A 가입을 따로 돌릴 일꾼 1명

        try {
            Future<Result> signupA = executor.submit(() -> browser.signup(email("race-a"), PASSWORD, idA));   // 첫 번째 탭: A로 가입 (다른 스레드에서 출발)
            assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();            // A가 외부 조회에 들어가 멈춘 것을 확인

            // A가 외부 조회에서 멈춘 사이 같은 세션에서 B 발급. 세션 잠금을 잡고 있지 않으므로 바로 끝난다
            String idB = browser.startVerification();                          // 두 번째 탭: 인증 B 발급 → 세션의 현재 인증 요청이 A에서 B로 바뀐다
            release.countDown();                                                // A의 조회를 성공으로 끝내 준다
            Result resultA = signupA.get(10, TimeUnit.SECONDS);                 // A의 최종 응답을 받는다

            assertThat(resultA.status()).isEqualTo(409);                        // 조회는 성공했어도 A는 409인가?
            assertThat(resultA.code()).isEqualTo("IDENTITY_VERIFICATION_INVALID");
            assertThat(testMemberCount()).isZero();                             // A로는 아무도 저장되지 않았는가?

            stub.pauseFetch(null, null);                                        // 이제 멈춤 해제 (B는 바로 조회되게)
            Result resultB = browser.signup(email("race-b"), PASSWORD, idB);    // B로 가입
            assertThat(resultB.status()).isEqualTo(201);                        // B는 가입되는가?
            assertThat(testMemberCount()).isEqualTo(1);                         // 회원 1명인가?
        } finally {
            release.countDown();                                                // 실패해도 멈춘 요청을 꼭 풀어 준다
            executor.shutdownNow();
        }
        // A는 거절한다. 저장 직전 같은 세션 잠금 안에서 다시 확인하면 현재 인증은 B이기 때문이다
    }

    // A 조회가 장애(503)로 끝났는데 그 사이 B가 발급됐다면, A는 503일까 409일까??
    @Test
    @DisplayName("같은 세션에서 A를 조회하는 동안 B를 발급하고 A 조회가 시간 초과로 끝나도 A는 409, B는 가입할 수 있다")
    void newAttemptDuringFailedLookupInvalidatesOldOne() throws Exception {
        BrowserSession browser = newSession();
        String idA = browser.startVerification();                              // 인증 A 발급
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        stub.pauseFetch(entered, release);                                      // 조회에 들어오면 멈춰라
        stub.willFail(new BusinessException(ErrorCode.IDENTITY_PROVIDER_UNAVAILABLE));   // 그리고 풀리면 장애(시간 초과)로 끝내라
        ExecutorService executor = Executors.newSingleThreadExecutor();

        try {
            Future<Result> signupA = executor.submit(() -> browser.signup(email("timeout-a"), PASSWORD, idA));   // A로 가입 출발
            assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();            // A가 조회에 들어가 멈췄다

            String idB = browser.startVerification();                          // 그 사이 B 발급 → A는 교체됨
            release.countDown();                                                // A의 조회를 장애로 끝낸다
            Result resultA = signupA.get(10, TimeUnit.SECONDS);

            // A가 더는 현재 요청이 아니므로 조회 장애(503)보다 409가 먼저다
            assertThat(resultA.status()).isEqualTo(409);                        // 503이 아니라 409인가?
            assertThat(resultA.code()).isEqualTo("IDENTITY_VERIFICATION_INVALID");
            assertThat(testMemberCount()).isZero();

            stub.pauseFetch(null, null);                                        // 멈춤 해제
            stub.willFail(null);                                                // 장애 해제
            Result resultB = browser.signup(email("timeout-b"), PASSWORD, idB); // B로 가입
            assertThat(resultB.status()).isEqualTo(201);                        // B는 가입되는가?
            assertThat(testMemberCount()).isEqualTo(1);
        } finally {
            release.countDown();
            executor.shutdownNow();
        }
        // 409다. 503은 "같은 인증으로 다시 시도하라"는 뜻인데, A는 이미 버려진 인증이라 다시 시도해도 소용없다
    }

    // 버튼을 두 번 눌러 같은 요청 둘이 동시에 조회를 통과하면, 회원은 몇 명이 될까??
    @Test
    @DisplayName("같은 세션·같은 ID로 가입 두 건이 동시에 조회를 마치면 201 한 건, 409 IDENTITY_VERIFICATION_INVALID 한 건")
    void sameAttemptSubmittedTwiceAtOnce() throws Exception {
        BrowserSession browser = newSession();                                  // 브라우저 하나
        String identityVerificationId = browser.startVerification();           // 인증 하나
        CountDownLatch entered = new CountDownLatch(2);                         // 이번엔 두 요청이 모두 조회에 들어올 때까지 기다린다
        CountDownLatch release = new CountDownLatch(1);
        stub.pauseFetch(entered, release);

        List<Result> results = runTogether(entered, release,                    // 두 요청을 출발선에 세웠다가 동시에 풀어 준다
                () -> browser.signup(email("twice-1"), PASSWORD, identityVerificationId),   // 첫 번째 클릭
                () -> browser.signup(email("twice-2"), PASSWORD, identityVerificationId));  // 두 번째 클릭 (같은 인증 ID, 이메일은 일부러 다르게)

        assertThat(statusCodes(results)).containsExactlyInAnyOrder("201 OK", "409 IDENTITY_VERIFICATION_INVALID");   // 하나는 성공, 하나는 409인가? (어느 쪽이 이길지는 상관없다)
        assertThat(testMemberCount()).isEqualTo(1);                             // 회원은 1명뿐인가?

        // 1명이다. 재확인과 저장이 같은 세션 잠금 안에서 하나씩 일어나, 먼저 저장한 쪽이 인증 요청을 소비한다
    }

    // 세션이 서로 달라 세션 잠금이 소용없을 때, 같은 사람의 두 번째 계정은 무엇이 막을까??
    @Test
    @DisplayName("다른 세션에서 같은 사람이 다른 이메일로 동시에 가입하면 201 한 건, 409 MEMBER_ALREADY_EXISTS 한 건")
    void samePersonFromTwoSessionsAtOnce() throws Exception {
        stub.willReturn(StubIdentityProvider.identity("DI-SAME-PERSON", "동일인"));  // 두 브라우저 모두 같은 사람(같은 DI)으로 인증된다
        BrowserSession first = newSession();                                    // 브라우저 1 (세션 1)
        BrowserSession second = newSession();                                   // 브라우저 2 (세션 2) → 잠금도 따로
        String firstId = first.startVerification();                            // 세션 1의 인증
        String secondId = second.startVerification();                          // 세션 2의 인증
        CountDownLatch entered = new CountDownLatch(2);                         // 두 요청이 모두 조회에 들어올 때까지
        CountDownLatch release = new CountDownLatch(1);
        stub.pauseFetch(entered, release);

        List<Result> results = runTogether(entered, release,                    // 동시에 출발
                () -> first.signup(email("same-1"), PASSWORD, firstId),         // 브라우저 1: same-1 이메일
                () -> second.signup(email("same-2"), PASSWORD, secondId));      // 브라우저 2: same-2 이메일

        assertThat(statusCodes(results)).containsExactlyInAnyOrder("201 OK", "409 MEMBER_ALREADY_EXISTS");   // 하나는 성공, 하나는 "이미 가입함"인가?
        Integer sameDiCount = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM member WHERE di_hash = ?",
                Integer.class, diHasher.hash("DI-SAME-PERSON"));                // DB에서 이 사람(DI 해시)의 계정 수를 직접 센다
        assertThat(sameDiCount).isEqualTo(1);                                   // 정확히 1개인가?

        // DB 유일 키 member_u2(di_hash)가 막는다. 세션이 다르면 잠금도 달라서, 마지막 방어는 DB 제약이 맡는다
    }

    // 두 요청이 모두 외부 조회에 들어온 것을 확인한 뒤 함께 풀어 준다
    private List<Result> runTogether(CountDownLatch entered, CountDownLatch release,
                                     Callable<Result> first,
                                     Callable<Result> second) throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(2);             // 일꾼(스레드) 2명을 둔다
        try {
            Future<Result> firstResult = executor.submit(first);                // 일꾼 1: 첫 번째 요청 출발 (결과는 나중에 받는 교환권 Future)
            Future<Result> secondResult = executor.submit(second);              // 일꾼 2: 두 번째 요청 출발
            assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();            // 두 요청이 모두 외부 조회에 들어와 멈출 때까지 최대 5초 기다린다
            release.countDown();                                                // "출발!" 두 요청을 동시에 풀어 준다
            List<Result> results = new ArrayList<>();
            results.add(firstResult.get(10, TimeUnit.SECONDS));                 // 첫 번째 결과 받기 (최대 10초)
            results.add(secondResult.get(10, TimeUnit.SECONDS));                // 두 번째 결과 받기
            return results;
        } finally {
            release.countDown();                                                // 중간에 실패해도 멈춘 요청이 영원히 갇히지 않게 꼭 풀어 준다
            executor.shutdownNow();                                             // 일꾼 정리
        }
    }

    // 결과를 "201 OK", "409 ..." 같은 글자로 바꿔 순서 상관없이 비교하기 쉽게 만든다
    private List<String> statusCodes(List<Result> results) {
        List<String> values = new ArrayList<>();
        for (Result result : results) {
            values.add(result.status() + " " + result.code());
        }
        return values;
    }
}