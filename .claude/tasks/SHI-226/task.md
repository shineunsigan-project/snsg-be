## 배경

- Linear SHI-226 "프로필 사진 업로드 시 EXIF 메타데이터 제거". 운영 배포 전 점검에서 나온 개인정보 문제다.
- 작업 유형: **버그 수정**(개인정보 노출). 기존 테스트의 단정은 그대로 두고 회귀 테스트를 더한다.
- 재현 상태: `POST /api/v1/users/me/profile-image`(가입 후) 또는 `POST /api/v1/auth/signup/profile-image`(가입 중)에 EXIF GPS가 든 휴대폰 JPEG를 올린다.
  - 두 경로 모두 `UploadProfileImageFacade.upload`로 모인다. 가입 중 경로는 `CompleteSignUpFacade.uploadProfileImage` → auth `UserPort` → `UserAdapter` → `UploadProfileImageUseCase.upload`다.
  - `upload`는 `ProfileImage.detect`로 앞 바이트(PNG `89 'P' 'N' 'G'`, JPEG `FF D8 FF`)만 보고 받은 바이트를 그대로 `FileStoragePort.store`에 넘긴다.
  - 그래서 저장된 파일에 EXIF GPS(위도·경도)가 그대로 남는다. 이 파일은 CloudFront로 공개되고, 일정 상세와 참여자 명단에서 누구나 받을 수 있다.
  - 모르는 사람끼리 만나는 서비스라 집 위치가 드러날 수 있다.
- 잘못된 결과: 저장된 바이트에 GPS IFD와 좌표 값이 있다. 바라는 결과: 저장 전에 위치를 포함한 메타데이터를 지운다.

### 결정 (spec 권장안. 오케스트레이터가 사용자 승인을 받는다)

1. **방식은 (b) 바이트 단위 제거다.** (a) 디코드 후 재인코딩은 쓰지 않는다.
   - (a)를 쓰지 않는 이유:
     - JDK ImageIO는 CMYK·YCCK JPEG를 디코드하지 못한다. 지금 받는 정상 사진을 거부하게 된다.
     - 재인코딩하면 JPEG가 다시 압축돼 화질이 떨어진다.
     - ImageIO로 다시 쓰면 ICC 프로필이 빠진다. iPhone 사진(Display P3)은 색이 바뀐다.
     - 5MB JPEG(약 12MP)를 디코드하면 요청 하나에 래스터만 수십 MB를 잡는다.
   - (b)는 무손실이고 JDK만으로 된다. 대신 구조를 파싱해야 한다.
     - **지울 것을 고르지 않고 남길 것을 고른다(허용 목록).** 모르는 세그먼트·청크는 지운다. 제조사 전용 블록에 위치가 숨어 있어도 빠진다.
2. **새 라이브러리는 더하지 않는다.**
   - metadata-extractor는 읽기 전용이다.
   - Apache Commons Imaging은 1.0이 alpha이고, JPEG EXIF 재작성만 있다. XMP·PNG 청크·EOI 뒤 데이터는 따로 처리해야 해 이득이 적다.
   - TwelveMonkeys는 (a)를 고를 때만 필요하다.
3. **회전 정보(EXIF Orientation)는 그 값 하나만 든 최소 EXIF로 다시 넣는다.** 픽셀 회전은 (a)가 필요해 하지 않는다. 그대로 지우는 것도 받아들이지 않는다.
   - 이유: 클라이언트는 웹 브라우저다. 현행 브라우저는 `<img>`에서 EXIF Orientation을 기본으로 적용한다(CSS `image-orientation: from-image`가 기본값). 휴대폰 세로 사진은 Orientation 6·8로만 회전을 가진 경우가 많아, 지우면 옆으로 누워 보인다.
   - 원본 Orientation이 2~8이면 넣고, 1·없음·읽을 수 없음이면 EXIF를 넣지 않는다.
   - **원본 EXIF가 깨져 Orientation을 읽을 수 없어도 업로드를 거부하지 않는다.** EXIF는 버리고 사진은 받는다. 사진 자체는 정상이다.
   - PNG는 회전을 다루지 않는다. PNG의 eXIf는 통째로 지운다. 휴대폰 사진은 대부분 JPEG이고, PNG는 화면 캡처처럼 회전 정보가 없는 경우가 대부분이라 받아들인다.
4. **JPEG에서 남기는 것**
   - 디코딩 구조: SOI, DQT, DHT, DAC, SOFn, DRI, SOS와 그 뒤 압축 데이터(RSTn 포함), EOI 등 APPn·COM이 아닌 마커.
   - APPn 중에서는 셋만 남긴다.
     - APP0 `JFIF\0`
     - APP2 `ICC_PROFILE\0`: 색 재현에 필요하다.
     - APP14 `Adobe`: 색 변환 플래그라 지우면 디코더가 색을 잘못 읽는다.
   - 그 밖의 APPn은 모두 지운다. 예: APP1 EXIF·XMP·확장 XMP, APP2 MPF, APP13 Photoshop/IPTC. COM도 지운다.
   - **첫 EOI 뒤의 바이트는 버린다.** Ultra HDR·MPF 사진은 EOI 뒤에 보조 이미지를 붙이고, 그 이미지에 자체 EXIF(GPS 포함)가 있을 수 있다.
   - 프로그레시브 JPEG는 SOS가 여러 번이고 스캔 사이에 DHT 등이 온다. 첫 SOS에서 멈추지 않고 EOI까지 마커를 따라간다.
5. **PNG에서 남기는 청크**: IHDR, PLTE, tRNS, cHRM, gAMA, iCCP, sBIT, sRGB, pHYs, IDAT, IEND.
   - 나머지는 모두 지운다. 예: eXIf, tEXt, iTXt, zTXt, tIME, 사설 청크, APNG의 acTL·fcTL·fdAT(움직이는 PNG는 기본 이미지 한 장이 된다).
   - IEND 뒤의 바이트는 버린다. CRC는 원본 그대로 옮긴다(청크 내용을 바꾸지 않는다).
6. **구조가 깨지거나 변조된 파일은 400 `INVALID_PROFILE_IMAGE`로 끝낸다.** 기존 코드를 그대로 쓰고 새 오류 코드는 만들지 않는다. 저장소는 부르지 않는다.
   - 대상: 세그먼트·청크 길이가 파일 끝을 넘는다, JPEG에 SOS나 EOI가 없다, PNG 첫 청크가 IHDR가 아니다, IEND가 없다, 마커 자리에 `FF`가 아닌 바이트가 온다.
   - 메시지 "JPG, PNG 형식의 사진만 올릴 수 있어요."는 바꾸지 않는다. FE 문서와 OpenAPI 설명에는 "깨진 파일"을 더한다.
7. **이미 저장된 사진은 이번 범위 밖이다.** 운영 배포 전이라 운영 데이터가 없다. dev(S3)에 이미 올라간 사진의 정리는 필요하면 별도 이슈로 한다.
8. **위치는 user 도메인 `domain/model`이다.**
   - 이유:
     - I/O·외부 기술 없이 바이트만 다루는 계산 규칙이다.
     - "공개 사진에 무엇을 남기는가"는 user 도메인의 판단이다.
     - `port/out`+adapter로 빼면 구현이 하나뿐인 추상화가 된다. CLAUDE.md "Simplicity First", package-structure.md domain 절과 맞춘다.
   - common에는 넣지 않는다(package-structure.md common 절 "서비스가 내린 판단이 담겨 있으면 도메인에 둔다").
   - facade는 `detect` → 메타데이터 제거 → `store` 순서로 부르기만 한다.

## 환경

- 워크트리: `C:\Users\ks\nss\dev\snsg-be\wt-SHI-226` (브랜치 `fix/SHI-226-strip-profile-image-metadata`, 베이스 `1e29a3d`)
- 메인 작업 디렉터리 `C:\Users\ks\nss\dev\snsg-be\snsg-be`는 읽기만 한다. 워크트리 밖 파일은 고치지 않는다.
- 셸은 PowerShell이 기본이고 Bash도 쓸 수 있다. 아래 검증 명령은 Bash 문법이다(워크트리 루트에서 실행). `&&`는 PowerShell 5.1에서 동작하지 않는다.
- DB·Redis·8080 포트는 모든 워크트리가 공유한다(`.claude/rules/git-workflow.md` "워크트리를 쓸 때 주의").
  - 다른 워크트리가 동시에 테스트를 돌릴 수 있다. 테스트는 한 번에 한 워크트리에서만 돌리도록 오케스트레이터와 조율한다.
  - `snsg-postgres`·`snsg-redis` 컨테이너가 꺼져 있으면 DB 테스트와 `@SpringBootTest` 계열(`OpenApiSpecTest`, 전체 build)이 실패한다(skip이 아니다). 테스트 전에 `docker ps`로 확인한다.
  - 꺼져 있으면 `docker start snsg-postgres snsg-redis`로 켠다. 그래도 안 되면 코드를 고치지 말고 멈춰서 보고한다.
- `snsg/.env`가 이 워크트리에 있다.
- 마이그레이션·설정·환경변수를 더하지 않는다.
- 이 머신에는 exiftool·ImageMagick·Python PIL이 없다. Python 표준 라이브러리와 JDK 17(`ImageIO`, `jshell`)은 있다. 픽스처는 이것들로 만든다(`## 참고`).

## GOAL

1. EXIF GPS가 든 JPEG·PNG 픽스처가 테스트 리소스 `snsg/src/test/resources/profile-image/`에 커밋된다.
   - JPEG 픽스처는 둘이다.
     - 빅엔디언(`MM`): Orientation 6, GPS IFD(위도·경도), Make/Model, XMP(GPS 문자열 `GPSLatitude` 포함), COM, EOI 뒤에 EXIF GPS가 든 두 번째 JPEG를 가진다.
     - 리틀엔디언(`II`): Orientation 8, GPS IFD를 가진다.
   - PNG 픽스처는 eXIf(GPS), tEXt, iTXt, IEND 뒤 바이트를 가진다.
   - 좌표는 실제 개인 위치가 아닌 공공장소(예: 서울시청 37.5665N, 126.9780E)로 한다.
   - 실제 사람이 찍은 사진은 쓰지 않는다.
   - 검증: `python -c "import glob,re;[print(f) for f in sorted(glob.glob('snsg/src/test/resources/profile-image/*')) if re.search(rb'Exif\x00\x00(MM\x00\x2a|II\x2a\x00)', open(f,'rb').read())]"` → JPEG 픽스처 경로가 둘 이상 출력된다. Git Bash의 `grep -P`는 `LC_ALL=C`에서 "-P supports only unibyte and UTF-8 locales"로 실패해서 Python으로 바꿨다
   - 검증: `LC_ALL=C grep -l -a 'GPSLatitude' snsg/src/test/resources/profile-image/*` → 한 파일 이상
   - 검증: `LC_ALL=C grep -l -a 'eXIf' snsg/src/test/resources/profile-image/*` → PNG 픽스처 하나 이상
2. 두 JPEG 픽스처로 `UploadProfileImageFacade.upload`를 부르면, `FileStoragePort.store`에 넘어간 바이트에 픽스처의 위치·기기 정보가 없다.
   - 테스트는 넘어간 바이트를 Mockito `ArgumentCaptor`로 받는다.
   - 같은 테스트가 먼저 픽스처 원본에 그 값들이 **있음**을 단정한 뒤, 저장된 바이트에는 **없음**을 단정한다. 사전 조건이 없으면 픽스처가 틀려도 통과한다.
   - 없어야 하는 것:
     - GPS IFD 포인터(태그 0x8825)
     - 좌표 값 바이트(픽스처의 위도·경도 RATIONAL 바이트열)
     - Make/Model 문자열
     - XMP 문자열(`http://ns.adobe.com/xap/1.0/`, `GPSLatitude`)
     - COM 문자열
     - EOI 뒤 두 번째 JPEG의 바이트
   - 확장자는 `jpg` 그대로 넘어간다.
   - 검증: `cd snsg && ./gradlew cleanTest test --tests 'com.shineunsigan.snsg.user.*'` → BUILD SUCCESSFUL, 실패 0. 위 단정을 하는 테스트가 있다(verify가 테스트 코드를 읽어 확인한다)
3. 회전 정보가 남는다.
   - 저장된 JPEG에서 EXIF APP1을 읽으면 IFD0 항목이 Orientation(0x0112) 하나뿐이고 값이 원본과 같다. `MM` 픽스처는 6, `II` 픽스처는 8이다.
   - IFD0의 다음 IFD 오프셋은 0이다. EXIF IFD·GPS IFD·썸네일 IFD가 없다.
   - Orientation이 1이거나 없거나 EXIF가 깨져 읽을 수 없는 JPEG를 올리면, 저장된 바이트에 APP1이 하나도 없다. 이 경우도 업로드는 성공한다.
   - 검증: GOAL 2와 같은 명령 → 실패 0. 위 세 경우의 단정이 있다
4. 화질이 바뀌지 않는다(무손실).
   - 픽스처와 저장된 바이트를 테스트 안에서 `ImageIO.read`로 디코드하면 둘 다 null이 아니다. 너비·높이와 모든 픽셀 RGB 값이 같다. JPEG 둘과 PNG 하나 모두 본다.
   - JPEG의 APP0 JFIF, APP2 ICC_PROFILE, APP14 Adobe 세그먼트는 바이트 그대로 남는다. 이를 확인하는 입력을 테스트에 둔다(픽스처 또는 테스트에서 만든 바이트).
   - 검증: GOAL 2와 같은 명령 → 실패 0. 위 단정이 있다
5. PNG에서 메타데이터 청크가 빠진다.
   - 저장된 PNG의 청크 타입 목록에 eXIf, tEXt, iTXt, zTXt, tIME, 그리고 허용 목록(`## 배경` 결정 5) 밖의 타입이 없다.
   - 마지막 청크는 IEND이고 그 뒤에 바이트가 없다.
   - 허용 목록의 청크는 원본과 같은 순서·바이트(길이·타입·데이터·CRC)로 남는다.
   - 확장자는 `png` 그대로 넘어간다.
   - 검증: GOAL 2와 같은 명령 → 실패 0. 위 단정이 있다
6. 구조가 깨진 파일은 `BusinessException(UserErrorCode.INVALID_PROFILE_IMAGE)`로 끝나고 `FileStoragePort`를 부르지 않는다(`verifyNoInteractions`).
   - 경우마다 테스트가 있다.
     - JPEG: 세그먼트 길이가 파일 끝을 넘는다, SOS가 없다, EOI가 없다(중간에 잘림), 마커 자리에 `FF`가 아닌 바이트가 온다.
     - PNG: 청크 길이가 파일 끝을 넘는다, 첫 청크가 IHDR가 아니다, IEND가 없다.
   - 기존 `detect` 단계의 거부(빈 파일, 5MB 초과, 시그니처 불일치)는 그대로다.
   - 검증: GOAL 2와 같은 명령 → 실패 0. 위 경우의 단정이 있다
7. 저장소에 쓰는 곳이 업로드 facade 하나뿐이고, 가입 중 경로도 그 facade를 지난다.
   - 검증: `grep -rn '\.store(' snsg/src/main/java` → `UploadProfileImageFacade.java` 한 줄만
   - 검증: `grep -n 'uploadProfileImageUseCase.upload' snsg/src/main/java/com/shineunsigan/snsg/auth/infrastructure/client/UserAdapter.java` → 한 줄
8. 새 의존성을 더하지 않는다.
   - 검증: `git diff 1e29a3d -- snsg/build.gradle` → 출력 없음
9. FE 문서가 깨진 파일 거부와 메타데이터 제거를 알린다.
   - 고칠 곳:
     - `docs/api-guide.md`의 `INVALID_PROFILE_IMAGE` 설명 세 곳(오류 표 61줄, 가입 사진 업로드 159줄, 프로필 사진 업로드 360줄 부근)에 "깨진 파일"을 더한다.
     - 업로드 설명에 "위치 등 메타데이터는 저장 전에 지운다(회전 정보만 남는다)"를 한 번 적는다.
     - `UserController`·`AuthController` 업로드 API의 400 설명·operation 설명도 같은 뜻으로 고친다.
     - `docs/openapi.yaml`을 재생성한다.
   - 검증: `grep -c '깨진' docs/api-guide.md` → 3 이상
   - 검증: `grep -n 'INVALID_PROFILE_IMAGE:' docs/openapi.yaml` → 출력된 모든 줄에 `깨진`이 있다
   - 검증: `cd snsg && ./gradlew cleanTest test --tests '*OpenApiSpecTest'` → 실패 0
10. 전체 빌드가 통과한다. ArchUnit 포함이다. 새 코드는 user `domain`에 있어 infrastructure·다른 도메인·common을 import하지 않는다.
    - 검증: `cd snsg && ./gradlew clean build` → BUILD SUCCESSFUL, 실패 0
11. 변경 경로가 범위 안이다.
    - 검증: `git status --short --untracked-files=all` → 모든 경로가 아래 중 하나
      - `snsg/src/main/java/com/shineunsigan/snsg/user/` 아래
      - `snsg/src/main/java/com/shineunsigan/snsg/auth/presentation/AuthController.java`
      - `snsg/src/test/java/com/shineunsigan/snsg/user/` 아래
      - `snsg/src/test/resources/profile-image/` 아래
      - `docs/api-guide.md`, `docs/openapi.yaml`
      - `.claude/tasks/SHI-226/task.md`
      - `.claude/rules/`·`CLAUDE.md`(refine-docs 단계가 고칠 때만)

## 비목표

- 이미 저장된 사진(로컬 `snsg/uploads/`, dev S3)은 다시 처리하지 않는다.
- 디코드·재인코딩, 픽셀 회전, 리사이즈, 썸네일 생성은 하지 않는다.
- 허용 형식(JPG·PNG)과 크기 한도(5MB, multipart 설정)는 바꾸지 않는다.
- 새 `UserErrorCode`를 만들지 않는다. `INVALID_PROFILE_IMAGE`의 메시지도 바꾸지 않는다.
- `FileStoragePort`·`LocalFileStorageAdapter`·`S3FileStorageAdapter`의 시그니처와 동작은 바꾸지 않는다.
- auth 도메인은 `AuthController`의 OpenAPI 설명 문자열만 고친다. `CompleteSignUpFacade`·`UserPort`·`UserAdapter`는 건드리지 않는다.
- 기존 테스트(`ProfileImageTest`, `UserControllerTest`, `CompleteSignUpFacadeTest` 등)의 단정은 고치지 않는다.
  - 시그니처 변경으로 컴파일만 맞추는 것은 허용한다. 단 시그니처를 바꿀 필요가 없도록 설계하는 것이 우선이다.
- 소셜 로그인에서 받아온 외부 사진 주소(카카오 CDN)는 우리가 저장하지 않으므로 대상이 아니다.
- 판단 분기:
  - 정상 휴대폰 사진인데 위 허용 목록·구조 규칙 때문에 거부되는 형태를 구현 중 발견하면(예: EOI 없는 JPEG가 흔하다는 근거), 규칙을 스스로 완화하지 않는다. 멈춰서 보고한다.
  - EXIF가 깨져 Orientation을 읽을 수 없으면 거부하지 않고 EXIF 없이 저장한다(결정 3).

## 제약

- 패키지 구조·계층 배치는 `.claude/rules/package-structure.md`를 따른다(domain 절, Service와 Facade 절, common 절, 파일 저장소 절, 코드 작성 절).
- 테스트는 `.claude/rules/testing.md`를 따른다.
  - domain 규칙은 순수 JUnit이다. 픽스처는 클래스패스 리소스로 읽는다.
  - facade 흐름은 Mockito로 `FileStoragePort`를 mock한다.
  - 테스트는 원래 코드와 별도 커밋이다.
- OpenAPI 재생성은 `cd snsg && OPENAPI_UPDATE=true ./gradlew cleanTest test --tests '*OpenApiSpecTest'`로 한다. 구현 단계에서 돌리고, 검증은 GOAL 9의 비교 테스트로 한다(`.claude/rules/api.md` 문서 절).
- 작업 중 만든 픽스처 생성 스크립트·임시 파일은 세션 스크래치패드에 두고, 워크트리에 남기지 않는다(`.claude/rules/temp-files.md`). 커밋하는 것은 픽스처 결과 파일뿐이다.
- 들여쓰기 4칸, base package `com.shineunsigan.snsg`.
- 요청에 없는 수정은 하지 않는다. 각 GOAL 항목이 요구하는 것만 건드린다.

## 참고

- 따라 할 기존 코드
  - 이름·계층: `ProfileImage`(`snsg/src/main/java/com/shineunsigan/snsg/user/domain/model/ProfileImage.java:14`) — 바이트로 형식을 판별하는 domain enum.
    - 제거 로직은 이 enum에 형식별 메서드로 두거나, 같은 패키지에 형식별 클래스로 나눠도 된다. JPEG·PNG 파싱을 enum 한 파일에 다 넣으면 150줄을 넘기 쉽다.
    - 이름은 구현이 정한다. 제안: `ProfileImage.stripMetadata(byte[])`가 형식별 처리로 넘긴다.
  - 오류: `ProfileImage.detect`(`ProfileImage.java:45`) — 형식 위반은 `BusinessException(UserErrorCode.INVALID_PROFILE_IMAGE)`(`user/domain/exception/UserErrorCode.java:19`, `ErrorType.INVALID` → 400).
  - 흐름: `UploadProfileImageFacade.upload`(`user/application/UploadProfileImageFacade.java:22`) — `detect` 다음에 제거를 한 줄 더하고, 결과 바이트를 `store`에 넘긴다. 트랜잭션 없음은 그대로다.
  - 테스트(domain): `ProfileImageTest`(`snsg/src/test/java/com/shineunsigan/snsg/user/domain/model/ProfileImageTest.java`) — 순수 JUnit, `assertThatThrownBy(...).extracting(getErrorCode)` 형태.
  - 테스트(application): 같은 도메인의 facade 테스트는 아직 없다. 형태는 `CompleteSignUpFacadeTest`(`snsg/src/test/java/com/shineunsigan/snsg/auth/application/CompleteSignUpFacadeTest.java`)의 `@ExtendWith(MockitoExtension.class)` + 포트 mock을 따른다. 새 파일은 `snsg/src/test/java/com/shineunsigan/snsg/user/application/UploadProfileImageFacadeTest.java`.
- 픽스처 만드는 법(제안)
  - JDK `ImageIO`(jshell 또는 스크래치패드의 일회용 Java)로 비대칭 무늬의 작은 RGB JPEG(예: 64×48)와 PNG를 만든다.
  - Python 표준 라이브러리(`struct`, `zlib.crc32`)로 EXIF/TIFF 구조(IFD0 → Orientation·Make·Model·GPS IFD 포인터, GPS IFD → GPSLatitudeRef·GPSLatitude·GPSLongitudeRef·GPSLongitude), XMP APP1, COM, EOI 뒤 두 번째 JPEG, PNG eXIf·tEXt·iTXt 청크를 끼워 넣는다.
  - 스크립트는 스크래치패드에 두고 결과 파일만 `snsg/src/test/resources/profile-image/`에 둔다.
  - ICC·Adobe 세그먼트 보존 단정용 입력은 픽스처에 넣거나 테스트에서 바이트로 만들어도 된다.
- JPEG 마커 순회 요점
  - SOI 뒤 `FF xx` + 2바이트 길이(길이 자신 포함) 세그먼트를 순회한다. `FF` 채움 바이트는 건너뛴다.
  - SOS 뒤 압축 데이터에서 `FF 00`(스터핑)과 `FF D0`~`FF D7`(RSTn)은 데이터다. 그 밖의 `FF xx`는 다음 마커다.
  - `FF D9`(EOI)에서 멈추고 그 뒤를 버린다.
- 최소 EXIF APP1 형태: `FF E1` + 길이 + `Exif\0\0` + TIFF 헤더(바이트 순서 + `0x002A` + IFD0 오프셋 8) + IFD0(항목 수 1, 태그 0x0112 / 타입 3 SHORT / 개수 1 / 값) + 다음 IFD 오프셋 0.
  - 바이트 순서는 구현이 정한다.
  - 위치는 APP0 JFIF가 있으면 그 뒤, 없으면 SOI 바로 뒤를 제안한다.
- 브라우저의 EXIF Orientation 적용(`image-orientation: from-image` 기본값)은 명령으로 확인할 수 없어 GOAL에 넣지 않았다. 필요하면 PR 전에 로컬에서 세로 사진을 올려 화면으로 본다.
- dev(S3)에 이미 올라간 사진에 GPS가 남아 있을 수 있다. 정리가 필요한지는 머지 뒤 사용자에게 알린다(비목표).
