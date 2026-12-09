package com.wayfare.common.service;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import static org.junit.jupiter.api.Assertions.*;

class FileUploadValidationTest {
    private final FileUploadService service = new FileUploadService(null);

    @Test void executableIsRejectedBeforeCloudUpload() {
        var file = new MockMultipartFile("file", "payload.exe", "application/octet-stream", new byte[]{1});
        assertThrows(IllegalArgumentException.class, () -> service.uploadSingleFile(file));
    }

    @Test void mismatchedMimeIsRejectedBeforeCloudUpload() {
        var file = new MockMultipartFile("file", "photo.jpg", "text/html", new byte[]{1});
        assertThrows(IllegalArgumentException.class, () -> service.uploadSingleFile(file));
    }

    @Test void svgIsRejectedBeforeCloudUpload() {
        var file = new MockMultipartFile("file", "logo.svg", "image/svg+xml", new byte[]{1});
        assertThrows(IllegalArgumentException.class, () -> service.uploadSingleFile(file));
    }

    @Test void validAttachmentsStillRequireConfiguredStorage() {
        String[][] types = {
                {"document.pdf", "application/pdf"}, {"archive.zip", "application/zip"},
                {"sound.mp3", "audio/mpeg"}, {"clip.mp4", "video/mp4"},
                {"document.docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document"},
                {"logo.ico", "image/x-icon"}, {"PHOTO.PNG", "image/png; charset=binary"}
        };
        for (String[] type : types) {
            var file = new MockMultipartFile("file", type[0], type[1], new byte[]{1});
            assertThrows(IllegalStateException.class, () -> service.uploadSingleFile(file), type[0]);
        }
    }

    @Test void validPngStillRequiresConfiguredStorage() {
        var file = new MockMultipartFile("file", "photo.png", "image/png", new byte[]{1});
        assertThrows(IllegalStateException.class, () -> service.uploadSingleFile(file));
    }
}
