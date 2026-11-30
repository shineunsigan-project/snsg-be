## 배경

- Linear SHI-227 "어드민 로그인 실패 잠금의 동시 요청 우회 차단". 운영 배포 전 점검에서 나온 보안 버그다.
- 작업 유형: **버그 수정**. 단, 잠금 포트(`LoginAttemptPort`)의 계약이 바뀌어 포트 상호작용을 단정하는 기존 테스트의 `verify` 줄과, 성공이 잠금을 풀던 단정 하나가 바뀐다(GOAL 2·3에 전·후를 적었다).

### 재현 상태 (베이스 `1e29a3d`)

- 대상: `POST /api/admin/v1/auth/login` → `AdminLoginFacade.login` → `RedisLoginAttemptAdapter`.
- 지금 흐름은 세 단계가 따로 돈다.
  1. `isLocked`(`admin-login-lock:{loginId}` 존재 확인)
  2. 계정 조회 + BCrypt 대조(약 80ms)
  3. 실패면 `recordFailure`(INCR + EXPIRE, MULTI/EXEC). 결과가 `admin.login-max-failures`(5)에 닿으면 `lock()`(잠금 키 SET + 횟수 키 DEL, MULTI/EXEC). 성공이면 `reset()`(횟수 키와 **잠금 키**를 함께 DEL).
- 같은 loginId로 틀린 비밀번호 후보 수백 개를 동시에 보내면 모두 1단계에서 `isLocked=false`를 보고 2단계 대조까지 간다.
  - 잠금이 걸릴 때 횟수 키를 지우므로, 진행 중이던 실패들은 다시 1부터 센다.
  - 결과: 15분 창에서 대조 횟수가 5가 아니라 동시 처리 수만큼 된다.
  - 그중 맞는 비밀번호가 있으면 `reset()`이 방금 걸린 잠금까지 지우고 토큰을 발급한다.

### 바라는 동작 (요구사항)

동시 요청에서도, 한 loginId에 대해 잠금 기간 안의 비밀번호 대조 횟수가 `login-max-failures`를 넘지 않는다. 기존 설계 의도(`.claude/rules/package-structure.md` 보안 체인 절 "로그인 실패 잠금")는 유지한다.
- 계정 존재와 무관하게 입력 문자열 그대로 묶는다.
- 잠긴 동안 조회·대조·기록하지 않는다.
- 비밀번호가 맞으면 횟수를 지운다.
- 응답 시간·응답 코드로 계정 존재가 드러나지 않는다.

### 권장안 (spec이 정한 것. 승인 단계에서 사용자가 확인한다)

**대조 전에 "시도"를 먼저 센다.** 횟수 확인과 증가를 Redis에서 원자적으로 한 번에 한다.

1. 대조 전에 원자 연산 하나로 아래를 한다.
   - 잠금 키가 있으면 거부한다.
   - 지금 횟수가 `maxFailures` 이상이면 거부한다. 이때 INCR도 TTL 갱신도 하지 않는다.
   - 둘 다 아니면 INCR하고 TTL(`loginLockDuration`)을 건 뒤, 이번 시도의 번호(1..max)를 돌려준다.
   - 거부는 대조 없이 401 `ADMIN_LOGIN_LOCKED`다.
2. 받은 번호로만 계정 조회와 대조를 한다.
   - 번호는 원자적으로 1..max 중 하나씩만 나가므로, 동시 요청이 몇 개든 한 창에서 대조는 최대 max번이다.
3. 실패이고 번호가 max면 잠근다. 잠금 키 SET(TTL) + 횟수 키 DEL이고, 지금의 `lock()`과 같다. 응답은 `ADMIN_LOGIN_LOCKED`다.
   - 번호가 max보다 작은 실패는 더 할 일이 없다. 횟수는 1단계에서 이미 셌다. 응답은 `INVALID_ADMIN_CREDENTIALS`다.
4. 성공(비밀번호 일치)이면 **횟수 키만** 지운다. **잠금 키는 지우지 않는다.**

#### 근거

- "확인 → 대조 → 기록"을 분산 락으로 감싸면 BCrypt 대조 동안 락을 잡아야 해 정상 사용자의 동시 로그인까지 줄을 세운다. 시도 번호를 원자적으로 나눠 주면 대조는 병렬 그대로이고 상한만 지킨다.
- 1단계가 "잠금 키 확인 → GET → INCR → PEXPIRE" 여러 명령이라 MULTI/EXEC로는 조건 분기를 못 한다. Lua 스크립트 하나로 원자성과 TTL을 함께 보장한다. INCR과 TTL이 한 스크립트라 TTL 없는 키가 남지 않는다(Redis 절 "TTL을 반드시 건다").
- 성공이 잠금을 풀지 않게 한 이유가 있다. 잠금은 실패로만 생기고, 순차 요청에서는 잠긴 동안 대조 자체를 하지 않는다. 따라서 "잠금이 있는데 성공"은 동시 요청 사이에서만 생긴다. 그때 성공한 요청은 토큰을 받지만, 이미 건 잠금은 끝까지 유지한다(보수적 선택).

#### 정상 사용자 관점의 동작 변화

- **순차 요청은 지금과 같다.**
  - 4번 틀리고 5번째에 맞으면 성공하고 횟수가 0이 된다.
  - 5번 틀리면 5번째 응답이 `ADMIN_LOGIN_LOCKED`이고, 그때부터 15분 잠긴다.
  - 잠긴 동안 다시 시도해도 잠금 시간이 늘지 않는다.
  - 성공하면 횟수를 지운다.
  - 시도 사이가 15분 넘게 벌어지면 횟수가 사라진다.
- **맞는 비밀번호도 응답 전까지는 시도 1회로 잡힌다.** 성공하면 바로 지워지므로 순차 사용에서는 차이가 없다.
- **응답을 기다리는 같은 아이디의 시도가 이미 max건이면, 그다음 동시 요청은 대조 없이 `ADMIN_LOGIN_LOCKED`다.**
  - 이 거부는 횟수·잠금 시간을 늘리지 않는다.
  - 앞선 시도들이 성공으로 끝나면 잠금은 남지 않는다.
- 동시 요청 사이에서 이미 잠금이 걸린 뒤 맞는 비밀번호로 성공한 요청은 토큰을 받는다. 잠금은 남아 다음 로그인이 15분 동안 `ADMIN_LOGIN_LOCKED`다.
- 대조 도중 요청이 비정상 종료(500, 서버 종료)되면 그 시도는 횟수에 남는다. 마지막 TTL(15분)이 지나면 사라진다. 안전한 쪽으로 남는 것이라 따로 되돌리지 않는다.

## 환경

- 워크트리: `C:\Users\ks\nss\dev\snsg-be\wt-SHI-227` (브랜치 `fix/SHI-227-admin-login-lock-race`, 베이스 `1e29a3d`)
- 메인 작업 디렉터리 `C:\Users\ks\nss\dev\snsg-be\snsg-be`는 읽기만 한다. 워크트리 밖 파일은 고치지 않는다.
- 셸은 PowerShell이 기본이고 Bash도 쓸 수 있다. 아래 검증 명령은 Bash 문법이다. `&&`는 PowerShell 5.1에서 동작하지 않는다.
- DB·Redis·8080 포트는 모든 워크트리가 공유한다(`.claude/rules/git-workflow.md` "워크트리를 쓸 때 주의").
  - 다른 워크트리가 동시에 테스트를 돌릴 수 있다. 테스트는 한 번에 한 워크트리에서만 돌리도록 오케스트레이터와 조율한다.
  - `snsg-postgres`·`snsg-redis` 컨테이너가 꺼져 있으면 `@SpringBootTest` 계열(Redis adapter 테스트 포함)이 실패한다(skip이 아니다). 테스트 전에 `docker ps`로 확인하고, 꺼져 있으면 `docker start snsg-postgres snsg-redis`로 켠다. 그래도 안 되면 코드를 고치지 말고 멈춰서 보고한다.
- `snsg/.env`는 이 워크트리에 있다.
- 마이그레이션·새 환경변수·새 설정 키를 더하지 않는다. `admin.login-max-failures`(5)·`admin.login-lock-duration`(15m)을 그대로 쓴다.
- 베이스에서 이미 실패하는 테스트는 확인하지 않았다(spec 단계에서 gradle을 돌리지 않았다). 이번 변경과 무관한 실패가 나오면 고치지 말고 보고한다.

## GOAL

1. **동시 요청 회귀 테스트(재현).** 실제 Redis와 실제 `RedisLoginAttemptAdapter`를 쓰고, `AdminLoginFacade.login`을 여러 스레드에서 동시에 부른다. 테스트가 통과한다.
   - 위치: `AdminLoginFacadeTest` 또는 `RedisLoginAttemptAdapterTest` 안. `.claude/rules/testing.md`의 Redis adapter 테스트 항목과 동시성 테스트 항목을 따른다.
   - 설정값: 기존 테스트 상수와 같은 max 3, 잠금 7분.
   - 고정 loginId를 쓰고, 그 아이디의 `admin-login-fail:`·`admin-login-lock:` 키를 `@AfterEach`에서 이름으로 지운다. 기존 `testlockfixed01`과 다른 아이디다.
   - 대조 포트(`PasswordHashPort`)는 호출 수를 세고, 실제 BCrypt처럼 대조마다 수십 ms 걸리는 대역으로 둔다. 계정 조회는 승인된 계정을 돌려주는 대역이다.
   - 스레드는 `CountDownLatch`(준비·출발)로 맞춰 동시에 출발시킨다.
   - (a) **모두 틀린 비밀번호로 20개를 동시에 보낸다.**
     - 비밀번호 대조 호출 수가 **정확히 3**이다.
     - 응답은 `INVALID_ADMIN_CREDENTIALS` **2건**, `ADMIN_LOGIN_LOCKED` **18건**이다.
     - 끝난 뒤 `admin-login-lock:{loginId}`가 있고 TTL이 0초 초과, 7분 이하다.
   - (b) **(a)에 이어 맞는 비밀번호로 한 번 더 부른다.**
     - `ADMIN_LOGIN_LOCKED`다.
     - 대조 호출 수는 3 그대로다.
     - 토큰 발급 포트가 불리지 않는다.
   - 검증: `cd snsg && ./gradlew cleanTest test --tests '*AdminLoginFacadeTest' --tests '*RedisLoginAttemptAdapterTest'` → BUILD SUCCESSFUL, 실패 0
   - 검증: `cd snsg && grep -l "CountDownLatch" src/test/java/com/shineunsigan/snsg/admin/application/AdminLoginFacadeTest.java src/test/java/com/shineunsigan/snsg/admin/infrastructure/redis/RedisLoginAttemptAdapterTest.java` → 한 파일 이상 출력
   - 같은 명령을 3회 돌려 모두 통과한다(`cleanTest` 포함이라 매번 실제로 돈다).

2. **기존 `AdminLoginFacadeTest`(Mockito) 시나리오와 기대 ErrorCode를 그대로 유지한다.**
   - 대상 시나리오: `login`, `unknownLoginId`, `wrongPassword`, `pendingApproval`, `notApprovedStatus`, `wrongPasswordHidesStatus`, `lockedOnLastFailure`, `lockedRejectsEvenCorrectPassword`, `passwordOverHashLimit`.
   - 각 테스트의 `assertError` 기대 코드와 결과 단정(토큰 값, 세션 만료, `verifyNoInteractions(adminTokenPort, adminRefreshTokenStorePort)`)은 바꾸지 않는다.
   - 바꿔도 되는 것은 `LoginAttemptPort`의 스텁·`verify` 줄뿐이다. 포트 메서드 이름·인자가 바뀐 만큼만 맞춘다. 단정의 뜻은 아래처럼 유지한다.
     - 성공·403 상태 시나리오: 횟수를 지우는 포트 호출이 있고, 실패 기록·잠금이 없다.
     - 실패 시나리오: 그 시도의 실패를 포트에 알린다(max·잠금 시간 설정값 전달 포함).
     - `lockedRejectsEvenCorrectPassword`: 시도 시작이 거부되면 `adminQueryService`·`passwordHashPort`·토큰 포트와 상호작용이 없고, 실패 기록·횟수 삭제도 없다.
     - `lockedOnLastFailure`: max번째 시도의 실패는 `ADMIN_LOGIN_LOCKED`다.
   - 검증: GOAL 1의 첫 명령과 같다.

3. **`RedisLoginAttemptAdapterTest`에서 바뀌는 단정은 아래 하나뿐이다.** 나머지는 같은 뜻으로 새 포트 API에 맞춘다.
   - `countsFailuresWithTtl`: 횟수 키 TTL이 0 초과, 잠금 시간 이하이고, max 전에는 잠기지 않는다.
   - `locksAtMaxFailures`: max에서 잠기고 잠금 키 TTL이 0 초과, 잠금 시간 이하다.
   - `reset`
     - 전: max번 실패로 잠근 뒤 `reset` → `isLocked` **false**, 횟수 키 없음, 다음 실패가 1부터 센다.
     - 후: max번 실패로 잠근 뒤 횟수 삭제(성공 처리) → **잠금 키가 그대로 있고** 다음 시도가 거부된다. 잠기지 않은 상태에서 횟수 삭제 → 횟수 키가 없고 다음 시도 번호가 1이다. `@DisplayName`도 바뀐 동작으로 고친다.
   - 새 단정: 시도가 거부될 때(잠금 키 있음, 또는 횟수가 이미 max) 횟수 키의 값과 TTL이 늘지 않는다. TTL은 거부 전 값 이하다.
   - 검증: GOAL 1의 첫 명령과 같다.

4. **아키텍처 규칙과 어드민 보안 경계가 깨지지 않는다.**
   - 검증: `cd snsg && ./gradlew cleanTest test --tests '*ArchitectureTest' --tests '*AdminSecurityConfigTest' --tests '*AdminAuthControllerTest'` → BUILD SUCCESSFUL, 실패 0

5. **FE 문서에 바뀐 동작을 적는다.** 대상은 `docs/admin-api-guide.md` 로그인 절의 잠금 항목과 에러 표의 `ADMIN_LOGIN_LOCKED` 행이다.
   - 응답을 기다리는 같은 아이디의 시도가 이미 5건이면, 그다음 요청은 비밀번호를 확인하지 않고 401 `ADMIN_LOGIN_LOCKED`다.
   - 이 응답은 잠금 시간·횟수를 늘리지 않는다.
   - 응답 전까지 버튼을 막으면 생기지 않는다.
   - 순차 사용의 기존 문장(5회 연속 실패, 15분, 성공 시 0, 다섯 번째 실패 시각부터 15분)은 그대로 둔다.
   - 검증: `grep -n "ADMIN_LOGIN_LOCKED" C:/Users/ks/nss/dev/snsg-be/wt-SHI-227/docs/admin-api-guide.md` → 로그인 절 잠금 항목 또는 에러 표 행에 동시 요청(응답 전 시도) 문구가 있는 줄이 하나 이상
   - 검증: `git -C C:/Users/ks/nss/dev/snsg-be/wt-SHI-227 diff --staged -- docs/admin-api-guide.md | grep -c '^-[^-]'` → 1 이하. 기존 순차 문장을 지우지 않는다. 고쳐도 되는 기존 줄은 에러 표의 `ADMIN_LOGIN_LOCKED` 행 하나뿐이다.

6. **변경 범위가 허용 목록 안이다.**
   - 검증: `git -C C:/Users/ks/nss/dev/snsg-be/wt-SHI-227 diff --staged --name-only` → 모든 경로가 아래 중 하나다.
     - `snsg/src/main/java/com/shineunsigan/snsg/admin/application/` 아래
     - `snsg/src/main/java/com/shineunsigan/snsg/admin/infrastructure/redis/` 아래
     - `snsg/src/main/resources/` 아래 Lua 스크립트 파일. 스크립트를 파일로 둘 때만. yaml·마이그레이션은 아니다.
     - `snsg/src/test/java/com/shineunsigan/snsg/admin/` 아래
     - `docs/admin-api-guide.md`
     - `.claude/tasks/SHI-227/task.md`
   - `admin/presentation/`·`docs/openapi-admin.yaml`·`docs/openapi.yaml`·`*.yaml` 설정·`db/migration/`이 바뀌면 FAIL이다.
   - 검증: `cd C:/Users/ks/nss/dev/snsg-be/wt-SHI-227 && git diff --staged -U0 | grep -E '^\+.*\$2[aby]\$[0-9]{2}\$'` → 출력 없음. BCrypt 해시 리터럴을 남기지 않는다(`.claude/rules/testing.md`).

## 비목표

- 잠금 정책 값(5회·15분)과 설정 키를 바꾸지 않는다. 새 설정을 더하지 않는다.
- IP 단위 제한, 전역 속도 제한, CAPTCHA는 하지 않는다.
- 사용자(auth) 로그인·refresh, 어드민 재발급(`AdminReissueTokenFacade`)은 건드리지 않는다.
- `AdminAuthController`의 `@Operation` description과 `docs/openapi-admin.yaml`은 고치지 않는다. 순차 기준 문장("5회 연속 실패하면 15분 잠김")은 여전히 참이다. 동시 요청 안내는 `docs/admin-api-guide.md`에만 적는다.
- 응답 코드·메시지(`AdminErrorCode`)를 더하거나 바꾸지 않는다.
- `.claude/rules/`·CLAUDE.md는 이 단계에서 고치지 않는다. 다음 두 자리는 refine-docs 단계가 갱신한다.
  - `package-structure.md` 보안 체인 절 "로그인 실패 잠금": 시도를 먼저 센다, 성공은 잠금을 풀지 않는다.
  - Redis 절: 조건 분기가 있는 원자 연산은 Lua를 쓴다.
- 판단 분기
  - 동시 요청 테스트(GOAL 1)가 수정 전 코드에서 실패하는지 확인한다. 수정 전 상태로 잠시 되돌려 돌리고 원복하며, 결과를 implement 보고에 적는다. 수정 전에도 통과하면 테스트가 경쟁을 만들지 못하는 것이다. 대조 지연·래치 배치를 다시 보고, GOAL을 완화하지 않는다.
  - 간헐 실패를 재시도·sleep 늘리기로 덮지 않는다(`.claude/rules/testing.md` 동시성 항목). 원자성이 깨진 곳부터 본다.
  - 맞는 비밀번호가 섞인 동시 요청에서 대조 수가 max 이하라는 단정은 넣지 않는다. 성공이 횟수를 지운 뒤 늦게 도착한 요청이 새 번호를 받을 수 있다. 맞는 비밀번호를 가진 쪽은 이미 로그인할 수 있으므로 우회가 아니다. 순차 기준 "성공하면 0"을 유지한 결과다.

## 제약

- 패키지 구조·포트·Redis 키·TTL·MULTI/EXEC 규칙은 `.claude/rules/package-structure.md`를 따른다. 관련 절은 보안 체인 절 "로그인 실패 잠금"과 Redis 절이다.
- facade는 트랜잭션을 걸지 않는다. Redis는 `port/out`으로만 부른다(application은 infrastructure를 import하지 않는다).
- 테스트는 `.claude/rules/testing.md`를 따른다. 실제 Redis, 고정 키, 이름으로 지우기를 지키고, 패턴 삭제를 하지 않는다. 해시 리터럴도 남기지 않는다.
- 임시 파일은 `.claude/rules/temp-files.md`를 따른다. 스테이징 전에 워크트리에서 치운다.
- 요청에 없는 수정은 하지 않는다. 각 GOAL 항목이 요구하는 것만 건드린다.

## 참고

### 제안 (구현이 바꿔도 된다)

- 포트 형태는 예시다.
  - `LoginAttemptPort`
    - 시도 시작: 시도 번호를 돌려주거나 거부를 알린다. 예: `OptionalInt tryStart(loginId, maxFailures, lockDuration)`.
    - 실패 기록: 번호가 max 이상이면 잠그고 참을 돌려준다. 예: `boolean recordFailure(loginId, attempt, maxFailures, lockDuration)`.
    - 성공: 횟수 키만 지운다. 예: `reset(loginId)`.
  - `isLocked`는 쓰는 곳이 없어지면 지운다(직접 만든 고아 정리).
- 시도 시작 Lua 예시. KEYS[1]은 횟수 키, KEYS[2]는 잠금 키, ARGV[1]은 max, ARGV[2]는 TTL(ms)이다. `DefaultRedisScript<Long>` + `StringRedisTemplate.execute(script, keys, args...)`로 부른다.
  ```lua
  if redis.call('EXISTS', KEYS[2]) == 1 then return 0 end
  local n = tonumber(redis.call('GET', KEYS[1]) or '0')
  if n >= tonumber(ARGV[1]) then return 0 end
  n = redis.call('INCR', KEYS[1])
  redis.call('PEXPIRE', KEYS[1], ARGV[2])
  return n
  ```
- 잠금(번호 == max의 실패)은 지금의 `lock()`(SET 잠금 키 TTL + DEL 횟수 키, MULTI/EXEC)을 그대로 쓴다.
- facade 흐름: 시도 시작(거부면 `ADMIN_LOGIN_LOCKED`) → 조회 → 대조 → 실패면 실패 기록(잠김이면 `ADMIN_LOGIN_LOCKED`, 아니면 `INVALID_ADMIN_CREDENTIALS`) → 성공이면 횟수 삭제 → 상태 확인 → 발급. 클래스 javadoc의 순서 설명도 맞춘다.
- 동시성 테스트 구성 예:
  - Spring 컨텍스트에서 `LoginAttemptPort`(실제 Redis adapter)만 주입받는다.
  - facade는 기존 Mockito 테스트처럼 `new AdminLoginFacade(...)`로 직접 만든다.
  - `PasswordHashPort`는 `AtomicInteger`로 호출을 세고 50ms쯤 멈췄다가 false를 돌려주는 람다·익명 클래스로 둔다.
  - `AdminQueryService`·토큰 포트는 Mockito mock이다.
  - 이렇게 하면 `@MockitoBean`으로 새 컨텍스트 구성을 만들지 않는다(DB 연결 수, `.claude/rules/testing.md`).
  - 스레드 풀은 20 이상으로 해 모두 동시에 대기하게 한다.

### 따라 할 기존 코드

- 흐름: `admin/application/AdminLoginFacade.java:35` `login`. 공개 메서드는 단계 이름만 보이게 private 메서드로 나눈 구조를 유지한다.
- Redis 원자 묶음: `admin/infrastructure/redis/RedisLoginAttemptAdapter.java:55` `increaseFailures`·`:65` `lock`·`:72` `executeInTransaction`. MULTI/EXEC 패턴이다. Lua(`RedisScript`)는 저장소에 아직 없다. 새 패턴이며 Redis 절의 TTL·원자성 규칙을 따른다.
- 오류: `admin/domain/exception/AdminErrorCode.java:19` `ADMIN_LOGIN_LOCKED`(`ErrorType.UNAUTHENTICATED`). 새 코드는 만들지 않는다.
- 테스트(Redis): `admin/infrastructure/redis/RedisLoginAttemptAdapterTest.java`. `@SpringBootTest`, 고정 아이디, `@AfterEach` 이름 삭제를 따른다.
- 테스트(facade 흐름): `admin/application/AdminLoginFacadeTest.java:74` `setUp`. 설정 record와 `AdminTokenIssuer`를 직접 만드는 방식을 따른다.
- 테스트(동시성): `schedule/application/ScheduleCommandServiceTest.java:376` `Concurrency`. 래치 둘(준비·출발)과 성공·실패 코드 집계를 따른다. DB 트랜잭션 설정(`NOT_SUPPORTED`)은 Redis만 쓰면 필요 없다.

### 참고 사실

- 운영 Redis는 단일 노드다(`spring.data.redis.host/port`, 클러스터 설정 없음). 두 키를 한 스크립트에서 다뤄도 슬롯 문제는 없다.
- `docs/admin-api-guide.md:138-142`가 로그인 잠금 항목이고 `:485`가 에러 표 `ADMIN_LOGIN_LOCKED` 행, `:535`가 화면 표의 로그인 행이다. `:535`에는 이미 "응답 전까지 버튼을 막는다"가 있다.
