package com.wayfare.common.service;

import com.cloudinary.Cloudinary;
import com.cloudinary.utils.ObjectUtils;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@Service
@Slf4j
public class FileUploadService {

    private final Cloudinary cloudinary;

    @Value("${cloudinary.folder:wayfare/media}")
    private String cloudinaryFolder;

    @Autowired
    public FileUploadService(@Autowired(required = false) Cloudinary cloudinary) {
        this.cloudinary = cloudinary;
        if (this.cloudinary != null) {
            log.info("FileUploadService initialized with 100% Cloudinary Cloud Storage active.");
        } else {
            log.warn("FileUploadService: Cloudinary bean is not active. Media uploads will require Cloudinary configuration.");
        }
    }

    public boolean isCloudinaryActive() {
        return this.cloudinary != null;
    }

    /**
     * Upload raw archive bytes (e.g. .jsonl.gz audit log archive) to Cloudinary Cloud Storage.
     */
    public Map<String, String> uploadRawBytes(byte[] bytes, String fileName, String folder, Map<String, String> contextMeta) {
        if (bytes == null || bytes.length == 0) {
            throw new IllegalArgumentException("Dữ liệu tệp lưu trữ trống");
        }
        if (cloudinary == null) {
            log.error("Cloudinary is not configured. Raw archive upload aborted.");
            throw new IllegalStateException("Hệ thống lưu trữ đám mây Cloudinary chưa sẵn sàng.");
        }
        try {
            String targetFolder = (folder != null && !folder.isBlank()) ? folder : "wayfare/audit-archives";
            StringBuilder contextStr = new StringBuilder();
            if (contextMeta != null && !contextMeta.isEmpty()) {
                for (Map.Entry<String, String> entry : contextMeta.entrySet()) {
                    if (contextStr.length() > 0) contextStr.append("|");
                    String safeVal = entry.getValue() == null ? "" : entry.getValue().replace("|", "_").replace("=", ":");
                    contextStr.append(entry.getKey()).append("=").append(safeVal);
                }
            }
            Map<String, Object> params = new java.util.HashMap<>(ObjectUtils.asMap(
                    "folder", targetFolder,
                    "public_id", fileName,
                    "resource_type", "raw",
                    "overwrite", false
            ));
            if (contextStr.length() > 0) {
                params.put("context", contextStr.toString());
            }
            @SuppressWarnings("rawtypes")
            Map uploadResult = cloudinary.uploader().upload(bytes, params);
            String secureUrl = (String) uploadResult.get("secure_url");
            String publicId = (String) uploadResult.get("public_id");
            if (secureUrl == null || secureUrl.isBlank()) {
                throw new RuntimeException("Cloudinary không trả về secure_url cho tệp lưu trữ");
            }
            log.info("Successfully uploaded raw archive {} ({} bytes) to Cloudinary: {}", fileName, bytes.length, secureUrl);
            return Map.of(
                    "secureUrl", secureUrl,
                    "publicId", publicId != null ? publicId : ""
            );
        } catch (Exception e) {
            log.error("Cloudinary raw upload failed for {}: {}", fileName, e.getMessage(), e);
            throw new RuntimeException("Đẩy tệp lưu trữ lên Cloudinary thất bại: " + e.getMessage(), e);
        }
    }

    /**
     * List raw archive files directly from Cloudinary Admin API (no extra DB table needed).
     */
    @SuppressWarnings("unchecked")
    public List<Map<String, Object>> listRawArchives(String folderPrefix) {
        if (cloudinary == null) {
            return List.of();
        }
        try {
            String prefix = (folderPrefix != null && !folderPrefix.isBlank()) ? folderPrefix : "wayfare/audit-archives/";
            Map<String, Object> params = ObjectUtils.asMap(
                    "type", "upload",
                    "resource_type", "raw",
                    "prefix", prefix,
                    "max_results", 50,
                    "context", true
            );
            @SuppressWarnings("rawtypes")
            Map response = cloudinary.api().resources(params);
            Object rawResources = response.get("resources");
            if (!(rawResources instanceof List<?> resourceList)) {
                return List.of();
            }

            List<Map<String, Object>> archives = new ArrayList<>();
            for (Object item : resourceList) {
                if (!(item instanceof Map<?, ?> resMap)) continue;
                String publicId = resMap.get("public_id") != null ? String.valueOf(resMap.get("public_id")) : "";
                String secureUrl = resMap.get("secure_url") != null ? String.valueOf(resMap.get("secure_url")) : "";
                long bytes = resMap.get("bytes") instanceof Number num ? num.longValue() : 0L;
                String createdAt = resMap.get("created_at") != null ? String.valueOf(resMap.get("created_at")) : "";
                String fileName = publicId.contains("/") ? publicId.substring(publicId.lastIndexOf('/') + 1) : publicId;

                long recordCount = 0L;
                String triggeredBy = "CLOUD";
                Object ctxObj = resMap.get("context");
                if (ctxObj instanceof Map<?, ?> ctxMap) {
                    Object customObj = ctxMap.get("custom");
                    if (customObj instanceof Map<?, ?> customMap) {
                        if (customMap.get("record_count") != null) {
                            try {
                                recordCount = Long.parseLong(String.valueOf(customMap.get("record_count")));
                            } catch (NumberFormatException ignored) {}
                        }
                        if (customMap.get("triggered_by") != null) {
                            triggeredBy = String.valueOf(customMap.get("triggered_by"));
                        }
                    }
                }

                Map<String, Object> row = new java.util.HashMap<>();
                row.put("cloudinaryPublicId", publicId);
                row.put("fileName", fileName);
                row.put("cloudUrl", secureUrl);
                row.put("fileSizeBytes", bytes);
                row.put("archivedAt", createdAt);
                row.put("recordCount", recordCount);
                row.put("triggeredBy", triggeredBy);
                archives.add(row);
            }
            archives.sort((a, b) -> String.valueOf(b.getOrDefault("archivedAt", ""))
                    .compareTo(String.valueOf(a.getOrDefault("archivedAt", ""))));
            return archives;
        } catch (Exception e) {
            log.warn("Could not list raw audit archives from Cloudinary: {}", e.getMessage());
            return List.of();
        }
    }

    public String uploadSingleFile(MultipartFile file) {
        return uploadSingleFile(file, null);
    }

    public String uploadSingleFile(MultipartFile file, HttpServletRequest request) {
        if (file == null || file.isEmpty()) {
            return null;
        }

        String resourceType = validatedResourceType(file);
        if (cloudinary == null) {
            log.error("Cloudinary is not configured. Direct upload rejected to prevent storing files on local disk.");
            throw new IllegalStateException("Hệ thống lưu trữ đám mây Cloudinary chưa sẵn sàng. Vui lòng kiểm tra lại cấu hình Cloudinary trên máy chủ!");
        }

        String originalName = file.getOriginalFilename() != null ? file.getOriginalFilename() : "media";
        try {
            log.info("Uploading {} to Cloudinary Cloud CDN (resource_type: {})...", originalName, resourceType);
            Map<String, Object> params = ObjectUtils.asMap(
                    "folder", cloudinaryFolder,
                    "resource_type", resourceType
            );

            @SuppressWarnings("rawtypes")
            Map uploadResult = cloudinary.uploader().upload(file.getBytes(), params);
            String secureUrl = (String) uploadResult.get("secure_url");
            if (secureUrl != null && !secureUrl.isBlank()) {
                log.info("Successfully uploaded {} to Cloudinary CDN: {}", originalName, secureUrl);
                return secureUrl;
            }
            throw new RuntimeException("Cloudinary không trả về đường dẫn secure_url hợp lệ");
        } catch (Exception e) {
            log.error("Cloudinary upload failed for {}: {}", originalName, e.getMessage(), e);
            throw new RuntimeException("Tải tệp tin lên Cloudinary thất bại: " + e.getMessage());
        }
    }

    private String validatedResourceType(MultipartFile file) {
        String name = file.getOriginalFilename() == null ? "" : file.getOriginalFilename();
        name = name.replace('\\', '/');
        name = name.substring(name.lastIndexOf('/') + 1).toLowerCase(java.util.Locale.ROOT);
        int dot = name.lastIndexOf('.');
        String extension = dot < 0 ? "" : name.substring(dot + 1);
        String mime = file.getContentType() == null ? "" : file.getContentType()
                .split(";", 2)[0].trim().toLowerCase(java.util.Locale.ROOT);
        String allowed = switch (extension) {
            case "jpg", "jpeg" -> "image/jpeg";
            case "png" -> "image/png";
            case "gif" -> "image/gif";
            case "webp" -> "image/webp";
            case "ico" -> "image/x-icon,image/vnd.microsoft.icon";
            case "mp4" -> "video/mp4";
            case "mov" -> "video/quicktime";
            case "webm" -> "video/webm,audio/webm";
            case "avi" -> "video/x-msvideo,video/avi";
            case "mp3" -> "audio/mpeg,audio/mp3";
            case "wav" -> "audio/wav,audio/x-wav,audio/wave";
            case "ogg" -> "audio/ogg";
            case "m4a" -> "audio/mp4,audio/x-m4a";
            case "aac" -> "audio/aac";
            case "pdf" -> "application/pdf";
            case "doc" -> "application/msword";
            case "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
            case "xls" -> "application/vnd.ms-excel";
            case "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
            case "zip" -> "application/zip,application/x-zip-compressed";
            default -> "";
        };
        if (mime.isEmpty() || allowed.isEmpty() || !List.of(allowed.split(",")).contains(mime)) {
            throw new IllegalArgumentException("Loại tệp hoặc MIME không được hỗ trợ. SVG và tệp thực thi không được phép.");
        }
        if (mime.startsWith("video/") || mime.startsWith("audio/")) return "video";
        if (mime.startsWith("image/") && !"ico".equals(extension)) return "image";
        return "raw";
    }

    public List<String> uploadMultipleFiles(MultipartFile[] files) {
        return uploadMultipleFiles(files, null);
    }

    public List<String> uploadMultipleFiles(MultipartFile[] files, HttpServletRequest request) {
        List<String> fileUrls = new ArrayList<>();
        if (files == null || files.length == 0) {
            return fileUrls;
        }

        for (MultipartFile file : files) {
            if (file != null && !file.isEmpty()) validatedResourceType(file);
        }
        for (MultipartFile file : files) {
            if (file == null || file.isEmpty()) continue;
            String url = uploadSingleFile(file, request);
            if (url != null) {
                fileUrls.add(url);
            }
        }

        return fileUrls;
    }
}
