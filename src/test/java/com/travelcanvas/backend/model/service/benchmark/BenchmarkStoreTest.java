package com.travelcanvas.backend.model.service.benchmark;

import java.io.IOException;
import java.nio.file.AccessDeniedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class BenchmarkStoreTest {
    @Test
    void retriesOnlyTheAtomicMoveOfTheSameCompletedFile(@TempDir Path dir) throws IOException {
        var result = Files.writeString(dir.resolve("result.csv"), "running");
        var pending = Files.writeString(dir.resolve("writing.tmp"), "completed");
        var attempts = new AtomicInteger();
        BenchmarkStore.replaceFile(() -> {
            assertThat(Files.readString(result)).isEqualTo("running");
            if (attempts.incrementAndGet() == 1) {
                throw new AccessDeniedException(result.toString());
            }
            Files.move(pending, result, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        });
        assertThat(attempts.get()).isGreaterThanOrEqualTo(2);
        assertThat(Files.readString(result)).isEqualTo("completed");
        assertThat(pending).doesNotExist();
    }

    @Test
    void reportsPersistentLocksAndDoesNotRetryOtherErrors() {
        var attempts = new AtomicInteger();
        assertThatThrownBy(() -> BenchmarkStore.replaceFile(() -> {
            attempts.incrementAndGet();
            throw new AccessDeniedException("result.csv");
        })).isInstanceOf(AccessDeniedException.class);
        assertThat(attempts).hasValue(6);

        attempts.set(0);
        assertThatThrownBy(() -> BenchmarkStore.replaceFile(() -> {
            attempts.incrementAndGet();
            throw new IOException("disk full");
        })).hasMessage("disk full");
        assertThat(attempts).hasValue(1);
    }
}
