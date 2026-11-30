## 배경

- Linear SHI-224 "소셜 로그인 콜백 실패 시 FE로 리다이렉트". 운영 배포 전 점검에서 나온 버그다.
- 작업 유형: **동작 변경 + 버그 수정**. 콜백 실패의 응답 형태(JSON → 302 리다이렉트)를 바꾸므로 기존 state 거부 테스트 4개의 단정이 바뀐다(GOAL 3). 나머지 기존 단정은 유지한다.
- 재현 상태·값:
  - 엔드포인트: `GET /api/v1/auth/{provider}/callback` (`AuthController.callback`). 소셜(카카오)이 브라우저를 **최상위 이동**으로 보내는 주소다.
  - 성공은 `app.frontend-redirect-uri`(운영 `https://shineunsigan.com/auth/callback`, 로컬 `.env`의 `FRONTEND_REDIRECT_URI` = `http://localhost:3000/auth/callback`)로 302다.
  - 실패는 모두 `GlobalExceptionHandler`가 JSON 봉투로 끝내, 브라우저 주소창이 `api.shineunsigan.com/...`에 멈춘 채 JSON이 뜬다. 사용자가 앱으로 돌아갈 수 없다.
  - 대표 재현: 카카오 동의 화면에서 "취소" → `GET /api/v1/auth/kakao/callback?error=access_denied&error_description=User%20denied%20access&state=<유효 state>` (code 없음) → 지금은 `code`가 필수 `@RequestParam`이라 **400 `INVALID_REQUEST` JSON**.

### 지금 콜백이 낼 수 있는 실패 (코드에서 찾은 전체 목록)

| # | 상황 | 지금 나는 곳 | 지금 응답 |
|---|---|---|---|
| 1 | `code` 없음(카카오 "취소" `error=access_denied`, 그 밖의 카카오 `error=...`, 손으로 만든 주소) | Spring 인자 바인딩(`MissingServletRequestParameterException`) | 400 `INVALID_REQUEST` |
| 2 | 모르는 provider 문자열(`/google/callback`) | `StringToSocialProviderConverter`의 `valueOf` 실패 → 타입 변환 예외 | 400 `INVALID_REQUEST` |
| 3 | state 쿼리 없음·쿠키 없음(10분 만료, 다른 브라우저)·불일치(다른 탭에서 새 로그인) | `AuthController.requireMatchingState` | 401 `INVALID_OAUTH_STATE` |
| 4 | enum에는 있지만 어댑터가 없는 provider(`naver`, `apple`) | `SocialLoginFacade.socialLoginPort` | 400 `UNSUPPORTED_SOCIAL_PROVIDER` |
| 5 | 인가 코드 교환 실패(재사용·만료·위조, 카카오 4xx/5xx·연결 실패, 응답에 access token 없음) | `KakaoSocialLoginAdapter.requestToken`·`extractAccessToken` | 401 `INVALID_SOCIAL_CODE` |
| 6 | 카카오 사용자 정보 조회 실패(호출 실패, 응답에 id 없음) | `KakaoSocialLoginAdapter.fetchUserInfo` | 500 `SOCIAL_USER_FETCH_FAILED` |
| 7 | 예상하지 못한 예외(DB 조회 `findIdBySocialAccount`, Redis 가입 세션 저장 `RedisSignUpSessionAdapter.save`, refresh 저장 `TokenIssuer` → `RefreshTokenStorePort.save`, JWT 발급) | `GlobalExceptionHandler.handleException`(error 로그) | 500 `INTERNAL_ERROR` |

- "탈퇴 등으로 로그인 불가한 계정"은 콜백의 실패가 아니다. `UserSocialAccountRepositoryImpl.findByProviderAndProviderUserId`가 삭제되지 않은 소셜 계정만 찾아, 탈퇴한 사람의 콜백은 신규 가입(`?signUp=true`)으로 간다. 이번에 바꾸지 않는다(비목표).

### 형식 결정 (권장안, spec이 정함)

- **실패 주소: `{frontend-redirect-uri}?error=<코드>`, 302.** 성공과 같은 FE 경로에 쿼리 이름 `error` 하나만 붙인다. FE의 `/auth/callback` 화면이 `error`가 있으면 실패, 없으면 지금처럼 `signUp`으로 분기한다. OAuth 표준 콜백의 `error` 쿼리와 같은 이름이라 읽는 사람이 바로 안다.
- **값은 지금 JSON 응답이 실었을 `code`(ErrorCode 이름)를 그대로 쓰고, "사용자 취소"만 새 코드로 구분한다.**
  - `SOCIAL_LOGIN_CANCELED`: state가 맞고 카카오가 `error=access_denied`를 보냈다(동의 화면에서 취소). FE는 오류 문구 없이 로그인 화면으로 돌려보내면 된다. 다른 실패와 화면 행동이 달라 구분한다.
  - `INVALID_OAUTH_STATE`: 표의 3.
  - `INVALID_SOCIAL_CODE`: 표의 5, 그리고 state가 맞는데 `error`가 `access_denied` 아닌 값이거나 `code`가 없는 경우(표의 1 중 취소 아님). 모두 "소셜 쪽 인증이 끝나지 않음"이다.
  - `UNSUPPORTED_SOCIAL_PROVIDER`: 표의 2·4. 모르는 문자열도 400 `INVALID_REQUEST`가 아니라 이 코드로 묶는다. 콜백에서는 둘 다 "이 provider로 로그인할 수 없음"이다.
  - `SOCIAL_USER_FETCH_FAILED`: 표의 6.
  - `INTERNAL_ERROR`: 표의 7.
  - 근거: 이미 FE 문서(`docs/api-guide.md` 인증 코드 표)에 있는 이름이라 FE가 새로 배울 것이 취소 하나뿐이다. 새 정보가 드러나지 않는다(지금 JSON이 이미 같은 코드를 준다). 값이 enum 이름(`[A-Z_]`)뿐이라 인코딩 문제도 없다.
- **반사 금지**: 소셜이 보낸 `error`·`error_description` 등 요청 값은 Location에 넣지 않는다. 값은 위 고정 목록에서만 고른다. `error`는 `access_denied`인지 비교하는 데만 쓰고 `error_description`은 읽지 않는다. 리다이렉트 대상은 설정값(`app.frontend-redirect-uri`)뿐이라 오픈 리다이렉트도 생기지 않는다.
- **판정 순서: state 대조가 항상 먼저다.** state가 맞지 않으면 다른 무엇(취소·provider·code)도 보지 않고 `INVALID_OAUTH_STATE`다. 지금 순서(`requireMatchingState` → 인증)를 그대로 넓힌 것이고, 아래 쿠키 정책이 이 순서에 기댄다.
- **state 쿠키(`oauthState`)**:
  - state가 **맞은 뒤의 실패**(취소·`INVALID_SOCIAL_CODE`·`UNSUPPORTED_SOCIAL_PROVIDER`·`SOCIAL_USER_FETCH_FAILED`·`INTERNAL_ERROR`)는 성공과 같이 **지운다**. 그 state의 로그인 시도는 끝났고, 다시 하려면 `authorize`가 새 state를 심는다.
  - **`INVALID_OAUTH_STATE`면 건드리지 않는다**(지금과 같다). 쿠키는 다른 시도의 것일 수 있다. 예: 탭 A로 시작 → 탭 B로 다시 시작(쿠키 = B) → 탭 A의 콜백이 불일치로 도착. 여기서 지우면 아직 진행 중인 탭 B까지 실패한다. 공격자가 보낸 엉뚱한 콜백 링크로 피해자의 진행 중 로그인을 끊을 수 있게 되는 것도 막는다.
- 이 결정은 사용자 승인 단계에서 바꿀 수 있다. 바꾸면 GOAL 1·2·3·4의 기대 값도 함께 바꾼다.

## 환경

- 워크트리: `C:\Users\ks\nss\dev\snsg-be\wt-SHI-224` (브랜치 `fix/SHI-224-social-callback-failure-redirect`, 베이스 `1e29a3d`)
- 메인 작업 디렉터리 `C:\Users\ks\nss\dev\snsg-be\snsg-be`는 읽기만 한다. 워크트리 밖 파일은 고치지 않는다.
- 셸은 PowerShell이 기본이고 Bash도 쓸 수 있다. 아래 검증 명령은 Bash 문법이다. `&&`는 PowerShell 5.1에서 동작하지 않는다.
- `AuthControllerTest`는 `@WebMvcTest`(필터 끔)라 DB·Redis가 필요 없다. 기대 Location의 `http://localhost:3000/auth/callback`은 워크트리 `snsg/.env`의 `FRONTEND_REDIRECT_URI`에서 온다(기존 성공 테스트가 이미 이 값으로 단정한다).
- `OpenApiSpecTest`는 `@SpringBootTest`라 로컬 Docker 컨테이너 `snsg-postgres`·`snsg-redis`가 떠 있어야 한다. 꺼져 있으면 실패한다(skip이 아니다). `docker ps`로 확인하고 없으면 `docker start snsg-postgres snsg-redis`. DB·Redis·8080은 모든 워크트리가 공유하므로 다른 워크트리가 테스트 중이면 기다린다. 그래도 실패하면 코드를 고치지 말고 멈춰서 보고한다.
- 이 작업은 마이그레이션·새 환경변수가 없다.
- spec 단계에서는 Gradle을 돌리지 않았다. 베이스의 `AuthControllerTest`·`OpenApiSpecTest` 통과 여부는 implement가 수정 전에 먼저 돌려 확인한다. 베이스에서 실패하면 고치지 말고 보고한다.

## GOAL

1. 콜백의 모든 실패가 JSON이 아니라 FE 주소로 302 리다이렉트되고, Location은 **정확히** `http://localhost:3000/auth/callback?error=<코드>`다(소셜이 보낸 문자열이 실리지 않는다). 실패 응답은 `refreshToken`·`signUpToken` 쿠키를 심지 않는다. `AuthControllerTest`(`@WebMvcTest`, `SocialLoginFacade` mock)에 아래 경우를 그 값 그대로 단정하는 테스트가 있다.
   - (a) 취소: 맞는 state(쿼리·쿠키 같음) + `error=access_denied` + `error_description=<script>alert(1)</script>` + `code` 없음 → `?error=SOCIAL_LOGIN_CANCELED`, `socialLoginFacade.authenticate` 호출 없음
   - (b) 맞는 state + `error=evil%22%3E` 같은 `access_denied` 아닌 값 + `code` 없음 → `?error=INVALID_SOCIAL_CODE`, `authenticate` 호출 없음
   - (c) 맞는 state + `error`·`code` 모두 없음 → `?error=INVALID_SOCIAL_CODE`, `authenticate` 호출 없음
   - (d) 맞는 state + `code=code`, `authenticate`가 `BusinessException(AuthErrorCode.INVALID_SOCIAL_CODE)` → `?error=INVALID_SOCIAL_CODE`
   - (e) 맞는 state + `code=code`, `authenticate`가 `BusinessException(AuthErrorCode.SOCIAL_USER_FETCH_FAILED)` → `?error=SOCIAL_USER_FETCH_FAILED`
   - (f) 맞는 state + `/api/v1/auth/naver/callback?code=code`, `authenticate`가 `BusinessException(AuthErrorCode.UNSUPPORTED_SOCIAL_PROVIDER)` → `?error=UNSUPPORTED_SOCIAL_PROVIDER`
   - (g) 맞는 state + `/api/v1/auth/google/callback?code=code`(모르는 provider) → `?error=UNSUPPORTED_SOCIAL_PROVIDER`, `authenticate` 호출 없음
   - (h) 맞는 state + `code=code`, `authenticate`가 `RuntimeException`(예상하지 못한 예외) → `?error=INTERNAL_ERROR`
   - 검증: `cd /c/Users/ks/nss/dev/snsg-be/wt-SHI-224/snsg && ./gradlew cleanTest test --tests '*AuthControllerTest'` → BUILD SUCCESSFUL, 실패 0, 실행 32개 이상(베이스 24개 + 위 8경우)
2. state 쿠키 정책: state가 맞은 뒤의 실패(GOAL 1의 (a)~(h) 전부)는 `oauthState` 쿠키를 Max-Age 0으로 지운다. state가 맞지 않는 실패(GOAL 3)는 `oauthState` 쿠키를 응답에 싣지 않는다(지우지도, 새로 심지도 않는다). 두 쪽 모두 `AuthControllerTest`에서 단정한다(GOAL 1의 각 테스트에 `cookie().maxAge(OAUTH_STATE, 0)`, GOAL 3의 공통 단정에 `cookie().doesNotExist(OAUTH_STATE)` 또는 같은 뜻).
   - 검증: GOAL 1과 같은 명령 → BUILD SUCCESSFUL, 실패 0
3. 기존 state 거부 테스트 4개(`callbackWithoutStateIsRejected`, `callbackWithoutStateQueryIsRejected`, `callbackWithoutStateCookieIsRejected`, `callbackWithMismatchedStateIsRejected`)와 공통 단정 `expectInvalidOAuthState`의 단정만 아래처럼 바꾼다. 요청 값(쿼리·쿠키)은 바꾸지 않는다.
   - 바뀌기 전: `status().isUnauthorized()`, `jsonPath("$.code").value("INVALID_OAUTH_STATE")`
   - 바뀐 뒤: `status().isFound()`, `header().string("Location", "http://localhost:3000/auth/callback?error=INVALID_OAUTH_STATE")`
   - 그대로 둘 단정: `refreshToken`·`signUpToken` 쿠키 없음, `socialLoginFacade.authenticate` 호출 없음
   - 이 4개 테스트의 `@DisplayName` 줄은 새 동작에 맞게 고쳐도 된다(예: "401 INVALID_OAUTH_STATE" → "INVALID_OAUTH_STATE로 FE에 리다이렉트"). 메서드 이름과 요청 값은 바꾸지 않는다.
   - 추가로, 맞지 않는 state + `error=access_denied`(code 없음)도 `?error=INVALID_OAUTH_STATE`인 테스트가 있다(state 대조가 취소 판정보다 먼저).
   - 나머지 기존 테스트(authorize, 성공 콜백 2개, 가입·재발급·로그아웃)의 단정은 그대로다.
   - 검증: GOAL 1과 같은 명령 → BUILD SUCCESSFUL, 실패 0
   - 검증: `cd /c/Users/ks/nss/dev/snsg-be/wt-SHI-224 && git diff --staged -U0 -- snsg/src/test/java/com/shineunsigan/snsg/auth/presentation/AuthControllerTest.java | grep -E '^-' | grep -vE '^---'` → 지워지는 줄은 다음뿐이다. 위 "바뀌기 전" 두 단정, 그 때문에 쓰지 않게 된 import·메서드 시그니처 줄, 위 4개 테스트의 `@DisplayName` 줄(최대 4줄, 각각 바로 아래 줄이 그 테스트의 `void <메서드 이름>()` 선언). 다른 테스트의 단정 줄·`@DisplayName` 줄과 요청 값(`.param`·`.cookie`) 줄은 없다
   - 검증: `cd /c/Users/ks/nss/dev/snsg-be/wt-SHI-224 && git diff --staged -U0 -- snsg/src/test/java/com/shineunsigan/snsg/auth/presentation/AuthControllerTest.java | grep -E '^-' | grep -vE '^---' | grep -cE '\.param\(|\.cookie\('` → `0`
   - 검증: `cd /c/Users/ks/nss/dev/snsg-be/wt-SHI-224 && git diff --staged -U0 -- snsg/src/test/java/com/shineunsigan/snsg/auth/presentation/AuthControllerTest.java | grep -cE '^-\s*@DisplayName'` → 4 이하. 바뀐 `@DisplayName`은 모두 위 4개 테스트의 것이다(`grep -A1 -E '^\s*@DisplayName' snsg/src/test/java/com/shineunsigan/snsg/auth/presentation/AuthControllerTest.java`로 바로 아래 메서드 이름을 대조)
4. 콜백의 OpenAPI 설명이 새 계약을 담고 `docs/openapi.yaml`이 코드와 같다. 콜백 경로의 응답에 `"401"`이 더는 없고, 설명에 `?error=` 형식과 `SOCIAL_LOGIN_CANCELED`가 있다.
   - 검증: `cd /c/Users/ks/nss/dev/snsg-be/wt-SHI-224/snsg && ./gradlew cleanTest test --tests '*OpenApiSpecTest'` → BUILD SUCCESSFUL, 실패 0
   - 검증: `cd /c/Users/ks/nss/dev/snsg-be/wt-SHI-224 && sed -n '/\/api\/v1\/auth\/{provider}\/callback:/,/security: \[\]/p' docs/openapi.yaml | grep -c '"401"'` → `0`
   - 검증: `cd /c/Users/ks/nss/dev/snsg-be/wt-SHI-224 && sed -n '/\/api\/v1\/auth\/{provider}\/callback:/,/security: \[\]/p' docs/openapi.yaml | grep -c 'SOCIAL_LOGIN_CANCELED'` → 1 이상
5. FE 문서 `docs/api-guide.md`가 새 계약을 적는다: 로그인 흐름에 실패 주소 `{FE_URL}/auth/callback?error=<코드>`, 코드 여섯 개(`SOCIAL_LOGIN_CANCELED`, `INVALID_OAUTH_STATE`, `INVALID_SOCIAL_CODE`, `UNSUPPORTED_SOCIAL_PROVIDER`, `SOCIAL_USER_FETCH_FAILED`, `INTERNAL_ERROR`)마다 뜻과 화면에서 할 일. "JSON으로 끝난다"는 옛 문장이 없다.
   - 검증: `cd /c/Users/ks/nss/dev/snsg-be/wt-SHI-224 && grep -c 'auth/callback?error=' docs/api-guide.md` → 1 이상
   - 검증: `cd /c/Users/ks/nss/dev/snsg-be/wt-SHI-224 && for c in SOCIAL_LOGIN_CANCELED INVALID_OAUTH_STATE INVALID_SOCIAL_CODE UNSUPPORTED_SOCIAL_PROVIDER SOCIAL_USER_FETCH_FAILED; do printf '%s ' "$c"; grep -c "$c" docs/api-guide.md; done` → 다섯 줄 모두 1 이상
   - 검증: `cd /c/Users/ks/nss/dev/snsg-be/wt-SHI-224 && grep -n 'JSON)로 끝난다' docs/api-guide.md` → 출력 없음
6. 변경은 아래 경로 안에만 있다.
   - 허용 목록: `snsg/src/main/java/com/shineunsigan/snsg/auth/presentation/` 아래 파일, `snsg/src/main/java/com/shineunsigan/snsg/auth/domain/exception/AuthErrorCode.java`, `snsg/src/test/java/com/shineunsigan/snsg/auth/presentation/AuthControllerTest.java`, `docs/openapi.yaml`, `docs/api-guide.md`, `.claude/tasks/SHI-224/task.md`, 그리고 refine-docs 단계가 고치는 `.claude/rules/*.md`
   - 검증: `cd /c/Users/ks/nss/dev/snsg-be/wt-SHI-224 && git diff --staged --name-only | grep -vE '^snsg/src/main/java/com/shineunsigan/snsg/auth/presentation/[A-Za-z/]+\.java$|^snsg/src/main/java/com/shineunsigan/snsg/auth/domain/exception/AuthErrorCode\.java$|^snsg/src/test/java/com/shineunsigan/snsg/auth/presentation/AuthControllerTest\.java$|^docs/(openapi\.yaml|api-guide\.md)$|^\.claude/tasks/SHI-224/task\.md$|^\.claude/rules/[a-z-]+\.md$'` → 출력 없음
   - 검증: `cd /c/Users/ks/nss/dev/snsg-be/wt-SHI-224 && git status --short` → 모든 경로가 워크트리 안, 미스테이징·미추적 파일 없음

## 비목표

- `GET /api/v1/auth/{provider}/authorize`의 실패(모르는 provider 400, NAVER·APPLE 400 `UNSUPPORTED_SOCIAL_PROVIDER`)는 바꾸지 않는다. 같은 최상위 이동이라 같은 문제가 있지만 이슈 범위가 콜백이다. 필요하면 별도 이슈로 한다.
- `GlobalExceptionHandler`·`common/web`은 고치지 않는다. 콜백 전용 처리는 auth presentation 안에서 한다(전역 동작이 바뀌면 다른 API의 JSON 계약이 흔들린다).
- `SocialLoginFacade`·`KakaoSocialLoginAdapter`·application·infrastructure 계층은 고치지 않는다. 실패를 내는 쪽은 그대로 두고 콜백이 받는 방식만 바꾼다.
- 탈퇴한 사용자의 소셜 로그인이 신규 가입으로 가는 동작은 바꾸지 않는다(배경 참고).
- 다른 엔드포인트(가입·재발급·로그아웃)의 JSON 응답과 그 테스트는 바꾸지 않는다.
- 카카오의 `error_description`·그 밖의 쿼리를 로그에 남기는 기능을 더하지 않는다.
- `docs/openapi-admin.yaml`이 재생성 뒤 줄바꿈만 달라져 `M`이면 `git checkout -- docs/openapi-admin.yaml`로 되돌린다(`.claude/rules/api.md` 문서 절).
- `StringToSocialProviderConverter`의 javadoc 중 "아는 값이 아니면 400 INVALID_REQUEST"는 콜백 밖(authorize)에서 여전히 참이므로, 콜백 처리 방식 때문에 틀린 문장이 되는 경우에만 고친다.
- 눈에 띄는 다른 스타일 문제(import 순서 등)는 그대로 둔다.

## 제약

- 패키지 구조는 `.claude/rules/package-structure.md`, presentation·문서 규칙은 `.claude/rules/api.md`(토큰과 쿠키 절의 소셜 로그인 항목, 문서 절)를 따른다.
- 테스트는 `.claude/rules/testing.md`를 따른다. 새 테스트는 기존 `AuthControllerTest`의 방식(`@WebMvcTest` + `SocialLoginFacade` mock, `callbackWithMatchingState` 같은 요청 헬퍼)을 따른다. 테스트는 원래 코드와 별도 커밋 대상이므로 스테이징만 하고 커밋 분리는 오케스트레이터에 맡긴다.
- Location의 `error` 값은 고정 코드 목록에서만 만든다. 요청 파라미터·헤더·예외 메시지를 Location에 넣지 않는다. 리다이렉트 대상 주소는 `app.frontend-redirect-uri` 설정값뿐이다.
- state 대조는 지금처럼 상수 시간 비교(`MessageDigest.isEqual`)를 유지하고, 다른 판정보다 먼저 한다.
- `BusinessException`이 아닌 예상하지 못한 예외를 `INTERNAL_ERROR`로 리다이렉트할 때도 지금 `GlobalExceptionHandler.handleException`처럼 예외(스택 포함)를 error 로그로 남긴다. 조용히 삼키지 않는다. 로그에 인가 코드·state·토큰 값은 넣지 않는다.
- 스펙 재생성은 구현이 한다: `cd snsg && OPENAPI_UPDATE=true ./gradlew test --tests '*OpenApiSpecTest'`. `docs/openapi.yaml`은 API를 바꾼 코드와 같은 커밋에 들어가야 한다(`.claude/rules/api.md` 문서 절).
- 들여쓰기 4칸 공백. 임시 파일은 세션 스크래치패드에 두고 워크트리에 남기지 않는다(`.claude/rules/temp-files.md`).
- 커밋·push·PR은 하지 않는다. 스테이징까지만 한다(`.claude/rules/git-workflow.md` 3번).
- 요청에 없는 수정은 하지 않는다. 각 GOAL 항목이 요구하는 것만 건드린다.

## 참고

- 구현 제안(형태는 구현에 맡긴다):
  - `code`를 `required = false`로 받고, 소셜이 보내는 `error` 쿼리를 `required = false`로 받는다(`error_description`은 받지 않는다).
  - 모르는 provider는 경로 변수 변환이 컨트롤러 메서드 전에 실패한다. 콜백만 `String`으로 받아 직접 바꾸거나, 콜백 전용으로 좁힌 처리 등 방법은 구현이 정한다. 단 `@ExceptionHandler`를 `AuthController`에 두면 가입·재발급 등 같은 컨트롤러의 다른 엔드포인트 JSON 응답까지 바뀌므로 그렇게 하지 않는다(비목표).
  - 실패 Location은 `frontendRedirectUri + "?error=" + 코드` 또는 `UriComponentsBuilder`. 지금 성공 분기의 `?signUp=true`와 같은 방식이면 된다.
  - 취소 코드 `SOCIAL_LOGIN_CANCELED`를 `AuthErrorCode`에 더할지(예: `ErrorType.UNAUTHENTICATED`, 메시지 "소셜 로그인을 취소했습니다.")는 구현이 정한다. 콜백이 리다이렉트 값으로만 쓰면 상수로 두어도 된다. 더한다면 다른 곳에서 던지지 않는다.
- "수정 전에는 JSON이었다"는 implement가 GOAL 1의 새 테스트를 수정 전 코드로 먼저 돌려 실패를 확인하고 보고한다(GOAL에 넣지 않음).
- refine-docs가 고칠 rules: `.claude/rules/api.md` 토큰과 쿠키 절의 "기존 콜백 오류(`INVALID_SOCIAL_CODE`)처럼 FE로 리다이렉트하지 않고 JSON으로 끝난다. 성공(302)에서만 state 쿠키를 지우고 실패에서는 두어 수명으로 사라지게 한다"(82행)가 이번 변경으로 틀린 문장이 된다.
- FE 영향: FE `/auth/callback` 화면이 `error` 쿼리를 읽어야 한다. FE 저장소는 우리가 고치지 않고 `docs/api-guide.md`로만 전한다(CLAUDE.md).
- 카카오 문서 기준 사용자가 동의 화면에서 취소하면 `error=access_denied`(그리고 `error_description`, `state`)로 redirect_uri를 부른다. 다른 `error` 값은 `INVALID_SOCIAL_CODE`로 묶는다.
- 따라 할 기존 코드
  - 흐름(리다이렉트 응답): `AuthController.redirectToFrontend`(`snsg/src/main/java/com/shineunsigan/snsg/auth/presentation/AuthController.java:232`) — 302 + `Set-Cookie`(state 만료) + Location. 실패 리다이렉트도 같은 모양으로 만든다
  - 오류: `AuthErrorCode`(`snsg/src/main/java/com/shineunsigan/snsg/auth/domain/exception/AuthErrorCode.java:9`) — 기존 코드 이름이 리다이렉트 값이 된다. `INVALID_OAUTH_STATE`·`INVALID_SOCIAL_CODE`가 `ErrorType.UNAUTHENTICATED`
  - 쿠키: `AuthCookieFactory.expiredOAuthState`(`snsg/src/main/java/com/shineunsigan/snsg/auth/presentation/AuthCookieFactory.java:55`) — state 쿠키 삭제는 이 메서드로
  - 로그: `GlobalExceptionHandler.handleException`(`snsg/src/main/java/com/shineunsigan/snsg/common/web/GlobalExceptionHandler.java:39`) — 예상하지 못한 예외는 `log.error("…", exception)`
  - 테스트: `AuthControllerTest.callbackForExistingUser`·`expectInvalidOAuthState`(`snsg/src/test/java/com/shineunsigan/snsg/auth/presentation/AuthControllerTest.java:133`, `:198`) — 요청 헬퍼와 쿠키·Location 단정 방식
