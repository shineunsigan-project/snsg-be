package com.shineunsigan.snsg.auth.infrastructure.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.SocketTimeoutException;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

import com.sun.net.httpserver.HttpServer;

/**
 * 카카오 RestClient에 응답 시간 초과가 실제로 걸리는지 본다.
 * 시간 초과 동작이 아니라 config 빈이 시간 초과를 배선했는지가 대상이라, 루프백의 실제 HTTP 서버를 늦게 응답시킨다.
 */
class KakaoClientConfigTest {

    private static final Duration READ_TIMEOUT = Duration.ofMillis(300);
    private static final long SERVER_DELAY_SECONDS = 5;

    private final CountDownLatch release = new CountDownLatch(1);
    private ExecutorService executor;
    private HttpServer server;

    @BeforeEach
    void startServer() throws IOException {
        executor = Executors.newSingleThreadExecutor();
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.setExecutor(executor);
        server.createContext("/", exchange -> {
            try {
                release.await(SERVER_DELAY_SECONDS, TimeUnit.SECONDS);
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
            }
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void stopServer() {
        release.countDown();
        server.stop(0);
        executor.shutdownNow();
    }

    @Test
    @DisplayName("연결은 받고 응답이 늦으면 응답 시간 초과로 끊는다")
    void readTimeout() {
        RestClient restClient = new KakaoClientConfig().kakaoRestClient(RestClient.builder(), new OAuthProperties(
                new OAuthProperties.Kakao("client-id", "client-secret", "http://localhost:8080/callback", "admin-key",
                        Duration.ofSeconds(2), READ_TIMEOUT),
                null));
        String url = "http://127.0.0.1:" + server.getAddress().getPort() + "/oauth/token";
        ThrowingCallable call = () -> restClient.get().uri(url).retrieve().toBodilessEntity();

        long startedAt = System.nanoTime();
        assertThatThrownBy(call)
                .isInstanceOf(ResourceAccessException.class)
                .satisfies(exception -> assertThat(hasTimeoutCause(exception)).isTrue());
        Duration elapsed = Duration.ofNanos(System.nanoTime() - startedAt);

        assertThat(elapsed).isLessThan(Duration.ofSeconds(2));
    }

    private static boolean hasTimeoutCause(Throwable exception) {
        for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
            if (cause instanceof SocketTimeoutException || cause instanceof HttpTimeoutException) {
                return true;
            }
        }
        return false;
    }
}
