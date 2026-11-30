package com.shineunsigan.snsg.auth.presentation;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Set;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.bind.annotation.RestController;

import com.shineunsigan.snsg.auth.application.CompleteSignUpFacade;
import com.shineunsigan.snsg.auth.application.ReissueTokenFacade;
import com.shineunsigan.snsg.auth.application.SocialLoginFacade;
import com.shineunsigan.snsg.auth.application.dto.result.SocialAuthResult;
import com.shineunsigan.snsg.auth.application.dto.result.TokenResult;
import com.shineunsigan.snsg.auth.domain.constants.SocialProvider;
import com.shineunsigan.snsg.auth.domain.exception.AuthErrorCode;
import com.shineunsigan.snsg.auth.presentation.dto.request.SignUpRequest;
import com.shineunsigan.snsg.auth.presentation.dto.response.ProfileImageResponse;
import com.shineunsigan.snsg.auth.presentation.dto.response.SignUpSessionResponse;
import com.shineunsigan.snsg.auth.presentation.dto.response.TokenResponse;
import com.shineunsigan.snsg.common.exception.BusinessException;
import com.shineunsigan.snsg.common.exception.CommonErrorCode;
import com.shineunsigan.snsg.common.web.ApiResponse;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Tag(name = "인증", description = "소셜 로그인, 가입, 토큰 재발급")
@RestController
@RequestMapping("/api/v1/auth")
@RequiredArgsConstructor
public class AuthController {

    private static final SecureRandom SECURE_RANDOM = new SecureRandom();
    private static final int STATE_BYTES = 32;
    /** 소셜 동의 화면에서 취소하면 소셜이 보내는 error 값(OAuth 표준). */
    private static final String SOCIAL_ACCESS_DENIED = "access_denied";
    /** 콜백 실패 리다이렉트에 그대로 싣는 업무 오류. 그 밖은 INTERNAL_ERROR로 보낸다. */
    private static final Set<AuthErrorCode> CALLBACK_ERROR_CODES = Set.of(AuthErrorCode.SOCIAL_LOGIN_CANCELED,
            AuthErrorCode.INVALID_SOCIAL_CODE, AuthErrorCode.UNSUPPORTED_SOCIAL_PROVIDER,
            AuthErrorCode.SOCIAL_USER_FETCH_FAILED);

    private final SocialLoginFacade socialLoginFacade;
    private final CompleteSignUpFacade completeSignUpFacade;
    private final ReissueTokenFacade reissueTokenFacade;
    private final AuthCookieFactory cookieFactory;
    private final StringToSocialProviderConverter providerConverter;

    @Value("${app.frontend-redirect-uri}")
    private String frontendRedirectUri;

    @SecurityRequirements
    @GetMapping("/{provider}/authorize")
    @Operation(summary = "소셜 로그인 시작",
            description = """
                    소셜 인증 페이지로 302 리다이렉트한다. 클라이언트는 소셜 앱 키를 갖지 않는다.
                    **fetch나 XHR로 부르지 않는다.** 브라우저를 이동시켜야 한다(window.location.href = ...).
                    fetch는 리다이렉트를 따라가 소셜 도메인에 닿고, 소셜은 CORS 헤더를 주지 않아 실패한다.
                    같은 이유로 Swagger의 Try it out에서도 실패한다. 주소창에 직접 입력해 시험한다.
                    요청마다 난수 state를 만들어 소셜 인증 주소에 싣고, 같은 값을 oauthState 쿠키(HttpOnly, SameSite=Lax, 10분)로 심는다.
                    콜백이 이 둘을 대조하므로 로그인은 시작한 브라우저에서 끝나야 한다.""")
    @ApiResponses(@io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "302",
            description = "소셜 인증 페이지로 이동. Location 헤더에 주소가 담기고 oauthState 쿠키가 심어진다",
            content = @Content))
    public ResponseEntity<Void> authorize(@PathVariable SocialProvider provider) {
        String state = generateState();

        return ResponseEntity.status(302)
                .header(HttpHeaders.SET_COOKIE, cookieFactory.oauthState(state).toString())
                .location(URI.create(socialLoginFacade.authorizeUrl(provider, state)))
                .build();
    }

    @SecurityRequirements
    @GetMapping("/{provider}/callback")
    @Operation(summary = "소셜 인증 콜백",
            description = """
                    소셜이 호출하는 주소다. 클라이언트가 직접 부르지 않는다.
                    기존 회원이면 refreshToken 쿠키를, 신규면 signUpToken 쿠키를 심고 프론트엔드로 302 리다이렉트한다.
                    신규는 쿼리로 signUp=true가 붙는다. 토큰은 URL에 담지 않는다.
                    쿼리 state와 oauthState 쿠키가 같을 때만 소셜 인증을 하고, 성공하면 oauthState 쿠키를 지운다.
                    실패도 JSON이 아니라 프론트엔드로 302 리다이렉트한다. 주소는 {프론트엔드 콜백}?error=<코드>이고 쿠키를 심지 않는다.
                    - INVALID_OAUTH_STATE: state가 없거나, oauthState 쿠키가 없거나(10분 지남, 다른 브라우저), 둘이 다르다(로그인 CSRF 방지).
                      로그인을 시작한 브라우저가 아니거나, 다른 탭에서 로그인을 새로 시작한 경우다. 이때는 oauthState 쿠키를 건드리지 않는다.
                    - SOCIAL_LOGIN_CANCELED: 소셜 동의 화면에서 취소했다.
                    - INVALID_SOCIAL_CODE: 소셜 인증이 끝나지 않았다(인가 코드가 없거나 틀렸다, 소셜이 오류를 보냈다).
                    - UNSUPPORTED_SOCIAL_PROVIDER: 이 소셜로는 로그인할 수 없다.
                    - SOCIAL_USER_FETCH_FAILED: 소셜 사용자 정보를 가져오지 못했다.
                    - INTERNAL_ERROR: 서버 오류.
                    state가 맞은 뒤의 실패(INVALID_OAUTH_STATE 밖의 코드)는 oauthState 쿠키를 지운다. 소셜이 보낸 값은 주소에 싣지 않는다.""")
    @ApiResponses(@io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "302",
            description = "프론트엔드로 이동. 성공이면 쿠키가 심어지고, 실패면 쿼리로 error=<코드>가 붙는다", content = @Content))
    public ResponseEntity<Void> callback(
            @Parameter(schema = @Schema(implementation = SocialProvider.class)) @PathVariable String provider,
            @RequestParam(value = "code", required = false) String code,
            @RequestParam(value = "error", required = false) String error,
            @RequestParam(value = "state", required = false) String state,
            @CookieValue(value = AuthCookieFactory.OAUTH_STATE, required = false) String stateCookie) {
        if (!isMatchingState(state, stateCookie)) {
            return redirectToFrontendWithError(AuthErrorCode.INVALID_OAUTH_STATE.name(), false);
        }
        try {
            return redirectToFrontend(authenticate(provider, code, error));
        } catch (BusinessException exception) {
            return redirectToFrontendWithError(callbackErrorCode(exception), true);
        } catch (RuntimeException exception) {
            log.error("소셜 로그인 콜백에서 처리하지 못한 예외", exception);
            return redirectToFrontendWithError(CommonErrorCode.INTERNAL_ERROR.name(), true);
        }
    }

    @SecurityRequirements
    @GetMapping("/signup/session")
    @Operation(summary = "가입 세션 조회",
            description = """
                    프로필 완성 화면의 기본값(소셜 닉네임·사진)을 돌려준다. signUpToken 쿠키가 필요하므로 credentials를 포함해 호출한다.
                    세션이 만료되면 401 INVALID_SIGNUP_TOKEN이 오고, 소셜 로그인부터 다시 해야 한다.""")
    public ResponseEntity<ApiResponse<SignUpSessionResponse>> signUpSession(
            @CookieValue(value = AuthCookieFactory.SIGN_UP_TOKEN, required = false) String signUpToken) {
        requireCookie(signUpToken, AuthErrorCode.INVALID_SIGNUP_TOKEN);

        return ResponseEntity.ok(
                ApiResponse.success(SignUpSessionResponse.from(completeSignUpFacade.findSession(signUpToken))));
    }

    @SecurityRequirements
    @PostMapping(value = "/signup/profile-image", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(summary = "프로필 사진 업로드",
            description = """
                    가입 중에 프로필 사진을 바꿀 때 쓴다. 돌려받은 경로를 가입 요청의 profileImageUrl에 넣는다.
                    5MB 이하의 JPG·PNG만 받는다. 형식은 파일 내용으로 판별하므로 확장자를 바꿔 올려도 거부된다. 깨진 파일도 거부된다.
                    위치·기기 정보 등 메타데이터는 저장 전에 지운다. JPG는 회전 정보(Orientation 2~8)만 다시 넣고, PNG는 회전 정보를 남기지 않는다.""")
    public ResponseEntity<ApiResponse<ProfileImageResponse>> uploadProfileImage(
            @CookieValue(value = AuthCookieFactory.SIGN_UP_TOKEN, required = false) String signUpToken,
            @RequestPart("image") MultipartFile image) throws IOException {
        requireCookie(signUpToken, AuthErrorCode.INVALID_SIGNUP_TOKEN);

        String profileImageUrl = completeSignUpFacade.uploadProfileImage(signUpToken, image.getBytes());

        return ResponseEntity.ok(ApiResponse.success(new ProfileImageResponse(profileImageUrl)));
    }

    @SecurityRequirements
    @PostMapping("/signup")
    @Operation(summary = "가입 완료",
            description = """
                    프로필을 받아 가입을 마치고 access token을 돌려준다. signUpToken 쿠키가 필요하므로 credentials를 포함해 호출한다.
                    소셜 정보는 서버가 보관한 가입 세션에서 꺼낸다. 가입이 끝나면 signUpToken은 무효가 된다.
                    필드 형식이 틀리면 400 INVALID_REQUEST와 함께 errors에 틀린 필드와 문구가 담긴다.
                    가입일 기준 만 18세 미만이면 400 UNDERAGE, 닉네임이 이미 쓰이고 있으면(대소문자 무시) 409 DUPLICATED_NICKNAME이다.""")
    public ResponseEntity<ApiResponse<TokenResponse>> signUp(
            @CookieValue(value = AuthCookieFactory.SIGN_UP_TOKEN, required = false) String signUpToken,
            @Valid @RequestBody SignUpRequest request) {
        requireCookie(signUpToken, AuthErrorCode.INVALID_SIGNUP_TOKEN);
        TokenResult result = completeSignUpFacade.completeSignUp(request.toCommand(signUpToken));

        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, cookieFactory.refreshToken(result.refreshToken()).toString())
                .header(HttpHeaders.SET_COOKIE, cookieFactory.expired(AuthCookieFactory.SIGN_UP_TOKEN).toString())
                .body(ApiResponse.success(TokenResponse.from(result)));
    }

    @SecurityRequirements
    @PostMapping("/tokens")
    @Operation(summary = "access token 재발급",
            description = """
                    refreshToken 쿠키로 새 access token을 발급한다. credentials를 포함해 호출한다.
                    로그인한 기기마다 세션이 따로 있다. 발급하면 같은 기기의 이전 refresh token은 무효가 되므로 동시에 여러 번 호출하지 않는다.
                    다른 기기의 세션에는 영향이 없다.
                    401 INVALID_REFRESH_TOKEN이면 로그인 화면으로 보낸다.""")
    public ResponseEntity<ApiResponse<TokenResponse>> reissue(
            @CookieValue(value = AuthCookieFactory.REFRESH_TOKEN, required = false) String refreshToken) {
        requireCookie(refreshToken, AuthErrorCode.INVALID_REFRESH_TOKEN);
        TokenResult result = reissueTokenFacade.reissue(refreshToken);

        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, cookieFactory.refreshToken(result.refreshToken()).toString())
                .body(ApiResponse.success(TokenResponse.from(result)));
    }

    @SecurityRequirements
    @DeleteMapping("/tokens")
    @Operation(summary = "로그아웃",
            description = """
                    refreshToken 쿠키가 가리키는 이 기기의 세션만 끝내고 쿠키를 만료시킨다. 다른 기기의 로그인은 유지된다.
                    access token 없이 부른다. access token이 만료됐어도 그대로 부르면 되고, 로그아웃 전에 재발급하지 않는다.
                    쿠키를 읽으므로 credentials를 반드시 포함해 호출한다.
                    쿠키가 없거나 이미 끝난 세션이어도 200이다. 다시 호출해도 안전하다.
                    이미 발급된 access token은 만료까지 유효하므로 클라이언트에서 버린다.""")
    public ResponseEntity<ApiResponse<Void>> logout(
            @CookieValue(value = AuthCookieFactory.REFRESH_TOKEN, required = false) String refreshToken) {
        reissueTokenFacade.logout(refreshToken);

        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, cookieFactory.expired(AuthCookieFactory.REFRESH_TOKEN).toString())
                .body(ApiResponse.success());
    }

    /**
     * 쿠키가 없는 것은 요청 형식 오류(400)가 아니라 인증 실패(401)다.
     * 로그아웃한 뒤나 쿠키가 만료된 뒤가 이 경우이고, 클라이언트는 로그인 화면으로 보내면 된다.
     */
    private void requireCookie(String value, AuthErrorCode errorCode) {
        if (value == null || value.isBlank()) {
            throw new BusinessException(errorCode);
        }
    }

    private String generateState() {
        byte[] bytes = new byte[STATE_BYTES];
        SECURE_RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    /**
     * 콜백이 이 브라우저에서 시작한 로그인의 결과인지 본다. 없음·불일치를 한 코드로 묶는다.
     * 비교는 상수 시간이다.
     */
    private boolean isMatchingState(String state, String stateCookie) {
        return state != null && !state.isBlank() && stateCookie != null && !stateCookie.isBlank()
                && MessageDigest.isEqual(state.getBytes(StandardCharsets.UTF_8),
                        stateCookie.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * state가 맞은 뒤 소셜 인증을 한다. 소셜이 보낸 error는 취소(access_denied)인지 가르는 데만 쓴다.
     */
    private SocialAuthResult authenticate(String provider, String code, String error) {
        SocialProvider socialProvider = toSocialProvider(provider);
        if (error != null) {
            throw new BusinessException(SOCIAL_ACCESS_DENIED.equals(error)
                    ? AuthErrorCode.SOCIAL_LOGIN_CANCELED : AuthErrorCode.INVALID_SOCIAL_CODE);
        }
        if (code == null || code.isBlank()) {
            throw new BusinessException(AuthErrorCode.INVALID_SOCIAL_CODE);
        }
        return socialLoginFacade.authenticate(socialProvider, code);
    }

    /**
     * 콜백은 모르는 provider도 리다이렉트로 끝내야 해서 경로 변수를 문자열로 받아 여기서 바꾼다.
     */
    private SocialProvider toSocialProvider(String provider) {
        try {
            return providerConverter.convert(provider);
        } catch (IllegalArgumentException exception) {
            throw new BusinessException(AuthErrorCode.UNSUPPORTED_SOCIAL_PROVIDER);
        }
    }

    /**
     * 리다이렉트 주소에 싣는 값은 고정 목록에서만 고른다. 목록 밖의 업무 오류는 예상하지 못한 것으로 본다.
     */
    private String callbackErrorCode(BusinessException exception) {
        if (exception.getErrorCode() instanceof AuthErrorCode errorCode && CALLBACK_ERROR_CODES.contains(errorCode)) {
            return errorCode.name();
        }
        log.error("소셜 로그인 콜백에서 처리하지 못한 업무 오류", exception);
        return CommonErrorCode.INTERNAL_ERROR.name();
    }

    private ResponseEntity<Void> redirectToFrontend(SocialAuthResult result) {
        if (result instanceof SocialAuthResult.LoggedIn loggedIn) {
            return redirectToFrontend(cookieFactory.refreshToken(loggedIn.tokens().refreshToken()), false);
        }
        SocialAuthResult.SignUpRequired signUpRequired = (SocialAuthResult.SignUpRequired) result;
        return redirectToFrontend(cookieFactory.signUpToken(signUpRequired.signUpToken()), true);
    }

    private ResponseEntity<Void> redirectToFrontend(ResponseCookie cookie, boolean signUp) {
        String location = signUp ? frontendRedirectUri + "?signUp=true" : frontendRedirectUri;
        return ResponseEntity.status(302)
                .header(HttpHeaders.SET_COOKIE, cookie.toString())
                .header(HttpHeaders.SET_COOKIE, cookieFactory.expiredOAuthState().toString())
                .location(URI.create(location))
                .build();
    }

    /**
     * 실패도 FE로 보낸다. state가 맞지 않았으면 쿠키는 다른 로그인 시도의 것일 수 있어 건드리지 않는다.
     */
    private ResponseEntity<Void> redirectToFrontendWithError(String errorCode, boolean expireOAuthState) {
        ResponseEntity.BodyBuilder response = ResponseEntity.status(302)
                .location(URI.create(frontendRedirectUri + "?error=" + errorCode));
        if (expireOAuthState) {
            response.header(HttpHeaders.SET_COOKIE, cookieFactory.expiredOAuthState().toString());
        }
        return response.build();
    }
}
