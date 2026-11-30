## 배경

- Linear SHI-225 "access token 없이 로그아웃 허용". 운영 배포 전 점검에서 나온 버그다.
- 작업 유형: **버그 수정**이다. 로그아웃의 인증 요구가 바뀌므로 기존 단정 일부가 바뀐다(GOAL 5에 전후 값으로 적었다). 나머지 단정은 그대로 둔다.

### 재현 상태
- 사용자 로그아웃 `DELETE /api/v1/auth/tokens`(`AuthController.logout`)와 어드민 로그아웃 `DELETE /api/admin/v1/auth/tokens`(`AdminAuthController.logout`)는 둘 다 유효한 access token을 요구한다.
  - 사용자: `SecurityConfig`의 공개 매처는 `POST /api/v1/auth/tokens`만 열고 `DELETE`는 `anyRequest().authenticated()`에 걸린다.
  - 어드민: `AdminSecurityConfig`의 공개 매처는 `POST /api/admin/v1/auth/signup`·`/login`·`/tokens`만 열고 `DELETE /api/admin/v1/auth/tokens`는 `anyRequest().authenticated()`에 걸린다.
- access token(30분)이 만료된 상태로 로그아웃하면: 필터(`JwtAuthenticationFilter`·`AdminAuthenticationFilter`)는 해석 실패 시 인증을 비우고 통과시킨다 → 인가에서 401 `UNAUTHENTICATED` → 컨트롤러가 돌지 않는다. Redis refresh 세션이 지워지지 않고, 쿠키 만료 `Set-Cookie`도 나가지 않는다.
- `docs/admin-api-guide.md`는 FE에 "응답과 상관없이 로그인 화면으로 보낸다"고 안내한다. 그래서 공용 PC에서 어드민 앱을 다시 열면 남은 `adminRefreshToken` 쿠키로 재발급(`POST /api/admin/v1/auth/tokens`)되어 앞 사람(MASTER일 수 있다)으로 최대 12시간 로그인된다. 사용자 앱도 `refreshToken` 쿠키가 최대 14일 남는다.
- 지금 로그아웃 구현(`ReissueTokenFacade.logout(UUID userId, String refreshToken)`, `AdminReissueTokenFacade.logout(UUID adminId, String refreshToken)`)은 principal(access token의 id)과 refresh claims의 id가 같을 때만 `delete(id, sid)`를 부른다. 저장된 해시와는 대조하지 않는다.

### 결정 (오케스트레이터 권장안대로 진행. 사용자 지침 "권장안대로 진행")
- **로그아웃은 access token 없이 동작한다.** 두 로그아웃 경로를 각 보안 체인에서 메서드+정확한 경로로 공개한다.
- **누구의 어떤 세션인지는 refresh 쿠키만으로 정한다.** 쿠키(사용자 `refreshToken`, 어드민 `adminRefreshToken`)를 해석(서명·만료·형식, sid 포함)하고, claims의 (id, sid)로 저장된 해시와 쿠키가 맞을 때(`matches`)만 그 세션 하나를 지운다. principal은 쓰지 않는다.
  - 남의 세션을 지울 수 없다: 서명된 refresh token을 가진 사람만 그 세션을 지울 수 있고, 회전된 옛 토큰(서명은 유효하지만 해시 불일치)으로는 지금 세션을 지우지 못한다.
- **쿠키가 없거나, 해석할 수 없거나, 해시가 맞지 않아도 200 + 쿠키 만료 `Set-Cookie`(`Max-Age=0`)다(멱등).** 에러를 주지 않는다. 근거:
  - 지금 API 계약(`docs/openapi.yaml`·`docs/openapi-admin.yaml`·두 가이드)이 이미 "쿠키가 없거나 이미 끝난 세션이어도 200, 다시 호출해도 안전"이다. FE 계약을 바꾸지 않는다.
  - 로그아웃의 목적은 이 브라우저에서 로그인 상태를 없애는 것이다. 무효 쿠키에 에러를 주면 FE가 처리할 분기만 늘고, 쿠키 만료가 빠지면 남은 쿠키가 그대로 남는다.
  - 검증 실패를 구분해 알려주지 않는 것은 `.claude/rules/api.md` "검증 실패는 한 코드로 묶는다"와 같은 방향이다.
- 쿠키 경로는 바꿀 필요가 없다. 사용자 쿠키 Path `/api/v1/auth`(`AuthCookieFactory.PATH`)는 `/api/v1/auth/tokens`를, 어드민 쿠키 Path `/api/admin/v1/auth`(`AdminCookieFactory.PATH`)는 `/api/admin/v1/auth/tokens`를 포함한다.

## 환경

- 워크트리: `C:\Users\ks\nss\dev\snsg-be\wt-SHI-225` (브랜치 `fix/SHI-225-logout-without-access-token`, 베이스 `1e29a3d`)
- 메인 작업 디렉터리 `C:\Users\ks\nss\dev\snsg-be\snsg-be`는 읽기만 한다. 워크트리 밖 파일은 고치지 않는다.
- 셸은 PowerShell이 기본이고 Bash도 쓸 수 있다. 아래 검증 명령은 Bash 문법이다. `&&`는 PowerShell 5.1에서 동작하지 않는다.
- DB·Redis·8080 포트는 모든 워크트리가 공유한다(`.claude/rules/git-workflow.md` "워크트리를 쓸 때 주의"). 다른 워크트리가 동시에 테스트를 돌릴 수 있으므로 테스트 실행은 오케스트레이터와 조율한다.
  - `snsg-postgres`·`snsg-redis` 컨테이너가 꺼져 있으면 `@SpringBootTest` 계열(`OpenApiSpecTest` 등)이 실패한다(skip이 아니다). 테스트 전에 `docker ps`로 확인하고, 꺼져 있으면 `docker start snsg-postgres snsg-redis`로 켠다. 그래도 안 되면 코드를 고치지 말고 멈춰서 보고한다.
- `snsg/.env`는 이 워크트리에 있다. 이 작업은 새 환경변수·마이그레이션을 더하지 않는다.
- 베이스 커밋에서 이미 실패하는 테스트는 확인하지 않았다(spec 단계에서 gradle을 돌리지 않았다). 이번 변경과 무관한 실패가 나오면 고치지 말고 보고한다.

## GOAL

1. access token 없이(또는 만료·위조된 access token으로) 사용자 로그아웃 `DELETE /api/v1/auth/tokens`를 부르면 보안 체인에 막히지 않고 200이며, 응답에 `refreshToken` 쿠키 만료(`Max-Age=0`, `Path=/api/v1/auth`) `Set-Cookie`가 있고, 요청의 refresh 쿠키 값이 로그아웃 흐름(facade)에 그대로 넘어간다.
   - 보안 슬라이스 테스트(실제 `SecurityConfig`·`JwtAuthenticationFilter`·`JwtAuthenticationEntryPoint`를 올리는 `@WebMvcTest`, `.claude/rules/testing.md` 보안 테스트 항목)로 재현한다. 두 경우를 단정한다: (a) `Authorization` 헤더 없음 + refresh 쿠키, (b) `TokenPort.parseUserId`가 `BusinessException`을 던지는 Bearer 토큰 + refresh 쿠키.
   - 검증: `cd snsg && ./gradlew cleanTest test --tests '*SecurityConfigTest'` → BUILD SUCCESSFUL, 실패 0
   - 검증: `grep -rl 'delete("/api/v1/auth/tokens")' snsg/src/test/java/com/shineunsigan/snsg --include='*SecurityConfigTest.java'` → 파일 1개 이상
2. access token 없이(또는 무효·승인 상태가 아닌 어드민의 access token으로) 어드민 로그아웃 `DELETE /api/admin/v1/auth/tokens`를 부르면 200이며, 응답에 `adminRefreshToken` 쿠키 만료(`Max-Age=0`, `Path=/api/admin/v1/auth`) `Set-Cookie`가 있고, 요청의 쿠키 값이 로그아웃 흐름에 그대로 넘어간다.
   - `AdminSecurityConfigTest`(두 보안 설정을 함께 올린다)에서 단정한다: (a) 헤더 없음 + 쿠키, (b) `AdminTokenPort.parseAdminId`가 `BusinessException`을 던지는 Bearer 토큰 + 쿠키.
   - 검증: `cd snsg && ./gradlew cleanTest test --tests '*AdminSecurityConfigTest'` → BUILD SUCCESSFUL, 실패 0
3. 공개 범위가 로그아웃 둘만큼만 넓어진다. 아래 경로는 토큰 없이 여전히 401 `UNAUTHENTICATED`다(기존 단정 유지): `GET /api/admin/v1/admins/me`, `GET /api/admin/v1/anything`, MASTER 전용 경로, `DELETE /api/v1/users/me`, `GET /api/v1/users/me` 등 `SecurityConfigTest`가 이미 보는 인증 필요 경로.
   - 공개 매처는 메서드(`HttpMethod.DELETE`)와 정확한 경로로만 연다. prefix(`/api/v1/auth/**`, `/api/admin/v1/auth/**`)나 메서드 없는 경로 매처로 열지 않는다.
   - 검증: `cd snsg && ./gradlew cleanTest test --tests '*SecurityConfigTest'` → 실패 0 (GOAL 1·2와 같은 실행)
   - 검증: `grep -nE 'requestMatchers\("/api/(v1|admin/v1)/auth' snsg/src/main/java/com/shineunsigan/snsg/auth/infrastructure/security/SecurityConfig.java snsg/src/main/java/com/shineunsigan/snsg/admin/infrastructure/security/AdminSecurityConfig.java` → 출력 없음 (메서드 없이 auth 경로를 여는 매처가 없다)
4. 로그아웃 흐름(사용자·어드민 facade 각각)이 쿠키만으로 세션을 정하고 남의 세션을 지우지 않는다. 각 facade 단위 테스트(Mockito)에 아래가 모두 있고 통과한다.
   - (a) 쿠키 해석 성공 + 저장된 해시와 일치(`RefreshTokenStorePort.matches`/`AdminRefreshTokenStorePort.matches`가 그 claims의 id·sid와 쿠키 원문으로 불려 `true`) → `delete(claims의 id, claims의 sid)`가 한 번 불리고 `deleteAll`은 불리지 않는다.
   - (b) 해석 성공 + 해시 불일치(`matches`가 `false`, 회전된 옛 토큰·로그아웃된 세션) → `delete`·`deleteAll`이 불리지 않고 예외 없이 끝난다.
   - (c) 해석 실패(`BusinessException`) → 저장소 포트와 상호작용이 없고 예외 없이 끝난다.
   - (d) 쿠키 `null`·빈 문자열·공백 → 토큰 포트·저장소 포트와 상호작용이 없고 예외 없이 끝난다.
   - 로그아웃 흐름은 access token의 principal(userId·adminId)을 입력으로 받지 않는다.
   - 검증: `cd snsg && ./gradlew cleanTest test --tests '*ReissueTokenFacadeTest'` → BUILD SUCCESSFUL, 실패 0 (`ReissueTokenFacadeTest`·`AdminReissueTokenFacadeTest` 둘 다 돈다)
   - 검증: `grep -n "AuthenticationPrincipal" snsg/src/main/java/com/shineunsigan/snsg/auth/presentation/AuthController.java snsg/src/main/java/com/shineunsigan/snsg/admin/presentation/AdminAuthController.java` → 출력 없음
5. 기존 테스트에서 바뀌는 단정은 아래뿐이다. 나머지 단정은 그대로 둔다.
   - `AdminSecurityConfigTest.protectedAdminEndpointsWithoutToken`: `DELETE /api/admin/v1/auth/tokens` 토큰 없음 → **401 `UNAUTHENTICATED`에서 200**으로 바뀐다. 이 요청을 이 테스트에서 빼고(GOAL 2의 테스트로 옮긴다) `@DisplayName`의 "로그아웃"도 뺀다. 내 정보·없는 어드민 경로의 401 단정은 그대로다.
   - `ReissueTokenFacadeTest.Logout.doesNothingWithOtherUsersToken`, `AdminReissueTokenFacadeTest.Logout.otherAdminsToken`: principal과 claims id 비교가 없어지므로 GOAL 4 (b) 해시 불일치 테스트로 바뀐다.
   - `ReissueTokenFacadeTest.Logout.deletesOnlyThatSession`, `AdminReissueTokenFacadeTest.Logout.deleteOwnSession`: `matches`가 `true`인 준비를 더한다. 단정(`delete(id, sid)` 한 번, `deleteAll` 없음)은 그대로다.
   - `AuthControllerTest.logout`·`logoutWithoutCookie`, `AdminAuthControllerTest.logout`: SecurityContext에 principal을 넣는 준비를 빼고, facade 호출 단정을 principal 없는 시그니처로 맞춘다. 상태 200·쿠키 만료 단정은 그대로다.
   - 그 밖의 로그아웃 테스트(`doesNothingWithoutCookie`·`doesNothingWithInvalidToken`·`noCookie`·`unparsable`)는 시그니처만 맞춘다.
   - 검증: `cd snsg && ./gradlew cleanTest test --tests '*AuthControllerTest'` → BUILD SUCCESSFUL, 실패 0 (`AuthControllerTest`·`AdminAuthControllerTest` 둘 다 돈다)
6. 스펙에서 두 로그아웃이 토큰 없이 부르는 API로 나온다. 사용자 스펙의 `/api/v1/auth/tokens` 블록과 어드민 스펙의 `/api/admin/v1/auth/tokens` 블록에 `security: []`가 각각 둘(`post`·`delete`)이고, 어드민 로그아웃에는 401 `UNAUTHENTICATED` 응답 설명이 없다. 두 로그아웃 description은 access token 없이(만료돼도) 불러도 된다는 것을 적는다.
   - 검증: `awk '/^  \/api\/v1\/auth\/tokens:/,/^  \/api\/v1\/auth\/signup:/' docs/openapi.yaml | grep -c "security: \[\]"` → `2`
   - 검증: `awk '/^  \/api\/admin\/v1\/auth\/tokens:/,/^  \/api\/admin\/v1\/auth\/signup:/' docs/openapi-admin.yaml | grep -c "security: \[\]"` → `2`
   - 검증: `awk '/^  \/api\/admin\/v1\/auth\/tokens:/,/^  \/api\/admin\/v1\/auth\/signup:/' docs/openapi-admin.yaml | grep -c "UNAUTHENTICATED"` → `0`
   - 검증: `cd snsg && ./gradlew cleanTest test --tests '*OpenApiSpecTest'` → BUILD SUCCESSFUL, 실패 0
7. FE 문서가 바뀐 계약을 적는다.
   - `docs/api-guide.md` "### 로그아웃" 절: access token 없이(만료됐어도) 부를 수 있고, 로그아웃 전에 재발급하지 않아도 되며, credentials는 반드시 포함한다는 것을 적는다. "access token으로 호출한다" 문구는 없앤다.
   - `docs/admin-api-guide.md` "## 로그아웃" 절과 "화면별로 쓰는 API" 표의 로그아웃 행: 같은 내용. "(access token + credentials 포함)"을 credentials만 필요하다는 표기로 바꾼다. 공용 PC에서도 로그아웃 응답이 남은 쿠키를 지운다는 뜻이 드러나게 한다.
   - 검증: `awk '/^### 로그아웃/,/^### 탈퇴/' docs/api-guide.md | grep -c "access token 없이"` → 1 이상
   - 검증: `awk '/^### 로그아웃/,/^### 탈퇴/' docs/api-guide.md | grep -c 'access token으로 호출'` → `0`
   - 검증: `awk '/^## 로그아웃/,/^## 내 정보/' docs/admin-api-guide.md | grep -c "access token 없이"` → 1 이상
   - 검증: `grep -c 'DELETE /api/admin/v1/auth/tokens` (access token' docs/admin-api-guide.md` → `0`
8. 전체 빌드가 통과한다(ArchUnit 포함).
   - 검증: `cd snsg && ./gradlew cleanTest build` → BUILD SUCCESSFUL
9. 변경 경로가 범위 안이다.
   - 검증: `git -C /c/Users/ks/nss/dev/snsg-be/wt-SHI-225 diff --staged --name-only` → 모든 경로가 아래 중 하나: `snsg/src/main/java/com/shineunsigan/snsg/auth/`, `snsg/src/main/java/com/shineunsigan/snsg/admin/`, `snsg/src/test/java/com/shineunsigan/snsg/auth/`, `snsg/src/test/java/com/shineunsigan/snsg/admin/`, `docs/openapi.yaml`, `docs/openapi-admin.yaml`, `docs/api-guide.md`, `docs/admin-api-guide.md`, `.claude/rules/`, `.claude/tasks/SHI-225/task.md`. `snsg/src/main/resources/`·`common/`·`build.gradle`·마이그레이션 없음

## 비목표

- 재발급(`POST .../tokens`)·로그인·가입·탈퇴의 동작은 바꾸지 않는다.
- refresh 저장소 adapter(`RedisRefreshTokenStoreAdapter`, 어드민 Redis adapter)와 포트 메서드(`matches`·`delete`·`deleteAll`)는 바꾸지 않는다. 있는 것을 쓴다.
- 쿠키 이름·Path·SameSite·수명(`AuthCookieFactory`, `AdminCookieFactory`)은 바꾸지 않는다.
- `CorsConfig`의 허용 메서드는 바꾸지 않는다(`DELETE`는 사용자·어드민 모두 이미 있다).
- 로그아웃 때 이미 발급된 access token을 무효화(블랙리스트)하지 않는다. 지금처럼 만료까지 유효하고 FE가 버린다.
- 로그아웃에서 사용자·어드민 상태(탈퇴·승인)를 확인하지 않는다. 쿠키가 맞으면 그 세션만 지운다.
- 쿠키가 무효일 때 에러를 주지 않는다(배경의 결정). 새 ErrorCode를 만들지 않는다.
- 해시 불일치일 때 다른 세션이나 그 사용자의 모든 세션을 지우지 않는다(재사용 탐지 같은 기능은 넣지 않는다).
- 판단 분기
  - `SecurityConfigTest`의 대상 컨트롤러에 `AuthController`를 더하면 컨트롤러 의존(`SocialLoginFacade`·`CompleteSignUpFacade`·`ReissueTokenFacade`·`AuthCookieFactory`와 그 설정, `app.frontend-redirect-uri`)을 슬라이스에 채워야 한다. 그게 어렵다면 GOAL 1을 만족하는 새 보안 슬라이스 테스트 클래스(이름이 `SecurityConfigTest`로 끝나게)를 auth `infrastructure/security`에 따로 만들어도 된다. 어느 쪽이든 기존 `SecurityConfigTest`의 단정은 바꾸지 않는다.
  - `OpenApiSpecTest`가 실패하면 스펙 파일을 손으로 고치지 말고 재생성한다(`## 참고`).

## 제약

- 패키지 구조·보안 체인 규칙은 `.claude/rules/package-structure.md`(보안 체인 절, Service와 Facade 절)를 따른다.
- 공개 경로 지정과 OpenAPI 작성 방법은 `.claude/rules/api.md`(Controller 절의 공개 경로, 토큰과 쿠키 절, 문서 절)를 따른다. 공개 엔드포인트는 메서드에 `@SecurityRequirements`를 단다.
- 테스트는 `.claude/rules/testing.md`(보안 슬라이스 테스트 항목, `OpenApiSpecTest` 항목)를 따른다.
- 임시 파일은 `.claude/rules/temp-files.md`를 따른다. 워크트리 안에 로그·스크래치 파일을 두지 않는다.
- 요청에 없는 수정은 하지 않는다. 각 GOAL 항목이 요구하는 것만 건드린다.

## 참고

- 스펙 재생성은 구현이 한다: `cd snsg && OPENAPI_UPDATE=true ./gradlew cleanTest test --tests '*OpenApiSpecTest'` 뒤 diff가 두 로그아웃 operation(과 관련 description)에만 생겼는지 본다.
- 구현 제안(형태는 구현이 정한다)
  - `ReissueTokenFacade.logout(String refreshToken)`, `AdminReissueTokenFacade.logout(String refreshToken)`로 principal 인자를 뺀다. 흐름: 빈 값이면 끝 → `parseRefreshToken`(실패면 끝) → `matches(claims.id, claims.sid, refreshToken)`(거짓이면 끝) → `delete(claims.id, claims.sid)`. 단계를 private 메서드로 나눈다(`.claude/rules/package-structure.md` 코드 작성 절).
  - 컨트롤러 `logout`에서 `@AuthenticationPrincipal` 인자를 빼고 `@SecurityRequirements`를 단다. 어드민 로그아웃의 `@ApiResponses` 401 항목을 뺀다.
  - `SecurityConfig`: `.requestMatchers(HttpMethod.DELETE, "/api/v1/auth/tokens").permitAll()`. `AdminSecurityConfig`: `.requestMatchers(HttpMethod.DELETE, "/api/admin/v1/auth/tokens").permitAll()`. 두 클래스의 javadoc에 있는 "DELETE(로그아웃)는 인증이 필요하다" 문장(`SecurityConfig.java:20`, `AdminSecurityConfig.java:25`)과 `ReissueTokenFacade`·`AdminReissueTokenFacade`의 logout javadoc("다른 사용자의 것이면")을 바뀐 동작에 맞춘다.
- 필터는 토큰이 틀려도 401을 쓰지 않고 인증만 비운 채 통과시킨다(`JwtAuthenticationFilter.authenticate`, `AdminAuthenticationFilter.authenticate`). 그래서 `permitAll`이면 만료된 Bearer를 보내도 로그아웃이 돈다. 어드민 필터는 유효한 토큰이면 `AdminQueryService.findApprovedRole`을 부르므로, 슬라이스 테스트에서 이 mock의 기본값(빈 `Optional`/`null`)에 주의한다.
- CSRF: 로그아웃이 인증 없이 열려도, 쿠키가 `SameSite=None`이지만 `DELETE`는 CORS preflight가 필요해 허용 출처(`cors.allowed-origins`, `cors.admin-allowed-origins`) 밖의 사이트는 요청을 보낼 수 없다. 영향도 "로그아웃당함"뿐이다.
- 회전된 옛 refresh token은 서명이 유효해 해석은 성공하지만 해시가 맞지 않는다. 그래서 해시 대조 없이 지우면 옛 토큰을 가진 쪽이 같은 기기의 지금 세션을 끊을 수 있다. 해시 대조가 이를 막는다.
- refine-docs 단계가 다룰 rules 문구(지금 동작을 "로그아웃은 인증 필요"로 적고 있다): `.claude/rules/api.md:48`(공개 경로 예시), `:56`(어드민 공개 경로 셋), `:71`(로그아웃은 인증 필요·principal 대조), `.claude/rules/package-structure.md` 보안 체인 절의 "어드민 체인의 매처 순서: 공개 셋(...)", `.claude/rules/testing.md:91`·`:94`(보안 슬라이스 테스트가 보는 경로 목록).
- 따라 할 기존 코드
  - 흐름: `ReissueTokenFacade.reissue`(`snsg/src/main/java/com/shineunsigan/snsg/auth/application/ReissueTokenFacade.java:34`) — parse → `matches(userId, sid, refreshToken)` 순서. 로그아웃은 실패 시 예외 대신 조용히 끝나는 점만 다르다. 어드민은 `AdminReissueTokenFacade.reissue`(`admin/application/AdminReissueTokenFacade.java:33`).
  - 공개 매처: `SecurityConfig.java`의 `.requestMatchers(HttpMethod.POST, "/api/v1/auth/signup", ..., "/api/v1/auth/tokens").permitAll()`, `AdminSecurityConfig.java:133` — 메서드와 정확한 경로로 연다.
  - 공개 엔드포인트 문서: `AuthController.reissue`·`AdminAuthController.reissue`의 `@SecurityRequirements` + `@Operation`.
  - 테스트(보안): `AdminSecurityConfigTest`(`snsg/src/test/java/com/shineunsigan/snsg/admin/infrastructure/security/AdminSecurityConfigTest.java:174` "토큰 없이 가입 신청·로그인·재발급은 보안에 막히지 않는다") — 공개 경로 단정 방식. 사용자 쪽은 `auth/infrastructure/security/SecurityConfigTest.java`(`@WebMvcTest` + `@Import(SecurityConfig, JwtAuthenticationFilter, JwtAuthenticationEntryPoint, CorsTestConfig)`).
  - 테스트(facade): `ReissueTokenFacadeTest.Logout`(`auth/application/ReissueTokenFacadeTest.java:122`), `AdminReissueTokenFacadeTest.Logout`(`admin/application/AdminReissueTokenFacadeTest.java:159`) — Mockito 중첩 클래스.
  - 테스트(컨트롤러): `AuthControllerTest.logout`(`auth/presentation/AuthControllerTest.java:407`, `addFilters = false`), `AdminAuthControllerTest.logout`(`admin/presentation/AdminAuthControllerTest.java:239`).
