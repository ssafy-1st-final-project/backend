package com.travelcanvas.backend.model.service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.UUID;
import java.util.regex.Pattern;

import com.travelcanvas.backend.exception.ImageException;
import com.travelcanvas.backend.exception.ImageException.Reason;
import com.travelcanvas.backend.model.dao.BoardMemberMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.multipart.MultipartFile;

@Slf4j
@Service
public class ImageService {

    private static final int MAX_BYTES = 5 * 1024 * 1024;
    private static final Pattern IMAGE_ID = Pattern.compile(
            "([1-9][0-9]{0,18})-[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\\.(png|jpg|webp)");

    private final BoardMemberMapper members;
    private final Path directory;

    ImageService(BoardMemberMapper members, @Value("${travel-canvas.images.directory}") Path directory) {
        this.members = members;
        this.directory = directory.toAbsolutePath().normalize();
    }

    /** 보드 접근을 먼저 확인하고, 카드가 저장되기 전에도 조회할 수 있는 상대 파일명을 발급한다. */
    public String upload(long boardId, long userId, MultipartFile file) {
        requireMember(boardId, userId);
        if (file == null || file.isEmpty()) {
            throw new ImageException(Reason.EMPTY);
        }
        if (file.getSize() > MAX_BYTES) {
            throw new ImageException(Reason.TOO_LARGE);
        }
        try {
            return store(boardId, file.getBytes());
        } catch (IOException ex) {
            throw new ImageException(Reason.STORAGE, ex);
        }
    }

    /** 보드 생성 트랜잭션 안에서 내장 사진을 업로드와 같은 방식으로 저장한다. */
    String importPhoto(long boardId, long userId, ClassPathResource photo) {
        requireMember(boardId, userId);
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            throw new IllegalStateException("사진을 가져오려면 보드 생성 트랜잭션이 필요합니다.");
        }
        try {
            String imageId = store(boardId, photo.getContentAsByteArray());
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCompletion(int status) {
                    // DB 롤백은 파일을 지우지 않으므로 이번 생성에서 쓴 파일만 회수한다.
                    if (status == STATUS_ROLLED_BACK) {
                        try {
                            Files.deleteIfExists(directory.resolve(imageId));
                        } catch (IOException failure) {
                            log.warn("시연 보드 롤백 후 이미지 정리에 실패했습니다.");
                        }
                    }
                }
            });
            return imageId;
        } catch (IOException ex) {
            throw new ImageException(Reason.STORAGE, ex);
        }
    }

    private String store(long boardId, byte[] bytes) throws IOException {
        if (bytes.length > MAX_BYTES) {
            throw new ImageException(Reason.TOO_LARGE);
        }
        var format = ImageFormat.validate(bytes);
        String imageId = boardId + "-" + UUID.randomUUID() + "." + format.extension;
        Files.createDirectories(directory);
        var temporary = Files.createTempFile(directory, "upload-", ".tmp");
        try {
            Files.write(temporary, bytes);
            Files.move(temporary, directory.resolve(imageId));
        } finally {
            Files.deleteIfExists(temporary);
        }
        return imageId;
    }

    /** 보드 번호를 포함한 ID 전체가 파일명이다. 다른 보드 번호로 바꿔도 원래 파일에 접근할 수 없다. */
    public StoredImage load(String imageId, long userId) {
        var match = IMAGE_ID.matcher(imageId);
        if (!match.matches()) {
            throw new ImageException(Reason.NOT_FOUND);
        }
        try {
            var format = ImageFormat.fromExtension(match.group(2));
            requireMember(Long.parseLong(match.group(1)), userId);
            Path path = directory.resolve(imageId);
            if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
                throw new ImageException(Reason.NOT_FOUND);
            }
            return new StoredImage(format.contentType, Files.readAllBytes(path));
        } catch (NumberFormatException ex) {
            throw new ImageException(Reason.NOT_FOUND);
        } catch (IOException ex) {
            throw new ImageException(Reason.STORAGE, ex);
        }
    }

    /** 카드에 연결하기 전에 이미지가 해당 보드에 속하고 파일이 있는지 확인한다. */
    public boolean existsInBoard(long boardId, String imageId) {
        var match = IMAGE_ID.matcher(imageId);
        return match.matches() && match.group(1).equals(Long.toString(boardId))
                && Files.isRegularFile(directory.resolve(imageId), LinkOption.NOFOLLOW_LINKS);
    }

    private void requireMember(long boardId, long userId) {
        Boolean member = members.isMember(boardId, userId);
        if (member == null) {
            throw new ImageException(Reason.BOARD_NOT_FOUND);
        }
        if (!member) {
            throw new ImageException(Reason.FORBIDDEN);
        }
    }

    public record StoredImage(String contentType, byte[] bytes) {
    }
}
