package com.travelcanvas.backend.model.service;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;

import javax.imageio.ImageIO;

import com.travelcanvas.backend.exception.ImageException;
import com.travelcanvas.backend.exception.ImageException.Reason;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockMultipartFile;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ImageServiceTest {
    @TempDir Path directory;

    @Test
    void storageFailureDoesNotOverwriteAnExistingFileOrExposeItsPath() throws Exception {
        Path blocked = Files.writeString(directory.resolve("blocked"), "existing");
        var images = new ImageService((board, user) -> true, blocked);
        var upload = new MockMultipartFile("file", png());

        assertThatThrownBy(() -> images.upload(1, 2, upload))
                .isInstanceOf(ImageException.class)
                .hasCauseInstanceOf(IOException.class)
                .hasMessageNotContaining(blocked.toString())
                .extracting("reason").isEqualTo(Reason.STORAGE);
        assertThat(Files.readString(blocked)).isEqualTo("existing");
    }

    @Test
    void checksPixelCountBeforeDecoding() throws Exception {
        byte[] bytes = png();
        ByteBuffer.wrap(bytes).putInt(16, 10_000).putInt(20, 10_000);
        assertThatThrownBy(() -> ImageFormat.validate(bytes))
                .isInstanceOf(ImageException.class).extracting("reason").isEqualTo(Reason.INVALID_DIMENSIONS);
    }

    @Test
    void rejectsPathsAndOutOfRangeBoardIds() {
        var images = new ImageService((board, user) -> true, directory);
        String suffix = "-6fd98160-009d-420a-b9f9-57f02c83ecc2.png";
        for (String prefix : new String[] {"../1", "..\\1", "C:/1", "9999999999999999999"}) {
            assertThatThrownBy(() -> images.load(prefix + suffix, 1))
                    .isInstanceOf(ImageException.class).extracting("reason").isEqualTo(Reason.NOT_FOUND);
        }
    }

    private byte[] png() throws Exception {
        var output = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(1, 1, BufferedImage.TYPE_INT_RGB), "png", output);
        return output.toByteArray();
    }
}
