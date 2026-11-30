package com.shineunsigan.snsg.auth.infrastructure.client;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "oauth")
public record OAuthProperties(Kakao kakao, Provider naver) {

    public record Provider(String clientId, String clientSecret, String redirectUri) {
    }

    /**
     * 어드민 키는 사용자 토큰 없이 서버가 직접 호출할 때 쓴다(연동 해제, 웹훅 검증).
     * 앱 전체를 다룰 수 있는 키라 클라이언트에 내려보내지 않는다.
     * 시간 초과는 카카오 호출(토큰 교환, 사용자 조회, 연동 해제)에 건다({@link KakaoClientConfig}).
     */
    public record Kakao(String clientId, String clientSecret, String redirectUri, String adminKey,
            Duration connectTimeout, Duration readTimeout) {

        public Provider toProvider() {
            return new Provider(clientId, clientSecret, redirectUri);
        }
    }
}
