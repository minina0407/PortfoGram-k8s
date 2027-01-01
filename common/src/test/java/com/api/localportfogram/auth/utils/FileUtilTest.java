package com.api.localportfogram.auth.utils;

import com.api.localportfogram.Image.entity.ImageEntity;
import com.api.localportfogram.exception.dto.BadRequestException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockMultipartFile;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FileUtilTest {
    @TempDir
    Path tempDir;

    private final MockMultipartFile file = new MockMultipartFile("file", new byte[]{1, 2, 3});

    @Test
    void createsUploadDirectoryAndReadsStoredBytes() throws IOException {
        Path uploads = tempDir.resolve("uploads");
        FileUtil files = new FileUtil(uploads.toString());

        assertThat(files.saveFile(file, "photo.jpg").toPath()).isEqualTo(uploads.resolve("photo.jpg"));
        assertThat(files.getFile(image("photo.jpg"))).isEqualTo(file.getBytes());
    }

    @ParameterizedTest
    @ValueSource(strings = {"../etc/passwd", "..\\outside", "/etc/passwd", "dir/../photo", "..", ".", ""})
    void rejectsInvalidNamesOnReadAndWrite(String name) {
        assertRejected(new FileUtil(tempDir.toString()), name);
    }

    @Test
    void doesNotFollowSymlinks() throws IOException {
        Path outside = Files.writeString(tempDir.resolve("outside"), "unchanged");
        Path uploads = Files.createDirectory(tempDir.resolve("uploads"));
        Files.createSymbolicLink(uploads.resolve("photo"), outside);
        assertRejected(new FileUtil(uploads.toString()), "photo");
        assertThat(Files.readString(outside)).isEqualTo("unchanged");
    }

    @Test
    void rejectsSymlinkInPlaceOfUploadDirectory() throws IOException {
        Path outside = Files.createDirectory(tempDir.resolve("outside"));
        Path link = Files.createSymbolicLink(tempDir.resolve("uploads"), outside);
        assertRejected(new FileUtil(link.toString()), "photo");
        assertThat(outside.resolve("photo")).doesNotExist();
    }

    private void assertRejected(FileUtil files, String name) {
        assertThatThrownBy(() -> files.saveFile(file, name)).isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> files.getFile(image(name))).isInstanceOf(BadRequestException.class);
    }

    private ImageEntity image(String name) {
        return ImageEntity.builder().fileName(name).build();
    }
}
