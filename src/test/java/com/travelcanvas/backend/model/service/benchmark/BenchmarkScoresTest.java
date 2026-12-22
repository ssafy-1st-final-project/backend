package com.travelcanvas.backend.model.service.benchmark;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.langfuse.client.LangfuseClient;
import com.sun.net.httpserver.HttpServer;
import com.travelcanvas.backend.model.dto.benchmark.Benchmark.Item;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

class BenchmarkScoresTest {
    @Test
    void retriesOnlyWithTheSameScoreIdentifier() throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var ids = new ArrayList<String>();
        server.createContext("/api/public/scores", exchange -> {
            try (exchange) {
                var body = JsonMapper.builder().build().readTree(exchange.getRequestBody().readAllBytes());
                ids.add(body.get("id").asString());
                var data = "{\"id\":\"demo\"}".getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(ids.size() == 1 ? 503 : 200, data.length);
                exchange.getResponseBody().write(data);
            }
        });
        server.start();
        try {
            var url = "http://127.0.0.1:" + server.getAddress().getPort();
            var client = LangfuseClient.builder().url(url).credentials("demo", "demo").maxRetries(0).build();
            var scores = new BenchmarkScores(client, url);
            var run = UUID.randomUUID();
            var row = Item.builder().traceId("a".repeat(32)).method("A2").scenarioId("dev01").repeat(1)
                    .metrics(Map.of("feasible", 1.0)).scores(Set.of("feasible")).build();
            assertThat(scores.publish(run, row)).isEqualTo("FAILED");
            assertThat(scores.publish(run, row)).isEqualTo("SENT");
            assertThat(ids).hasSize(2).containsOnly(ids.getFirst());
        } finally {
            server.stop(0);
        }
    }
}
