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
        if (args.containsOption("methods")) {
            throw new IllegalArgumentException("평가할 조건 해석 버전과 반복 횟수를 지정하세요.");
        }
        var catalog = service.catalog();
        var repeats = Integer.parseInt(required(args, "repeats"));
        var ids = Arrays.asList(required(args, "scenarios").split(",", -1));
        var mode = required(args, "mode");
        var model = args.containsOption("model") ? required(args, "model") : null;
        var price = BenchmarkService.quote(catalog, mode, ids, repeats, model);
        var selected = "LIVE".equals(mode) ? (model == null ? catalog.model() : model) : mode;
        log.info("DEV {} {} {} {} 예상 {} {} 잔여 {}", id, mode, catalog.provider(), selected, price,
                catalog.unit(), catalog.remaining());
        if ("quote".equals(action)) {
            log.info("{} versions={} production={} candidate={}", catalog.promptName(), catalog.promptVersions(),
                    catalog.productionVersion(), catalog.candidateVersion());
            return;
        }
        if (!"run".equals(action)) {
            throw new IllegalArgumentException("benchmark=quote, run, resend 중 하나를 지정하세요.");
        }
        UUID source = "REPLAY".equals(mode) ? UUID.fromString(required(args, "replay-of")) : null;
        var request = Request.builder().requestId(id).repeats(repeats)
                .promptVersion("LIVE".equals(mode) ? Integer.valueOf(required(args, "prompt-version")) : null)
                .scenarioIds(ids).mode(mode).model(model)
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
        log.info("DEV {} {} 사유 {} 장부 {} {} 프롬프트 {} 버전 {} 출처 {} 해시 {}",
                result.runId(), result.status(), result.reason(), result.cost(), result.unit(),
                result.promptName(), result.promptVersion(), result.promptSource(), result.promptHash());
    }
}
