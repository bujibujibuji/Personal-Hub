package com.backend;

import jakarta.annotation.PostConstruct;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.core.io.UrlResource;
import org.springframework.core.io.support.ResourceRegion;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

/**
 * 日常（朋友圈）短视频与“实况”小视频的上传、播放。
 * 与图片同理：App 端原生视频组件不带会话 Cookie，GET 依赖随机 UUID 文件名保证不可枚举，
 * 上传仍然需要登录。GET 支持 Range 请求，让 <video> 可以边下边播、拖动进度条。
 */
@RestController
@RequestMapping("/api/moments/media")
public class MomentMediaController {
    private static final long MAX_MEDIA_SIZE = 50L * 1024 * 1024;
    private static final Map<String, String> EXTENSIONS = Map.of(
            "video/mp4", "mp4",
            "video/quicktime", "mov",
            "video/x-m4v", "m4v",
            "video/webm", "webm"
    );

    private final Path mediaDirectory;

    public MomentMediaController(@Value("${personal-hub.media-dir}") String mediaDirectory) {
        this.mediaDirectory = Path.of(mediaDirectory).toAbsolutePath().normalize();
    }

    @PostConstruct
    void createMediaDirectory() throws IOException {
        Files.createDirectories(mediaDirectory);
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public MediaUploadResponse upload(@RequestParam("file") MultipartFile file) {
        if (file.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请选择视频");
        }
        if (file.getSize() > MAX_MEDIA_SIZE) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "视频不能超过 50MB");
        }

        String contentType = Optional.ofNullable(file.getContentType()).orElse("").toLowerCase(Locale.ROOT);
        String extension = EXTENSIONS.get(contentType);
        if (extension == null || !hasVideoSignature(file)) {
            throw new ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "仅支持 MP4、MOV、M4V 和 WebM 视频");
        }

        String storedName = UUID.randomUUID() + "." + extension;
        Path destination = mediaDirectory.resolve(storedName).normalize();
        if (!destination.startsWith(mediaDirectory)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "视频路径无效");
        }

        try (InputStream input = file.getInputStream()) {
            Files.copy(input, destination, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException exception) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "视频保存失败", exception);
        }

        String originalName = Optional.ofNullable(file.getOriginalFilename())
                .filter(name -> !name.isBlank()).orElse("视频");
        return new MediaUploadResponse("/api/moments/media/" + storedName, originalName, file.getSize());
    }

    @GetMapping("/{filename:.+}")
    public ResponseEntity<?> get(@PathVariable String filename,
            @RequestHeader(value = HttpHeaders.RANGE, required = false) String range) {
        if (!filename.matches("[0-9a-fA-F-]+\\.(mp4|mov|m4v|webm)")) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        Path mediaPath = mediaDirectory.resolve(filename).normalize();
        if (!mediaPath.startsWith(mediaDirectory) || !Files.isRegularFile(mediaPath)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }

        long size;
        Resource resource;
        try {
            size = Files.size(mediaPath);
            resource = new UrlResource(mediaPath.toUri());
        } catch (IOException exception) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "视频读取失败", exception);
        }

        MediaType mediaType = mediaTypeFor(filename);
        long[] segment = range == null || range.isBlank() ? null : parseRange(range, size);
        if (segment == null) {
            return ResponseEntity.ok()
                    .contentType(mediaType)
                    .cacheControl(CacheControl.maxAge(Duration.ofDays(365)).cachePublic())
                    .header(HttpHeaders.ACCEPT_RANGES, "bytes")
                    .contentLength(size)
                    .body(resource);
        }

        long start = segment[0];
        long end = segment[1];
        ResourceRegion region = new ResourceRegion(resource, start, end - start + 1);
        return ResponseEntity.status(HttpStatus.PARTIAL_CONTENT)
                .contentType(mediaType)
                .cacheControl(CacheControl.maxAge(Duration.ofDays(365)).cachePublic())
                .header(HttpHeaders.ACCEPT_RANGES, "bytes")
                .header(HttpHeaders.CONTENT_RANGE, "bytes " + start + "-" + end + "/" + size)
                .contentLength(end - start + 1)
                .body(region);
    }

    /** 解析单段 Range（bytes=a-b / a- / -n）；格式非法时返回 null 走整文件响应，越界抛 416。 */
    private long[] parseRange(String range, long size) {
        if (!range.startsWith("bytes=")) return null;
        String spec = range.substring("bytes=".length()).trim();
        int comma = spec.indexOf(',');
        if (comma >= 0) spec = spec.substring(0, comma).trim();
        int dash = spec.indexOf('-');
        if (dash < 0) return null;
        String startText = spec.substring(0, dash).trim();
        String endText = spec.substring(dash + 1).trim();
        try {
            if (startText.isEmpty()) {
                long suffix = Long.parseLong(endText);
                if (suffix <= 0) return null;
                return new long[]{Math.max(0, size - suffix), size - 1};
            }
            long start = Long.parseLong(startText);
            if (start >= size) {
                throw new ResponseStatusException(HttpStatus.REQUESTED_RANGE_NOT_SATISFIABLE, "请求范围超出视频大小");
            }
            long end = endText.isEmpty() ? size - 1 : Math.min(Long.parseLong(endText), size - 1);
            if (end < start) return null;
            return new long[]{start, end};
        } catch (NumberFormatException exception) {
            return null;
        }
    }

    /** MP4/MOV/M4V 第 4-7 字节是 "ftyp"；WebM 是 EBML 魔数 1A 45 DF A3。 */
    private boolean hasVideoSignature(MultipartFile file) {
        try (InputStream input = file.getInputStream()) {
            byte[] header = input.readNBytes(12);
            return hasAscii(header, 4, "ftyp") || startsWith(header, 0x1A, 0x45, 0xDF, 0xA3);
        } catch (IOException exception) {
            return false;
        }
    }

    private boolean hasAscii(byte[] actual, int offset, String expected) {
        if (actual.length < offset + expected.length()) return false;
        for (int index = 0; index < expected.length(); index++) {
            if (actual[offset + index] != expected.charAt(index)) return false;
        }
        return true;
    }

    private boolean startsWith(byte[] actual, int... expected) {
        if (actual.length < expected.length) return false;
        for (int index = 0; index < expected.length; index++) {
            if ((actual[index] & 0xFF) != expected[index]) return false;
        }
        return true;
    }

    private MediaType mediaTypeFor(String filename) {
        if (filename.endsWith(".webm")) return MediaType.parseMediaType("video/webm");
        if (filename.endsWith(".mov")) return MediaType.parseMediaType("video/quicktime");
        if (filename.endsWith(".m4v")) return MediaType.parseMediaType("video/x-m4v");
        return MediaType.parseMediaType("video/mp4");
    }

    public record MediaUploadResponse(String url, String originalName, long size) {}
}
