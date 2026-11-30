package com.shineunsigan.snsg.auth.infrastructure.security;

import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import com.shineunsigan.snsg.auth.application.AuthProperties;
import com.shineunsigan.snsg.auth.application.CompleteSignUpFacade;
import com.shineunsigan.snsg.auth.application.ReissueTokenFacade;
import com.shineunsigan.snsg.auth.application.SocialLoginFacade;
import com.shineunsigan.snsg.auth.application.port.out.TokenPort;
import com.shineunsigan.snsg.auth.domain.exception.AuthErrorCode;
import com.shineunsigan.snsg.auth.presentation.AuthController;
import com.shineunsigan.snsg.auth.presentation.AuthCookieFactory;
import com.shineunsigan.snsg.common.exception.BusinessException;

import jakarta.servlet.http.Cookie;

/**
 * 실제 {@link SecurityConfig}와 인증 필터·진입점을 올려 로그아웃이 access token 없이 동작하는지 본다.
 * access token이 만료된 채 로그아웃해도 refresh 세션과 쿠키가 남지 않아야 한다.
 * <p>
 * {@code SecurityConfigTest}와 대상 컨트롤러가 달라 클래스를 나눴다. 이 클래스는 {@link AuthController}만 올린다.
 */
@WebMvcTest(controllers = AuthController.class)
@Import({SecurityConfig.class, JwtAuthenticationFilter.class, JwtAuthenticationEntryPoint.class,
        AuthCookieFactory.class, LogoutSecurityConfigTest.CorsTestConfig.class})
class LogoutSecurityConfigTest {

    private static final String REFRESH_TOKEN = "refresh-token";

    /** CORS 규칙은 이 테스트의 대상이 아니다. */
    @TestConfiguration
    static class CorsTestConfig {

        @Bean
        CorsConfigurationSource corsConfigurationSource() {
            return new UrlBasedCorsConfigurationSource();
        }
    }

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private TokenPort tokenPort;

    @MockitoBean
    private SocialLoginFacade socialLoginFacade;

    @MockitoBean
    private CompleteSignUpFacade completeSignUpFacade;

    @MockitoBean
    private ReissueTokenFacade reissueTokenFacade;

    @MockitoBean
    private AuthProperties authProperties;

    @Test
    @DisplayName("access token 없이 로그아웃하면 200이고 refreshToken 쿠키를 만료시키며 쿠키 값을 로그아웃 흐름에 넘긴다")
    void logoutWithoutAccessToken() throws Exception {
        assertLoggedOut(mockMvc.perform(delete("/api/v1/auth/tokens")
                .cookie(new Cookie(AuthCookieFactory.REFRESH_TOKEN, REFRESH_TOKEN))));
    }

    @Test
    @DisplayName("만료·위조된 access token으로 로그아웃해도 200이고 refreshToken 쿠키를 만료시키며 쿠키 값을 넘긴다")
    void logoutWithInvalidAccessToken() throws Exception {
        when(tokenPort.parseUserId("expired-token")).thenThrow(new BusinessException(AuthErrorCode.INVALID_ACCESS_TOKEN));

        assertLoggedOut(mockMvc.perform(delete("/api/v1/auth/tokens")
                .header(HttpHeaders.AUTHORIZATION, "Bearer expired-token")
                .cookie(new Cookie(AuthCookieFactory.REFRESH_TOKEN, REFRESH_TOKEN))));
    }

    private void assertLoggedOut(ResultActions result) throws Exception {
        result.andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.SET_COOKIE, allOf(
                        containsString("refreshToken="),
                        containsString("Max-Age=0"),
                        containsString("Path=/api/v1/auth"))));

        verify(reissueTokenFacade).logout(REFRESH_TOKEN);
    }
}
