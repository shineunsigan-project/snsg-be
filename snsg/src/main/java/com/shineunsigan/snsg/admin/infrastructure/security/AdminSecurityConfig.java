package com.shineunsigan.snsg.admin.infrastructure.security;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.CorsConfigurationSource;

import com.shineunsigan.snsg.admin.application.AdminQueryService;
import com.shineunsigan.snsg.admin.application.port.out.AdminTokenPort;

import lombok.RequiredArgsConstructor;

/**
 * 어드민 경로({@code /api/admin/**})의 보안 체인. 사용자 체인보다 먼저 적용되고, 이 경로에는 사용자 체인이 돌지 않는다.
 * 그래서 사용자 토큰으로는 어드민 경로를, 어드민 토큰으로는 사용자 경로를 통과할 수 없다.
 * <p>
 * 공개 경로는 여기에만 적고 <b>HTTP 메서드와 경로를 정확히</b> 지정한다. 그 밖의 어드민 경로는 모두 인증이 필요하다.
 * {@code POST /api/admin/v1/auth/tokens}(재발급)와 {@code DELETE}(로그아웃)는 메서드마다 따로 연다.
 * 로그아웃은 access token이 만료된 뒤에도 refresh 세션과 쿠키를 지울 수 있어야 해서 공개이고, 세션은 refresh 쿠키만으로 정한다.
 * <p>
 * 어드민 관리 경로({@code /api/admin/v1/admins} 아래)는 MASTER 전용이고, 내 정보({@code GET …/admins/me})만 인증으로 연다.
 * 역할은 필터가 요청마다 DB에서 읽은 값이다. 역할이 모자라면 403 {@code MASTER_ONLY}({@link AdminAccessDeniedHandler}).
 */
@Configuration
@RequiredArgsConstructor
public class AdminSecurityConfig {

    private static final String ADMIN_PATHS = "/api/admin/**";

    private final CorsConfigurationSource corsConfigurationSource;
    private final AdminTokenPort adminTokenPort;
    private final AdminQueryService adminQueryService;
    private final AdminAuthenticationEntryPoint adminAuthenticationEntryPoint;
    private final AdminAccessDeniedHandler adminAccessDeniedHandler;

    @Bean
    @Order(Ordered.HIGHEST_PRECEDENCE)
    public SecurityFilterChain adminSecurityFilterChain(HttpSecurity http) throws Exception {
        return http
                .securityMatcher(ADMIN_PATHS)
                .cors(cors -> cors.configurationSource(corsConfigurationSource))
                .csrf(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(requests -> requests
                        .requestMatchers(HttpMethod.POST, "/api/admin/v1/auth/signup", "/api/admin/v1/auth/login",
                                "/api/admin/v1/auth/tokens").permitAll()
                        // 로그아웃. access token이 만료돼도 refresh 세션과 쿠키를 지울 수 있게 연다
                        .requestMatchers(HttpMethod.DELETE, "/api/admin/v1/auth/tokens").permitAll()
                        // 순서가 중요하다. 매처는 처음 맞는 것이 이긴다. me를 MASTER 경로보다 먼저 둬야 ADMIN도 내 정보를 본다.
                        .requestMatchers(HttpMethod.GET, "/api/admin/v1/admins/me").authenticated()
                        .requestMatchers("/api/admin/v1/admins", "/api/admin/v1/admins/**").hasRole("MASTER")
                        .anyRequest().authenticated())
                .exceptionHandling(handling -> handling.authenticationEntryPoint(adminAuthenticationEntryPoint)
                        .accessDeniedHandler(adminAccessDeniedHandler))
                .addFilterBefore(new AdminAuthenticationFilter(adminTokenPort, adminQueryService),
                        UsernamePasswordAuthenticationFilter.class)
                .build();
    }
}
