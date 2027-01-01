package com.api.localportfogram.Image;

import com.api.localportfogram.auth.utils.FileUtil;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.util.UUID;

@RequiredArgsConstructor
@Service
public class ImageService {
    private final FileUtil fileUtil;

    public String upload(MultipartFile file) {
        String newFileName = UUID.randomUUID() + "_" + file.getOriginalFilename();
        fileUtil.saveFile(file, newFileName);
        return newFileName;
    }
}
