# SNSG API 가이드

이 문서와 API 스펙만 보고 화면을 만들 수 있게 하는 게 목표다.

- **엔드포인트별 요청·응답·에러 코드**: `docs/openapi.yaml`. 코드에서 생성한다.
- **여러 호출에 걸친 흐름과 공통 규칙**: 이 문서. OpenAPI로는 표현할 수 없는 것만 적는다.
- **어드민(운영 도구) API**: 이 문서와 `docs/openapi.yaml`에는 없다. `docs/admin-api-guide.md`와 `docs/openapi-admin.yaml`을 본다.

`docs/openapi.yaml`은 `OpenApiSpecTest`가 코드와 대조한다. 코드와 다르면 빌드가 실패하므로 **스펙이 코드보다 뒤처지지 않는다.** 이 문서는 빌드가 잡아주지 않으니 사람이 챙긴다.

## 운영 반영 변경 사항 (1.1.0, 2026-11-30)

이번 운영 릴리즈에서 바뀐 계약과 FE가 할 일이다. 자세한 내용은 각 절에 있다.

**주소와 환경**

| 항목 | 값 |
| --- | --- |
| 서비스(FE) 주소 | `https://shineunsigan.com`. `https://app.shineunsigan.com`은 같은 경로로 308 리다이렉트된다 |
| API 주소 | `https://api.shineunsigan.com` (운영) |
| dev 서버 | 없다. 지금까지 dev로 쓰던 서버가 운영이 됐다. 로컬 서버는 "로컬에서 서버 띄우기" 절 |
| 데이터 | 운영 전환 때 테스트 회원·일정을 모두 지웠다. 장소·지역·활동만 남았다. 테스트하려면 카카오로 다시 가입한다 |
| swagger-ui | 운영 서버에는 없다. 스펙은 저장소의 `docs/openapi.yaml`을 본다 |

**FE가 해야 하는 것**

- **소셜 로그인 실패 처리(필수).** 콜백이 실패하면 서버가 JSON을 띄우지 않고 `{FE_URL}/auth/callback?error=<코드>`로 보낸다. `/auth/callback` 화면이 `error` 쿼리를 받아 처리해야 한다. 처리하지 않으면 실패한 사용자가 콜백 화면에 멈춘다. 코드 여섯 가지와 화면 동작은 "로그인이 실패했을 때"(카카오 동의 취소는 `SOCIAL_LOGIN_CANCELED`).
- **네이버 지도 도메인 등록.** 서비스 주소가 `shineunsigan.com`으로 바뀌었으므로 NCP Maps 애플리케이션의 웹 서비스 URL에 `https://shineunsigan.com`이 있어야 지도가 뜬다.

**FE가 바꾸지 않아도 되는 것**

- 로그아웃(`DELETE /api/v1/auth/tokens`)은 access token 없이 불러도 된다. 만료됐어도 재발급 없이 부르면 세션과 쿠키가 지워진다. 응답은 전과 같이 200 + 쿠키 만료다. credentials는 계속 포함한다. "로그아웃" 절.
- 프로필 사진(가입 중·내 정보)은 서버가 저장 전에 위치·기기 정보 등 메타데이터를 지운다. 요청·응답 형식은 같다. 구조가 깨진 파일은 400 `INVALID_PROFILE_IMAGE`다(전에는 저장될 수 있었다). "가입"·"프로필 사진 업로드" 절.

## 스펙 보는 법

- `docs/openapi.yaml`을 Swagger Editor·Postman 등에 넣어 본다.
- 서버를 띄웠다면 `/swagger-ui.html`에서 직접 호출해볼 수 있다. 우측 상단 **Authorize**에 access token을 넣으면(`Bearer` 빼고 토큰 값만) 인증이 필요한 API도 시험할 수 있다. 쿠키가 필요한 API는 같은 출처에서 열어야 쿠키가 함께 간다.
- 스펙 원본은 `/v3/api-docs.yaml`(YAML), `/v3/api-docs`(JSON)에서 받는다.
- 운영 서버에서는 swagger-ui와 스펙 경로를 열지 않는다.

## 공통 규칙

### 경로

모든 API는 `/api/v1`으로 시작한다.

### 응답 봉투

```json
{ "isSuccess": true,  "data": { } }
{ "isSuccess": false, "code": "INVALID_REFRESH_TOKEN", "message": "다시 로그인해야 합니다." }
{ "isSuccess": false, "code": "INVALID_REQUEST", "message": "요청 형식이 올바르지 않습니다.",
  "errors": [ { "field": "nickname", "message": "닉네임은 2~10자의 한글·영문·숫자·.·_만 쓸 수 있어요." } ] }
```

- **성공 여부는 `isSuccess`로 본다.** HTTP 상태 코드도 정확하게 내려가지만, 어느 쪽을 봐야 하는지 헷갈리지 않도록 본문에도 담는다.
- **`code`와 `message`는 실패 전용**이다. 성공 응답에는 들어 있지 않다.
- 화면 분기는 **`code`** 로 한다. enum 이름이라 바뀌지 않는다. 성공했을 때 분기가 필요하면 `data`의 필드로 준다.
- `message`는 표시·디버깅용이다. 문구가 바뀔 수 있다. 분기에 쓰지 않는다.
- **`errors`는 요청 필드 검증에 실패했을 때만** 들어 있다. 이때 `code`는 `INVALID_REQUEST`이고, 틀린 필드마다 `{ "field", "message" }`가 하나씩 담긴다. 여러 필드가 틀리면 모두 담기며 순서는 정해져 있지 않다.
  - `field`는 요청 JSON의 필드 이름이다. 해당 입력칸 아래에 `message`를 그대로 보여주면 된다. 값이 비었을 때도 그 필드의 형식 안내 문구가 온다.
  - 성공 응답, 업무 오류(`DUPLICATED_NICKNAME` 등), JSON 변환 실패(잘못된 JSON, 없는 enum 값, 없는 날짜, 타입 오류), 404·405 등에는 `errors`가 없다.
- 실패하면 `data`는 들어 있지 않다. 성공이어도 돌려줄 값이 없으면 빠진다(로그아웃 등).

### 모든 API에서 날 수 있는 에러

| 상태 | code | 언제 |
| --- | --- | --- |
| 400 | `INVALID_REQUEST` | 필수값 누락, 잘못된 JSON 등 요청 형식 오류. 필드 검증 실패면 `errors`에 틀린 필드가 담긴다 |
| 404·405·415 등 | `INVALID_REQUEST` | 없는 경로, 지원하지 않는 메서드나 Content-Type. 상태 코드는 원래 값 그대로다. 경로는 맞는데 대상이 없어서 나는 404는 업무 코드(`SCHEDULE_NOT_FOUND` 등)로 온다. 상태 코드가 아니라 `code`로 구분한다 |
| 401 | `UNAUTHENTICATED` | 인증이 필요한 API에 토큰이 없거나 만료·무효 |
| 500 | `INTERNAL_ERROR` | 서버 오류 |

인증 관련 코드는 다음과 같다.

| 상태 | code | 언제 | 화면에서 할 일 |
| --- | --- | --- | --- |
| 401 | `INVALID_REFRESH_TOKEN` | refresh가 만료·무효. 14일 동안 재발급이 없었거나, 이 기기에서 로그아웃했거나, 탈퇴했거나, 같은 기기에서 재발급이 겹침 | 로그인 화면으로 |
| 401 | `INVALID_SIGNUP_TOKEN` | 가입 세션이 15분을 넘김 | 카카오 로그인부터 다시 |
| 409 | `DUPLICATED_NICKNAME` | 이미 쓰이는 닉네임(대소문자 무시) | 다른 닉네임 입력 안내 |
| 400 | `UNDERAGE` | 가입일 기준 만 18세 미만 | 가입할 수 없음을 안내 |
| 400 | `INVALID_PROFILE_IMAGE` | JPG·PNG가 아니거나 빈 파일, 깨진 파일. 5MB를 넘는 파일은 이 코드가 아니라 `413 INVALID_REQUEST`로 온다(업로드 크기 한도에서 먼저 걸린다) | 다른 사진 선택 안내 |
| 400 | `INVALID_PROFILE_IMAGE_URL` | 가입·프로필 수정 요청의 `profileImageUrl`이 업로드 API가 준 경로가 아니거나, 다른 회원이 쓰고 있는 경로 | FE 버그다. 업로드 응답의 값을 그대로 넣는다 |
| 404 | `USER_NOT_FOUND` | 토큰의 사용자가 없거나 이미 탈퇴했다(남은 access token으로 호출). 탈퇴 API의 두 번째 요청도 이 코드다 | 로그인 화면으로. 탈퇴 API에서는 탈퇴가 끝난 것으로 본다 |

카카오 로그인 콜백의 실패는 JSON이 아니라 프론트엔드 주소의 `error` 쿼리로 온다. 코드는 아래 [로그인 흐름](#로그인-흐름)의 "로그인이 실패했을 때"에 있다.

엔드포인트마다 추가로 나는 에러는 `openapi.yaml`의 응답 코드별 설명에 있다.

### 날짜·시간

`2026-09-14T00:00:00`처럼 **오프셋 없는 ISO-8601** 이고, 모두 **한국 시간(Asia/Seoul, UTC+9)** 이다. 브라우저(사용자 PC)의 시간대와 상관없이 한국 시간으로 해석한다.

## 인증

### 토큰을 주고받는 방식

| | 어디로 | 어디에 보관 |
| --- | --- | --- |
| access token | 응답 본문 | **메모리에만**. localStorage·sessionStorage에 넣지 않는다 |
| refresh token | **HttpOnly 쿠키** | 브라우저가 보관. 자바스크립트는 읽을 수 없다 |

refresh를 본문으로 주지 않는 이유는 XSS다. 스크립트가 한 번 끼어들면 14일짜리 토큰이 통째로 털린다. access token은 30분이라 메모리로 충분하고, 새로고침해 사라지면 재발급 API로 복구한다.

쿠키는 `Path=/api/v1/auth`라 인증 API를 부를 때만 따라간다. **쿠키를 쓰는 요청에는 반드시 credentials를 포함해야 한다.**

```js
fetch(url, { credentials: 'include' })   // axios면 withCredentials: true
```

빠뜨리면 쿠키가 가지 않아 401이나 400이 난다.

### 로그인 흐름

```
1. 사용자가 "카카오로 시작하기"를 누른다
   location.href = `${API_BASE}/api/v1/auth/kakao/authorize`

2. 서버가 카카오 인증 페이지로 보낸다. 앱 키는 서버만 가진다

3. 카카오 인증이 끝나면 서버가 처리하고 프론트엔드로 돌려보낸다
   {FE_URL}/auth/callback            기존 회원 (refreshToken 쿠키가 심어져 있음)
   {FE_URL}/auth/callback?signUp=true  신규 (signUpToken 쿠키가 심어져 있음)
   {FE_URL}/auth/callback?error=<코드>  실패 (로그인 쿠키 없음. 아래 "로그인이 실패했을 때")

4-A. 기존 회원: POST /api/v1/auth/tokens 로 access token을 받고 메인으로
4-B. 신규: 프로필 완성 화면 → POST /api/v1/auth/signup
```

토큰은 URL에 담지 않는다. 쿼리에 실으면 브라우저 히스토리·서버 로그·Referer에 남는다.

**로그인은 시작한 브라우저에서 끝나야 한다.** 1번에서 서버가 난수 `state`를 카카오 주소에 싣고 같은 값을 `oauthState` 쿠키(HttpOnly, 10분)로 심는다. 3번에서 카카오가 돌려준 `state`와 쿠키가 같을 때만 로그인시킨다. 남이 만든 콜백 링크를 열어 남의 계정으로 로그인되는 공격(로그인 CSRF)을 막기 위해서다.

- 다르면 3번이 `{FE_URL}/auth/callback?error=INVALID_OAUTH_STATE`로 돌아간다.
- 여러 탭에서 동시에 로그인을 시작하면 나중에 시작한 탭의 `state`가 쿠키를 덮어써, **먼저 시작한 탭은 실패한다.** 나중 탭은 성공한다.
- **FE 코드는 바뀌지 않는다.** 지금처럼 `location.href`로 이동하면 쿠키는 브라우저가 알아서 주고받는다.

#### 로그인이 실패했을 때

3번이 실패하면 서버는 JSON을 보여주지 않고 `{FE_URL}/auth/callback?error=<코드>`로 돌려보낸다. 로그인 쿠키(refreshToken·signUpToken)는 심지 않는다. `INVALID_OAUTH_STATE`가 아니면 oauthState 쿠키를 지우는 Set-Cookie만 함께 온다. `/auth/callback` 화면은 `error`가 있으면 실패, 없으면 지금처럼 `signUp`으로 나눈다. `error` 값은 아래 여섯 가지뿐이다.

| `error` | 뜻 | 화면에서 할 일 |
| --- | --- | --- |
| `SOCIAL_LOGIN_CANCELED` | 카카오 동의 화면에서 사용자가 취소했다 | 오류 문구 없이 로그인 화면으로 |
| `INVALID_OAUTH_STATE` | 카카오 콜백의 `state`가 없거나, 로그인 시작 때 심은 `oauthState` 쿠키가 없거나(다른 브라우저에서 끝냈거나 10분이 지남), 둘이 다름(다른 탭에서 로그인을 새로 시작함) | 실패 안내 후 카카오 로그인부터 다시 |
| `INVALID_SOCIAL_CODE` | 카카오 인증이 끝나지 않았다. 인가코드가 없거나 만료·위조됐거나, 카카오가 취소 밖의 오류를 보냈다 | 실패 안내 후 카카오 로그인부터 다시 |
| `UNSUPPORTED_SOCIAL_PROVIDER` | 지원하지 않는 소셜이다(지금은 카카오만 된다) | 실패 안내 후 로그인 화면으로 |
| `SOCIAL_USER_FETCH_FAILED` | 카카오에서 사용자 정보를 가져오지 못했다 | 잠시 후 다시 시도 안내 |
| `INTERNAL_ERROR` | 서버 오류 | 잠시 후 다시 시도 안내 |

- 카카오가 보낸 문구(`error_description` 등)는 주소에 싣지 않는다. 화면 문구는 FE가 코드로 정한다.

### 401을 받았을 때

1. `POST /api/v1/auth/tokens`로 재발급을 **한 번** 시도한다.
2. **재발급 요청은 한 번에 하나만 보낸다.** 재발급하면 이전 refresh token이 즉시 무효가 되므로, 두 요청이 겹치면 뒤 요청이 401을 받고 멀쩡한 사용자가 로그아웃된다. 재발급 중이면 다른 요청은 기다렸다가 새 토큰으로 다시 보낸다.
3. 성공하면 새 access token으로 원래 요청을 한 번 다시 보낸다.
4. 재발급이 `401 INVALID_REFRESH_TOKEN`이면 로그인 화면으로 보낸다. 14일 동안 재발급이 없었거나, 이 기기에서 로그아웃했거나, 탈퇴한 경우다. 다른 기기에서 로그인해도 이 기기의 로그인은 유지되므로 그 때문에 401이 오지는 않는다.

### 가입

소셜 인증과 가입은 나뉘어 있다. 소셜 인증만으로는 **사용자가 만들어지지 않는다.** 이름·닉네임·성별·생년월일을 받아야 가입이 완료된다.

- 소셜에서 받은 정보(닉네임, 프로필 사진)는 **서버가 15분간 보관**한다. 클라이언트가 들고 있다가 보내는 방식이 아니다.
- 가입을 마치면 `signUpToken`은 무효가 된다. 중간에 이탈하면 15분 뒤 사라지고, 다시 카카오 로그인부터 시작하면 된다.
- **같은 소셜 계정으로 다시 로그인하면 이전 `signUpToken`은 즉시 무효가 된다.** 한 계정에 유효한 토큰은 항상 하나다.
- 닉네임이 이미 쓰이고 있으면 `409 DUPLICATED_NICKNAME`이 온다. 다른 닉네임을 입력받는다.

**가입 요청(`POST /api/v1/auth/signup`)의 입력 규칙**

| 필드 | 필수 | 규칙 | 틀렸을 때 `errors[].message` |
| --- | --- | --- | --- |
| `name` | 예 | 2~20자의 한글 또는 영문. 공백·숫자 불가. 앞뒤 공백도 다듬지 않고 거부한다. 남에게 보이지 않고 가입 후 바꿀 수 없다 | 이름은 2~20자의 한글 또는 영문만 쓸 수 있어요. |
| `nickname` | 예 | 2~10자의 한글·영문·숫자·`.`·`_` | 닉네임은 2~10자의 한글·영문·숫자·.·_만 쓸 수 있어요. |
| `email` | 아니오 | 생략하거나 `""`이면 없음. 값이 있으면 `local@domain.tld` 형식, 최대 100자. 공백만 있거나 앞뒤에 공백이 있으면 거부한다. 대소문자는 입력한 그대로 저장한다 | 이메일 형식이 올바르지 않아요. |
| `gender` | 예 | `FEMALE`·`MALE` | 성별을 선택해주세요. |
| `birthDate` | 예 | 과거 날짜(`yyyy-MM-dd`) | 생년월일이 올바르지 않습니다. |

- 위 형식 오류는 모두 `400 INVALID_REQUEST`와 `errors`로 온다. 필드별 안내는 `errors`로 한다.
- `gender`에 `FEMALE`·`MALE` 밖의 값을 보내거나 `2010-02-30`처럼 없는 날짜를 보내면 JSON 변환 단계에서 실패해 `400 INVALID_REQUEST`만 오고 `errors`는 없다. 화면에서 고를 수 있는 값만 보내면 나지 않는다.
- 형식은 맞지만 가입일 기준 **만 18세 미만**이면 `400 UNDERAGE`("만 18세 이상만 가입할 수 있어요."). 2월 29일생은 평년에는 3월 1일에 한 살을 먹는다.
- 닉네임 중복은 **대소문자를 무시**한다. 누가 `Mint`를 쓰고 있으면 `mint`도 `409 DUPLICATED_NICKNAME`이다. 닉네임을 바꾸거나 탈퇴한 회원의 이전 닉네임도 **보호 기간**(바꾸기 전 닉네임 14일, 탈퇴 90일) 동안은 409다. 기간이 지나면 다시 쓸 수 있다. 보호 이력은 닉네임 변경·탈퇴가 남긴다. 두 사람이 같은 닉네임으로 동시에 가입해도 한쪽은 409를 받는다.
- 입력 중에 미리 확인하려면 아래 [닉네임 사용 가능 여부](#닉네임-사용-가능-여부)를 부른다. 결과는 안내용이고, 409는 가입 요청에서도 날 수 있다.

**프로필 완성 화면의 기본값**은 `GET /api/v1/auth/signup/session`으로 받는다(`signUpToken` 쿠키 필요).

```json
{ "isSuccess": true, "data": { "nickname": "민트초코", "profileImageUrl": "http://k.kakaocdn.net/..." } }
```

- `nickname`은 입력칸의 기본값으로 쓰고 사용자가 바꿀 수 있다. **가입 요청에는 화면에서 입력받은 값을 보낸다.** 서버가 세션의 닉네임을 쓰지 않는다.
- `profileImageUrl`은 **`null`일 수 있다.** 소셜 기본 이미지였거나 사진을 받지 못한 경우다. 이때는 우리 기본 이미지(`/images/default-profile.png`)가 쓰인다.
- 401 `INVALID_SIGNUP_TOKEN`이면 세션이 만료된 것이다. 카카오 로그인부터 다시 한다.

**프로필 사진을 바꾸려면** 먼저 `POST /api/v1/auth/signup/profile-image`로 올리고, 받은 경로를 가입 요청의 `profileImageUrl`에 넣는다.

- `multipart/form-data`, 파트 이름은 `image`. `signUpToken` 쿠키가 필요하다.
- 5MB 이하의 JPG·PNG만 받는다. **형식은 파일 내용으로 판별하므로 확장자만 바꿔 올리면 거부된다.** JPG·PNG가 아니거나 빈 파일, 깨진 파일이면 400 `INVALID_PROFILE_IMAGE`("JPG, PNG 형식의 사진만 올릴 수 있어요.")다.
- **위치(GPS)·기기 정보 등 사진의 메타데이터는 저장 전에 지운다.** JPG는 회전 정보(EXIF Orientation이 2~8일 때)만 다시 넣어 세로 사진이 눕지 않게 하고, PNG는 회전 정보를 남기지 않는다. 화질은 바뀌지 않는다. 저장된 사진은 누구나 볼 수 있어서다.
- **5MB를 넘는 파일은 `400 INVALID_PROFILE_IMAGE`가 아니라 `413 INVALID_REQUEST`로 온다.** 업로드 크기 한도에서 먼저 걸리기 때문이다. 올리기 전에 화면에서 크기를 확인해 막고, 413을 받으면 5MB 이하 사진을 고르라고 안내한다.
- 응답은 `{ "profileImageUrl": "/images/profiles/<uuid>.png" }`. 도메인이 붙지 않은 경로이므로 화면에 쓸 때 서버 주소를 앞에 붙인다.
  - 개발·운영 서버는 사진 파일을 CDN에 둔다. 서버 주소를 붙인 `/images/profiles/...`를 요청하면 서버가 302로 CDN 주소를 준다. `<img>`는 리다이렉트를 따라가므로 FE가 바꿀 것은 없다. 경로 형식이 틀리면 404다.
- 가입 요청의 `profileImageUrl`에는 **이 API가 돌려준 경로만** 넣을 수 있다. 다른 주소, 형식을 바꾼 경로, 다른 회원이 쓰고 있는 경로를 넣으면 400 `INVALID_PROFILE_IMAGE_URL`이다.
- 비워 두면(`null` 또는 생략) 소셜에서 받은 사진을 쓴다. 그것도 없으면 기본 이미지가 된다.
- 올리기만 하고 가입을 완료하지 않으면 그 사진은 쓰이지 않는다.

### 닉네임 사용 가능 여부

`GET /api/v1/users/nickname-availability?nickname=<값>`. 입력한 닉네임을 쓸 수 있는지 알려준다.

- **부르는 화면**: 가입 닉네임 입력(프로필 완성 화면), 프로필 수정 화면. 사용자가 **닉네임 칸을 벗어날 때** 부른다.
- **결과는 안내용이다.** 가입·프로필 수정 API가 저장할 때 같은 검사를 다시 한다. 여기서 `true`였어도 그 사이 다른 사람이 먼저 쓰면 가입·수정이 `409 DUPLICATED_NICKNAME`으로 실패할 수 있다. 그때는 다른 닉네임을 입력받는다.
- **토큰은 선택이다.**
  - 가입 중에는 access token이 없으므로 토큰 없이 부른다.
  - 프로필 수정 화면에서는 access token을 붙여 부른다. 토큰이 있으면 **본인의 현재 닉네임은 사용 가능(`true`)** 으로 나온다(대소문자 무시). 붙이지 않으면 본인 닉네임도 `DUPLICATED`로 나온다.
  - 토큰이 틀리거나 만료돼도 **401이 오지 않는다.** 토큰 없이 부른 것과 같게 처리된다. 이 API 때문에 재발급을 시도할 필요는 없다.
- 요청(쿼리 파라미터):

  | 파라미터 | 필수 | 의미·형식 |
  | --- | --- | --- |
  | `nickname` | 필수 | 확인할 닉네임. 입력칸의 값을 그대로 보낸다. 형식 검사도 서버가 한다 |

- 응답 예시:
  ```json
  { "isSuccess": true, "data": { "available": true, "reason": null } }
  ```
  ```json
  { "isSuccess": true, "data": { "available": false, "reason": "DUPLICATED" } }
  ```
  - `available`: 쓸 수 있으면 `true`. null이 아니다.
  - `reason`: 쓸 수 없는 이유. **`available`이 `true`면 `null`이다.**

  | `reason` | 뜻 | 화면에서 할 일 |
  | --- | --- | --- |
  | `INVALID_FORMAT` | 2~10자의 한글·영문·숫자·`.`·`_`가 아니다. 빈 값도 여기다 | 형식 안내 문구("닉네임은 2~10자의 한글·영문·숫자·.·_만 쓸 수 있어요.")를 보여준다 |
  | `DUPLICATED` | 다른 회원이 쓰고 있거나, 바꾸거나 탈퇴한 회원의 이전 닉네임이라 보호 기간(바꾸기 전 닉네임 14일, 탈퇴 90일)이 남았다. 대소문자는 무시한다 | 이미 쓰이는 닉네임이라고 안내하고 다른 닉네임을 입력하게 한다 |

  - `DUPLICATED`는 사용 중과 보호 중을 **구분하지 않는다.** 보호 중이라고 알리면 다른 회원이 탈퇴했거나 닉네임을 바꿨다는 사실이 드러나기 때문이다. 화면 문구도 나누지 않는다.
  - 판정 순서는 형식 → 본인의 현재 닉네임 → 사용 중·보호 중이다. 형식이 틀리면 중복 여부와 상관없이 `INVALID_FORMAT`이다.
- **형식 오류·중복도 200이다.** 결과는 `data.available`과 `data.reason`으로 본다.
- 오류:

  | 상태 | code | 언제 | 화면에서 할 일 |
  | --- | --- | --- | --- |
  | 400 | `INVALID_REQUEST` | `nickname` 파라미터가 아예 없다. `?nickname=`처럼 빈 값으로 보내면 400이 아니라 200 `INVALID_FORMAT`이다 | 정상 화면 흐름에서는 나지 않는다. 파라미터를 빠뜨리지 않는다 |

- 조회만 하므로 **같은 요청을 몇 번 다시 보내도 된다.** 실패하면 그대로 재시도한다.

### 로그아웃

`DELETE /api/v1/auth/tokens`를 호출한다. **이 기기의 로그인만 끝난다.** refreshToken 쿠키가 가리키는 세션이 서버에서 지워지고 쿠키가 만료된다. 다른 기기(브라우저)의 로그인은 유지된다.

- access token 없이 부른다. `Authorization` 헤더가 없거나 access token이 만료됐어도 200이다. 로그아웃 전에 재발급하지 않는다.
- 쿠키를 읽으므로 credentials를 반드시 포함해 호출한다(공통 규칙). 쿠키 없이 불러도 200이지만 그때는 서버 세션이 지워지지 않고 14일 뒤 만료된다.
- 쿠키가 없거나 이미 끝난 세션이어도 200이다. 다시 호출해도 안전하다.
- 이미 발급된 access token은 만료(최대 30분)까지 유효하므로 클라이언트에서 버린다.

### 탈퇴

회원 탈퇴 화면(MY-04)의 흐름은 **탈퇴 가능 확인 → 재확인 → 탈퇴**다. 두 API 모두 access token이 필요하다(없으면 401 `UNAUTHENTICATED`).

1. [회원 탈퇴]를 누르면 `GET /api/v1/users/me/withdrawal-eligibility`를 부른다.
2. `withdrawable`이 `false`면 탈퇴 불가 팝업을 띄우고 `availableAt`(그 시각 이후 탈퇴 가능)을 안내한다. `true`면 되돌릴 수 없음을 알리는 재확인 팝업을 띄운다.
3. 재확인 팝업에서 확인을 누르면 `DELETE /api/v1/users/me`를 부른다.

**탈퇴를 막는 일정**: 내가 확정 참여했거나 개설한 일정 중 취소되지 않았고(예정·완료 모두) 시작 후 24시간이 지나지 않은 것이 하나라도 있으면 탈퇴할 수 없다.

- 취소된 일정과 참여를 취소한 일정은 막지 않는다. 시작 + 24시간이 정확히 지금이면 막지 않는다.
- 완료(시작 + 12시간) 뒤에도 시작 + 24시간까지는 막는다.

#### 탈퇴 가능 여부

`GET /api/v1/users/me/withdrawal-eligibility`

- 응답 예:
  ```json
  { "isSuccess": true,
    "data": { "withdrawable": false, "availableAt": "2026-11-15T19:00:00" } }
  ```
  - `withdrawable`: 지금 탈퇴할 수 있는지. 탈퇴할 수 없어도 200이다.
  - `availableAt`: 탈퇴할 수 있게 되는 시각(한국 시간). 막는 일정 중 시작 시각이 가장 늦은 일정의 시작 + 24시간이다. **`withdrawable`이 `true`면 `null`이다**(`"availableAt": null`로 온다).
- 결과는 안내용이다. 이 응답 뒤에 일정에 참여하면 탈퇴가 409 `WITHDRAWAL_BLOCKED`로 막힐 수 있다.
- 조회만 하므로 **같은 요청을 몇 번 다시 보내도 된다.**

#### 탈퇴

`DELETE /api/v1/users/me`

- 탈퇴 가능 여부와 같은 기준으로 남은 일정을 다시 확인한다. 막는 일정이 있으면 409이고 아무것도 바뀌지 않는다.
- 계정이 삭제 표시된다. **되돌릴 수 없다.** 이름·이메일·닉네임·생년월일·프로필 사진 원본은 90일 보관한 뒤 비식별 값으로 바뀌고, 그때 올렸던 사진 파일도 지워진다.
- 탈퇴한 회원의 닉네임은 90일 동안 다른 사람이 쓸 수 없다(`DUPLICATED_NICKNAME`).
- **카카오 연결도 서버가 끊는다.** 사용자가 카카오 설정에서 따로 끊을 필요가 없다.
- 모든 기기의 refresh token이 즉시 무효가 된다. 다른 기기의 로그인도 끊긴다. **성공 응답이 refreshToken 쿠키를 만료시킨다**(`Set-Cookie`, `Max-Age=0`). 브라우저가 쿠키 만료를 적용하도록 credentials를 포함해 호출한다(공통 규칙). 로그아웃을 따로 부르지 않는다.
- 성공(200, `{"isSuccess":true}`)하면 메모리의 access token을 버리고 로그인 전 화면으로 보낸다.
- 다시 가입하면 **이전 활동과 이어지지 않는 새 계정**이 된다. 같은 카카오 계정이어도 그렇다.
- 오류:

  | 상태 | code | 언제 | 화면에서 할 일 |
  | --- | --- | --- | --- |
  | 409 | `WITHDRAWAL_BLOCKED` | 탈퇴를 막는 일정이 있다. 쿠키는 그대로다 | `message`("모든 일정 취소 혹은 진행 중 이후 24시간이 지나야 탈퇴할 수 있어요.")를 보여준다. 가능 시각은 탈퇴 가능 여부 API의 `availableAt`으로 다시 받아 안내한다 |
  | 404 | `USER_NOT_FOUND` | 토큰의 사용자가 없거나 이미 탈퇴했고, 탈퇴를 막는 일정은 없다(두 번 눌렸거나 남은 access token으로 호출) | 탈퇴가 끝난 것으로 보고 토큰을 버린 뒤 로그인 전 화면으로 |

- 남은 일정 확인이 사용자 확인보다 먼저다. 카카오에서 연결을 끊어 탈퇴된 사용자(아래 절)는 일정이 그대로 남는다. 그 사용자가 막는 일정이 남은 채로 남은 access token으로 부르면 404가 아니라 409 `WITHDRAWAL_BLOCKED`다.

- 두 번 눌려 다시 보내면 두 번째 요청은 404 `USER_NOT_FOUND`다. 응답 전까지 버튼을 막는다.

### 사용자가 카카오에서 연결을 끊은 경우

사용자가 카카오계정 설정에서 우리 서비스 연결을 끊으면 **카카오가 서버로 알려주고, 서버가 그 사용자를 탈퇴 처리한다.** FE가 할 일은 없다.

다만 그 시점에 로그인 상태였다면 **다음 재발급부터 401 `INVALID_REFRESH_TOKEN`** 이 온다. 401 처리(로그인 화면으로)를 그대로 따르면 된다. **재발급을 반복 시도하지 않는다.**

## 내 정보

세 API 모두 **인증이 필요하다.** 토큰이 없거나 만료·무효면 401 `UNAUTHENTICATED`다. 재발급 후 다시 부르고, 재발급도 실패하면 로그인 화면으로 간다.

### 내 프로필 조회

`GET /api/v1/users/me`. 로그인한 사용자의 프로필을 돌려준다.

- **부르는 화면**: 내 정보 화면(MY-01)에 들어올 때, 프로필 수정 화면(MY-02)을 열 때.
- 응답 예시:
  ```json
  { "isSuccess": true, "data": {
      "id": "01a19cc6-3d80-7000-8000-000000000001", "name": "김민트", "nickname": "민트초코",
      "gender": "FEMALE", "birthDate": "1996-04-12", "email": "mint@example.com",
      "profileImageUrl": "/images/profiles/0a1b2c3d-4e5f-6071-8293-a4b5c6d7e8f9.png",
      "ageGroup": { "decade": 20, "phase": "LATE" },
      "nicknameChangeableAt": "2026-11-23T14:30:00" } }
  ```
  - `name`, `gender`(`FEMALE`·`MALE`), `birthDate`: **바꿀 수 없다.** 프로필 수정 화면에서도 읽기 전용으로 보여준다.
  - `email`: 등록하지 않았으면 **빈 문자열**이다. null이 아니다.
  - `profileImageUrl`: 도메인이 붙지 않은 경로이거나 소셜 사진 주소다. 사진을 올린 적이 없으면 소셜 사진 주소나 기본 이미지(`/images/default-profile.png`)다. 경로로 시작하면 서버 주소를 앞에 붙여 쓴다.
  - `ageGroup`: 오늘(한국 시간) 기준 만 나이로 계산한 연령대다. `decade`는 십의 자리 × 10이다. 만 18·19세는 `10`(10대 후반)이다.

    | `phase` | 뜻 | 만 나이의 일의 자리 |
    | --- | --- | --- |
    | `EARLY` | 초반 | 0~3 |
    | `MID` | 중반 | 4~6 |
    | `LATE` | 후반 | 7~9 |

  - `nicknameChangeableAt`: 닉네임을 다시 바꿀 수 있는 시각(한국 시간). **null이면 지금 바꿀 수 있다**(바꾼 적이 없을 때 포함). 값이 있으면 프로필 수정 화면에서 닉네임 칸을 막고 그 날짜를 안내한다.
  - `nicknameChangeableAt` 외의 필드는 null이 아니다.
- 오류:

  | 상태 | code | 언제 | 화면에서 할 일 |
  | --- | --- | --- | --- |
  | 404 | `USER_NOT_FOUND` | 토큰의 사용자가 없거나 탈퇴했다(남은 access token으로 호출) | 로그인 화면으로 |

- 조회만 하므로 **같은 요청을 몇 번 다시 보내도 된다.**

### 프로필 수정

`PATCH /api/v1/users/me`. 닉네임·이메일·프로필 사진을 바꾼다.

- **부르는 화면**: 프로필 수정 화면(MY-02)의 [저장].
- **바꿀 필드만 보낸다.** 생략하거나 `null`인 필드는 그대로 둔다. 세 필드 모두 선택이다.

  | 필드 | 규칙 | 틀렸을 때 `errors[].message` |
  | --- | --- | --- |
  | `nickname` | 2~10자의 한글·영문·숫자·`.`·`_`. 14일 변경 제한(아래) | 닉네임은 2~10자의 한글·영문·숫자·.·_만 쓸 수 있어요. |
  | `email` | `local@domain.tld` 형식, 최대 100자. **`""`이면 이메일을 지운다.** 앞뒤 공백은 다듬지 않고 거부한다 | 이메일 형식이 올바르지 않아요. |
  | `profileImageUrl` | 아래 [프로필 사진 업로드](#프로필-사진-업로드)가 돌려준 경로만. 지금 사진 값을 그대로 보내는 것은 된다(소셜 사진 주소·기본 이미지도 바꾸지 않은 것으로 본다). 바꾸면 이전에 올렸던 사진 파일은 지워진다 | (`errors` 없이 400 `INVALID_PROFILE_IMAGE_URL`) |

- **이름·성별·생년월일은 바꿀 수 없다.** 요청에 넣어도 오류 없이 무시된다.
- **현재 값과 정확히 같은 값은 바꾸지 않은 것으로 본다.** 변경 제한에도 세지 않는다. 닉네임은 **대소문자만 달라도 변경**이다(`Mint` → `mint`).
- **사진을 지우는(기본 이미지로 되돌리는) 기능은 없다.** `profileImageUrl`에 `""`를 보내면 400 `INVALID_PROFILE_IMAGE_URL`이다.
- **닉네임은 14일에 한 번만 바꿀 수 있다.** 마지막 변경 후 14일 안에 다른 닉네임을 보내면 409 `NICKNAME_CHANGE_RESTRICTED`다. 가입 후 첫 변경은 제한이 없다. 다시 바꿀 수 있는 시각은 응답과 내 프로필 조회의 `nicknameChangeableAt`으로 안다.
  - 닉네임 사용 가능 여부 API는 이 제한을 보지 않는다. 그 API가 `true`여도 제한 기간이면 409 `NICKNAME_CHANGE_RESTRICTED`다.
  - 바꾸기 전 닉네임은 14일 동안 다른 사람이 쓰지 못한다.
- **검사 순서는 형식 → 닉네임 변경 제한 → 닉네임 중복이다.** 하나라도 실패하면 **아무것도 저장하지 않는다.** 닉네임은 맞고 이메일만 틀려도 닉네임은 바뀌지 않는다.
- 성공하면 200이고, `data`는 바뀐 뒤의 내 프로필이다(내 프로필 조회와 같은 형태). 닉네임을 바꿨으면 `nicknameChangeableAt`에 약 14일 뒤 시각이 담긴다.
- 오류:

  | 상태 | code | 언제 | 화면에서 할 일 |
  | --- | --- | --- | --- |
  | 400 | `INVALID_REQUEST` | 닉네임·이메일 형식 위반(`errors`에 필드별 문구), 잘못된 JSON | 해당 입력칸 아래에 `message`를 보여준다 |
  | 400 | `INVALID_PROFILE_IMAGE_URL` | 지금 사진과 다른 값인데 업로드 API가 준 경로가 아니다. 빈 문자열, 다른 주소, 기본 이미지 경로, 형식을 바꾼 경로, 다른 회원이 쓰고 있는 경로 | FE 버그다. 업로드 응답의 값을 그대로 넣는다. 사진을 다시 올리게 한다 |
  | 400 | `INVALID_NICKNAME`·`INVALID_EMAIL` | 서버의 안전망. 요청 검증을 통과한 값이면 나지 않는다 | `message`를 보여준다 |
  | 409 | `NICKNAME_CHANGE_RESTRICTED` | 마지막 닉네임 변경 후 14일이 지나지 않았다 | `nicknameChangeableAt`으로 바꿀 수 있는 날짜를 안내한다 |
  | 409 | `DUPLICATED_NICKNAME` | 다른 회원이 쓰고 있거나 보호 기간이 남은 닉네임(대소문자 무시) | 다른 닉네임을 입력받는다 |
  | 404 | `USER_NOT_FOUND` | 토큰의 사용자가 없거나 탈퇴했다 | 로그인 화면으로 |

  ```json
  { "isSuccess": false, "code": "NICKNAME_CHANGE_RESTRICTED", "message": "닉네임은 14일에 한 번만 바꿀 수 있어요." }
  ```
- **같은 요청을 다시 보내도 된다.** 두 번째 요청은 바뀐 것이 없어 그대로 성공한다(닉네임 변경 제한에 걸리지 않는다).

### 프로필 사진 업로드

`POST /api/v1/users/me/profile-image`. 사진 파일을 저장하고 경로를 돌려준다.

- **부르는 화면**: 프로필 수정 화면(MY-02)에서 사진을 고를 때.
- **저장만 하고 프로필에는 반영하지 않는다.** 받은 경로를 [저장] 때 `PATCH /api/v1/users/me`의 `profileImageUrl`에 넣어야 반영된다. 저장하지 않고 나가면 그 사진은 쓰이지 않는다.
- `multipart/form-data`, 파트 이름은 `image`. 파일 규칙(5MB 이하 JPG·PNG, 내용으로 판별, 메타데이터 제거)과 5MB 초과가 `413 INVALID_REQUEST`로 오는 점은 가입의 사진 업로드와 같다.
- 응답은 `{ "profileImageUrl": "/images/profiles/<uuid>.png" }`. 도메인이 붙지 않은 경로다.
- 오류:

  | 상태 | code | 언제 | 화면에서 할 일 |
  | --- | --- | --- | --- |
  | 400 | `INVALID_PROFILE_IMAGE` | JPG·PNG가 아니거나 빈 파일, 깨진 파일 | 다른 사진을 고르게 한다 |
  | 500 | `PROFILE_IMAGE_STORE_FAILED` | 서버가 사진을 저장하지 못했다 | 잠시 후 다시 시도하게 한다 |

- 다시 보내면 새 파일로 저장되고 다른 경로가 온다. **마지막에 받은 경로만** 프로필 수정에 넣는다.

## 지역

### 지역 목록

`GET /api/v1/regions`. 서비스 중인 지역(시군구) 목록이다.

- **부르는 화면**: 일정 목록의 지역 필터, 장소 선택의 지역 칩.
- **인증이 필요 없다.** 토큰 없이 불러도 200이다.
- **서비스 중인 지역만 온다.** 서비스를 멈춘(비활성) 지역은 목록에서 빠진다.
- **정렬은 서버가 정한 노출 순서(display_order)다.** 받은 순서 그대로 화면에 그린다. 가나다순이나 코드순으로 다시 정렬하지 않는다.
- 응답 예시:
  ```json
  { "isSuccess": true, "data": [ { "code": "11440", "name": "마포구" }, { "code": "11410", "name": "서대문구" }, { "code": "11200", "name": "성동구" } ] }
  ```
  - `code`: 지역 코드. 행정구역 시군구 코드 5자리 **문자열**이다. 숫자로 바꾸지 않는다. 다른 API에 지역을 넘길 때 이 값을 쓴다.
  - `name`: 화면에 보여줄 이름. 시군구 이름이다(시도 이름은 붙지 않는다).
  - 두 필드 모두 null이 아니다. 서비스 중인 지역이 하나도 없으면 `data`는 빈 배열이다.
- 조회만 하므로 **같은 요청을 몇 번 다시 보내도 된다.** 실패하면 그대로 재시도한다.

## 활동

### 활동 목록

`GET /api/v1/activity-categories`. 일정에서 고를 수 있는 활동(보드게임·방탈출·산책) 목록이다.

- **부르는 화면**: 일정 개설의 활동 선택, 일정 목록의 활동 필터.
- **인증이 필요 없다.** 토큰 없이 불러도 200이다.
- **활성 활동만 온다.** 숨긴(비활성) 활동은 목록에서 빠진다.
- **정렬은 서버가 정한 노출 순서(display_order)다.** 받은 순서 그대로 화면에 그린다. 가나다순 등으로 다시 정렬하지 않는다.
- 응답 예시:
  ```json
  { "isSuccess": true, "data": [ { "id": "01a19cc6-3d80-7000-8000-000000000001", "code": "BOARD_GAME", "name": "보드게임" }, { "id": "01a19cc6-3d80-7000-8000-000000000002", "code": "ESCAPE_ROOM", "name": "방탈출" }, { "id": "01a19cc6-3d80-7000-8000-000000000003", "code": "WALK", "name": "산책" } ] }
  ```
  - `id`: 활동 ID(UUID 문자열). 다른 API에 활동을 넘길 때 이 값을 쓴다.
  - `code`: 활동 코드(`BOARD_GAME` 등). 화면에 보여줄 이름이 바뀌어도 그대로인 식별자다. 활동은 데이터로 추가되므로 위 세 값 외의 코드가 올 수 있다.
  - `name`: 화면에 보여줄 활동 이름.
  - 세 필드 모두 null이 아니다. 활성 활동이 하나도 없으면 `data`는 빈 배열이다.
- 조회만 하므로 **같은 요청을 몇 번 다시 보내도 된다.** 실패하면 그대로 재시도한다.

## 일정

### 장소 후보

`GET /api/v1/place-candidates?categoryId=&regionCode=`. 고른 활동으로 갈 수 있는 장소 목록이다(보드게임 → 보드게임카페, 방탈출 → 방탈출 매장, 산책 → 공원).

- **부르는 화면**: 장소 선택 화면(CRT-02)에 들어올 때, 지역 칩을 바꿀 때. 목록과 지도 핀을 이 결과로 그린다.
- **인증이 필요 없다.** 토큰 없이 불러도 200이다.
- **노출 대상 장소만 온다.** 검수를 통과했고, 폐업하지 않았고, 서비스 중인 지역에 있는 장소다.
- 요청(쿼리 파라미터):

  | 파라미터 | 필수 | 의미·형식 |
  | --- | --- | --- |
  | `categoryId` | 필수 | 활동 목록 API(`GET /api/v1/activity-categories`)의 `id`(UUID 문자열) |
  | `regionCode` | 선택 | 지역 목록 API(`GET /api/v1/regions`)의 `code`(5자리 문자열). **생략하면 서비스 중인 지역 전체다.** 전체를 보려면 파라미터를 아예 빼고, `regionCode=`처럼 빈 값으로 보내지 않는다. 빈 값은 400 `INVALID_REGION`이다 |

- 응답 예시:
  ```json
  { "isSuccess": true, "data": [ { "id": "01a1a2b3-0000-7000-8000-000000000001", "name": "보드게임카페 홍대점", "roadAddress": "서울특별시 마포구 와우산로 1", "addressDetail": "2층", "latitude": 37.5512345, "longitude": 126.9212345, "regionCode": "11440" } ] }
  ```
  - `id`: 장소 ID(UUID 문자열). 고른 장소의 `id`를 일정 개설의 `placeId`로 보낸다.
  - `name`: 장소명.
  - `roadAddress`: 도로명주소. 도로명주소가 없는 장소는 지번주소가 온다. 상세주소(층 등)는 들어 있지 않다.
  - `addressDetail`: 상세주소(층 등). **없으면 빈 문자열**이다. 표시할 때 `roadAddress` 뒤에 붙인다.
  - `latitude`, `longitude`: 위도·경도. WGS84 좌표의 소수(JSON 숫자)다. 지도 핀에 쓴다.
  - `regionCode`: 장소가 속한 지역 코드. 지역 목록의 `code`와 같은 5자리 문자열이다.
  - 모든 필드가 null이 아니다.
- **정렬은 지역 노출 순서(지역 목록과 같은 순서), 같은 지역 안에서는 장소명 가나다순이다.** 받은 순서 그대로 그린다.
- **페이지를 나누지 않는다.** 조건에 맞는 장소를 한 번에 모두 준다.
- **결과가 없으면 200과 빈 배열이다.** 화면에 "결과 없음"을 보여준다. 오류가 아니다.
- 산책(공원) 후보는 공원 장소를 적재하기 전까지 비어 있을 수 있다.
- 오류:

  | 상태 | code | 언제 | 화면에서 할 일 |
  | --- | --- | --- | --- |
  | 400 | `INVALID_REQUEST` | `categoryId`가 없거나 UUID 형식이 아니다 | 정상 화면 흐름에서는 나지 않는다. 활동 선택부터 다시 하게 한다 |
  | 400 | `INVALID_CATEGORY` | 없거나 숨긴 활동. 지역도 틀렸어도 이 코드가 먼저 온다 | 활동 목록을 다시 불러 고르게 한다 |
  | 400 | `INVALID_REGION` | 없거나 서비스하지 않는 지역, 빈 값으로 보낸 `regionCode` | 지역 목록을 다시 불러 칩을 다시 그리고 고르게 한다 |

  ```json
  { "isSuccess": false, "code": "INVALID_REQUEST", "message": "요청 형식이 올바르지 않습니다." }
  ```
  ```json
  { "isSuccess": false, "code": "INVALID_CATEGORY", "message": "선택할 수 없는 활동이에요. 활동을 다시 골라주세요." }
  ```
  ```json
  { "isSuccess": false, "code": "INVALID_REGION", "message": "선택할 수 없는 지역이에요. 지역을 다시 골라주세요." }
  ```
- 조회만 하므로 **같은 요청을 몇 번 다시 보내도 된다.** 실패하면 그대로 재시도한다.

### 일정 개설

`POST /api/v1/schedules`. 일정을 연다.

- **부르는 화면**: 일정 개설 화면(CRT-06)의 [일정 열기].
- **인증이 필요하다.** 토큰이 없거나 만료되면 401 `UNAUTHENTICATED`다. 재발급 후 다시 부르고, 재발급도 실패하면 로그인 후 개설 화면으로 돌아온다.
- 개설자는 확정 참여자 1명으로 함께 들어가고, 일정은 모집 중으로 시작한다.
- 요청 예시:
  ```json
  {
    "categoryId": "01a19cc6-3d80-7000-8000-000000000001",
    "placeId": "01a1a2b3-0000-7000-8000-000000000001",
    "title": "보드게임 같이 해요",
    "durationType": "NORMAL",
    "description": "처음 오시는 분도 환영해요. 룰은 같이 배우면서 해요.",
    "startAt": "2026-11-07T19:30:00",
    "capacity": 6
  }
  ```
  일곱 필드 모두 필수다.

  | 필드 | 의미 | 형식·범위 |
  | --- | --- | --- |
  | `categoryId` | 활동 | 활동 목록 API(`GET /api/v1/activity-categories`)의 `id`. 숨긴 활동은 고를 수 없다 |
  | `placeId` | 장소 | 장소 후보 API(`GET /api/v1/place-candidates`)의 `id`. 활동이 고를 수 있는 유형의 장소여야 한다(보드게임 → 보드게임카페, 방탈출 → 방탈출 매장, 산책 → 공원). **장소명·주소·좌표는 보내지 않는다.** 서버가 장소에서 읽어 개설 시점 값으로 저장한다. 그 뒤 장소 정보가 바뀌거나 폐업해도 일정에는 개설 시점 값이 남는다 |
  | `title` | 활동명 | 앞뒤 공백을 뺀 길이로 1~20자. 저장되는 값은 앞뒤 공백을 뺀 값이다 |
  | `durationType` | 예상 소요 시간 | `SHORT` 1시간 내외(60분), `NORMAL` 2시간 내외(120분), `LONG` 3시간 이상(180분). 이 셋 밖의 값은 400 `INVALID_REQUEST` |
  | `description` | 간략 설명 | 앞뒤 공백을 뺀 길이로 10~500자. 줄바꿈을 쓸 수 있고 한 글자로 센다. 저장되는 값은 앞뒤 공백을 뺀 값이다 |
  | `startAt` | 시작 일시 | 오프셋 없는 한국 시간(`2026-11-07T19:30:00`). 분은 00 또는 30, 초는 0. **지금 + 1시간 이후**(정확히 1시간 뒤는 허용)이고 **시작 날짜가 오늘 + 30일 이내**(30일째 날은 23:30까지 허용) |
  | `capacity` | 인원 | 개설자를 포함한 전체 인원. 4~24 |

  길이는 글자 수로 센다. 이모지도 한 글자다.
- 성공하면 **201**이다. 내가 연 일정 목록(LIST-05)으로 이동하고 개설 완료 팝업을 띄운다.
  ```json
  { "isSuccess": true, "data": { "scheduleId": "01a1a2b3-4c5d-7e6f-8a9b-0c1d2e3f4a5b" } }
  ```
  - `scheduleId`: 만든 일정의 ID(UUID 문자열). null이 아니다.
- 오류:

  | 상태 | code | 언제 | 화면에서 할 일 |
  | --- | --- | --- | --- |
  | 400 | `INVALID_REQUEST` | 필드 누락, 활동명·설명 길이 위반(`errors`에 필드별 문구), `durationType`이 셋 밖, 잘못된 JSON·날짜 형식 | `errors`가 있으면 해당 입력칸 아래에 `message`를 보여준다 |
  | 400 | `INVALID_CATEGORY` | 없거나 숨긴 활동 | 활동 목록을 다시 불러 고르게 한다 |
  | 400 | `INVALID_PLACE` | 없는 장소, 노출이 끝난 장소(검수 전·제외·폐업·서비스하지 않는 지역), 활동과 유형이 다른 장소 | 장소를 다시 고르게 한다 |
  | 400 | `INVALID_START_AT` | 30분 단위가 아니거나, 지금 + 1시간보다 이르거나, 오늘 + 30일보다 늦은 시작 일시 | 시작 일시를 다시 고르게 한다. 화면에 오래 머문 사이 1시간 기준을 넘겼을 수 있다 |
  | 400 | `INVALID_CAPACITY` | 인원이 4~24 밖 | 인원을 다시 고르게 한다 |
  | 400 | `INVALID_TITLE` | 활동명 길이 위반. 서버의 안전망이라 요청 검증을 통과한 값이면 나지 않는다 | `message`를 보여준다 |
  | 400 | `INVALID_DESCRIPTION` | 설명 길이 위반. 서버의 안전망이라 요청 검증을 통과한 값이면 나지 않는다 | `message`를 보여준다 |
  | 409 | `SCHEDULE_TIME_CONFLICT` | 내가 개설했거나 참여 확정한 예정 일정과 시작 시각이 12시간 미만으로 떨어진다. 정확히 12시간 차이는 허용한다 | 시작 일시를 바꾸게 안내한다 |
  | 401 | `USER_NOT_ACTIVE` | 탈퇴한 사용자(남은 access token으로 호출) | 로그인 화면으로 |
  | 401 | `UNAUTHENTICATED` | 토큰이 없거나 만료·무효 | 재발급 후 다시 부르고, 실패하면 로그인 화면으로 |

  ```json
  { "isSuccess": false, "code": "SCHEDULE_TIME_CONFLICT", "message": "앞뒤 12시간 안에 참여하는 다른 일정이 있어요." }
  ```
- **두 번 눌렸을 때**: 같은 사용자의 요청은 서버에서 차례로 처리된다. 두 번째 요청은 첫 번째가 만든 일정과 시작 시각이 같아 409 `SCHEDULE_TIME_CONFLICT`가 되고, **중복 개설은 생기지 않는다.** 그래도 첫 응답을 받기 전까지 [일정 열기] 버튼을 막는다. 첫 응답을 받지 못한 채 다시 보내 409를 받았다면 첫 요청이 이미 성공했을 수 있다.

### 일정 상세

`GET /api/v1/schedules/{scheduleId}`. 일정 하나의 내용과, 보는 사람이 지금 누를 수 있는 버튼을 준다.

- **부르는 화면**: 일정 상세 화면(DTL). 목록의 카드를 눌러 들어올 때 부른다. 그리고 **참여·참여 취소·일정 취소를 부른 뒤에는 성공이든 실패든 이 API를 다시 불러 화면을 그린다.**
- **토큰은 선택이다.**
  - 토큰 없이 부르면 `viewerRole`이 `GUEST`다. 비로그인 사용자도 상세를 볼 수 있다.
  - 로그인한 사용자는 access token을 붙여 부른다. 그래야 `viewerRole`과 `availableActions`가 그 사람에 맞게 온다. 붙이지 않으면 개설자·참여자도 `GUEST`로 보인다.
  - 토큰이 틀리거나 만료돼도 **401이 오지 않는다.** 토큰 없이 부른 것(`GUEST`)과 같게 처리된다. 로그인했는데 `GUEST`가 오면 토큰이 만료된 것이니 재발급 후 다시 부른다.
- **요청 본문은 없다.** 경로의 `scheduleId`(UUID 문자열, 목록 카드의 `id`)만 보낸다.
- 응답 예시:

  ```json
  {
    "isSuccess": true,
    "data": {
      "id": "01a1c3d4-0000-7000-8000-000000000001",
      "title": "보드게임 같이 해요",
      "description": "처음 오시는 분도 환영해요. 룰은 같이 배우면서 해요.",
      "startAt": "2026-11-14T19:30:00",
      "createdAt": "2026-11-10T09:12:34.567",
      "durationType": "NORMAL",
      "category": { "id": "01a19cc6-3d80-7000-8000-000000000001", "name": "보드게임" },
      "host": { "nickname": "민트초코", "profileImageUrl": "/images/profiles/0a1b2c3d-4e5f-6071-8293-a4b5c6d7e8f9.png", "withdrawn": false },
      "confirmedCount": 3,
      "capacity": 6,
      "remainingSeats": 3,
      "participantSummary": {
        "count": 3, "maleCount": 1, "femaleCount": 2,
        "minAgeGroup": { "decade": 20, "phase": "LATE" },
        "maxAgeGroup": { "decade": 30, "phase": "EARLY" }
      },
      "place": {
        "name": "레드버튼 홍대점", "roadAddress": "서울특별시 마포구 와우산로 1", "addressDetail": "2층",
        "latitude": 37.5500000, "longitude": 126.9200000, "regionName": "마포구"
      },
      "displayStatus": "RECRUITING",
      "viewerRole": "NON_PARTICIPANT",
      "availableActions": ["JOIN"],
      "cancellation": null
    }
  }
  ```

  | 필드 | 의미 |
  | --- | --- |
  | `id` | 일정 ID |
  | `title` | 활동명(일정 제목) |
  | `description` | 간략 설명. 줄바꿈이 들어 있을 수 있다 |
  | `startAt` | 시작 일시. 오프셋 없는 한국 시간 |
  | `createdAt` | 개설 일시. 오프셋 없는 한국 시간 |
  | `durationType` | 예상 소요 시간. `SHORT` 1시간 내외(60분), `NORMAL` 2시간 내외(120분), `LONG` 3시간 이상(180분) |
  | `category.id`·`category.name` | 활동. 이름은 지금은 고를 수 없는(숨긴) 활동이어도 온다. 활동 정보를 찾을 수 없으면 `name`은 **빈 문자열**이다 |
  | `host.nickname` | 개설자 닉네임. 개설자가 탈퇴했으면 `"탈퇴한 사용자"` |
  | `host.profileImageUrl` | 개설자 프로필 사진 경로(도메인 없이 경로만). 탈퇴했으면 기본 이미지 경로 |
  | `host.withdrawn` | 개설자가 탈퇴했으면 `true`. 탈퇴 표시를 붙일 때 쓴다 |
  | `confirmedCount` | 확정 인원. 개설자를 포함한다 |
  | `capacity` | 정원. 개설자를 포함한다 |
  | `remainingSeats` | 남은 자리 = `capacity` − `confirmedCount`. 0이면 정원이 찼다 |
  | `participantSummary.count` | 확정 참여자 수(개설자 포함) |
  | `participantSummary.maleCount`·`femaleCount` | 남자·여자 수. 탈퇴한 참여자도 성별대로 센다. 성별을 알 수 없는 참여자(사용자 정보를 찾을 수 없음)는 어느 쪽에도 세지 않으므로 둘을 더한 값이 `count`보다 작을 수 있다 |
  | `participantSummary.minAgeGroup`·`maxAgeGroup` | 참여자 중 가장 낮은·높은 연령대. 탈퇴한 참여자는 빼고 고른다. 십의 자리를 먼저 비교하고 같으면 초반 < 중반 < 후반이다(20대 후반 < 30대 초반). **연령대를 아는 참여자가 없으면(전원 탈퇴) 둘 다 `null`** 이고, 그때는 연령대를 표시하지 않는다 |
  | `…AgeGroup.decade` | 십의 자리 × 10. 20이면 20대다 |
  | `…AgeGroup.phase` | `EARLY` 초반, `MID` 중반, `LATE` 후반. "20대 후반"처럼 그린다 |
  | `place.name`·`roadAddress`·`addressDetail` | 장소 이름, 도로명 주소, 상세주소. 상세주소가 없으면 **빈 문자열**이다 |
  | `place.latitude`·`longitude` | 위도·경도(WGS84). 지도 핀에 쓴다 |
  | `place.regionName` | 지역 이름(시군구). 지역 정보를 찾을 수 없으면 **빈 문자열**이고, 그때는 지역을 표시하지 않는다 |
  | `displayStatus` | 화면에 보여줄 상태. 아래 표 |
  | `viewerRole` | 보는 사람의 역할. 아래 표 |
  | `availableActions` | 지금 누를 수 있는 동작. 아래 표. 비어 있으면 누를 수 있는 버튼이 없다 |
  | `cancellation` | 일정 취소 정보. 개설자가 취소한 일정(`displayStatus` = `CANCELED`)이면 온다. 보는 사람의 역할과 관계없이(`GUEST` 포함) 같다. **취소되지 않은 일정이면 `null`** |
  | `cancellation.reason` | 개설자가 적은 취소 사유. 1~100자이고 줄바꿈이 들어 있을 수 있다 |
  | `cancellation.canceledAt` | 취소 일시. 오프셋 없는 한국 시간 |

  `minAgeGroup`·`maxAgeGroup`·`cancellation` 말고는 null이 아니다. 장소는 **개설 시점의 값**이다. 장소 정보가 나중에 바뀌어도 이 일정에는 개설 때 값이 그대로 온다.

- `displayStatus`는 목록과 같은 값이다. 상세에서는 네 값이 모두 올 수 있다.

  | 값 | 화면 문구 | 언제 |
  | --- | --- | --- |
  | `RECRUITING` | 모집 중 | 그 밖의 경우 |
  | `RECRUITMENT_CLOSED` | 모집 마감 | 정원이 찼거나 시작 시각이 지났다. 시작 시각이 지났는데 서버가 아직 상태를 바꾸기 전이어도 이 값이다 |
  | `COMPLETED` | 일정 완료 | 시작 + 12시간이 지났다 |
  | `CANCELED` | 일정 취소됨 | 개설자가 일정을 취소했다 |

- `viewerRole`:

  | 값 | 누구 |
  | --- | --- |
  | `GUEST` | 로그인하지 않았다(토큰이 없거나 틀리거나 만료됐다) |
  | `HOST` | 일정을 연 사람 |
  | `PARTICIPANT` | 멤버로 참여 확정한 사람 |
  | `NON_PARTICIPANT` | 로그인했지만 참여하지 않은 사람. 참여를 취소한 사람도 여기다 |

  참여자 명단(아래 "참여자 명단")은 `viewerRole`이 `HOST`·`PARTICIPANT`일 때만 펼칠 수 있다. 그 밖은 403이다.

- `availableActions`: **들어 있는 동작의 버튼만 활성으로 그린다.** 버튼을 보일지, 비활성 버튼에 어떤 문구(모집 마감·일정 완료·일정 취소됨 등)를 쓸지는 `viewerRole`과 `displayStatus`를 보고 FE가 정한다.

  | 값 | 버튼 | 누가, 언제 | 누르면 |
  | --- | --- | --- | --- |
  | `LOGIN_TO_JOIN` | [참여하기] | `GUEST`, 모집 중 | 로그인 화면으로 보낸다 |
  | `JOIN` | [참여하기] | `NON_PARTICIPANT`, 모집 중 | 참여 API(`POST /api/v1/schedules/{scheduleId}/participants`) |
  | `CANCEL_PARTICIPATION` | [참여 취소] | `PARTICIPANT`, 모집 중·모집 마감(완료 전이면 시작 후도 포함) | 참여 취소 확인 팝업(DTL-07) → 참여 취소 API |
  | `CANCEL_SCHEDULE` | [일정 취소] | `HOST`, 취소·완료되지 않았고 시작 전(정원이 차 마감됐어도 시작 전이면 온다) | 사유 입력 팝업 → 일정 전체 취소 API(`POST /api/v1/schedules/{scheduleId}/cancellation`) |

  역할과 상태별로 정리하면 다음과 같다. 빈칸은 빈 배열이다.

  | `displayStatus` | `GUEST` | `NON_PARTICIPANT` | `PARTICIPANT` | `HOST` |
  | --- | --- | --- | --- | --- |
  | `RECRUITING` | `LOGIN_TO_JOIN` | `JOIN` | `CANCEL_PARTICIPATION` | `CANCEL_SCHEDULE` |
  | `RECRUITMENT_CLOSED`(정원이 차 마감, 시작 전) | | | `CANCEL_PARTICIPATION` | `CANCEL_SCHEDULE` |
  | `RECRUITMENT_CLOSED`(시작 시각이 지남) | | | `CANCEL_PARTICIPATION` | |
  | `COMPLETED` | | | | |
  | `CANCELED` | | | | |

- **취소된 일정**: `displayStatus`가 `CANCELED`이고 `cancellation`에 사유와 취소 일시가 온다. 취소 사유를 보여줄 때 이 값을 쓴다. 예:

  ```json
  "cancellation": { "reason": "개인 사정으로 일정을 취소하게 됐어요. 죄송해요.", "canceledAt": "2026-11-12T08:30:12.345" }
  ```
- 오류:

  | 상태 | code | 언제 | 화면에서 할 일 |
  | --- | --- | --- | --- |
  | 404 | `SCHEDULE_NOT_FOUND` | 없거나 삭제된 일정 | 토스트로 `message`("찾을 수 없는 일정이에요.")를 보여주고 일정 목록 화면으로 간다 |
  | 400 | `INVALID_REQUEST` | `scheduleId`가 UUID 형식이 아니다 | 정상 화면 흐름에서는 나지 않는다 |

  `SCHEDULE_NOT_FOUND`(404)는 없는 경로의 404(`INVALID_REQUEST`)와 **`code`로 구분한다.** 이 API에는 401이 없다.

  ```json
  { "isSuccess": false, "code": "SCHEDULE_NOT_FOUND", "message": "찾을 수 없는 일정이에요." }
  ```
- 조회만 하므로 **같은 요청을 몇 번 다시 보내도 된다.** 실패하면 그대로 재시도한다.

### 참여자 명단

`GET /api/v1/schedules/{scheduleId}/participants`. 일정의 확정 참여자(개설자 포함) 명단을 준다.

- **부르는 화면**: 일정 상세 화면에서 참여자 명단을 펼칠 때. **상세의 `viewerRole`이 `HOST`·`PARTICIPANT`일 때만** 펼치게 하고 이 API를 부른다. `GUEST`·`NON_PARTICIPANT`에게는 명단을 펼치는 버튼을 보여주지 않는다.
- **인증이 필요하다.** 토큰이 없거나 만료되면 401 `UNAUTHENTICATED`다. 재발급 후 다시 부르고, 재발급도 실패하면 로그인 화면으로 간다. 상세와 달리 토큰이 선택이 아니다.
- **볼 수 있는 사람**: 개설자와 멤버로 참여 확정한 사람. 참여한 적 없는 사람, 참여를 취소한 사람은 403 `PARTICIPANT_LIST_FORBIDDEN`이다. 일정이 취소(`CANCELED`)·완료(`COMPLETED`)·모집 마감이어도 개설자와 확정 참여자는 볼 수 있다.
- **요청 본문은 없다.** 경로의 `scheduleId`(UUID 문자열)만 보낸다. 보는 사람은 토큰의 사용자다.
- 응답 `data`는 **항목 배열**이다. 커서·페이지가 없다(정원 안이라 최대 24명이 한 번에 온다).
- 응답 예시(참여한 멤버가 본 경우):

  ```json
  {
    "isSuccess": true,
    "data": [
      {
        "nickname": "민트초코", "profileImageUrl": "/images/profiles/0a1b2c3d-4e5f-6071-8293-a4b5c6d7e8f9.png",
        "gender": "FEMALE", "ageGroup": { "decade": 20, "phase": "LATE" },
        "isHost": true, "isMe": false, "withdrawn": false
      },
      {
        "nickname": "탈퇴한 사용자", "profileImageUrl": "/images/default-profile.png",
        "gender": "MALE", "ageGroup": null,
        "isHost": false, "isMe": false, "withdrawn": true
      },
      {
        "nickname": "초코민트", "profileImageUrl": "/images/profiles/1b2c3d4e-5f60-7182-93a4-b5c6d7e8f9a0.png",
        "gender": "MALE", "ageGroup": { "decade": 30, "phase": "EARLY" },
        "isHost": false, "isMe": true, "withdrawn": false
      }
    ]
  }
  ```

  | 필드 | 의미 | null |
  | --- | --- | --- |
  | `nickname` | 닉네임. 탈퇴했으면 `"탈퇴한 사용자"` | 아니다 |
  | `profileImageUrl` | 프로필 사진 경로(도메인 없이 경로만). 탈퇴했으면 기본 이미지 경로 | 아니다 |
  | `gender` | 성별. `MALE` 남자, `FEMALE` 여자. 탈퇴한 사람도 저장된 성별이 온다 | **사용자 정보를 찾을 수 없으면 `null`**. 그때는 성별을 표시하지 않는다 |
  | `ageGroup` | 연령대. `decade`(십의 자리 × 10)와 `phase`(`EARLY` 초반, `MID` 중반, `LATE` 후반)로, 상세의 연령대와 같은 형태다. "20대 후반"처럼 그린다 | **탈퇴했거나 사용자 정보를 찾을 수 없으면 `null`**. 그때는 연령대를 표시하지 않는다 |
  | `isHost` | 개설자면 `true`. 개설자는 항상 맨 앞 한 명이다 | 아니다 |
  | `isMe` | 보는 사람 본인이면 `true`. 개설자가 보면 맨 앞 항목이 `isHost`·`isMe` 모두 `true`다 | 아니다 |
  | `withdrawn` | 탈퇴했거나 사용자 정보를 찾을 수 없으면 `true`. 탈퇴 표시를 붙일 때 쓴다 | 아니다 |

  이름·이메일·생년월일·사용자 ID는 **주지 않는다.**
- **탈퇴한 사람**: 명단에서 빠지지 않는다. 닉네임 `"탈퇴한 사용자"`, 기본 이미지, `ageGroup` `null`, `withdrawn` `true`로 온다. 성별은 그대로 온다.
- **정렬**: 개설자가 맨 앞이고, 그 뒤 멤버는 **참여 일시가 이른 순**(같으면 참여 기록 순)이다. 참여를 취소한 사람은 오지 않는다. **취소 후 다시 참여한 사람은 다시 참여한 시각 자리에 한 번만 온다.**
- **빈 배열은 오지 않는다.** 개설자는 항상 명단에 있다. 멤버가 없으면 개설자 한 명만 온다.
- 오류:

  | 상태 | code | 언제 | 화면에서 할 일 |
  | --- | --- | --- | --- |
  | 401 | `UNAUTHENTICATED` | 토큰이 없거나 만료·무효 | 재발급 후 다시 부르고, 실패하면 로그인 화면으로 |
  | 403 | `PARTICIPANT_LIST_FORBIDDEN` | 개설자도 확정 참여자도 아니다(참여한 적 없음, 참여를 취소함 포함) | 정상 흐름에서는 상세의 `viewerRole`로 막으므로 나지 않는다. 났으면(그 사이 다른 기기에서 참여를 취소한 경우 등) 일정 상세를 다시 불러 그린다 |
  | 404 | `SCHEDULE_NOT_FOUND` | 없거나 삭제된 일정 | 토스트로 `message`("찾을 수 없는 일정이에요.")를 보여주고 일정 목록 화면으로 간다. 일정 상세 API의 404와 같은 처리다 |
  | 400 | `INVALID_REQUEST` | `scheduleId`가 UUID 형식이 아니다 | 정상 화면 흐름에서는 나지 않는다 |

  여러 조건에 걸리면 **`SCHEDULE_NOT_FOUND` → `PARTICIPANT_LIST_FORBIDDEN`** 순서로 앞의 것이 온다. 없거나 삭제된 일정은 누가 불러도 404다.

  `SCHEDULE_NOT_FOUND`(404)는 없는 경로의 404(`INVALID_REQUEST`)와 **`code`로 구분한다.**

  ```json
  { "isSuccess": false, "code": "UNAUTHENTICATED", "message": "로그인이 필요합니다." }
  ```
  ```json
  { "isSuccess": false, "code": "PARTICIPANT_LIST_FORBIDDEN", "message": "참여한 일정만 참여자 명단을 볼 수 있어요." }
  ```
  ```json
  { "isSuccess": false, "code": "SCHEDULE_NOT_FOUND", "message": "찾을 수 없는 일정이에요." }
  ```
- 조회만 하므로 **같은 요청을 몇 번 다시 보내도 된다.** 실패하면 그대로 재시도한다.

### 참여

`POST /api/v1/schedules/{scheduleId}/participants`. 일정에 멤버로 참여한다.

- **부르는 화면**: 일정 상세(DTL-03)의 [참여하기].
- **인증이 필요하다.** 토큰이 없거나 만료되면 401 `UNAUTHENTICATED`다. 재발급 후 다시 부르고, 재발급도 실패하면 로그인 화면으로 간다.
- **요청 본문은 없다.** 경로의 `scheduleId`(UUID 문자열)만 보낸다. 참여하는 사람은 토큰의 사용자다.
- 성공하면 **200이고 `data`가 없다.**
  ```json
  { "isSuccess": true }
  ```
- **성공이든 실패든 일정 상세(`GET /api/v1/schedules/{scheduleId}`)를 다시 불러 화면을 그린다.** 이 API의 응답은 상세를 돌려주지 않는다.
- 마지막 자리가 차면 일정은 모집 마감이 된다. 마지막 한 자리에 두 사람이 동시에 참여하면 한 명만 성공하고 다른 한 명은 409 `RECRUIT_CLOSED`다.
- **참여를 취소한 뒤 다시 참여할 수 있다.** 모집 중이면 [참여하기]를 다시 보여준다.
- 오류:

  | 상태 | code | 언제 | 화면에서 할 일 |
  | --- | --- | --- | --- |
  | 401 | `UNAUTHENTICATED` | 토큰이 없거나 만료·무효 | 재발급 후 다시 부르고, 실패하면 로그인 화면으로 |
  | 401 | `USER_NOT_ACTIVE` | 탈퇴한 사용자(남은 access token으로 호출) | 로그인 화면으로 |
  | 404 | `SCHEDULE_NOT_FOUND` | 없거나 삭제된 일정 | 일정 목록 화면으로 보내고 토스트로 `message`("찾을 수 없는 일정이에요.")를 보여준다. 일정 상세 API의 404와 같은 처리다 |
  | 409 | `HOST_CANNOT_JOIN` | 내가 연 일정 | 상세를 다시 불러 그린다 |
  | 409 | `ALREADY_JOINED` | 이미 참여 확정한 일정(두 번 눌렸을 때 포함) | 상세를 다시 불러 그린다. 참여는 된 상태다 |
  | 409 | `RECRUIT_CLOSED` | 모집이 끝났다. 정원이 찼거나, 시작 시각이 됐거나(같은 시각 포함), 취소·완료된 일정 | 상세를 다시 불러 그린다 |
  | 409 | `SCHEDULE_TIME_CONFLICT` | 내가 개설했거나 참여 확정한 예정 일정과 시작 시각이 12시간 미만으로 떨어진다. 정확히 12시간 차이는 허용한다 | `message`를 보여준다 |
  | 400 | `INVALID_REQUEST` | `scheduleId`가 UUID 형식이 아니다 | 정상 화면 흐름에서는 나지 않는다 |

  여러 조건에 걸리면 **`USER_NOT_ACTIVE` → `SCHEDULE_NOT_FOUND` → `HOST_CANNOT_JOIN` → `ALREADY_JOINED` → `RECRUIT_CLOSED` → `SCHEDULE_TIME_CONFLICT`** 순서로 앞의 것이 온다. 예를 들어 이미 참여한 일정이 그 참여로 마감됐어도 `ALREADY_JOINED`이고, 모집이 끝난 일정에는 시간이 겹쳐도 `RECRUIT_CLOSED`다.

  `SCHEDULE_NOT_FOUND`(404)는 없는 경로의 404(`INVALID_REQUEST`)와 **`code`로 구분한다.** 상태 코드만 보고 처리하지 않는다.

  ```json
  { "isSuccess": false, "code": "USER_NOT_ACTIVE", "message": "이용할 수 없는 사용자예요. 다시 로그인해주세요." }
  ```
  ```json
  { "isSuccess": false, "code": "SCHEDULE_NOT_FOUND", "message": "찾을 수 없는 일정이에요." }
  ```
  ```json
  { "isSuccess": false, "code": "HOST_CANNOT_JOIN", "message": "내가 연 일정에는 참여할 수 없어요." }
  ```
  ```json
  { "isSuccess": false, "code": "ALREADY_JOINED", "message": "이미 참여한 일정이에요." }
  ```
  ```json
  { "isSuccess": false, "code": "RECRUIT_CLOSED", "message": "모집이 끝난 일정이에요." }
  ```
  ```json
  { "isSuccess": false, "code": "SCHEDULE_TIME_CONFLICT", "message": "앞뒤 12시간 안에 참여하는 다른 일정이 있어요." }
  ```
- **두 번 눌렸을 때**: 참여는 한 번만 된다. 두 번째 요청은 409 `ALREADY_JOINED`이고, 상태는 한 번 참여한 것과 같다. 그래도 첫 응답을 받기 전까지 [참여하기] 버튼을 막는다.

### 참여 취소

`DELETE /api/v1/schedules/{scheduleId}/participants/me`. 내 참여를 취소한다.

- **부르는 화면**: 일정 상세의 참여 취소 확인 팝업(DTL-07)의 [확인].
- **인증이 필요하다.** 토큰이 없거나 만료되면 401 `UNAUTHENTICATED`다. 재발급 후 다시 부르고, 재발급도 실패하면 로그인 화면으로 간다.
- **요청 본문은 없다.** 경로의 `scheduleId`(UUID 문자열)만 보낸다. 취소하는 사람은 토큰의 사용자다.
- 성공하면 **200이고 `data`가 없다.**
  ```json
  { "isSuccess": true }
  ```
- **성공이든 실패든 일정 상세(`GET /api/v1/schedules/{scheduleId}`)를 다시 불러 화면을 그린다.**
- **시작 후에도 완료(시작 + 12시간) 전까지 취소할 수 있다.** 시작 + 12시간이 되면(같은 시각 포함) 취소할 수 없다.
- 시작 전에 취소해 자리가 나면 마감됐던 모집이 다시 열린다. **시작 후 취소로 자리가 나도 모집은 다시 열리지 않는다.**
- **취소한 뒤 다시 참여할 수 있다**(위 참여 API).
- 오류:

  | 상태 | code | 언제 | 화면에서 할 일 |
  | --- | --- | --- | --- |
  | 401 | `UNAUTHENTICATED` | 토큰이 없거나 만료·무효 | 재발급 후 다시 부르고, 실패하면 로그인 화면으로 |
  | 404 | `SCHEDULE_NOT_FOUND` | 없거나 삭제된 일정 | 일정 목록 화면으로 보내고 토스트로 `message`("찾을 수 없는 일정이에요.")를 보여준다. 일정 상세 API의 404와 같은 처리다 |
  | 409 | `HOST_CANNOT_LEAVE` | 내가 연 일정. 개설자는 참여를 취소할 수 없다 | 상세를 다시 불러 그린다 |
  | 409 | `NOT_PARTICIPANT` | 참여 확정 상태가 아니다. 참여한 적 없음, 이미 취소함 포함 | 상세를 다시 불러 그린다. 재시도해도 안전하다 |
  | 409 | `PARTICIPATION_NOT_CANCELABLE` | 취소됐거나 완료된(시작 + 12시간이 지난) 일정 | 상세를 다시 불러 그린다 |
  | 400 | `INVALID_REQUEST` | `scheduleId`가 UUID 형식이 아니다 | 정상 화면 흐름에서는 나지 않는다 |

  여러 조건에 걸리면 **`SCHEDULE_NOT_FOUND` → `HOST_CANNOT_LEAVE` → `NOT_PARTICIPANT` → `PARTICIPATION_NOT_CANCELABLE`** 순서로 앞의 것이 온다. 예를 들어 이미 취소한 사람은 일정이 완료됐어도 `NOT_PARTICIPANT`다.

  `SCHEDULE_NOT_FOUND`(404)는 없는 경로의 404(`INVALID_REQUEST`)와 **`code`로 구분한다.**

  ```json
  { "isSuccess": false, "code": "SCHEDULE_NOT_FOUND", "message": "찾을 수 없는 일정이에요." }
  ```
  ```json
  { "isSuccess": false, "code": "HOST_CANNOT_LEAVE", "message": "내가 연 일정은 참여를 취소할 수 없어요. 일정 전체 취소를 이용해주세요." }
  ```
  ```json
  { "isSuccess": false, "code": "NOT_PARTICIPANT", "message": "참여 중인 일정이 아니에요." }
  ```
  ```json
  { "isSuccess": false, "code": "PARTICIPATION_NOT_CANCELABLE", "message": "취소되었거나 끝난 일정은 참여를 취소할 수 없어요." }
  ```
- **두 번 눌렸을 때**: 취소는 한 번만 된다. 두 번째 요청은 409 `NOT_PARTICIPANT`이고, **재시도해도 안전하다.** 첫 응답을 받지 못해 다시 보냈다가 `NOT_PARTICIPANT`를 받았다면 첫 요청이 이미 성공한 것이다.

### 일정 전체 취소

`POST /api/v1/schedules/{scheduleId}/cancellation`. 개설자가 일정 전체를 취소한다.

- **부르는 화면**: 일정 상세(HOST)의 [일정 취소] → **사유 입력 팝업**의 [확인]. 팝업은 FE가 만든다. 사유를 적는 칸 하나와 [확인]·[닫기]가 있으면 된다. [일정 취소]는 상세의 `availableActions`에 `CANCEL_SCHEDULE`이 있을 때만 활성으로 그린다.
- **인증이 필요하다.** 토큰이 없거나 만료되면 401 `UNAUTHENTICATED`다. 재발급 후 다시 부르고, 재발급도 실패하면 로그인 화면으로 간다.
- **취소할 수 있는 때**: 개설자 본인이고, 취소·완료되지 않았고, **시작 전**이다. 시작 시각과 같으면(정각) 취소할 수 없다. 정원이 차 모집 마감이어도 시작 전이면 취소할 수 있다. 취소는 **되돌릴 수 없다.**
- 요청 본문:

  ```json
  { "reason": "개인 사정으로 일정을 취소하게 됐어요. 죄송해요." }
  ```

  | 필드 | 의미 | 필수 | 규칙 |
  | --- | --- | --- | --- |
  | `reason` | 취소 사유. 취소된 일정 상세의 `cancellation.reason`으로 참여자에게 보인다 | 예 | **앞뒤 공백을 뺀 길이로 1~100자.** 줄바꿈을 쓸 수 있다. 이모지는 한 글자로 센다. 서버는 앞뒤 공백을 뺀 값을 저장한다. 비었거나 공백만이면 400 |

  팝업에서 앞뒤 공백을 뺀 길이가 1~100자가 아니면 [확인]을 막고 문구("취소 사유는 1~100자로 적어주세요.")를 보여준다. 스펙의 `pattern`이 서버와 같은 규칙이다.
- 성공하면 **200이고 `data`가 없다.**
  ```json
  { "isSuccess": true }
  ```
- **성공이든 실패든 팝업을 닫고 일정 상세(`GET /api/v1/schedules/{scheduleId}`)를 다시 불러 화면을 그린다.** 단 400 `INVALID_REQUEST`는 팝업을 열어둔 채 문구(`errors`가 있으면 `errors[0].message`, 없으면 `message`)를 보여주고 사유를 다시 적게 한다.
- 오류:

  | 상태 | code | 언제 | 화면에서 할 일 |
  | --- | --- | --- | --- |
  | 400 | `INVALID_REQUEST`(필드 검증 실패) | `reason`이 없거나 `null`이거나, 앞뒤 공백을 뺀 길이가 1~100자가 아니다. **`errors`에 `field` = `reason`과 문구가 온다** | 팝업에 `errors[0].message`를 보여주고 사유를 다시 적게 한다 |
  | 400 | `INVALID_REQUEST`(요청 형식 오류) | 본문이 없거나 JSON이 깨졌거나 `scheduleId`가 UUID 형식이 아니다. **`errors`가 없고 `message`만 온다** | 정상 화면 흐름에서는 나지 않는다. 났으면 팝업에 `message`를 보여준다 |
  | 400 | `INVALID_CANCEL_REASON` | 서버의 안전망. 요청 검증을 통과한 값이면 나지 않는다 | `INVALID_REQUEST`와 같게 처리한다 |
  | 401 | `UNAUTHENTICATED` | 토큰이 없거나 만료·무효 | 재발급 후 다시 부르고, 실패하면 로그인 화면으로 |
  | 403 | `NOT_HOST` | 내가 연 일정이 아니다 | 정상 흐름에서는 상세의 `availableActions`로 막으므로 나지 않는다. 났으면 `message`를 보여주고 상세를 다시 불러 그린다 |
  | 404 | `SCHEDULE_NOT_FOUND` | 없거나 삭제된 일정 | 토스트로 `message`("찾을 수 없는 일정이에요.")를 보여주고 일정 목록 화면으로 간다. 일정 상세 API의 404와 같은 처리다 |
  | 409 | `SCHEDULE_NOT_CANCELABLE` | 이미 취소됐거나(두 번 눌렸을 때 포함) 시작했거나 완료된 일정 | `message`를 보여주고 상세를 다시 불러 그린다 |

  여러 조건에 걸리면 **`INVALID_REQUEST`(요청 형식) → `SCHEDULE_NOT_FOUND` → `NOT_HOST` → `SCHEDULE_NOT_CANCELABLE` → `INVALID_CANCEL_REASON`** 순서로 앞의 것이 온다. 권한을 상태보다 먼저 보므로, 개설자가 아닌 사람은 일정이 이미 취소됐어도 `NOT_HOST`를 받는다.

  `SCHEDULE_NOT_FOUND`(404)는 없는 경로의 404(`INVALID_REQUEST`)와 **`code`로 구분한다.**

  ```json
  {
    "isSuccess": false,
    "code": "INVALID_REQUEST",
    "message": "요청 형식이 올바르지 않습니다.",
    "errors": [{ "field": "reason", "message": "취소 사유는 1~100자로 적어주세요." }]
  }
  ```
  ```json
  { "isSuccess": false, "code": "INVALID_REQUEST", "message": "요청 형식이 올바르지 않습니다." }
  ```
  ```json
  { "isSuccess": false, "code": "NOT_HOST", "message": "내가 연 일정만 취소할 수 있어요." }
  ```
  ```json
  { "isSuccess": false, "code": "SCHEDULE_NOT_FOUND", "message": "찾을 수 없는 일정이에요." }
  ```
  ```json
  { "isSuccess": false, "code": "SCHEDULE_NOT_CANCELABLE", "message": "이미 취소됐거나 시작한 일정은 취소할 수 없어요." }
  ```
- **두 번 눌렸을 때**: 취소는 한 번만 된다. 두 번째 요청은 409 `SCHEDULE_NOT_CANCELABLE`이다. 첫 응답을 받지 못해 다시 보냈다가 이 code를 받았다면 **첫 요청이 이미 성공한 것**이다. 그래도 첫 응답을 받기 전까지 [확인] 버튼을 막는다.
- **취소한 뒤 보이는 것**:
  - 일정 상세: 누가 보든(`GUEST` 포함) `displayStatus`가 `CANCELED`이고 `cancellation`에 사유(`reason`)와 취소 일시(`canceledAt`)가 온다. 개설자의 `availableActions`는 빈 배열이다.
  - 참여자의 참여 기록은 그대로 남는다. 확정 인원(`confirmedCount`)도 바뀌지 않고, 참여자 명단도 그대로 볼 수 있다.
  - 참여한 일정 목록·개설한 일정 목록: 완료 시각(시작 + 12시간) 전까지 다가오는 일정(`period` 생략)에 `displayStatus = CANCELED`("일정 취소됨")로 남고, 그 뒤에는 지난 일정(`period=PAST`)에 `CANCELED`로 온다. 모집 중 목록에서는 빠진다.
  - 그 일정에는 참여할 수 없고(409 `RECRUIT_CLOSED`), 참여를 취소할 수도 없다(409 `PARTICIPATION_NOT_CANCELABLE`).
  - 취소된 일정은 탈퇴를 막지 않고, 시간 겹침 검사에서도 빠진다. 참여자는 같은 시간대의 다른 일정에 참여할 수 있다.
- **알림은 없다.** 취소해도 참여자에게 푸시·메시지가 가지 않는다. 참여자는 상세나 참여한 일정 목록의 "일정 취소됨"으로 안다.

### 일정 목록

일정 카드 목록 세 가지다. 응답 형태와 페이지 넘기는 방법이 같다.

| API | 화면 | 인증 | 무엇이 오는가 |
| --- | --- | --- | --- |
| `GET /api/v1/schedules` | 모집 중 탭(LIST-01·02), 필터(LIST-03), 홈의 "새로 열린 일정"(`sort=LATEST`)·"곧 마감돼요"(`sort=CLOSING_SOON`) 칸과 각 전체보기 | **필요 없다.** 토큰을 보내도 응답은 같다 | 취소되지 않았고 시작 전인 일정 전부. `sort=CLOSING_SOON`이면 그중 모레까지 시작하고 정원이 차지 않은 일정 |
| `GET /api/v1/schedules/participating` | 참여한 일정 탭(LIST-04) | 필요하다 | 내가 멤버로 참여한 일정. 기본은 완료 전 일정, `period=PAST`면 지난 일정 |
| `GET /api/v1/schedules/hosted` | 개설한 일정 탭(LIST-05), 개설 직후 내가 연 일정(CRT-07) | 필요하다 | 내가 연 일정. 기본은 완료 전 일정, `period=PAST`면 지난 일정 |

인증이 필요한 두 API는 토큰이 없거나 만료되면 401 `UNAUTHENTICATED`다. 재발급 후 다시 부르고, 재발급도 실패하면 로그인 화면으로 간다.

**각 목록에 포함·제외되는 일정**

- 모집 중(`GET /api/v1/schedules`)
  - 포함: 시작 전 일정. **정원이 찬 일정도 `RECRUITMENT_CLOSED`(모집 마감)로 함께 온다.**
  - 제외: 시작 시각이 된 일정(같은 시각 포함), 취소된 일정, 완료된 일정.
  - 마감 임박 순(`sort=CLOSING_SOON`)은 위 범위 중 **시작 날짜(한국 날짜)가 오늘·내일·모레(D-2까지)인 일정**만 온다. 시각이 아니라 날짜로 자른다. 지금이 23:59여도 모레 23:59 시작까지 오고, 글피 00:00 시작부터 오지 않는다. **정원이 찬 일정(`RECRUITMENT_CLOSED`)은 오지 않는다.** 참여 취소로 자리가 나면 다시 온다.
- 참여한 일정(`/participating`)·개설한 일정(`/hosted`)은 `period`로 **다가오는 일정**(`UPCOMING`, 기본)과 **지난 일정**(`PAST`)을 나눠 부른다. 두 기간을 합치면 빠짐도 겹침도 없다. 기간의 경계는 완료 시각(시작 + 12시간)이고, 정확히 시작 + 12시간이 된 일정부터 지난 일정이다.
- 참여한 일정(`/participating`)
  - 다가오는 일정(`period` 생략): 내가 [참여하기]로 참여 확정한 일정 중 완료(시작 + 12시간) 전인 것. 시작했어도 완료 전이면 온다. **개설자가 취소한 일정도 완료 시각 전까지 `CANCELED`(일정 취소됨)로 남는다.**
  - 지난 일정(`period=PAST`): 내가 참여 확정한 일정 중 완료된 것(`COMPLETED`, 일정 완료)과 시작 + 12시간이 지난 것. **개설자가 취소한 일정은 완료 시각이 지나면 여기에 `CANCELED`로 온다.**
  - 두 기간 모두 제외: 내가 참여를 취소한 일정(다시 참여하면 다시 온다), 내가 연 일정(개설한 일정 탭에 있다).
- 개설한 일정(`/hosted`)
  - 다가오는 일정(`period` 생략): 내가 연 일정 중 완료(시작 + 12시간) 전인 것. 방금 연 일정도 온다. **내가 취소한 일정도 완료 시각 전까지 `CANCELED`(일정 취소됨)로 남는다.**
  - 지난 일정(`period=PAST`): 내가 연 일정 중 완료된 것(`COMPLETED`)과 시작 + 12시간이 지난 것. 내가 취소한 일정은 완료 시각이 지나면 여기에 `CANCELED`로 온다.
  - 두 기간 모두 제외: 멤버로 참여만 한 일정(참여한 일정 탭에 있다).
- 화면에서는 참여한·개설한 탭에 들어올 때 `period` 없이(다가오는 일정) 부르고, 지난 일정 구역(또는 하위 탭)은 `period=PAST`로 따로 부른다. 두 결과를 한 목록에 섞지 않는다(정렬 방향이 반대다).

**요청(쿼리 파라미터)**. 모두 선택이다. `/participating`·`/hosted`는 `period`, `cursor`, `size`만 받는다. 필터는 없고, 보내도 무시된다.

| 파라미터 | 대상 | 의미·형식 |
| --- | --- | --- |
| `categoryIds` | 모집 중 | 활동 목록 API(`GET /api/v1/activity-categories`)의 `id`(UUID 문자열). 여러 개는 `categoryIds=a&categoryIds=b`처럼 **이름을 반복**해 보낸다. 그중 하나에 맞으면 온다. **생략하면 모든 활동**이다. 모르는 ID만 보내면 오류가 아니라 빈 결과다. `categoryIds=`처럼 빈 값으로 보내지 않는다(맞는 일정이 없어 빈 결과가 된다). 전체를 보려면 파라미터를 뺀다 |
| `regionCodes` | 모집 중 | 지역 목록 API(`GET /api/v1/regions`)의 `code`(5자리 문자열). 여러 개는 `regionCodes=11440&regionCodes=11410`. 그중 하나에 맞으면 온다. 생략·모르는 값·빈 값은 `categoryIds`와 같다. **활동과 지역을 함께 보내면 둘 다 맞는 일정만 온다** |
| `startDate` | 모집 중 | 시작 날짜 범위의 첫날. `yyyy-MM-dd`(한국 날짜). 그날 00:00부터 포함한다 |
| `endDate` | 모집 중 | 시작 날짜 범위의 마지막 날. `yyyy-MM-dd`. 그날 23:59까지 포함한다 |
| `sort` | 모집 중 | 정렬. `START_AT`(시작 일시 순, 기본), `LATEST`(최근 열린 순), `CLOSING_SOON`(마감 임박 순) 중 하나. 순서는 아래 "정렬과 페이지", `CLOSING_SOON`의 범위는 위 "각 목록에 포함·제외되는 일정". **생략하거나 `sort=`처럼 빈 값이면 `START_AT`** 이다. 대문자 그대로 보낸다. 그 밖의 값(`POPULAR`, 소문자 `latest` 등)은 400 `INVALID_REQUEST`. 활동·지역·날짜 필터는 세 정렬 모두에 함께 걸려 둘 다 맞는 일정만 온다(`CLOSING_SOON`에 모레보다 뒤 날짜만 고르면 빈 결과) |
| `period` | 참여한·개설한 | 기간. `UPCOMING`(다가오는 일정, 기본) 또는 `PAST`(지난 일정). **생략하거나 `period=`처럼 빈 값이면 `UPCOMING`** 이다. 대문자 그대로 보낸다. 그 밖의 값(`FUTURE`, 소문자 `past` 등)은 400 `INVALID_REQUEST` |
| `cursor` | 세 목록 모두 | 이전 응답의 `nextCursor`를 그대로 보낸다. 생략하면 첫 페이지다 |
| `size` | 세 목록 모두 | 한 페이지 개수. **생략하면 20, 50보다 크면 50, 1보다 작으면 1**로 맞춘다(오류가 아니다). 숫자가 아니면 400 `INVALID_REQUEST` |

`categoryIds`·`regionCodes`는 **각각 중복을 빼고 최대 20개**다. 넘으면 400 `INVALID_REQUEST`다. 활동·지역은 각각 몇 개뿐이라 화면에서 고를 수 있는 만큼 보내면 닿지 않는다.

날짜는 이렇게 해석한다.

| 보낸 값 | 범위 |
| --- | --- |
| 둘 다 생략 | 날짜 제한 없음 |
| `startDate`만 | 그날 하루 |
| `endDate`만 | 그날 하루 |
| 같은 날짜 | 그날 하루 |
| `startDate` < `endDate` | 두 날짜와 그 사이 모든 날(양 끝 포함) |
| `endDate` < `startDate` | 400 `INVALID_DATE_FILTER` |

지난 날짜를 보내도 오류가 아니다. 시작 전 일정만 오므로 빈 결과다. `startDate=`·`endDate=`·`cursor=`·`size=`처럼 빈 값으로 보내면 생략과 같다.

**정렬과 페이지**

- 모집 중 목록의 기본(`sort` 생략·`START_AT`)과 참여한·개설한 목록의 다가오는 일정(`period` 생략)은 **시작 일시가 빠른 순**이다. 시작 일시가 같으면 일정 id 순이다. 어느 목록이든 받은 순서 그대로 그린다.
- **지난 일정(`period=PAST`)만 반대로 시작 일시가 늦은 순**이다. 가장 최근에 끝난 일정이 먼저 온다. 시작 일시가 같으면 일정 id 역순이다. 페이지 넘기는 방법은 같다.
- 모집 중 목록은 `sort`로 순서를 고른다. 페이지 넘기는 방법은 같다.
  - `sort` 생략·`START_AT`: 위와 같이 시작 일시가 빠른 순(같으면 일정 id 순).
  - `sort=LATEST`(최근 열린 순): **개설 일시(`createdAt`)가 늦은 순**. 같으면 일정 id 역순.
  - `sort=CLOSING_SOON`(마감 임박 순): **남은 자리(`remainingSeats`)가 적은 순 → 시작 일시가 빠른 순** → 일정 id 순.
  - **`sort`를 바꾸면 `cursor` 없이 처음부터** 부른다. 다른 `sort`에서 받은 커서를 보내면 400 `INVALID_CURSOR`다(오류 없이 엉뚱한 위치부터 읽지 않게 막는다). 받으면 `cursor` 없이 처음부터 다시 부른다.
  - **`sort=CLOSING_SOON`은 남은 자리(바뀌는 값)로 정렬한다.** 페이지를 넘기는 사이 누가 참여하거나 참여를 취소하면 다음 페이지에서 일정이 겹치거나 빠질 수 있다. 받은 items를 붙일 때 이미 있는 `id`는 건너뛴다. 정원이 다 찬 일정은 목록에서 빠진다.
- 한 번에 `size`개를 준다. 더 있으면 `nextCursor`에 값이 있고, **마지막 페이지면 `nextCursor`가 `null`** 이다. 남은 개수가 `size`와 딱 맞아도 마지막 페이지에서 `null`이 오므로, 빈 페이지를 한 번 더 부를 일은 없다.
- 다음 페이지: **같은 파라미터에 `cursor=<nextCursor>`만 붙여** 부른다. 받은 items를 기존 목록 뒤에 붙인다. 끝까지 넘겨도 중복·누락이 없다(정렬 키가 같은 일정이 여러 개여도 같다. 정렬 키는 시작 일시, `sort=LATEST`는 개설 일시다). 단 `sort=CLOSING_SOON`은 위와 같이 페이지 사이에 참여·참여 취소가 생기면 겹치거나 빠질 수 있다.
- **필터나 탭, 기간(`period`)을 바꾸면 `cursor` 없이 처음부터** 부른다. 다른 필터·기간에서 받은 커서를 쓰지 않는다. 다음 페이지는 같은 `period`에 `cursor`를 붙인다.
- `nextCursor`는 **해석하지 않는 불투명 문자열**이다. 영문·숫자·`_`·`-`만 쓰므로 인코딩 없이 쿼리에 붙인다. 내용이나 형식에 기대지 않는다.
- 맞는 일정이 없으면 200, `items`는 빈 배열, `nextCursor`는 `null`이다. 화면에 "결과 없음"을 보여준다. 오류가 아니다.

**응답 예시**

```json
{
  "isSuccess": true,
  "data": {
    "items": [
      {
        "id": "01a1c3d4-0000-7000-8000-000000000001",
        "category": { "id": "01a19cc6-3d80-7000-8000-000000000001", "name": "보드게임" },
        "title": "보드게임 같이 해요",
        "regionName": "마포구",
        "startAt": "2026-11-14T19:30:00",
        "confirmedCount": 3,
        "capacity": 6,
        "remainingSeats": 3,
        "displayStatus": "RECRUITING",
        "createdAt": "2026-11-10T09:12:34.567"
      }
    ],
    "nextCursor": "MjAyNi0xMS0xNFQxOTozMHwwMWExYzNkNC0wMDAwLTcwMDAtODAwMC0wMDAwMDAwMDAwMDE"
  }
}
```

| 필드 | 의미 |
| --- | --- |
| `items[].id` | 일정 ID(UUID 문자열). 일정 상세로 갈 때 쓴다 |
| `items[].category.id` | 활동 ID |
| `items[].category.name` | 활동 이름. 지금은 고를 수 없는(숨긴) 활동이어도 이름이 온다. 활동 정보를 찾을 수 없으면 **빈 문자열**이다 |
| `items[].title` | 활동명(일정 제목) |
| `items[].regionName` | 지역 이름(시군구, 예: 마포구). 서비스를 멈춘 지역이어도 이름이 온다. 지역 정보를 찾을 수 없으면 **빈 문자열**이고, 그때는 지역을 표시하지 않는다 |
| `items[].startAt` | 시작 일시. 오프셋 없는 한국 시간. D-DAY 계산에 쓴다 |
| `items[].confirmedCount` | 확정 인원. 개설자를 포함한다 |
| `items[].capacity` | 정원. 개설자를 포함한다 |
| `items[].remainingSeats` | 남은 자리 = `capacity` − `confirmedCount`. "2자리 남음" 같은 문구는 이 값으로 만든다. 0이면 정원이 찼다 |
| `items[].displayStatus` | 화면에 보여줄 상태. 아래 표 |
| `items[].createdAt` | 개설 일시. 오프셋 없는 한국 시간. **NEW 배지**를 붙일지 이 값으로 정한다 |
| `nextCursor` | 다음 페이지 커서. 마지막 페이지면 `null` |

`nextCursor`를 뺀 모든 필드는 null이 아니다. 장소명·주소·대표 이미지·비용은 목록에 오지 않는다(상세에서 본다).

`displayStatus`는 서버가 일정 상태·모집 상태·시각을 합쳐 정한 값이다. FE는 이 값만 보고 배지를 그린다.

| 값 | 화면 문구 | 언제 | 나오는 목록 |
| --- | --- | --- | --- |
| `RECRUITING` | 모집 중 | 그 밖의 경우 | 모집 중 목록, 참여한·개설한 일정의 다가오는 일정 |
| `RECRUITMENT_CLOSED` | 모집 마감 | 정원이 찼거나 시작 시각이 지났다 | 모집 중 목록(정원이 찬 경우), 참여한·개설한 일정의 다가오는 일정 |
| `CANCELED` | 일정 취소됨 | 개설자가 일정을 취소했다 | 참여한·개설한 일정. 완료 시각 전에는 다가오는 일정, 지나면 지난 일정(`period=PAST`) |
| `COMPLETED` | 일정 완료 | 시작 + 12시간이 지났다 | 참여한·개설한 일정의 지난 일정(`period=PAST`)에만 온다 |

**오류**

| 상태 | code | 언제 | 화면에서 할 일 |
| --- | --- | --- | --- |
| 400 | `INVALID_DATE_FILTER` | `endDate`가 `startDate`보다 앞선다(모집 중 목록) | 날짜를 다시 고르게 한다 |
| 400 | `INVALID_CURSOR` | 해석할 수 없는 `cursor`. 모집 중 목록에서 다른 `sort`에서 받은 `cursor`도 여기다 | `cursor` 없이 처음부터 다시 부른다 |
| 400 | `INVALID_REQUEST` | `period`가 `UPCOMING`·`PAST`가 아니다(참여한·개설한 목록), `sort`가 `START_AT`·`LATEST`·`CLOSING_SOON`이 아니다(모집 중 목록), `categoryIds`가 UUID 형식이 아니다, `categoryIds`·`regionCodes`가 중복을 빼고 20개를 넘는다, 날짜가 `yyyy-MM-dd`가 아니거나 없는 날짜다(`2026-13-01`), `size`가 숫자가 아니다 | 정상 화면 흐름에서는 나지 않는다 |
| 401 | `UNAUTHENTICATED` | `/participating`·`/hosted`에 토큰이 없거나 만료·무효 | 재발급 후 다시 부르고, 실패하면 로그인 화면으로 |

날짜와 커서가 둘 다 틀리면 `INVALID_DATE_FILTER`가 온다.

```json
{ "isSuccess": false, "code": "INVALID_DATE_FILTER", "message": "끝 날짜는 시작 날짜보다 앞설 수 없어요." }
```
```json
{ "isSuccess": false, "code": "INVALID_CURSOR", "message": "목록을 처음부터 다시 불러주세요." }
```

- 조회만 하므로 **같은 요청을 몇 번 다시 보내도 된다.** 실패하면 그대로 재시도한다. 같은 커서로 다시 불러도 같은 위치부터 온다(그 사이 일정이 생기거나 바뀌었으면 그만큼 다르다).

### 다가오는 내 일정

`GET /api/v1/schedules/next`. 홈 상단 "다가오는 내 일정" 배너에 그릴 일정 **1건**을 준다. 참여한·개설한 목록, 상세, 참여자 명단을 따로 부르지 않고 이 API 하나로 배너를 그린다.

- **부르는 화면**: 홈 탭에 들어올 때. 배너를 누르면 응답의 `id`로 일정 상세(`GET /api/v1/schedules/{scheduleId}`)로 간다.
- **인증이 필요하다.** 토큰이 없거나 만료되면 401 `UNAUTHENTICATED`다. 재발급 후 다시 부르고, 재발급도 실패하면 로그인 화면으로 간다. 비로그인 홈에서는 부르지 않고 쉬는시간 소개 배너를 그린다.
- **요청 파라미터·본문은 없다.** "내 일정"은 토큰의 사용자로 정해진다.
- **대상**: 내가 **멤버로 참여 확정**했거나 **내가 연** 일정 중, **종료되지 않은** 일정. 종료되지 않은 일정은 취소·완료되지 않았고 시작 일시 + 12시간이 지나지 않은 일정이다. 다가오는 일정 탭(`period=UPCOMING`)과 같은 완료 기준이다.
  - 포함: 시작 전 일정, **시작해 진행 중인 일정**(시작 일시 + 12시간 전까지), 정원이 차 모집 마감된 일정(`displayStatus` `RECRUITMENT_CLOSED`).
  - 제외: 내가 참여를 취소한 일정, 개설자가 취소한 일정, 완료된 일정(시작 일시 + 12시간이 정확히 된 일정 포함).
- **정렬**: 대상 중 **시작 일시가 가장 빠른 1건**만 온다. 시작 일시가 같으면 일정 id 순으로 앞의 것이다(같은 사용자가 12시간 안에 일정 둘을 가질 수 없어 정상 흐름에서는 생기지 않는다). 진행 중인 일정이 있으면 더 늦게 시작하는 일정보다 그 일정이 먼저 온다.
- **진행 중인 일정이 오면 `startAt`이 지금보다 과거다.** D-DAY를 `startAt`으로 계산하면 0이거나, 자정을 넘긴 일정이면 하루 지난 값이 된다(최대 시작 일시 + 12시간). 이 경우를 화면에서 다룬다. 진행 중인 일정의 `displayStatus`는 `RECRUITMENT_CLOSED`다.
- **대상이 없으면 오류가 아니라 200이고 `data` 키가 빠진다.** 이때는 쉬는시간 소개 배너를 그린다.

  ```json
  { "isSuccess": true }
  ```
- 응답 예시(대상이 있을 때):

  ```json
  {
    "isSuccess": true,
    "data": {
      "id": "01a1c3d4-0000-7000-8000-000000000001",
      "category": { "id": "01a19cc6-3d80-7000-8000-000000000001", "name": "보드게임" },
      "title": "보드게임 같이 해요",
      "regionName": "마포구",
      "startAt": "2026-11-14T19:30:00",
      "confirmedCount": 4,
      "capacity": 6,
      "remainingSeats": 2,
      "displayStatus": "RECRUITING",
      "createdAt": "2026-11-10T09:12:34.567",
      "placeName": "보드게임카페 홍대점",
      "durationType": "NORMAL",
      "participantProfileImageUrls": ["/images/profiles/a.png", "/images/default-profile.png", "/images/profiles/c.png"]
    }
  }
  ```

  `id`부터 `createdAt`까지는 일정 목록 카드와 이름·뜻이 같다(일정 목록 절의 필드 표). 더해지는 필드는 아래다.

  | 필드 | 의미 |
  | --- | --- |
  | `placeName` | 장소 이름. 개설 시점의 값이다 |
  | `durationType` | 예상 소요 시간. `SHORT` 1시간 내외(60분), `NORMAL` 2시간 내외(120분), `LONG` 3시간 이상(180분) |
  | `participantProfileImageUrls` | 참여자 프로필 사진 경로(도메인 없이 경로만) 배열. 참여자 명단과 같은 순서(개설자 먼저 → 참여 일시 순)의 **앞 3명**이고 개설자가 첫 번째다. 나도 빼지 않는다. 확정 인원이 3명보다 적으면 그 수만큼 온다(개설자가 있어 최소 1장). 탈퇴한 사람은 기본 이미지 경로가 온다. 받은 순서대로 겹쳐 그린다 |

  `data`가 있으면 모든 필드는 null이 아니다. `displayStatus`는 종료되지 않은 일정만 오므로 `RECRUITING`(모집 중)·`RECRUITMENT_CLOSED`(모집 마감, 정원이 찼거나 시작해 진행 중이다) 둘만 온다. 진행 중인 일정은 정원과 상관없이 `RECRUITMENT_CLOSED`다. 사진보다 확정 인원이 많아 "+N"을 그리려면 `confirmedCount` − 사진 수로 계산한다. 보는 사람의 역할(개설자인지 멤버인지), 버튼, 참여자 닉네임·연령대, 장소 주소·좌표는 오지 않는다(상세에서 본다).
- 오류:

  | 상태 | code | 언제 | 화면에서 할 일 |
  | --- | --- | --- | --- |
  | 401 | `UNAUTHENTICATED` | 토큰이 없거나 만료·무효 | 재발급 후 다시 부르고, 실패하면 로그인 화면으로 |

  ```json
  { "isSuccess": false, "code": "UNAUTHENTICATED", "message": "로그인이 필요합니다." }
  ```
- 조회만 하므로 **같은 요청을 몇 번 다시 보내도 된다.** 실패하면 그대로 재시도한다.

## 화면별로 쓰는 API

| 화면 | 호출 | 응답에 따른 처리 |
| --- | --- | --- |
| 앱 시작 | `POST /api/v1/auth/tokens` (credentials 포함) | 200이면 access token을 받아 메인. 401이면 비로그인 상태로 둔다 |
| 로그인 | `GET /api/v1/auth/kakao/authorize`로 이동 | 돌아오면 `?signUp` 여부로 분기 |
| 프로필 완성 (진입) | `GET /api/v1/auth/signup/session` | 닉네임·사진 기본값 표시. 401이면 카카오 로그인부터 다시 |
| 프로필 완성 (닉네임 칸을 벗어날 때) | `GET /api/v1/users/nickname-availability` (토큰 없이) | `available`이 false면 `reason`에 따라 형식 안내(`INVALID_FORMAT`) 또는 다른 닉네임 안내(`DUPLICATED`). 가입 요청도 같은 검사를 다시 하므로 409 처리는 그대로 둔다 |
| 프로필 완성 (사진 변경) | `POST /api/v1/auth/signup/profile-image` | 받은 경로를 가입 요청에 넣는다 |
| 프로필 완성 (제출) | `POST /api/v1/auth/signup` | 200이면 access token 저장 후 메인. 400 `INVALID_REQUEST`면 `errors`의 필드별 문구 표시. 400 `UNDERAGE`면 가입 불가 안내. 409면 닉네임 변경 안내 |
| 내 정보 (진입) | `GET /api/v1/users/me` | 프로필·연령대를 그린다. 404 `USER_NOT_FOUND`면 로그인 화면 |
| 프로필 수정 (진입) | `GET /api/v1/users/me` | 입력칸 기본값을 채운다. 이름·성별·생년월일은 읽기 전용. `nicknameChangeableAt`이 있으면 닉네임 칸을 막고 그 날짜를 안내 |
| 프로필 수정 (닉네임 칸을 벗어날 때) | `GET /api/v1/users/nickname-availability` (access token 포함) | 위와 같다. 본인의 현재 닉네임은 `true`로 온다. 변경 제한(14일)은 이 API가 보지 않는다 |
| 프로필 수정 (사진 변경) | `POST /api/v1/users/me/profile-image` | 받은 경로를 미리보기에 쓰고 저장 요청의 `profileImageUrl`에 넣는다. 이 호출만으로는 프로필이 바뀌지 않는다 |
| 프로필 수정 (저장) | `PATCH /api/v1/users/me` | 200이면 응답으로 화면을 갱신. 400 `INVALID_REQUEST`면 `errors`의 필드별 문구 표시. 409 `DUPLICATED_NICKNAME`이면 다른 닉네임 안내, `NICKNAME_CHANGE_RESTRICTED`면 바꿀 수 있는 날짜 안내 |
| 설정 · 로그아웃 | `DELETE /api/v1/auth/tokens` (credentials만 포함, access token 불필요. 만료됐어도 재발급 없이 부른다) | 응답과 무관하게 메모리의 토큰을 버리고 로그인 화면 |
| 회원 탈퇴 ([회원 탈퇴], MY-04) | `GET /api/v1/users/me/withdrawal-eligibility` | `withdrawable`이 false면 탈퇴 불가 팝업에 `availableAt`을 안내. true면 재확인 팝업 |
| 회원 탈퇴 (재확인 팝업 확인, MY-04) | `DELETE /api/v1/users/me` (credentials 포함) | 200이면 토큰을 버리고 로그인 전 화면. 쿠키는 응답이 만료시키므로 로그아웃을 부르지 않는다. 409 `WITHDRAWAL_BLOCKED`면 `message`를 보여주고 가능 시각을 다시 받아 안내. 404 `USER_NOT_FOUND`면 이미 탈퇴한 것이므로 200과 같이 처리. 응답 전까지 버튼을 막는다 |
| 일정 목록 (지역 필터) | `GET /api/v1/regions` | 받은 순서대로 필터를 그린다 |
| 장소 선택 (지역 칩) | `GET /api/v1/regions` | 받은 순서대로 칩을 그린다 |
| 장소 선택 (목록·지도) | `GET /api/v1/place-candidates` | 화면 진입과 지역 칩 변경 때 부른다. 받은 순서대로 목록과 지도 핀을 그린다. 빈 배열이면 결과 없음. 400 `INVALID_CATEGORY`면 활동을, `INVALID_REGION`이면 지역을 다시 고르게 한다 |
| 일정 개설 (활동 선택) | `GET /api/v1/activity-categories` | 받은 순서대로 활동을 그린다 |
| 일정 목록 (활동 필터) | `GET /api/v1/activity-categories` | 받은 순서대로 필터를 그린다 |
| 일정 개설 ([일정 열기]) | `POST /api/v1/schedules` | 201이면 내가 연 일정 목록(LIST-05)으로 이동하고 팝업을 띄운다. 400 `INVALID_REQUEST`면 `errors`의 필드별 문구 표시. 그 밖의 400·409는 해당 입력을 다시 고르게 한다. 응답 전까지 버튼을 막는다 |
| 일정 상세 (진입, 참여·참여 취소·일정 취소 뒤) | `GET /api/v1/schedules/{scheduleId}` (로그인했으면 access token 포함) | `availableActions`에 든 버튼만 활성으로 그린다. 비활성 버튼 문구는 `displayStatus`로 정한다. `LOGIN_TO_JOIN`을 누르면 로그인 화면으로. 404 `SCHEDULE_NOT_FOUND`면 토스트 후 일정 목록으로 |
| 일정 상세 (참여자 명단 펼치기, `viewerRole`이 `HOST`·`PARTICIPANT`일 때만) | `GET /api/v1/schedules/{scheduleId}/participants` | 받은 순서대로 그린다(개설자가 맨 앞). `isHost`면 개설자 표시, `isMe`면 본인 표시, `withdrawn`이면 탈퇴 표시. 403 `PARTICIPANT_LIST_FORBIDDEN`이면 상세를 다시 불러 그린다. 404 `SCHEDULE_NOT_FOUND`면 토스트 후 일정 목록으로. 401이면 재발급 후 다시 부른다 |
| 일정 상세 ([참여하기]) | `POST /api/v1/schedules/{scheduleId}/participants` | 200이든 409든 상세를 다시 불러 그린다. 409 `SCHEDULE_TIME_CONFLICT`면 `message`를 보여준다. 404 `SCHEDULE_NOT_FOUND`면 일정 목록으로 보내고 토스트. 응답 전까지 버튼을 막는다 |
| 일정 상세 (참여 취소 팝업 [확인]) | `DELETE /api/v1/schedules/{scheduleId}/participants/me` | 200이든 409든 상세를 다시 불러 그린다. 409 `NOT_PARTICIPANT`는 이미 취소된 상태다. 404 `SCHEDULE_NOT_FOUND`면 일정 목록으로 보내고 토스트 |
| 일정 상세 ([일정 취소] → 사유 입력 팝업 [확인], `availableActions`에 `CANCEL_SCHEDULE`이 있을 때만) | `POST /api/v1/schedules/{scheduleId}/cancellation` | 200이든 403·409든 팝업을 닫고 상세를 다시 불러 그린다. 400 `INVALID_REQUEST`면 팝업에 문구(`errors`가 있으면 `errors[0].message`, 없으면 `message`)를 보여주고 다시 적게 한다. 409 `SCHEDULE_NOT_CANCELABLE`는 이미 취소됐거나 시작한 일정이다(두 번 눌렸으면 첫 요청이 성공한 것). 404 `SCHEDULE_NOT_FOUND`면 토스트 후 일정 목록으로. 응답 전까지 [확인]을 막는다 |
| 홈 (다가오는 내 일정 배너, 로그인했을 때) | `GET /api/v1/schedules/next` | `data`가 있으면 배너에 일정을 그리고, `participantProfileImageUrls`를 받은 순서대로 겹쳐 그린다. `data`가 없으면(`{"isSuccess":true}`) 쉬는시간 소개 배너를 그린다. 배너를 누르면 `id`로 `GET /api/v1/schedules/{scheduleId}`(일정 상세)로 간다. 401이면 재발급 후 다시 부른다 |
| 일정 목록 · 모집 중 탭 (LIST-01·02, 필터 LIST-03) | `GET /api/v1/schedules` (토큰 없이) | 탭 진입과 필터 변경 때 `cursor` 없이 부르고, 끝까지 스크롤하면 `cursor=nextCursor`로 다음 페이지를 붙인다. `nextCursor`가 null이면 더 부르지 않는다. 빈 `items`면 결과 없음. 400 `INVALID_DATE_FILTER`면 날짜를 다시 고르게 하고, `INVALID_CURSOR`면 처음부터 다시 부른다 |
| 홈 · "새로 열린 일정" 칸 (활동 칩) | `GET /api/v1/schedules?sort=LATEST` (토큰 없이). 활동 칩을 고르면 `categoryIds`를 더한다 | 첫 페이지만 쓴다. 칸에 보여줄 개수만큼 `size`를 준다. 칩을 바꾸면 `cursor` 없이 다시 부른다 |
| 홈 · "새로 열린 일정" 전체보기 | `GET /api/v1/schedules?sort=LATEST` (칸과 같은 `categoryIds`) | 페이지 넘기기는 모집 중 탭과 같다. 다음 페이지는 같은 `sort`·필터에 `cursor=nextCursor`를 붙인다 |
| 홈 · "곧 마감돼요" 칸 | `GET /api/v1/schedules?sort=CLOSING_SOON` (토큰 없이) | 첫 페이지만 쓴다. 칸에 보여줄 개수만큼 `size`를 준다. 모레(D-2)까지 시작하고 자리가 남은 일정이 남은 자리 적은 순으로 온다. 빈 `items`면 칸을 비운다 |
| 홈 · "곧 마감돼요" 전체보기 | `GET /api/v1/schedules?sort=CLOSING_SOON` | 페이지 넘기기는 모집 중 탭과 같다. 페이지 사이에 참여·취소가 생기면 겹칠 수 있어 이미 받은 `id`는 건너뛴다. `INVALID_CURSOR`면 처음부터 다시 부른다 |
| 일정 목록 · 참여한 일정 탭 (LIST-04) | `GET /api/v1/schedules/participating` | 탭에 들어오면 `period` 없이(다가오는 일정) 부른다. 지난 일정은 `period=PAST`로 따로 부르고(시작 늦은 순), 기간을 바꾸면 `cursor` 없이 처음부터 부른다. 페이지 넘기기는 모집 중 탭과 같다. `CANCELED`는 "일정 취소됨", `COMPLETED`는 "일정 완료"로 그린다. 401이면 재발급 후 다시 부른다 |
| 일정 목록 · 개설한 일정 탭 (LIST-05), 개설 직후 내가 연 일정 (CRT-07) | `GET /api/v1/schedules/hosted` | 개설 201을 받은 뒤 이 목록으로 와서 `period` 없이 부른다. 방금 연 일정이 들어 있다. 지난 일정은 `period=PAST`로 따로 부른다. 페이지 넘기기·401 처리는 위와 같다 |

알림 API는 아직 없다. 일정 API가 새로 생기면 이 표에 추가한다.

## 로컬에서 서버 띄우기

FE 개발 중 실제 서버에 붙여볼 때.

1. `cd snsg && ./gradlew bootRun` → `http://localhost:8080`

### 웹 FE 개발 서버에서 로컬 서버 호출하기

- **CORS는 설정돼 있다.** 허용 출처는 환경변수로 관리하며 현재 `http://localhost:3000`이 등록돼 있다. 다른 주소를 쓰면 알려줘야 추가할 수 있다. 등록되지 않은 출처는 403이다.
- **모든 요청에 `credentials: 'include'`를 붙인다.** 쿠키가 가지 않으면 재발급·가입이 전부 401이고, 로그아웃은 200이어도 서버의 세션이 지워지지 않는다.
- 서버 주소는 FE 환경 설정으로 바꿀 수 있게 둔다. 운영 서버가 생기면 주소만 바꾼다.
- 로그인 시작(`/auth/{provider}/authorize`)은 **`fetch`로 부르지 않는다.** 브라우저를 그 주소로 이동시킨다(`window.location.href`). fetch는 리다이렉트를 따라가 소셜 도메인에 닿고, 소셜은 CORS 헤더를 주지 않아 실패한다.

### 서버에 알려줘야 하는 값

| 값 | 쓰이는 곳 | 현재 임시값 |
| --- | --- | --- |
| FE 개발 서버 주소 | CORS 허용 출처, 쿠키 전달 | `http://localhost:3000` |
| 로그인 후 돌아올 화면 주소 | 서버가 리다이렉트할 곳(`FRONTEND_REDIRECT_URI`) | `http://localhost:3000/auth/callback` |
| 운영·개발 서버 도메인 | 쿠키의 `SameSite`·`Secure` 설정 | 미정 |

토큰 쿠키(`refreshToken`·`signUpToken`)는 지금 `SameSite=None; Secure`다. FE와 BE가 다른 출처라는 전제다. 로그인 state 쿠키(`oauthState`)만 `SameSite=Lax; Secure`, `Path=/api/v1/auth`, 수명 10분이다. 카카오가 보내는 최상위 GET 이동(콜백)에는 Lax 쿠키도 따라가서 더 좁혔다. 같은 도메인으로 묶거나 FE 개발 서버 프록시를 쓰면 `Lax`로 조일 수 있고, 그편이 더 안전하다.

## 이 문서를 고치는 때

API를 바꾸는 PR에서 함께 고친다.

- 요청·응답·에러 코드가 바뀌면: 컨트롤러의 springdoc 애노테이션을 고치고, 같은 PR에서 스펙을 다시 만들어 커밋한다.
  ```bash
  OPENAPI_UPDATE=true ./gradlew test --tests '*OpenApiSpecTest'
  ```
  커밋하지 않으면 빌드가 실패한다.
- 흐름, 공통 규칙, 화면별로 쓰는 API가 바뀌면: 이 문서를 고친다. 이건 빌드가 잡아주지 않는다.
