package com.api.localportfogram.auth.utils;

import com.api.localportfogram.Image.entity.ImageEntity;
import com.api.localportfogram.exception.dto.BadRequestException;
import com.api.localportfogram.exception.dto.ExceptionEnum;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

/**
 * /tmp는 Pod별 임시 저장소다. 여러 레플리카에서 파일을 공유하거나 보존하려면
 * S3 같은 객체 스토리지로 전환해야 한다.
 */
@Component
public class FileUtil {
    private final Path baseDir;

    public FileUtil(@Value("${app.upload-dir:/tmp/uploads}") String uploadDir) {
        this.baseDir = Path.of(uploadDir).toAbsolutePath().normalize();
    }

    public byte[] getFile(ImageEntity imageEntity) {
        Path target = resolveFile(imageEntity.getFileName());
        try (var input = Files.newInputStream(target, LinkOption.NOFOLLOW_LINKS)) {
            return input.readAllBytes();
        } catch (IOException e) {
            throw new BadRequestException(ExceptionEnum.RESPONSE_INTERNAL_SEVER_ERROR, "파일을 읽을 수 없습니다.");
        }
    }

    public File saveFile(MultipartFile multipartFile, String fileName) {
        Path target = resolveFile(fileName);
        try {
            Files.createDirectories(baseDir);
            try (var input = multipartFile.getInputStream();
                 var output = Files.newOutputStream(target, StandardOpenOption.CREATE,
                         StandardOpenOption.TRUNCATE_EXISTING, LinkOption.NOFOLLOW_LINKS)) {
                input.transferTo(output);
            }
            return target.toFile();
        } catch (IOException e) {
            throw new BadRequestException(ExceptionEnum.RESPONSE_INTERNAL_SEVER_ERROR, "파일을 저장할 수 없습니다.");
        }
    }

    private Path resolveFile(String fileName) {
        // 업로드 이름은 단일 파일명만 허용한다. 하위 디렉터리의 심볼릭 링크도 통과할 수 없다.
        if (fileName == null || fileName.isBlank() || fileName.contains("/") || fileName.contains("\\")
                || fileName.indexOf('\0') >= 0 || Files.isSymbolicLink(baseDir)) {
            throw new BadRequestException(ExceptionEnum.REQUEST_PARAMETER_INVALID);
        }
        Path target = baseDir.resolve(fileName).normalize();
        if (!target.startsWith(baseDir) || target.equals(baseDir) || Files.isSymbolicLink(target)) {
            throw new BadRequestException(ExceptionEnum.REQUEST_PARAMETER_INVALID);
        }
        return target;
    }
}
