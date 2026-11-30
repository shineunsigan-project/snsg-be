# SHI-223 카카오 API 호출에 시간 초과 추가

## 배경
- Linear SHI-223. 운영 배포 전 점검에서 나온 버그다. 유형은 **버그 수정**이다(기존 단정 유지 + 회귀 테스트 추가).
- 재현 상태: `KakaoSocialLoginAdapter`·`KakaoSocialUnlinkAdapter`가 생성자에서 자동 설정 `RestClient.Builder`를 `build()`만 해서 쓴다. `snsg/src/main/resources/application.yaml`에 HTTP 클라이언트 시간 초과 설정이 없다. `snsg/build.gradle`이 httpclient5를 빼서(AWS SDK exclude) JDK 기반 클라이언트가 쓰이고, 기본 read timeout이 없다.
- 그래서 카카오 엔드포인트가 연결은 받고 응답을 주지 않으면 요청 스레드가 무기한 묶인다.
  - `POST https://kauth.kakao.com/oauth/token`, `GET https://kapi.kakao.com/v2/user/me`: `GET /api/v1/auth/{provider}/callback`(로그인 콜백) 스레드가 `SocialLoginFacade.authenticate` → `KakaoSocialLoginAdapter.fetchUser`에서 묶인다.
  - `POST https://kapi.kakao.com/v1/user/unlink`: `DELETE /api/v1/users/me`(사용자 요청 탈퇴) 스레드가 묶인다. 탈퇴 트랜잭션 커밋 뒤 `UserWithdrawnEventListener`(AFTER_COMMIT)가 같은 스레드에서 `RevokeAuthFacade.revoke` → `KakaoSocialUnlinkAdapter.unlink`를 동기 호출한다.
- 규칙: `.claude/rules/package-structure.md` "외부 API 연동" 절(config 빈이 request factory에 시간 초과를 건 완성 `RestClient`를 만들고 adapter는 주입받는다, 예 `SemasClientConfig.semasRestClient`)을 카카오에도 적용한다.

## 환경
- 워크트리: `C:\Users\ks\nss\dev\snsg-be\wt-SHI-223` (브랜치 `fix/SHI-223-kakao-client-timeout`, 베이스 `1e29a3d`)
- 메인 작업 디렉터리 `C:\Users\ks\nss\dev\snsg-be\snsg-be`와 다른 워크트리는 읽기만 한다.
- 셸은 PowerShell이 기본이고 Bash도 쓸 수 있다. 아래 검증 명령은 Bash 문법이다. PowerShell 5.1에서는 `&&`가 동작하지 않는다.
- DB·Redis·8080 포트를 모든 워크트리가 공유한다(`.claude/rules/git-workflow.md` "워크트리를 쓸 때 주의"). 지금 다른 작업 워크트리 여러 개가 동시에 진행 중이다. 테스트는 한 번에 한 워크트리에서만 돌리도록 오케스트레이터와 조율한다.
- `./gradlew build`의 `@SpringBootTest` 계열은 Docker 컨테이너 `snsg-postgres`·`snsg-redis`가 꺼져 있으면 실패한다(skip이 아니다). 테스트 전에 `docker ps`로 확인하고, 꺼져 있으면 `docker start snsg-postgres snsg-redis`. Docker 데몬 자체가 꺼져 있으면 코드를 고치지 말고 멈춰서 보고한다.
- 워크트리의 `snsg/.env`가 메인과 같은 키를 가졌는지 확인한다(`.claude/rules/git-workflow.md` 2번 단계의 키 비교 명령). `WeakKeyException`이 나면 `.env`부터 본다.
- 이번 spec 단계에서는 Gradle·테스트를 돌리지 않았다. 베이스에서의 테스트 통과 여부는 확인하지 않았다.

## GOAL
1. 카카오 로그인·연동 해제 adapter가 시간 초과가 걸린 완성 `RestClient`를 주입받는다. 두 adapter 어디에서도 `RestClient.Builder`를 받거나 `build()`하지 않는다.
   - 검증: `cd /c/Users/ks/nss/dev/snsg-be/wt-SHI-223 && grep -nE 'RestClient\.Builder|\.build\(\)' snsg/src/main/java/com/shineunsigan/snsg/auth/infrastructure/client/KakaoSocialLoginAdapter.java snsg/src/main/java/com/shineunsigan/snsg/auth/infrastructure/client/KakaoSocialUnlinkAdapter.java` → 출력 없음
   - 검증: `git diff --staged`에서 auth 도메인 `infrastructure` 아래 config 빈(`@Configuration` + `@Bean`)이 `RestClient.Builder`에 연결·응답(read) 시간 초과를 건 request factory를 걸고 `build()`한 `RestClient`를 돌려주고, 두 adapter 생성자가 그 `RestClient`를 받는다.
2. 시간 초과 값은 설정(`application.yaml`)에서 읽고, 값은 연결 2s, 응답(read) 5s다. 새 환경변수는 더하지 않는다.
   - 검증: `cd /c/Users/ks/nss/dev/snsg-be/wt-SHI-223 && git diff --staged -- snsg/src/main/resources/application.yaml | grep -E '^\+' | grep -iE 'timeout'` → 카카오용 연결 시간 초과 `2s` 한 줄과 응답 시간 초과 `5s` 한 줄, 두 줄
   - 검증: `cd /c/Users/ks/nss/dev/snsg-be/wt-SHI-223 && git diff --staged -- snsg/src/main/resources/application.yaml | grep -E '^\+' | grep -F '${'` → 출력 없음
   - 검증: `git diff --staged`에서 config 빈이 이 두 값을 `@ConfigurationProperties` record로 주입받아 request factory에 건다(코드에 `Duration` 상수나 숫자 리터럴로 박지 않는다).
3. (회귀 테스트, 설정 빈) config 빈 메서드가 만든 `RestClient`에 응답 시간 초과가 실제로 걸린다. 테스트가 루프백(`127.0.0.1`)의 **실제 로컬 HTTP 서버**(포트 0으로 임의 포트, 예: JDK `com.sun.net.httpserver.HttpServer`)를 띄우고, 연결은 받되 응답을 시간 초과보다 길게(예: 5초) 늦춘다. 운영 코드가 adapter에 주입하는 `RestClient`를 만드는 **바로 그 config 빈 메서드**에 짧은 응답 시간 초과(예: 300ms)를 담은 설정 record를 넘겨 만든 `RestClient`로 그 서버를 부른다.
   - 단정: `org.springframework.web.client.ResourceAccessException`이 나고, 원인 체인에 시간 초과 예외(`java.net.SocketTimeoutException` 또는 `java.net.http.HttpTimeoutException`, 고른 request factory에 따라)가 있으며, 호출 시작부터 예외까지 2초 미만이다.
   - 서버는 테스트가 끝나면(실패해도) 멈춘다. 8080 등 고정 포트를 쓰지 않는다.
   - 테스트 안에서 request factory를 따로 만들어 시간 초과를 걸지 않는다(그러면 운영 config 빈의 배선을 검증하지 못한다).
   - 검증: `cd /c/Users/ks/nss/dev/snsg-be/wt-SHI-223/snsg && ./gradlew cleanTest test --tests 'com.shineunsigan.snsg.auth.infrastructure.client.*'` → BUILD SUCCESSFUL, 실패 0
   - 검증: `git diff --staged`에 위 단정을 가진 테스트 메서드가 있다.
4. (회귀 테스트, adapter) 시간 초과가 났을 때 각 호출부가 끝나는 모습을 단정한다. 현재 코드의 예외 매핑을 바꾸지 않는다. 테스트는 `MockRestServiceServer.bindTo(builder)` 뒤 `builder.build()`를 adapter에 넘기고(`SemasPlaceSourceAdapterTest` 방식), 시간 초과는 `withException(new SocketTimeoutException("Read timed out"))`로 만든다.
   - a. 토큰 교환(`/oauth/token`)이 시간 초과면 `KakaoSocialLoginAdapter.fetchUser`가 `BusinessException(AuthErrorCode.INVALID_SOCIAL_CODE)`를 던진다. 로그인 콜백 응답은 `GlobalExceptionHandler`가 `ErrorType.UNAUTHENTICATED`로 바꾼 **401 `INVALID_SOCIAL_CODE`**(JSON 봉투, 프론트엔드 리다이렉트 아님)다.
   - b. 토큰 교환은 성공하고 사용자 조회(`/v2/user/me`)가 시간 초과면 `BusinessException(AuthErrorCode.SOCIAL_USER_FETCH_FAILED)`를 던진다. 로그인 콜백 응답은 `ErrorType.INTERNAL`의 **500 `SOCIAL_USER_FETCH_FAILED`**다.
   - c. 연동 해제(`/v1/user/unlink`)가 시간 초과면 `KakaoSocialUnlinkAdapter.unlink`가 `RestClientException`(구체적으로 `ResourceAccessException`, `RuntimeException`의 하위)을 그대로 던진다. 이 예외는 `RevokeAuthFacade.revoke`의 `catch (RuntimeException)`가 받아 warn 로그만 남긴다(기존 `RevokeAuthFacadeTest`의 "연동 해제에 실패해도 탈퇴를 되돌리지 않는다"가 덮는다). refresh 세션 삭제(`deleteAll`)는 unlink 전에 이미 끝나 있고, 탈퇴는 커밋된 상태로 `DELETE /api/v1/users/me`가 **200**(refreshToken 만료 쿠키)으로 끝난다. 묶이는 시간은 최대 연결 2s + 응답 5s다.
   - d. 카카오 연결 끊기 웹훅 탈퇴(`HandleSocialUnlinkFacade` → `WithdrawReason.SOCIAL_UNLINKED`)는 `UserWithdrawnEventListener`가 `unlinkSocial=false`로 넘겨 unlink를 부르지 않는다. 이번 변경으로 바뀌지 않는다(테스트 추가 불필요).
   - 검증: `cd /c/Users/ks/nss/dev/snsg-be/wt-SHI-223/snsg && ./gradlew cleanTest test --tests 'com.shineunsigan.snsg.auth.infrastructure.client.*' --tests '*RevokeAuthFacadeTest'` → BUILD SUCCESSFUL, 실패 0
   - 검증: `git diff --staged`에 a·b·c를 각각 단정하는 테스트 메서드가 있다(c는 unlink adapter 테스트로, 요청 URL·`Authorization: KakaoAK <admin-key>` 헤더 검증과 함께 시간 초과 시 `RestClientException`이 던져지는지).
5. 기존 테스트의 단정을 바꾸지 않는다. `KakaoSocialLoginAdapterTest`의 기존 다섯 테스트는 생성자 변경에 따른 준비 코드(`builder` 대신 `builder.build()` 전달, 설정 record 생성자 인자)만 맞춘다.
   - 검증: `cd /c/Users/ks/nss/dev/snsg-be/wt-SHI-223 && git diff --staged -- snsg/src/test/java/com/shineunsigan/snsg/auth/infrastructure/client/KakaoSocialLoginAdapterTest.java | grep -E '^-' | grep -E 'assertThat|isEqualTo|isNull|isInstanceOf|andExpect|andRespond|contains'` → 출력 없음
6. 전체 빌드가 통과한다. 두 번째 `RestClient` 빈이 생겨도 `SemasPlaceSourceAdapter` 등 기존 주입이 깨지지 않고(`NoUniqueBeanDefinitionException` 없음), `ArchitectureTest`가 통과한다.
   - 검증: `cd /c/Users/ks/nss/dev/snsg-be/wt-SHI-223/snsg && ./gradlew build` → BUILD SUCCESSFUL, 실패 0
7. 변경 경로가 허용 목록 안에 있다.
   - 검증: `cd /c/Users/ks/nss/dev/snsg-be/wt-SHI-223 && git diff --staged --name-only | grep -vE '^(snsg/src/main/java/com/shineunsigan/snsg/auth/infrastructure/(client|config)/[^/]+\.java|snsg/src/test/java/com/shineunsigan/snsg/auth/infrastructure/(client|config)/[^/]+\.java|snsg/src/main/resources/application\.yaml|\.claude/tasks/SHI-223/task\.md)$'` → 출력 없음
   - 검증: `cd /c/Users/ks/nss/dev/snsg-be/wt-SHI-223 && git status --short` → 스테이징되지 않은 변경·추적되지 않은 파일 없음

## 비목표
- **시간 초과 시 예외 매핑을 바꾸지 않는다.** 토큰 교환 시간 초과가 "인가코드가 틀렸다"와 같은 401 `INVALID_SOCIAL_CODE`로 나가고, 로그인 콜백 실패가 리다이렉트가 아닌 JSON 응답인 것은 현재 동작이다. 바꿀지는 사용자 결정 사항이라 이번에 하지 않는다(참고에 적었다).
- 재시도를 더하지 않는다. 인가코드는 한 번만 쓸 수 있어 토큰 교환 재시도는 의미가 없다.
- Spring Boot 전역 HTTP 클라이언트 설정(`spring.http.client*` 계열 속성)으로 시간 초과를 걸지 않는다. 프로젝트 규칙은 config 빈 방식이다.
- `SemasClientConfig`·`SemasPlaceSourceAdapter`·`S3StorageConfig`와 place·user 도메인 파일은 건드리지 않는다.
- `RevokeAuthFacade`·`SocialLoginFacade`·`UserWithdrawnEventListener`·`AuthController`·`WithdrawalController`·`AuthErrorCode`·`GlobalExceptionHandler`는 고치지 않는다.
- `snsg/build.gradle`(httpclient5 exclude 포함)은 고치지 않는다. 새 테스트 의존성(WireMock, OkHttp MockWebServer 등)을 더하지 않는다. 로컬 HTTP 서버는 JDK 내장으로 충분하다.
- `snsg/.env.example`·`snsg/.env`를 고치지 않는다. 시간 초과는 환경변수가 아니라 yaml 상수다(S3 시간 초과와 같은 방식).
- `docs/`(openapi.yaml·api-guide.md)는 이번 단계에서 고치지 않는다. 콜백의 401 `INVALID_SOCIAL_CODE`는 이미 문서에 있고, 응답 형태는 바뀌지 않는다.
- `.claude/rules/`·CLAUDE.md는 implement가 고치지 않는다(refine-docs 단계 몫, 참고 참조).
- `KakaoTokenResponse`·`KakaoUserResponse`·`AuthScheduleAdapter`·`UserAdapter`는 건드리지 않는다.
- 연결(connect) 시간 초과를 실제 네트워크로 재현하는 테스트는 쓰지 않는다. 라우팅되지 않는 주소로 재현하는 방식은 네트워크 환경에 따라 결과가 달라 불안정하다. 연결 시간 초과는 GOAL 1의 diff 확인으로만 본다.
- 판단 분기
  - 설정 키를 `OAuthProperties.Kakao` record에 더하면 그 생성자를 쓰는 곳(`KakaoSocialLoginAdapterTest`)이 컴파일 맞춤이 필요하다. 허용한다(GOAL 5 범위 안). 별도 record로 두어도 된다.
  - `./gradlew build`가 이번 변경과 무관한 이유(컨테이너 꺼짐, `.env` 키 누락, 다른 워크트리 마이그레이션의 Flyway 검증 실패)로 실패하면 코드를 고치지 말고 멈춰서 실패 테스트와 메시지를 보고한다.

## 제약
- 패키지 구조·설정·외부 API 연동은 `.claude/rules/package-structure.md`를 따른다(외부 API 연동 절, 설정 절의 prefix 규칙, Port 절의 빈 이름 충돌).
- 테스트는 `.claude/rules/testing.md`를 따른다(`MockRestServiceServer.bindTo` 뒤 `builder.build()` 전달).
- Git·워크트리는 `.claude/rules/git-workflow.md`, 임시 파일은 `.claude/rules/temp-files.md`를 따른다.
- 들여쓰기 4칸 공백. Jackson 3 패키지 혼동 주의(CLAUDE.md).
- 요청에 없는 수정은 하지 않는다. 각 GOAL 항목이 요구하는 것만 건드린다.

## 참고
- 시간 초과 값의 근거
  - 연결 2s: 같은 국내 리전의 TCP 연결은 수십 ms 안에 끝난다. 2s면 첫 SYN이 한 번 유실돼 재전송(약 1s)돼도 붙는다. S3 연결 시간 초과(`file-storage.s3.connect-timeout: 2s`)와 맞췄다.
  - 응답 5s: 카카오 token·user/me·unlink는 작은 JSON 응답이라 정상이면 1s 안에 끝난다. 사용자가 브라우저에서 기다리는 로그인 콜백은 token과 user/me를 차례로 불러 최악 (2+5)×2 = 14s, 탈퇴는 추가로 최대 7s다. 그 이상 기다리게 하지 않으면서 카카오 일시 지연에는 여유를 둔다. S3 `socket-timeout: 5s`와 맞췄다.
  - read timeout은 전체 요청 시간이 아니라 소켓 읽기 사이의 대기 상한이다. 응답이 작아 사실상 응답 대기 상한으로 동작한다.
- 이름 제안(구현이 바꿔도 된다)
  - config: `auth/infrastructure/client/KakaoClientConfig.kakaoRestClient(RestClient.Builder, <설정 record>)`. `SemasClientConfig`처럼 같은 `client` 패키지에 둔다.
  - 설정 키: `oauth.kakao.connect-timeout: 2s`, `oauth.kakao.read-timeout: 5s`(`OAuthProperties.Kakao`에 `Duration` 필드 추가). prefix `oauth`는 흔한 OS 환경변수와 겹치지 않는다.
  - 두 adapter 생성자 파라미터 이름을 빈 이름과 같게(`RestClient kakaoRestClient`) 둔다. `RestClient` 빈이 둘(`semasRestClient`, `kakaoRestClient`)이 되므로 파라미터 이름으로 골라진다(Gradle Spring Boot 플러그인이 `-parameters`로 컴파일한다). `SemasPlaceSourceAdapter`가 이미 이 방식이다. 이름이 어긋나면 GOAL 6의 컨텍스트 기동에서 `NoUniqueBeanDefinitionException`으로 드러난다.
  - request factory는 `SemasClientConfig`처럼 `SimpleClientHttpRequestFactory`(`setConnectTimeout`·`setReadTimeout`)를 쓰면 기존과 같은 방식이다. 지금 카카오는 자동 설정 builder의 기본 factory(JDK 기반)를 쓰고 있어 factory 종류가 바뀌는데, 카카오 호출은 form POST·GET JSON뿐이라 영향이 없다. `JdkClientHttpRequestFactory`를 쓰려면 연결 시간 초과를 `HttpClient.newBuilder().connectTimeout(...)`에 걸어야 한다.
- 따라 할 기존 코드
  - 흐름(config 빈): `SemasClientConfig.semasRestClient`(`snsg/src/main/java/com/shineunsigan/snsg/place/infrastructure/client/SemasClientConfig.java:18`) — 완성 `RestClient`를 빈으로 만들고 javadoc에 "adapter가 builder에 factory를 걸면 목이 덮인다"를 남긴 구조. 단, Semas는 연결·응답에 같은 값(`place.import-timeout`)을 쓰지만 카카오는 둘을 따로 둔다.
  - 이름(adapter 주입): `SemasPlaceSourceAdapter` 생성자(`.../place/infrastructure/client/SemasPlaceSourceAdapter.java:47`) — `RestClient semasRestClient` 파라미터 이름으로 빈을 고른다.
  - 설정: `file-storage.s3.connect-timeout`·`socket-timeout`(`snsg/src/main/resources/application.yaml:59-63`) — 시간 초과를 yaml 상수로 두고 근거를 주석으로 남긴 방식.
  - 오류: `KakaoSocialLoginAdapter.requestToken`·`fetchUserInfo`(`.../auth/infrastructure/client/KakaoSocialLoginAdapter.java:76-110`) — `RestClientException`(시간 초과의 `ResourceAccessException` 포함)을 `INVALID_SOCIAL_CODE`·`SOCIAL_USER_FETCH_FAILED`로 바꾼다. 이 매핑은 그대로 둔다.
  - 흐름(unlink 실패 처리): `RevokeAuthFacade.revoke`(`.../auth/application/RevokeAuthFacade.java:30-42`) — `RuntimeException`을 잡아 warn 로그만 남긴다.
  - 테스트(adapter): `SemasPlaceSourceAdapterTest`(`snsg/src/test/java/com/shineunsigan/snsg/place/infrastructure/client/SemasPlaceSourceAdapterTest.java:36-41, 140-150`) — `bindTo(builder)` 뒤 `builder.build()` 전달, `withException(new SocketTimeoutException(...))`로 시간 초과 재현.
  - 테스트(config 빈의 실제 시간 초과): 없음. 저장소에 실제 로컬 HTTP 서버를 띄우는 테스트가 아직 없다(`com.sun.net.httpserver` 사용처 없음). Spring 없이 순수 JUnit으로 config 메서드를 직접 부르면 된다(`new KakaoClientConfig().kakaoRestClient(RestClient.builder(), <짧은 시간 초과 record>)`).
- `.claude/rules/testing.md`의 외부 API adapter 항목에 "시간 초과 동작 자체는 라이브러리 동작이라 테스트하지 않는다"가 있다. 이번 GOAL 3은 사용자 요구("시간 초과가 실제로 걸리는지 테스트로 검증")에 따라 **라이브러리 동작이 아니라 우리 config 빈이 시간 초과를 배선했는지**를 실제 서버로 확인한다. refine-docs 단계에서 이 구분(배선 확인은 실제 로컬 서버로 한다)을 testing.md에 반영하고, package-structure.md 외부 API 연동 절의 예에 카카오 config를 더할지 본다.
- 사용자 결정이 필요할 수 있는 관찰(이번 범위 밖): 토큰 교환 시간 초과·카카오 5xx가 401 `INVALID_SOCIAL_CODE`("다시 시도해주세요")로 나가 인가코드 오류와 구분되지 않는다. 로그인 콜백의 실패가 FE 리다이렉트가 아니라 브라우저에 JSON으로 보인다. 둘 다 기존 동작이다.
- 운영 영향: 새 환경변수가 없어 ECS task definition·Secrets Manager 변경은 필요 없다.
