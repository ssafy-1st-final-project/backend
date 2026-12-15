package com.travelcanvas.backend.model.service;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Locale;

import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;

import com.travelcanvas.backend.exception.ImageException;
import com.travelcanvas.backend.exception.ImageException.Reason;
import lombok.RequiredArgsConstructor;

@RequiredArgsConstructor
enum ImageFormat {
    PNG("png", "image/png"),
    JPEG("jpg", "image/jpeg"),
    WEBP("webp", "image/webp");

    // 작은 압축 파일도 디코딩하면 큰 픽셀 버퍼를 요구하므로 할당 전에 확인한다.
    private static final long MAX_PIXELS = 32_000_000L;

    final String extension;
    final String contentType;

    static ImageFormat fromExtension(String extension) {
        for (var format : values()) {
            if (format.extension.equals(extension)) {
                return format;
            }
        }
        throw new ImageException(Reason.NOT_FOUND);
    }

    /** 클라이언트 파일명과 Content-Type 대신 실제 바이트로 형식을 판별하고 첫 프레임을 읽는다. */
    static ImageFormat validate(byte[] bytes) {
        try (var input = new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
            var readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) {
                throw new ImageException(Reason.INVALID_FORMAT);
            }
            var reader = readers.next();
            try {
                var format = switch (reader.getFormatName().toLowerCase(Locale.ROOT)) {
                    case "png" -> PNG;
                    case "jpeg" -> JPEG;
                    case "webp" -> WEBP;
                    default -> throw new ImageException(Reason.INVALID_FORMAT);
                };
                reader.setInput(input, true, true);
                int width = reader.getWidth(0);
                int height = reader.getHeight(0);
                if (width <= 0 || height <= 0 || (long) width * height > MAX_PIXELS) {
                    throw new ImageException(Reason.INVALID_DIMENSIONS);
                }
                reader.read(0);
                return format;
            } catch (ImageException ex) {
                throw ex;
            } catch (RuntimeException ex) {
                // 일부 ImageIO 플러그인은 손상된 데이터에서 검사 예외 대신 런타임 예외를 던진다.
                throw new ImageException(Reason.INVALID_FORMAT);
            } finally {
                reader.dispose();
            }
        } catch (IOException ex) {
            throw new ImageException(Reason.INVALID_FORMAT);
        }
    }
}
