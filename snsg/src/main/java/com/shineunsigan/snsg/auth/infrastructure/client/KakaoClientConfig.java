package com.shineunsigan.snsg.auth.infrastructure.client;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

/**
 * 카카오 호출용 RestClient. 시간 초과를 여기서 건다.
 * adapter가 builder에 request factory를 직접 걸면 테스트의 MockRestServiceServer가 묶은 목을 덮으므로,
 * 완성된 RestClient를 주입한다.
 */
@Configuration
public class KakaoClientConfig {

    @Bean
    public RestClient kakaoRestClient(RestClient.Builder restClientBuilder, OAuthProperties oAuthProperties) {
        OAuthProperties.Kakao kakao = oAuthProperties.kakao();
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(kakao.connectTimeout());
        requestFactory.setReadTimeout(kakao.readTimeout());
        return restClientBuilder.requestFactory(requestFactory).build();
    }
}
