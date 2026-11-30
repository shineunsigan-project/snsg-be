---
paths:
  - "snsg/src/test/**/*.java"
---

# Testing

## 기준 한 줄

**우리가 내린 판단만 테스트한다.** 프레임워크·라이브러리가 보장하는 동작은 테스트하지 않는다.
코드를 짜고 "이걸 테스트해야 하나" 싶으면 이렇게 묻는다. **이 테스트가 빨간불이 되면 우리 버그인가, 아니면 라이브러리가 바뀐 것인가?** 후자면 쓰지 않는다.

## 계층별 범위

| 계층 | 테스트한다 | 테스트하지 않는다 | 방식 |
|---|---|---|---|
| domain | 불변식, 상태 전이, 계산 규칙 | getter, 단순 위임 | 순수 JUnit. Spring·mock 없이 |
| application | **분기와 예외가 있는 흐름** (가입/로그인 갈림, 권한 검사, 상태 전이 호출) | repository를 그대로 호출해 돌려주기만 하는 메서드 | JUnit + Mockito. repository·`port/out`을 mock |
| infrastructure | 커스텀 쿼리, **DB 제약(부분 유니크 인덱스 등)**, 외부 API adapter의 요청·응답 변환 | Spring Data가 만들어주는 기본 메서드(`save`, `findById`) | `@DataJpaTest`(실제 PostgreSQL), `MockRestServiceServer` |
| presentation | **인증·인가 경계**(토큰 없이 부르면 막히는지), 우리가 정한 요청 검증 규칙과 에러 코드 | 라우팅, JSON 직렬화, Bean Validation 연동, 405·415 처리 | `@WebMvcTest` + Service mock |

**domain이 가장 넓고 presentation이 가장 좁다.** domain 테스트는 Spring 없이 밀리초 단위로 돌고, 규칙이 그대로 들어 있어 실패하면 원인이 바로 보인다. 같은 규칙을 service 테스트로 간접 확인하면 mock을 거친 무거운 경로를 지나고, 실패했을 때 서비스 문제인지 엔티티 문제인지 구분되지 않는다.

## 쓰지 않는 테스트

- 설정만 추가한 변경. 앱이 뜨는지, DB·Redis에 붙는지는 실행으로 확인하고 결과를 PR의 test 절에 적는다.
  - 스케줄러가 실제로 도는지는 `./gradlew bootRun` 로그의 SQL로 확인한다(local 프로파일이 `org.hibernate.SQL: debug`라 0건 갱신도 찍힌다). `format_sql: true`라 SQL 한 문장이 여러 줄로 찍힌다. grep은 줄을 이어 붙인 뒤 하거나, 한 줄에 같이 찍히는 짧은 문자열로 찾는다. 예: UPDATE는 `update` / `schedules s1_0` / `set` / `<컬럼>=...`이 각자 한 줄이라 `grep -ci "update schedules"`는 0이다. `grep -A3 -E '^\s*update\s*$' <로그> | grep -c "<컬럼>='<값>'"`처럼 `update` 단독 줄과 그 뒤 몇 줄에서 찾는다(SHI-215). 로그는 세션 스크래치패드에 두고 확인 후 지운다(`.claude/rules/temp-files.md`).
  - Windows에서 `bootRun` 출력을 파일로 받으면 콘솔 인코딩(CP949)으로 저장돼, 한글 문구로 grep하면 걸리지 않는다(SHI-181). 같은 줄에 찍히는 ASCII 문자열(`regionCode=11440` 등)로 찾는다.
- 라이브러리 객체를 직접 만들어 검증하는 것(`new ObjectMapper()` 등). 앱이 실제로 쓰는 설정과 달라 통과해도 의미가 없다.
- DTO 변환 메서드(`XxxResponse.from`)처럼 필드를 그대로 옮기는 코드. 변환 중 계산이나 분기가 들어가면 그때 테스트한다.
- 커버리지 숫자를 목표로 삼지 않는다. 숫자를 채우려고 쓰는 테스트가 위 항목들이다.

- `@SpringBootTest`는 계층을 넘는 흐름 확인이 꼭 필요할 때만 쓴다.
- 성공 케이스뿐 아니라 예외 분기(어떤 ErrorCode가 나오는지)도 검증한다.
- 테스트 클래스는 대상 클래스와 **같은 패키지, 같은 이름 + `Test`**로 둔다. 테스트는 원래 코드와 **별도 커밋**으로 올린다.
- Spring Boot 4는 슬라이스 테스트에 기술별 test 스타터가 필요하다 (예: `spring-boot-starter-webmvc-test`). 없으면 build.gradle에 추가한다.
- Boot 4에서 슬라이스 테스트 애너테이션의 패키지도 바뀌었다. `@DataJpaTest`는 `org.springframework.boot.data.jpa.test.autoconfigure`에 있다(`...boot.test.autoconfigure.orm.jpa` 아님). 스타터는 `spring-boot-starter-data-jpa-test`.
- `@DataJpaTest`는 `@Entity`와 Spring Data repository만 등록한다. `@Repository` 구현체를 쓰려면 `@Import`로 직접 넣는다.
- `@DataJpaTest`는 기본적으로 DataSource를 임베디드 DB로 바꿔치기한다. **우리 스키마는 PostgreSQL 전용 문법(부분 유니크 인덱스)에 의존하므로 반드시 실제 PostgreSQL로 돌린다.** `@AutoConfigureTestDatabase(replace = NONE)`로 `.env`가 가리키는 로컬 PostgreSQL 컨테이너(`snsg-postgres`)에 붙인다. Testcontainers는 쓰지 않는다(의존성 없음). 임베디드로 돌리면 제약이 아예 만들어지지 않아, 테스트는 통과하는데 운영에서 중복 데이터가 들어간다.
- **DB 연결 수는 "캐시된 테스트 컨텍스트 수 × Hikari 풀 크기"다.** Spring은 컨텍스트를 구성(`@Import` 조합 등)별로 캐시해 JVM이 끝날 때까지 닫지 않고, 컨텍스트마다 풀을 하나씩 잡는다. 기본 풀(10)로는 DB 슬라이스 구성이 열 개쯤 되면 PostgreSQL `max_connections`(100)를 넘어 `FATAL: sorry, too many clients already`로 컨텍스트가 뜨지 않는다. 그래서 `snsg/build.gradle`의 test 태스크가 `spring.datasource.hikari.maximum-pool-size`를 3으로 둔다(SHI-156에서 DB 테스트 컨텍스트가 늘며 간헐 실패가 났다).
  - 한 테스트에서 동시에 쓰는 연결이 셋을 넘어야 하면 이 값을 함께 본다. 지금 가장 많이 쓰는 곳은 `ScheduleCommandServiceTest`의 동시 개설·동시 참여(각 둘)다.
  - 실패가 간헐적이라 한 번 통과한 결과로 안심하지 않는다. DB 슬라이스 구성을 더한 작업은 `./gradlew cleanTest build`로 전체를 다시 돌려 확인한다.
- 한 대상 클래스에 Mockito 흐름 테스트와 실제 PostgreSQL 테스트가 함께 필요하면, 테스트 클래스 이름 규칙(대상 이름 + `Test`)을 지키며 `@Nested` 클래스로 나눠 각자 애너테이션을 단다. 예: `ScheduleCommandServiceTest`의 `Flow`(Mockito), `Concurrency`·`SavedSchedule`(`@DataJpaTest`), `UserWithdrawalCommandServiceTest`의 `Flow`·`Stored`.
  - `@ConfigurationProperties` record(`NicknameProperties` 등)는 `@DataJpaTest`에 올라오지 않는다. 테스트 클래스에 static `@TestConfiguration`을 두고 record를 `@Bean`으로 직접 만들어 `@Import`에 넣는다. Mockito 쪽과 같은 값을 쓰도록 record 상수를 한 곳에 둔다. 예: `UserWithdrawalCommandServiceTest.PropertiesConfig`.
- **DB를 모든 워크트리가 공유하므로, 사용자로 범위가 좁혀지지 않는 쿼리(모집 중 일정 목록 등) 테스트에는 다른 테스트·워크트리의 행이 섞인다.** 테스트마다 무작위 키(무작위 `categoryId` 등)로 행을 넣고 그 키를 필터로 걸어 넣은 행만 골라 단정한다. 다른 필터(지역·날짜·커서)를 볼 때도 그 키를 함께 건다. 시각 경계는 `now`를 인자로 받는 repository 메서드에 고정 시각을 넘겨 본다. 예: `ScheduleRepositoryImplTest`의 모집 중 목록 테스트.
  - 필터로 걸 무작위 키가 없는 쿼리(시각 조건만 있는 배치 대상 조회)는 기준 시각을 과거 고정 값(예: `2020-01-01T12:00`)으로 넘기고 넣은 행의 시각을 그 근처에 둔다. 실제 데이터는 시각이 미래라 걸리지 않는다. 그래도 결과 전체가 아니라 넣은 행의 id가 있는지와 넣은 행끼리의 순서로만 단정한다. 예: `UserWithdrawalRepositoryImplTest`(비식별 대상 keyset 페이지).
  - 시각 기준 keyset 목록(필터 키 없음)도 같다. 넣은 행의 `created_at`을 과거 고정 값으로 native INSERT하고(`@CreatedDate`가 덮으므로 엔티티 저장으로는 못 넣는다) 그 직전 커서로 읽는다. 예: `AdminRepositoryImplTest.FindAll`(`2020-01-01T12:00` 근처, 커서는 그 1분 전).
- 잠금(`.claude/rules/package-structure.md` "동시 요청과 잠금")은 실제 PostgreSQL에서 **커밋까지 거치는** 동시성 테스트로 확인한다. 테스트 트랜잭션 하나 안에서는 잠금이 경쟁하지 않는다. 예: `ScheduleCommandServiceTest.Concurrency`(동시 개설, 마지막 자리 동시 참여, 같은 일정 동시 취소), `AdminCommandServiceTest.Stored`(같은 승인 대기 어드민에 승인·거절 동시), `PlaceReviewCommandServiceTest.Stored`(같은 장소에 적재 반영 `upsert`·폐업 처리 `closeMissing`과 어드민 수정 동시).
  - 서로 다른 컬럼을 바꾸는 두 작업(lost update)은 성공 수가 아니라 **커밋된 행이 두 변경을 모두 담는지** 단정한다. 예: 어드민이 정한 상태·화면 값과 적재가 정한 원천 값·`is_closed`·`reviewed_by`를 한 행에서 native SELECT로 본다.
  - 배치 쪽 작업에 안전장치가 있으면 테스트 행이 걸리지 않게 데이터를 맞춘다. 예: 폐업 처리는 폐업 비율이 상한을 넘으면 멈추므로, 무작위 원천 지역(실제 시군구와 겹치지 않는 `97000~97999`)에 다시 확인된 열린 행을 함께 넣는다.
  - 감사 주체가 필요한 동시 호출은 스레드 안에서 SecurityContext에 principal을 넣고 `finally`에서 `clearContext()`한다. SecurityContext는 스레드마다 따로라 테스트 스레드에 넣은 값은 작업 스레드에 보이지 않는다. 예: `AdminCommandServiceTest.Stored.asMaster`.
  - 클래스에 `@Transactional(propagation = Propagation.NOT_SUPPORTED)`를 달아 테스트 트랜잭션을 끄고, 서비스 호출이 각자 커밋하게 한다.
  - 두 스레드를 `CountDownLatch` 둘(준비·출발)로 맞춰 동시에 부르고, 성공 수·실패의 ErrorCode·DB에 커밋된 행을 단정한다.
  - 커밋한 행은 `@AfterEach`에서 그 테스트만 쓰는 id(무작위 개설자 id) 기준으로 지운다. DB를 모든 워크트리가 공유하므로 테이블 전체를 지우지 않는다.
    - FK가 있으므로 구성요소 테이블부터 지운다(`schedule_cancellations` → `schedule_participants` → `schedules`). 일정에 구성요소 테이블이 늘면 정리 쿼리에도 먼저 더한다.
  - 새 동시성 테스트는 이 중첩 클래스에 메서드로 더한다. DB 슬라이스 구성(`@Import` 조합)이 늘면 컨텍스트와 연결 풀이 늘어난다(위 DB 연결 수 항목).
  - 세션 advisory lock(배치 실행 잠금)은 스레드 없이 연결 둘로 본다. 테스트 트랜잭션을 끄고(`NOT_SUPPORTED`), 테스트가 `DataSource`에서 따로 받은 연결로 같은 키를 잡은 채 adapter가 잠금을 못 얻는지, 풀면 얻는지, 작업이 예외를 던진 뒤 다른 연결이 잡을 수 있는지 본다. 해제 실패 분기는 `Connection`을 Mockito로 대신한다. 예: `PostgresPlaceImportLockAdapterTest`.
  - 간헐 실패를 sleep·재시도로 덮지 않는다. 잠금이 트랜잭션 안에 있는지, 판정보다 먼저인지, 그 행을 처음 읽는 조회에 걸렸는지부터 본다. 통과는 `cleanTest`로 여러 번 돌려 확인한다(SHI-171은 3회).
  - 동시성 테스트가 실제로 경쟁을 잡는지는 잠금을 잠시 빼고 돌려 실패하는지로 확인한 뒤 원복한다. 예: SHI-183은 `findByIdForUpdate`를 잠금 없는 조회로 바꾸면 10회 중 1회 실패, SHI-184는 적재·어드민 조회의 `@Lock`을 빼면 3회 모두 1~2건 실패했다. 실패하지 않으면 테스트가 경쟁을 만들지 못하는 것이다(래치 배치부터 다시 본다).
- `@EnableJpaAuditing`은 `SnsgApplication`이 아니라 `common/config/JpaAuditingConfig`에 둔다. 메인 클래스에 붙이면 `@WebMvcTest`가 `jpaAuditingHandler`를 만들려다 "JPA metamodel must not be empty"로 실패한다.
- 감사 필드를 검증하는 JPA 슬라이스 테스트는 `@Import`에 `JpaAuditingConfig`를 함께 넣는다.
  - 특정 주체(`Auditor.SYSTEM_SCHEDULER` 등)가 남는지 보려면 코드가 넣는 것과 같은 방식으로 `SecurityContextHolder`에 `UsernamePasswordAuthenticationToken(주체, null, List.of())`을 넣고 서비스를 부른 뒤 flush하고, native SELECT로 `updated_by`·`created_by`를 읽는다. `@AfterEach`에서 `SecurityContextHolder.clearContext()`를 부른다. 예: `UserWithdrawalCommandServiceTest.Stored`, `AdminCommandServiceTest.Stored`(MASTER adminId principal로 승인하면 `updated_by`가 그 adminId 문자열).
- MASTER 역할 어드민은 만드는 메서드가 없다(API로 만들지 않고 DB에 넣는다, `README.md`). domain 테스트에서는 `Admin.signUp`으로 만든 뒤 리플렉션으로 `role` 필드만 `MASTER`로 바꾼다. 테스트만을 위해 엔티티에 팩토리를 더하지 않는다(`.claude/rules/package-structure.md` domain 절, 팩토리를 쓸 곳이 테스트뿐이면 두지 않는다). 예: `AdminTest.StatusTransition.makeMaster`.
- SecurityContext를 바꾸는 코드(엔티티를 바꾸는 스케줄러)는 Mockito로 서비스를 대신하고, `doAnswer` 안에서 `SecurityContextHolder.getContext().getAuthentication().getPrincipal()`을 호출 시점에 캡처해 단정한다. 끝난 뒤 인증이 `null`인지도, 예외가 난 경우를 포함해 본다. `@AfterEach`에서 `clearContext()`를 부른다. 예: `UserAnonymizationSchedulerTest`, `PlaceImportSchedulerTest`.
- **테스트가 native INSERT하는 테이블에 NOT NULL 컬럼이 늘면 그 INSERT를 모두 고친다.** 엔티티 저장과 달리 Auditing이 채워주지 않는다. 감사 컬럼은 `created_by`·`updated_by`에 `'SYSTEM'`을 넣는다. 다른 도메인 테스트도 그 테이블에 INSERT할 수 있으니 저장소 전체에서 `INSERT INTO <테이블>`을 찾는다. 예: SHI-184의 `places`(`created_by`·`updated_by`·`reviewed_by`)는 place 둘과 schedule 둘(`ScheduleCommandServiceTest`, `SchedulePlaceAdapterTest`)을 고쳤다.
  - 이런 마이그레이션은 머지 전에도 공유 DB에 적용되어, 그 컬럼을 모르는 다른 워크트리의 INSERT를 깨뜨린다(`.claude/rules/git-workflow.md` "워크트리를 쓸 때 주의").
- **presentation은 JSON 직렬화를 테스트하지 않지만, Result와 이름이 다른 FE 계약 키는 단정한다.** 응답 record가 Result의 필드를 다른 이름으로 내보내면(`closed` → `isClosed`, `active` → `isActive`) 그 이름은 우리가 정한 계약이다. `jsonPath("$.data.isClosed")`처럼 키를 단정한다. 예: `AdminPlaceControllerTest`(등록 응답의 `isClosed`), `AdminRegionControllerTest`(`isActive`).
- `@WebMvcTest`는 `org.springframework.boot.webmvc.test.autoconfigure`에 있고 스타터는 `spring-boot-starter-webmvc-test`. Service는 `@MockitoBean`으로 대체한다.
- 테스트는 기본 프로파일(`local`)로 돌고, 설정값은 `snsg/.env`에서 읽는다(`application-local.yaml`의 `spring.config.import`). 새 환경변수를 추가하면 `.env`에도 넣어야 컨텍스트가 뜬다.
- **테스트에서는 스케줄링이 꺼져 있다.** `snsg/src/test/resources/config/application.yaml`의 `scheduling.enabled: false`가 끈다. `@SpringBootTest` 컨텍스트가 스케줄러를 띄우면 공유 로컬 DB의 실제 데이터에 상태 전환을 커밋한다(`@WebMvcTest`·`@DataJpaTest`는 스케줄러 빈을 올리지 않는다). `SnsgApplicationTests.schedulingIsDisabledInTests`가 꺼진 것과 main 설정이 함께 읽히는 것을 단정한다.
  - Gradle test 태스크의 `systemProperty`로 끄지 않는다. IDE의 JUnit 러너로 돌리면 적용되지 않아 스케줄러가 켜진다.
  - 테스트 전용 설정은 `src/test/resources/config/application.yaml`에 둔다. `classpath:/config/`는 `classpath:/`와 함께 읽혀 합쳐지고 우선한다. `src/test/resources/application.yaml`은 같은 경로의 main 설정을 통째로 가리므로 쓰지 않는다.
- 일괄 UPDATE(`@Modifying`, `.claude/rules/package-structure.md` 일괄 UPDATE 절)는 테이블 전체가 대상이라 공유 DB의 다른 행도 WHERE에 걸릴 수 있다. 테스트 트랜잭션이 롤백해 남지는 않지만, 다른 행을 건드리지 않고 넣은 행만 단정하도록 이렇게 쓴다. 예: `ScheduleRepositoryImplTest`의 상태 전환 테스트.
  - 기준 시각을 과거 고정 값(예: `2020-01-01T12:00`)으로 넘기고 테스트 행의 시각을 그 근처에 둔다. 실제 개설 데이터(미래 시작)는 조건에 걸리지 않는다.
  - 바뀐 건수로 단정하지 않는다. 넣은 행의 id로 native SELECT해서 상태와 감사 컬럼(`updated_by`·`updated_at`·`created_by`·`created_at`)을 단정한다. 일괄 UPDATE 뒤 영속성 컨텍스트의 엔티티는 옛 값이라 엔티티로 다시 읽지 않는다.
  - 경계(기준 시각과 같음 → 바뀜, 1분 뒤 → 그대로), 대상이 아닌 행(취소·삭제·이미 목표 상태)의 감사 값 보존, 더 늦은 기준 시각으로 한 번 더 불러도 `updated_at`이 첫 값으로 남는지(멱등)를 본다.
- 결과가 경고 로그로만 드러나는 분기는 `OutputCaptureExtension`(`org.springframework.boot.test.system`)으로 로그를 받아 단정한다. Mockito와 함께 쓸 때는 `@ExtendWith({MockitoExtension.class, OutputCaptureExtension.class})`. 예: `PlaceCommandServiceTest`, `ImportPlacesFacadeTest`(미완주 경고에 지역 코드와 이유가 있는지, 같은 응답으로 다시 적재하면 원천 변경 경고가 없는지).
- 외부 API adapter는 슬라이스 없이 `MockRestServiceServer.bindTo(RestClient.Builder)`로 테스트한다.
  - `bindTo`는 builder의 request factory를 목으로 바꾼다. 그 뒤에 request factory를 다시 걸면 목이 덮여 실제 네트워크로 나간다. 그래서 시간 초과를 거는 adapter는 완성된 `RestClient`를 주입받게 하고(`.claude/rules/package-structure.md` 외부 API 연동 절), 테스트는 `bindTo(builder)` 뒤 `builder.build()`를 넘긴다. 예: `SemasPlaceSourceAdapterTest`. 시간 초과 동작 자체는 라이브러리 동작이라 테스트하지 않는다.
  - 우리 config 빈이 시간 초과를 request factory에 걸었는지(배선)는 라이브러리 동작이 아니다. 확인할 때는 그 config 빈 메서드를 직접 불러 만든 `RestClient`로, 루프백의 실제 HTTP 서버(JDK `com.sun.net.httpserver.HttpServer`, 포트 0)를 늦게 응답시켜 부르고 `ResourceAccessException`과 원인 체인의 시간 초과 예외, 걸린 시간을 단정한다. 테스트 안에서 request factory를 따로 만들지 않는다(운영 배선을 검증하지 못한다). 서버는 `@AfterEach`에서 멈춘다. 연결 시간 초과는 네트워크 환경에 따라 결과가 달라 실제로 재현하지 않는다. 예: `KakaoClientConfigTest`(SHI-223).
  - SDK가 HTTP를 직접 열어 `MockRestServiceServer`를 쓸 수 없는 adapter(AWS SDK)는 SDK 클라이언트 인터페이스를 Mockito mock으로 두고 보낸 요청 객체를 단정한다. 실제 AWS를 부르지 않는다. 예: `S3FileStorageAdapterTest`(`S3Client` mock, 버킷·키·Content-Type·Cache-Control, 형식 밖 값이면 `verifyNoInteractions`).
  - SDK 클라이언트에 건 시간 초과는 공개 API로 꺼낼 수 있는 값만 단정한다. 예: `S3StorageConfigTest`가 `serviceClientConfiguration().overrideConfiguration().apiCallTimeout()`을 본다. HTTP 클라이언트의 연결·응답 시간 초과는 꺼내 볼 수 없어 테스트하지 않는다.
- 서버가 `LocalDateTime.now()`로 저장한 시각을 테스트가 잰 시각과 비교할 때는 테스트 쪽 값을 `truncatedTo(ChronoUnit.MICROS)`로 자른다. PostgreSQL `timestamp`는 마이크로초까지라, 같은 마이크로초 안에서 더 늦게 잰 값도 저장되면 더 작아 보인다. 예: `ImportPlacesFacadeTest.Stored`.
- 파일 저장소 adapter는 Spring 없이 JUnit `@TempDir` 아래 디렉터리를 설정 record로 넘겨 실제 파일로 테스트한다. 예: `LocalFileStorageAdapterTest`(형식 밖 경로로 디렉터리 안팎의 파일이 지워지지 않는지).
  - 설정값으로 고르는 조건부 빈(`@ConditionalOnProperty`)과 모드별 기동 실패는 앱 전체 대신 `ApplicationContextRunner`에 관련 설정 클래스·record만 올려 모드마다 본다. record는 앱의 `@ConfigurationPropertiesScan`처럼 모든 모드에서 등록한다. 예: `S3StorageConfigTest`(local·s3 빈 구성, s3에서 버킷·CloudFront 주소가 비면 실패, local은 비어도 성공).
- Redis adapter는 `@SpringBootTest`로 `.env`가 가리키는 로컬 Redis(Docker 컨테이너 `snsg-redis`)에 붙어 실제로 테스트한다. Testcontainers 의존성은 저장소에 없다. 예: `RedisRefreshTokenStoreAdapterTest`, `RedisSignUpSessionAdapterTest`.
  - Redis가 꺼져 있으면 건너뛰지 않고 실패한다. 실패하면 코드보다 컨테이너가 떠 있는지 먼저 본다.
  - 모든 워크트리가 Redis를 공유한다(`.claude/rules/git-workflow.md` "워크트리를 쓸 때 주의"). 테스트는 고정된 키(고정 UUID 사용자·세션)를 쓰고, 만든 키를 `@AfterEach`에서 이름으로 지운다. 패턴으로 찾아 지우지 않는다. 다른 작업의 키까지 지운다. 예: `RedisAdminRefreshTokenStoreAdapterTest`(고정 adminId의 `admin-refresh:`·`admin-sessions:` 키), `RedisLoginAttemptAdapterTest`.
- **비밀번호 해시는 테스트 안에서 만들고 BCrypt 해시 리터럴을 소스에 남기지 않는다.** 실제 해시처럼 보이는 문자열은 커밋 검사(`git diff --staged`에 `$2[aby]$NN$` 형식이 없어야 한다, SHI-182 GOAL)에 걸리고, 진짜 계정 해시와 구분할 수 없다. adapter로 만들고(`adapter.hash(...)`), 다른 접두사가 필요하면 만든 해시의 접두사만 바꾼다. 예: `BCryptPasswordHashAdapterTest`(`$2y$`). Mockito 테스트에서는 `"stored-hash"` 같은 해시가 아닌 문자열을 쓴다.
- `@WebMvcTest`에서 Spring Security를 쓰려면 `spring-boot-starter-security-test`가 있어야 한다. 이 모듈이 `@AutoConfigureMockMvc`에 보안 자동 설정을 넣는다. 없으면 `HttpSecurity` 빈도 `@AuthenticationPrincipal` 리졸버도 없다.
- 인가 규칙과 401 형식은 auth에서 `@Import`로 `SecurityConfig`와 인증 진입점(entry point)을 넣고, 토큰 검증 adapter를 `@MockitoBean`으로 대체해 검증한다.
  - 예: `auth/infrastructure/security/SecurityConfigTest`. `@WebMvcTest(controllers = 대상 컨트롤러)`에 `SecurityConfig`·`JwtAuthenticationFilter`·`JwtAuthenticationEntryPoint`를 `@Import`하고 `TokenPort`와 컨트롤러가 의존하는 서비스를 `@MockitoBean`으로 둔다. 테스트 코드는 ArchUnit 검사 대상이 아니라 다른 도메인 컨트롤러를 대상으로 삼아도 된다. 지금은 `UserController`·`ScheduleController`·`WithdrawalController`(auth)를 대상으로 공개 경로(닉네임 사용 가능 여부, `GET /api/v1/schedules`, `GET /api/v1/schedules/{scheduleId}`)와 인증 필요 경로(`/api/v1/users/me`의 조회·수정·사진 업로드, `GET /api/v1/users/me/withdrawal-eligibility`, `DELETE /api/v1/users/me`, `GET /api/v1/schedules/participating`·`/hosted`, `GET /api/v1/schedules/{scheduleId}/participants`, `POST /api/v1/schedules`, `POST /api/v1/schedules/{scheduleId}/cancellation`)를 함께 본다.
  - 대상 컨트롤러에 의존이 늘면 이 테스트와 그 컨트롤러의 `@WebMvcTest`에 `@MockitoBean`을 함께 더해야 컨텍스트가 뜬다.
  - 로그아웃(`DELETE /api/v1/auth/tokens`, 공개)은 `auth/infrastructure/security/LogoutSecurityConfigTest`가 본다. `AuthController`를 대상으로 `AuthCookieFactory`를 실제 빈으로 `@Import`해 쿠키 만료 `Set-Cookie`까지 단정한다. `SecurityConfigTest`는 대상 컨트롤러가 달라 그대로 두고 클래스를 나눴다(SHI-225).
  - `SecurityConfig`는 `CorsConfigurationSource` 빈을 주입받는데, 실제 빈은 `common/config/CorsConfig`가 설정값으로 만든다. 슬라이스에는 올라오지 않으므로 빈 `UrlBasedCorsConfigurationSource`를 nested `@TestConfiguration`으로 준다. CORS 규칙은 이 테스트의 대상이 아니다. CORS 규칙은 `CorsConfigTest`가 Spring 없이 실제 `CorsConfig`로 만든 소스에 경로를 넣어 본다.
- 사용자·어드민 인증의 경계는 `admin/infrastructure/security/AdminSecurityConfigTest`가 본다. **두 보안 설정과 두 토큰 필터·진입점을 실제 앱처럼 함께 올린다**(`SecurityConfig`·`JwtAuthenticationFilter`·`JwtAuthenticationEntryPoint`·`AdminSecurityConfig`·`AdminAuthenticationEntryPoint`·`AdminAccessDeniedHandler`를 `@Import`, 어드민 필터는 빈이 아니라 `AdminSecurityConfig`가 만든다). `TokenPort`·`AdminTokenPort`·`AdminQueryService`와 대상 컨트롤러의 서비스·facade만 `@MockitoBean`이다.
  - 한쪽 설정만 올리면 필터가 서블릿 필터로도 등록되는 회귀(`.claude/rules/package-structure.md` 보안 체인 절)가 드러나지 않는다.
  - 교차 401(사용자 토큰 → 어드민 경로, 어드민 토큰 → 사용자 경로)과 함께, 맞는 토큰이면 **서비스가 그 id로 불리는지**를 단정한다. 다른 체인의 필터가 인증을 지우면 principal이 null로 들어가므로 상태 코드만으로는 잡히지 않는다.
  - 역할 경계(MASTER 전용 경로)는 역할마다 본다: 토큰 없음·사용자 토큰·승인 상태 아님(`findApprovedRole`이 빈 값) → 401 `UNAUTHENTICATED`, `ADMIN` 역할 → 403이고 본문 `code`가 `MASTER_ONLY`이며 서비스·facade가 불리지 않음(`verifyNoInteractions`), `MASTER` 역할 → 2xx이고 서비스·facade가 경로의 adminId로 불림. 같은 `ADMIN` 토큰으로 `GET …/admins/me`가 200인지도 함께 본다(매처 순서 회귀). 역할은 `findApprovedRole`의 반환값으로 바꾼다.
  - 어드민 경로를 더하면 이 테스트에 공개·인증 필요·MASTER 전용 여부를 함께 더한다.
- 다른 도메인의 컨트롤러 테스트는 auth를 import하지 않는다. `@AutoConfigureMockMvc(addFilters = false)`로 필터를 끄고 `SecurityContextHolder`에 `UsernamePasswordAuthenticationToken(userId, null, List.of())`을 직접 넣는다.
  - 어드민 컨트롤러 테스트도 같다(principal은 adminId). `@WebMvcTest`가 auth의 Filter 빈(`JwtAuthenticationFilter`)을 스캔해 그 의존(`TokenPort`)을 요구하므로 `excludeFilters = @ComponentScan.Filter(type = FilterType.REGEX, pattern = "com\\.shineunsigan\\.snsg\\.auth\\..*")`로 뺀다. 예: `AdminAuthControllerTest`.
- `OpenApiSpecTest`는 그룹별 스펙(`/v3/api-docs.yaml/user`, `/v3/api-docs.yaml/admin`)을 생성해 커밋된 `docs/openapi.yaml`·`docs/openapi-admin.yaml`과 각각 비교한다. 그룹 경로는 공개 경로가 아니라 `.with(user(...))`로 인증된 요청으로 받는다(대상은 스펙 내용이지 인가가 아니다). 어드민 그룹은 서버가 내주지 않으므로 이 테스트만 `openapi.admin-group-enabled=true`, `springdoc.paths-to-exclude=`(비움)로 띄운다(`.claude/rules/api.md` 스펙 그룹과 공개 범위 절).
- `OpenApiConfigTest`는 실제 앱 설정 그대로 띄워, 서버가 토큰 없이 내주는 문서(`/v3/api-docs`, `/v3/api-docs.yaml`, `/v3/api-docs/user`, `/v3/api-docs/swagger-config`)에 어드민 경로·스키마가 없고 어드민 그룹 경로가 401·404인지 본다.
- `OpenApiSpecTest`는 줄바꿈을 정규화해 비교한다(autocrlf). build.gradle의 test task inputs에 두 스펙 파일과 `OPENAPI_UPDATE`를 넣어, 파일만 바뀌어도 테스트가 건너뛰어지지 않게 한다. 스펙 파일은 `inputs.files`로 선언한다. Gradle 9.7에서 `inputs.file(...).optional()`은 파일이 없으면 테스트 태스크를 시작하지 않아, 스펙을 처음 만들 수 없다.
- 패키지 의존 규칙(`.claude/rules/package-structure.md`)은 ArchUnit 테스트 `com.shineunsigan.snsg.ArchitectureTest`가 검사한다. 규칙 하나에 테스트 메서드 하나다.
  - 프로덕션 클래스만 검사한다(`ImportOption.Predefined.DO_NOT_INCLUDE_TESTS`). 테스트 코드는 다른 도메인을 import해도 걸리지 않는다.
  - 도메인은 base package 바로 아래 패키지 중 `common`을 뺀 것으로 자동 인식한다. 도메인 이름을 적어두지 않으므로 도메인을 추가해도 테스트를 고치지 않는다. base package 바로 아래 클래스(`SnsgApplication`)와 base package 밖(라이브러리)으로 향하는 의존은 보지 않는다.
  - 클래스 이름 접미사로 대상을 고르는 규칙이 있다. `Facade`로 끝나는 클래스와 그 메서드에 `@Transactional`(Spring·jakarta)이 없는지, `CommandService`·`QueryService`로 끝나는 클래스가 `application.port.out`의 타입 중 `EventPort`로 끝나지 않는 것에 의존하지 않는지 본다. 이름 규칙을 벗어나면 규칙이 조용히 빠지므로 클래스 이름을 바꿀 때 함께 본다.
  - Spring 컨텍스트 없이 돈다. `./gradlew test --tests '*Architecture*'`로 따로 돌릴 수 있다.
