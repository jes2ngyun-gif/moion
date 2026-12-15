// 가입 시연 흐름: CSRF 토큰 → 본인인증 시작 → (TEST_CHANNEL만) KCP 인증창 열기 → 가입
// 비밀번호, CSRF 토큰, 상점 ID, 채널 키, PortOne·서버 응답 원문은 화면과 로그에 쓰지 않는다
(function () {
    "use strict";

    var CSRF_HEADER = "X-XSRF-TOKEN";
    var STEP_LABELS = {csrf: "CSRF", start: "인증 요청", verify: "본인인증", signup: "가입"};
    // 서버가 주는 요청 ID는 영숫자 1~40자다. 형식이 다르면 다음 단계로 가지 않는다
    var ID_PATTERN = /^[A-Za-z0-9]{1,40}$/;
    // 화면과 로그에는 이 형식의 오류 코드만 쓴다(예: CSRF_INVALID, FAILURE_TYPE_PG)
    var CODE_PATTERN = /^[A-Z0-9_]{1,64}$/;
    var FIELD_PATTERN = /^[A-Za-z0-9_.]{1,64}$/;

    var form = document.getElementById("signup-form");
    var emailInput = document.getElementById("email");
    var passwordInput = document.getElementById("password");
    var startButton = document.getElementById("start-button");
    var signupButton = document.getElementById("signup-button");
    var resetButton = document.getElementById("reset-button");
    var routeBadge = document.getElementById("route-badge");
    var verificationIdText = document.getElementById("verification-id");
    var notice = document.getElementById("notice");
    var logBox = document.getElementById("log");

    // phase: 지금 화면이 어느 단계인지. 버튼과 입력의 잠금은 render() 한 곳에서 phase로 정한다
    //   LOADING   CSRF 토큰을 받는 중
    //   READY     "본인인증 시작"을 누를 수 있다
    //   STARTING  인증 요청을 서버에 보내는 중
    //   PREPARED  TEST_CHANNEL: "KCP 인증창 열기"를 누를 차례
    //   OPENING   KCP 인증창이 열려 결과를 기다리는 중
    //   VERIFIED  가입 입력을 할 수 있다(서버는 가입할 때 인증 결과를 다시 확인한다)
    //   SUBMITTING 가입 요청을 보내는 중
    //   DONE      가입 완료
    //   ERROR     처음부터 다시만 할 수 있다
    //   UNKNOWN   가입 결과를 모른다. 시연 DB 확인 뒤 새로고침만 할 수 있다
    // run: "처음부터 다시"를 누를 때마다 올라간다. 이전 흐름의 늦은 응답은 화면·로그 모두 버린다
    // busy: 서버 요청(CSRF, 인증 시작, 가입)이 진행 중이면 true. 이때는 처음부터 다시도 막는다
    // attempt: 이번 인증 시작 응답에서 받은 값 {id, route, storeId, channelKey}
    var state = {run: 0, phase: "INIT", busy: false, csrfToken: null, attempt: null};

    // ---- 화면 표시 ----

    function render() {
        var phase = state.phase;
        startButton.disabled = !(phase === "READY" || phase === "PREPARED");
        startButton.textContent = phase === "PREPARED" ? "KCP 인증창 열기" : "본인인증 시작";
        var canType = phase === "VERIFIED";
        emailInput.disabled = !canType;
        passwordInput.disabled = !canType;
        signupButton.disabled = !canType;
        // 인증창 대기(OPENING) 중에는 창이 닫혀도 응답이 안 올 수 있으므로 처음부터 다시를 허용한다
        resetButton.disabled = state.busy || phase === "UNKNOWN";
    }

    function setStep(name, stepState, suffix) {
        var badge = document.getElementById("step-" + name);
        // 첫 줄은 단계 이름, 둘째 줄은 상태 코드나 상태 문구
        var text = STEP_LABELS[name];
        if (stepState === "success") {
            text = "✓ " + text;
        }
        if (suffix) {
            text += "\n" + suffix;
        }
        badge.dataset.state = stepState;
        badge.textContent = text;
    }

    function setRoute(route) {
        routeBadge.textContent = route || "경로 확인 전";
        routeBadge.dataset.state = route ? "known" : "unknown";
    }

    function setNotice(text, noticeState) {
        notice.textContent = text;
        notice.dataset.state = noticeState || "info";
    }

    // 요청 ID는 앞 8자만 보여 준다
    function showVerificationId(id) {
        verificationIdText.textContent = "본인인증 요청 ID: " + (id ? id.slice(0, 8) + "…" : "없음");
    }

    function log(text) {
        var time = new Date().toTimeString().slice(0, 8);
        logBox.textContent += time + " " + text + "\n";
        logBox.scrollTop = logBox.scrollHeight;
    }

    function clearAttempt() {
        state.attempt = null;
        showVerificationId(null);
    }

    function isFilled(value) {
        return typeof value === "string" && value.trim().length > 0;
    }

    // ---- 서버 요청 ----

    // 요청만 보낸다. 로그는 호출한 쪽이 run을 비교한 뒤 logResult로 남긴다(이전 흐름의 늦은 응답이 로그에 섞이지 않게)
    async function request(method, path, body) {
        var headers = {};
        if (method !== "GET" && state.csrfToken) {
            headers[CSRF_HEADER] = state.csrfToken;
        }
        if (body !== undefined) {
            headers["Content-Type"] = "application/json";
        }
        var response;
        try {
            response = await fetch(path, {
                method: method,
                credentials: "same-origin",
                headers: headers,
                body: body === undefined ? undefined : JSON.stringify(body)
            });
        } catch (e) {
            return {method: method, path: path, status: 0, json: null};
        }
        var json = null;
        try {
            json = await response.json();
        } catch (e) {
            json = null;
        }
        if (json === null || typeof json !== "object") {
            json = null;
        }
        return {method: method, path: path, status: response.status, json: json};
    }

    // 응답 본문의 오류 코드. 정해진 형식이 아니면 빈 문자열
    function codeOf(result) {
        var code = result.json && result.json.code;
        return typeof code === "string" && CODE_PATTERN.test(code) ? code : "";
    }

    function logResult(result) {
        var code = result.status >= 400 ? codeOf(result) : "";
        var status = result.status ? String(result.status) : "연결 실패";
        log(result.method + " " + result.path + " → " + status + (code ? " " + code : ""));
    }

    // 성공 계약: 기대한 HTTP 상태 + success=true + code=OK + data 객체가 모두 있어야 data를 읽는다
    function successData(result, expectedStatus) {
        var json = result.json;
        if (result.status !== expectedStatus || !json || json.success !== true || json.code !== "OK") {
            return null;
        }
        return json.data && typeof json.data === "object" ? json.data : null;
    }

    function errorFields(result) {
        var fields = [];
        var errors = result.json && Array.isArray(result.json.errors) ? result.json.errors : [];
        errors.forEach(function (error) {
            var field = error && error.field;
            if (typeof field === "string" && FIELD_PATTERN.test(field) && fields.indexOf(field) < 0) {
                fields.push(field);
            }
        });
        return fields;
    }

    function withCode(text, code) {
        return code ? text + " [" + code + "]" : text;
    }

    // ---- 흐름 ----

    // 화면 상태와 로그를 비우고 CSRF 토큰부터 다시 받는다
    async function restart() {
        if (state.busy || state.phase === "UNKNOWN") {
            return;
        }
        var run = ++state.run;
        state.busy = true;
        state.phase = "LOADING";
        state.csrfToken = null;
        clearAttempt();
        emailInput.value = "";
        passwordInput.value = "";
        logBox.textContent = "";
        setRoute(null);
        setNotice("");
        setStep("csrf", "active");
        setStep("start", "pending");
        setStep("verify", "pending");
        setStep("signup", "pending");
        render();

        var result = await request("GET", "/api/auth/csrf");
        if (run !== state.run) {
            return;
        }
        state.busy = false;
        logResult(result);
        var data = successData(result, 200);
        if (data && data.headerName === CSRF_HEADER && isFilled(data.token)) {
            state.csrfToken = data.token;
            state.phase = "READY";
            setStep("csrf", "success", "200");
        } else {
            state.phase = "ERROR";
            setStep("csrf", "failed", result.status ? String(result.status) : "실패");
            setNotice(withCode("보안 토큰을 받지 못했어요. 처음부터 다시 해 주세요", codeOf(result)), "error");
        }
        render();
    }

    // 첫 번째 클릭: 서버에서 새 요청 ID를 받는다. 이전 ID는 서버에서 교체된다
    async function startVerification() {
        if (state.phase !== "READY" || state.busy) {
            return;
        }
        var run = state.run;
        state.busy = true;
        state.phase = "STARTING";
        clearAttempt();
        passwordInput.value = "";
        setRoute(null);
        setNotice("");
        setStep("start", "active");
        setStep("verify", "pending");
        setStep("signup", "pending");
        render();

        var result = await request("POST", "/api/identity-verifications");
        if (run !== state.run) {
            return;
        }
        state.busy = false;
        logResult(result);
        var code = codeOf(result);
        var data = successData(result, 201);

        if (!data || typeof data.identityVerificationId !== "string" || !ID_PATTERN.test(data.identityVerificationId)) {
            setStep("start", "failed", result.status ? String(result.status) : "실패");
            if (result.status === 403 && code === "CSRF_INVALID") {
                state.csrfToken = null;
                state.phase = "ERROR";
                setNotice(withCode("보안 토큰이 만료됐어요. 처음부터 다시를 눌러 주세요", code), "error");
            } else if (result.status === 0) {
                state.phase = "READY";
                setNotice("서버에 연결하지 못했어요. 본인인증 시작을 다시 눌러 주세요", "error");
            } else {
                state.phase = "READY";
                setNotice(withCode("본인인증 요청을 시작하지 못했어요. 다시 눌러 주세요", code), "error");
            }
            render();
            return;
        }

        var id = data.identityVerificationId;
        setStep("start", "success", "201");
        if (data.authRoute === "MOCK" && data.storeId === null && data.channelKey === null) {
            // MOCK: 서버가 상점 ID와 채널 키를 둘 다 null로 준 경우에만 인증창을 건너뛴다
            state.attempt = {id: id, route: "MOCK"};
            state.phase = "VERIFIED";
            setRoute("MOCK");
            showVerificationId(id);
            setStep("verify", "skipped", "MOCK 생략");
            setNotice("MOCK 경로라 인증창 없이 가입할 수 있어요");
        } else if (data.authRoute === "TEST_CHANNEL" && isFilled(data.storeId) && isFilled(data.channelKey)) {
            state.attempt = {id: id, route: "TEST_CHANNEL", storeId: data.storeId, channelKey: data.channelKey};
            state.phase = "PREPARED";
            setRoute("TEST_CHANNEL");
            showVerificationId(id);
            setStep("verify", "active", "창 열기 대기");
            setNotice("KCP 인증창 열기를 눌러 주세요");
        } else {
            // 경로와 값의 조합이 맞지 않으면 어느 쪽으로도 추정하지 않고 가입을 막는다
            state.phase = "READY";
            setStep("verify", "failed", "경로 오류");
            setNotice("인증 경로를 확인하지 못했어요. 가입을 진행할 수 없어요 [ROUTE_MISMATCH]", "error");
        }
        render();
    }

    // 두 번째 클릭: 중간 요청이나 타이머 없이 바로 SDK를 부른다(브라우저가 사용자 클릭으로 인정해야 팝업이 열린다)
    async function openVerificationWindow() {
        if (state.phase !== "PREPARED" || !state.attempt) {
            return;
        }
        var run = state.run;
        var requested = state.attempt;
        var label = "SDK requestIdentityVerification → ";
        state.phase = "OPENING";
        setStep("verify", "active", "인증창 진행 중");
        setNotice("인증창에서 테스트 인증을 진행해 주세요");
        render();

        if (typeof PortOne === "undefined" || typeof PortOne.requestIdentityVerification !== "function") {
            failVerification(label, "SDK_NOT_LOADED", "PortOne SDK를 불러오지 못했어요");
            return;
        }
        var response;
        var threw = false;
        try {
            response = await PortOne.requestIdentityVerification({
                storeId: requested.storeId,
                identityVerificationId: requested.id,
                channelKey: requested.channelKey
            });
        } catch (e) {
            threw = true;
        }
        // 그사이 처음부터 다시를 눌렀다면 이 결과는 화면·로그 어디에도 쓰지 않는다
        if (run !== state.run || state.attempt !== requested) {
            return;
        }
        if (threw) {
            failVerification(label, "SDK_ERROR", "본인인증 창을 열지 못했어요");
            return;
        }
        // 응답이 있고, 오류 코드가 없고, 본인인증 응답이며, 이번에 요청한 ID와 같아야 성공이다
        var completed = response != null
            && response.code === undefined
            && response.transactionType === "IDENTITY_VERIFICATION"
            && response.identityVerificationId === requested.id;
        if (!completed) {
            var code;
            if (response == null) {
                code = "EMPTY_RESPONSE";
            } else if (typeof response.code === "string" && CODE_PATTERN.test(response.code)) {
                code = response.code;
            } else {
                code = "RESULT_MISMATCH";
            }
            failVerification(label, code, "본인인증이 끝나지 않았어요");
            return;
        }
        log(label + "성공");
        state.phase = "VERIFIED";
        setStep("verify", "success");
        setNotice("인증창 절차가 끝났어요. 가입할 때 서버가 인증 결과를 다시 확인해요");
        render();
    }

    // 인증창이 실패하면 이번 요청 ID는 버리고 본인인증 시작부터 다시 하게 한다. SDK 오류 문구 원문은 쓰지 않는다
    function failVerification(label, code, text) {
        log(label + "실패 " + code);
        clearAttempt();
        state.phase = "READY";
        setStep("verify", "failed", "실패");
        setNotice(text + ". 본인인증 시작부터 다시 해 주세요 [" + code + "]", "error");
        render();
    }

    // 본인인증이 끝났거나 MOCK으로 생략된 뒤에만 보낸다. 응답을 판정할 때까지 제출과 처음부터 다시를 잠근다
    async function signup() {
        if (state.phase !== "VERIFIED" || state.busy || !state.attempt) {
            return;
        }
        var run = state.run;
        var attempt = state.attempt;
        state.busy = true;
        state.phase = "SUBMITTING";
        setNotice("");
        setStep("signup", "active");
        render();

        var result = await request("POST", "/api/members", {
            email: emailInput.value,
            password: passwordInput.value,
            identityVerificationId: attempt.id
        });
        if (run !== state.run) {
            return;
        }
        state.busy = false;
        logResult(result);
        var code = codeOf(result);
        var status = result.status;

        if (status === 201) {
            var data = successData(result, 201);
            if (data && Number.isInteger(data.memberId) && data.memberId > 0 && data.identityVerified === true) {
                // 쓴 요청 ID와 비밀번호를 지운다. 다시 가입하려면 처음부터 다시를 누른다
                clearAttempt();
                passwordInput.value = "";
                state.phase = "DONE";
                setStep("signup", "success", "201");
                setNotice("가입 완료(회원 번호 " + data.memberId + ")", "success");
            } else {
                markUnknown(code);
            }
        } else if (status === 400 && code === "INVALID_INPUT") {
            var fields = errorFields(result);
            setStep("signup", "failed", "400");
            if (fields.indexOf("identityVerificationId") >= 0) {
                clearAttempt();
                state.phase = "READY";
                setStep("verify", "failed", "실패");
                setNotice(withCode("본인인증 요청이 올바르지 않아요. 본인인증 시작부터 다시 해 주세요", code), "error");
            } else {
                // 이메일·비밀번호만 고치면 같은 요청 ID로 다시 제출할 수 있다
                state.phase = "VERIFIED";
                setNotice(withCode("입력값을 확인해 주세요" + (fields.length ? "(" + fields.join(", ") + ")" : ""), code), "error");
            }
        } else if (status === 403 && code === "CSRF_INVALID") {
            state.csrfToken = null;
            clearAttempt();
            passwordInput.value = "";
            state.phase = "ERROR";
            setStep("signup", "failed", "403");
            setNotice(withCode("보안 토큰이 만료됐어요. 처음부터 다시를 눌러 주세요", code), "error");
        } else if (status === 409 && code === "MEMBER_ALREADY_EXISTS") {
            // 이메일과 DI 중 무엇이 겹쳤는지는 알려 주지 않는다. 이메일을 고쳐 다시 제출할 수 있다
            state.phase = "VERIFIED";
            setStep("signup", "failed", "409");
            setNotice(withCode("이미 가입된 회원 정보가 있습니다. 이메일을 확인해 주세요.", code), "error");
        } else if (status === 409 && code === "IDENTITY_VERIFICATION_INVALID") {
            // 이 요청 ID로는 더 가입할 수 없다. 본인인증부터 다시 한다
            clearAttempt();
            passwordInput.value = "";
            state.phase = "READY";
            setStep("signup", "failed", "409");
            setStep("verify", "failed", "실패");
            setNotice(withCode("본인인증을 다시 해 주세요", code), "error");
        } else if (status === 503 && code === "IDENTITY_PROVIDER_UNAVAILABLE") {
            // 외부 조회만 실패했다. 같은 요청 ID로 직접 다시 누를 수 있다(자동 재시도·MOCK 전환 없음)
            state.phase = "VERIFIED";
            setStep("signup", "failed", "503");
            setNotice(withCode("인증 결과를 조회하지 못했어요. 잠시 뒤 가입하기를 다시 눌러 주세요", code), "error");
        } else {
            markUnknown(code);
        }
        render();
    }

    // 연결 끊김·500·본문 유실·해석 불가·성공 계약 불일치: 저장됐는지 모른다. 다시 보내지 않는다
    function markUnknown(code) {
        state.phase = "UNKNOWN";
        passwordInput.value = "";
        setStep("signup", "failed", "결과 불명");
        setNotice(withCode("가입 결과를 확인하지 못했습니다. 시연 DB에서 저장 여부를 확인해 주세요."
            + " 저장되지 않았으면 페이지를 새로고침해 다시 시작해 주세요", code), "error");
    }

    // 첫 클릭과 두 번째 클릭이 같은 버튼이다. 단계에 따라 하는 일이 다르다
    startButton.addEventListener("click", function () {
        if (state.phase === "PREPARED") {
            openVerificationWindow();
        } else {
            startVerification();
        }
    });
    resetButton.addEventListener("click", restart);
    form.addEventListener("submit", function (event) {
        event.preventDefault();
        signup();
    });

    render();
    restart();
})();
