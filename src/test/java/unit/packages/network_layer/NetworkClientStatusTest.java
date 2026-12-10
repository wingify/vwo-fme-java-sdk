/**
 * Copyright 2024-2026 Wingify Software Pvt. Ltd.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *    http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package unit.packages.network_layer;

import com.sun.net.httpserver.HttpServer;
import com.wingify.constants.Constants;
import com.wingify.models.user.RetryConfig;
import com.wingify.packages.network_layer.client.NetworkClient;
import com.wingify.packages.network_layer.models.RequestModel;
import com.wingify.packages.network_layer.models.ResponseModel;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Unit tests for NetworkClient success and 400 handling.
 */
public class NetworkClientStatusTest {

    private HttpServer server;
    private int port;
    private final AtomicInteger requestCount = new AtomicInteger();

    /**
     * Starts a local HTTP server on a random port with two endpoints:
     * /created returns 201 with a JSON body, and /bad returns 400.
     *
     * @throws IOException If the server cannot be started.
     */
    @BeforeEach
    public void startServer() throws IOException {
        // Bind to any free local port
        requestCount.set(0);
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        port = server.getAddress().getPort();

        // /created: a 2xx that is not 200, to prove all 2xx count as success
        server.createContext("/created", exchange -> {
            requestCount.incrementAndGet();
            byte[] body = "{\"ok\":true}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(201, body.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(body);
            }
        });

        // /bad: a 400 with a body, which the client must drain and not retry
        server.createContext("/bad", exchange -> {
            requestCount.incrementAndGet();
            byte[] body = "bad request".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(400, body.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(body);
            }
        });
        server.start();
    }

    /**
     * Stops the local HTTP server after each test.
     */
    @AfterEach
    public void stopServer() {
        if (server != null) {
            server.stop(0);
        }
    }

    /**
     * Checks that a POST returning 201 is treated as success and its body is read.
     */
    @Test
    @DisplayName("POST treats any 2xx status as success")
    public void postTreats2xxAsSuccess() {
        NetworkClient client = new NetworkClient();
        RequestModel request = request("/created", "POST");
        request.setRetryConfig(new RetryConfig(false, 1, 1, 2));

        ResponseModel response = client.POST(request);

        // Body is read, no error, and only one request was made
        assertEquals(201, response.getStatusCode());
        assertEquals("{\"ok\":true}", response.getData());
        assertNull(response.getError());
        assertEquals(1, requestCount.get());
    }

    /**
     * Checks that a GET returning 201 is treated as success and its body is read.
     */
    @Test
    @DisplayName("GET treats any 2xx status as success")
    public void getTreats2xxAsSuccess() {
        NetworkClient client = new NetworkClient();
        RequestModel request = request("/created", "GET");
        request.setRetryConfig(new RetryConfig(false, 1, 1, 2));

        ResponseModel response = client.GET(request);

        assertEquals(201, response.getStatusCode());
        assertTrue(response.getData().contains("ok"));
        assertEquals(1, requestCount.get());
    }

    /**
     * Checks that a 400 is returned as an error straight away, even with retries enabled.
     */
    @Test
    @DisplayName("POST 400 is not retried")
    public void post400IsNotRetried() {
        // Retries are on, so a second request here would mean 400 was retried
        NetworkClient client = new NetworkClient();
        RequestModel request = request("/bad", "POST");
        request.setRetryConfig(new RetryConfig(true, 3, 1, 2));

        ResponseModel response = client.POST(request);

        assertEquals(Constants.HTTP_BAD_REQUEST, response.getStatusCode());
        assertNotNull(response.getError());
        assertEquals(1, requestCount.get());
    }

    /**
     * Builds a request to the local test server.
     *
     * @param path   The endpoint path, e.g. "/created".
     * @param method "GET" or "POST". POST requests get a small JSON body.
     * @return The request model pointing at the local server.
     */
    private RequestModel request(String path, String method) {
        // Only POST needs a body
        Map<String, Object> body = null;
        if ("POST".equals(method)) {
            body = new HashMap<>();
            body.put("hello", "world");
        }
        return new RequestModel("127.0.0.1", method, path, new HashMap<String, String>(), body, new HashMap<String, String>(), "http", port);
    }
}
