package com.travelcanvas.backend.config;

import java.util.Arrays;
import java.util.UUID;

import com.travelcanvas.backend.model.dto.benchmark.Benchmark.Request;
import com.travelcanvas.backend.model.dto.benchmark.Benchmark.Run;
import com.travelcanvas.backend.model.service.benchmark.BenchmarkService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnNotWebApplication;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@ConditionalOnNotWebApplication
@RequiredArgsConstructor
class BenchmarkCommand implements ApplicationRunner {
    private final BenchmarkService service;

    /** 서버 환경 설정만으로 실행되지 않는다. 실행 명령은 CLI 인자로만 받는다. */
    @Override
    public void run(ApplicationArguments args) throws Exception {
        if (!args.containsOption("benchmark")) {
            return;
        }
        String action = required(args, "benchmark");
        var id = UUID.fromString(required(args, "run-id"));
        if ("resend".equals(action)) {
            report(service.resend(id));
            return;
        }
        var catalog = service.catalog();
        var methods = Arrays.asList(required(args, "methods").split(",", -1));
        var ids = Arrays.asList(required(args, "scenarios").split(",", -1));
        var mode = required(args, "mode");
        var price = BenchmarkService.quote(catalog, mode, ids, methods);
        log.info("DEV {} {} {} 예상 {} {} 잔여 {}", id, mode, catalog.provider(), price,
                catalog.unit(), catalog.remaining());
        if ("quote".equals(action)) {
            return;
        }
        if (!"run".equals(action)) {
            throw new IllegalArgumentException("benchmark=quote, run, resend 중 하나를 지정하세요.");
        }
        UUID source = "REPLAY".equals(mode) ? UUID.fromString(required(args, "replay-of")) : null;
        var request = Request.builder().requestId(id).methods(methods).scenarioIds(ids).mode(mode)
                .estimatedCost(price).provider(required(args, "provider")).build();
        report(service.start(request, source, false));
    }

    private String required(ApplicationArguments args, String name) {
        var values = args.getOptionValues(name);
        if (values == null || values.size() != 1) {
            throw new IllegalArgumentException("필수 실행 인자: " + name);
        }
        return values.getFirst();
    }

    private void report(Run result) {
        log.info("DEV {} {} 사유 {} 장부 {} {}", result.runId(), result.status(),
                result.reason(), result.cost(), result.unit());
    }
}
