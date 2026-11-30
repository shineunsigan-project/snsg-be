package com.shineunsigan.snsg.auth.infrastructure.client;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;

import java.net.SocketTimeoutException;
import java.time.Duration;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import com.shineunsigan.snsg.auth.domain.constants.SocialProvider;

/**
 * 카카오 연동 해제 요청과 실패 전달을 검증한다. 실제 카카오를 부르지 않는다.
 */
class KakaoSocialUnlinkAdapterTest {

    private static final String UNLINK_URL = "https://kapi.kakao.com/v1/user/unlink";

    private MockRestServiceServer server;
    private KakaoSocialUnlinkAdapter adapter;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        adapter = new KakaoSocialUnlinkAdapter(builder.build(), new OAuthProperties(
                new OAuthProperties.Kakao("client-id", "client-secret", "http://localhost:8080/callback", "admin-key",
                        Duration.ofSeconds(2), Duration.ofSeconds(5)),
                null));
    }

    @Test
    @DisplayName("연동 해제가 시간 초과면 RestClientException을 그대로 던진다")
    void unlinkTimeout() {
        server.expect(requestTo(UNLINK_URL))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header(HttpHeaders.AUTHORIZATION, "KakaoAK admin-key"))
                .andRespond(withException(new SocketTimeoutException("Read timed out")));

        assertThatThrownBy(() -> adapter.unlink(SocialProvider.KAKAO, "1234567890"))
                .isInstanceOf(RestClientException.class);
        server.verify();
    }
}
