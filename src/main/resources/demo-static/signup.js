// 가입 시연 흐름: CSRF 토큰 → 본인인증 시작 → 인증창(TEST_CHANNEL만) → 가입
// 비밀번호, CSRF 토큰, 상점 ID, 채널 키, PortOne 응답 원문은 화면과 로그에 쓰지 않는다
(function () {
    "use strict";

    var CSRF_HEADER = "X-XSRF-TOKEN";
    var STEP_LABELS = {csrf: "CSRF", start: "인증 요청", verify: "본인인증", signup: "가입"};

    var form = document.getElementById("signup-form");
    var emailInput = document.getElementById("email");
    var passwordInput = document.getElementById("password");
    var routeBadge = document.getElementById("route-badge");
    var verificationIdText = document.getElementById("verification-id");
    var notice = document.getElementById("notice");
    var logBox = document.getElementById("log");

    // run: "처음부터 다시"를 누를 때마다 올라간다. 이전 흐름의 늦은 응답은 버린다
    var state = {run: 0, busy: false, csrfToken: null, verificationId: null, verified: false};

    // ---- 화면 표시 ----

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

    // ---- 서버 요청 ----

    // 응답 본문에서 화면에 쓰는 것은 code와 errors[].field뿐이다. 로그에는 상태 코드와 오류 code만 남긴다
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
            log(method + " " + path + " → 연결 실패");
            return {status: 0, body: {}};
        }
        var json = {};
        try {
            json = await response.json();
        } catch (e) {
            json = {};
        }
        var errorCode = response.ok ? "" : (typeof json.code === "string" ? json.code : "");
        log(method + " " + path + " → " + response.status + (errorCode ? " " + errorCode : ""));
        return {status: response.status, body: json || {}};
    }

    // 상태 코드와 오류 code를 사용자 문구로 바꾼다. code가 있으면 항상 함께 보여 준다
    function messageFor(result) {
        var status = result.status;
        var code = typeof result.body.code === "string" ? result.body.code : "";
        var text;
        if (status === 0) {
            return "서버에 연결하지 못했어요";
        }
        if (status === 400) {
            var fields = [];
            (Array.isArray(result.body.errors) ? result.body.errors : []).forEach(function (error) {
                if (error && error.field && fields.indexOf(error.field) < 0) {
                    fields.push(error.field);
                }
            });
            text = "입력값을 확인해 주세요" + (fields.length ? "(" + fields.join(", ") + ")" : "");
        } else if (status === 403 && code === "CSRF_INVALID") {
            text = "보안 토큰이 만료됐어요. 처음부터 다시 해 주세요";
        } else if (status === 409 && code === "MEMBER_ALREADY_EXISTS") {
            text = "이미 가입한 사람이에요";
        } else if (status === 409 && code === "IDENTITY_VERIFICATION_INVALID") {
            text = "본인인증을 다시 해 주세요";
        } else if (status === 500) {
            text = "서버 오류가 났어요. 잠시 뒤 다시 시도해 주세요";
        } else if (status === 503) {
            text = "본인인증 확인이 잠시 안 돼요. 다시 시도해 주세요";
        } else {
            text = "알 수 없는 오류(" + status + ")";
        }
        return code ? text + " [" + code + "]" : text;
    }

    // ---- 흐름 ----

    // 화면 상태와 로그를 비우고 CSRF 토큰부터 다시 받는다
    async function restart() {
        var run = ++state.run;
        state.busy = true;
        state.csrfToken = null;
        state.verificationId = null;
        state.verified = false;

        form.reset();
        logBox.textContent = "";
        setRoute(null);
        showVerificationId(null);
        setNotice("");
        setStep("csrf", "active");
        setStep("start", "pending");
        setStep("verify", "pending");
        setStep("signup", "pending");

        var result = await request("GET", "/api/auth/csrf");
        if (run !== state.run) {
            return;
        }
        state.busy = false;
        var token = result.body.data && result.body.data.token;
        if (result.status === 200 && token) {
            state.csrfToken = token;
            setStep("csrf", "success", "200");
        } else {
            setStep("csrf", "failed", result.status ? String(result.status) : "실패");
            setNotice(messageFor(result), "error");
        }
    }

    // 누를 때마다 새 요청 ID를 받는다. 이전 ID는 버린다
    async function startVerification() {
        if (state.busy) {
            return;
        }
        if (!state.csrfToken) {
            setNotice("보안 토큰을 받지 못했어요. 처음부터 다시 해 주세요", "error");
            return;
        }
        var run = state.run;
        state.busy = true;
        state.verificationId = null;
        state.verified = false;
        showVerificationId(null);
        setNotice("");
        setStep("start", "active");
        setStep("verify", "pending");
        setStep("signup", "pending");

        var result = await request("POST", "/api/identity-verifications");
        if (run !== state.run) {
            return;
        }
        var data = result.body.data;
        if (result.status !== 201 || !data || !data.identityVerificationId) {
            state.busy = false;
            setStep("start", "failed", result.status ? String(result.status) : "실패");
            setNotice(messageFor(result), "error");
            return;
        }
        state.verificationId = data.identityVerificationId;
        setStep("start", "success", "201");
        setRoute(data.authRoute);
        showVerificationId(state.verificationId);

        // 상점 ID나 채널 키가 없으면 MOCK이다. 인증창을 띄우지 않는다
        if (!data.storeId || !data.channelKey) {
            state.verified = true;
            state.busy = false;
            setStep("verify", "skipped", "MOCK 생략");
            setNotice("MOCK 경로라 인증창 없이 가입할 수 있어요");
            return;
        }

        setStep("verify", "active");
        var outcome = await openVerificationWindow(data);
        if (run !== state.run) {
            return;
        }
        state.busy = false;
        if (outcome.ok) {
            state.verified = true;
            setStep("verify", "success");
            setNotice("본인인증을 마쳤어요. 가입하기를 눌러 주세요");
        } else {
            setStep("verify", "failed", "실패");
            setNotice(outcome.message, "error");
        }
    }

    // PortOne 인증창. 응답에 code가 있으면 실패다. 로그에는 code만 남기고 message는 화면에만 쓴다
    async function openVerificationWindow(data) {
        var label = "SDK requestIdentityVerification → ";
        if (typeof PortOne === "undefined") {
            log(label + "실패 SDK_NOT_LOADED");
            return {ok: false, message: "PortOne SDK를 불러오지 못했어요 [SDK_NOT_LOADED]"};
        }
        var response;
        try {
            response = await PortOne.requestIdentityVerification({
                storeId: data.storeId,
                identityVerificationId: data.identityVerificationId,
                channelKey: data.channelKey
            });
        } catch (e) {
            log(label + "실패 SDK_ERROR");
            return {ok: false, message: "본인인증 창을 열지 못했어요 [SDK_ERROR]"};
        }
        if (response && response.code) {
            log(label + "실패 " + response.code);
            var detail = response.message ? ": " + response.message : "";
            return {ok: false, message: "본인인증에 실패했어요" + detail + " [" + response.code + "]"};
        }
        log(label + "성공");
        return {ok: true};
    }

    // 본인인증이 끝났거나 MOCK으로 생략된 뒤에만 요청을 보낸다
    async function signup() {
        if (state.busy) {
            return;
        }
        if (!state.verified || !state.verificationId) {
            setNotice("본인인증을 먼저 해 주세요", "error");
            return;
        }
        var run = state.run;
        state.busy = true;
        setNotice("");
        setStep("signup", "active");

        var result = await request("POST", "/api/members", {
            email: emailInput.value,
            password: passwordInput.value,
            identityVerificationId: state.verificationId
        });
        if (run !== state.run) {
            return;
        }
        state.busy = false;

        if (result.status === 201) {
            // 쓴 요청 ID는 버린다. 다시 가입하려면 본인인증부터 한다
            state.verified = false;
            state.verificationId = null;
            passwordInput.value = "";
            setStep("signup", "success", "201");
            setNotice("가입 완료", "success");
            return;
        }

        setStep("signup", "failed", result.status ? String(result.status) : "실패");
        setNotice(messageFor(result), "error");
        if (result.status === 409 && result.body.code === "IDENTITY_VERIFICATION_INVALID") {
            // 이 요청 ID로는 더 가입할 수 없다. 본인인증부터 다시 한다
            state.verified = false;
            state.verificationId = null;
            showVerificationId(null);
            setStep("verify", "failed", "실패");
        }
    }

    document.getElementById("start-button").addEventListener("click", startVerification);
    document.getElementById("reset-button").addEventListener("click", restart);
    form.addEventListener("submit", function (event) {
        event.preventDefault();
        signup();
    });

    restart();
})();
