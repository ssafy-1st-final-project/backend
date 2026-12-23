package com.travelcanvas.backend.model.service.benchmark;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** writer.lock의 앞 두 바이트는 모델별로, 나머지는 실행 ID별로 잠근다. 단독 작업은 파일 전체를 잠근다. */
final class BenchmarkLease implements AutoCloseable {
    private static final Map<Path, Writer> WRITERS = new HashMap<>();
    private final Writer writer;
    private final FileLock first;
    private final FileLock second;
    private boolean closed;

    private BenchmarkLease(Writer writer, FileLock first, FileLock second) {
        this.writer = writer;
        this.first = first;
        this.second = second;
    }

    static BenchmarkLease exclusive(Path path) throws IOException {
        return acquire(path, 0, Long.MAX_VALUE, null);
    }

    static BenchmarkLease gms(Path path, UUID id, String model) throws IOException {
        int slot = switch (model) {
            case "gpt-6-luna" -> 0;
            case "gpt-6.1-sol" -> 1;
            default -> throw new IllegalArgumentException("지원하지 않는 GMS 평가 모델입니다.");
        };
        return acquire(path, slot, 1, id);
    }

    static BenchmarkLease recovery(Path path, UUID id) throws IOException {
        return acquire(path, position(id), 1, null);
    }

    // 같은 ID로 모델만 바꾼 동시 접수도 첫 체크포인트 저장 전부터 막는다. 충돌 시에는 접수를 거절한다.
    private static long position(UUID id) {
        return 2L + Integer.toUnsignedLong(id.hashCode());
    }

    private static synchronized BenchmarkLease acquire(Path path, long start, long size, UUID id) throws IOException {
        var writer = WRITERS.get(path);
        if (writer == null) {
            writer = new Writer(path);
            WRITERS.put(path, writer);
        }
        FileLock first = null;
        boolean acquired = false;
        try {
            first = writer.channel.tryLock(start, size, false);
            if (first == null) {
                return null;
            }
            var second = id == null ? null : writer.channel.tryLock(position(id), 1, false);
            if (id != null && second == null) {
                return null;
            }
            writer.users++;
            acquired = true;
            return new BenchmarkLease(writer, first, second);
        } catch (OverlappingFileLockException busy) {
            return null;
        } finally {
            if (!acquired) {
                try {
                    if (first != null) {
                        first.release();
                    }
                } finally {
                    writer.closeIfIdle();
                }
            }
        }
    }

    @Override
    public void close() throws IOException {
        synchronized (BenchmarkLease.class) {
            if (closed) {
                return;
            }
            closed = true;
            try (first; second) {
                writer.users--;
            } finally {
                writer.closeIfIdle();
            }
        }
    }

    // 일부 OS는 같은 파일의 다른 채널을 닫아도 프로세스의 잠금을 풀므로 마지막 실행까지 한 채널을 쓴다.
    private static final class Writer {
        final Path path;
        final FileChannel channel;
        int users;

        Writer(Path path) throws IOException {
            this.path = path;
            channel = FileChannel.open(path, StandardOpenOption.CREATE, StandardOpenOption.WRITE);
        }

        void closeIfIdle() throws IOException {
            if (users == 0) {
                WRITERS.remove(path);
                channel.close();
            }
        }
    }
}
