package com.backend;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/moments")
public class MomentController {
    private static final int MAX_MEDIA_ITEMS = 9;
    /** 只接受本服务上传通道生成的地址，防止把任意 URL 存进动态。 */
    private static final Pattern STORED_IMAGE =
            Pattern.compile("^/api/images/[0-9a-fA-F-]{36}\\.(jpg|png|gif|webp)$");
    private static final Pattern STORED_MEDIA =
            Pattern.compile("^/api/moments/media/[0-9a-fA-F-]{36}\\.(mp4|mov|webm|m4v)$");

    private final MomentRepository repository;
    private final ObjectMapper objectMapper;

    public MomentController(MomentRepository repository, ObjectMapper objectMapper) {
        this.repository = repository;
        this.objectMapper = objectMapper;
    }

    @GetMapping
    public List<Moment> list() {
        return repository.findAllByOrderByCreatedAtDesc();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public Moment create(@Valid @RequestBody MomentInput input) {
        String content = input.content() == null ? "" : input.content().trim();
        String media = normalizeMedia(input.media());
        if (content.isEmpty() && "[]".equals(media)) {
            throw badRequest("写点什么，或添加图片、视频");
        }
        Moment moment = new Moment();
        moment.setContent(content);
        moment.setMedia(media);
        return repository.save(moment);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable Long id) {
        Moment moment = repository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "日常不存在"));
        repository.delete(moment);
    }

    /** 把前端传来的媒体 JSON 清洗成白名单结构：类型、地址、时长，最多 9 项。 */
    private String normalizeMedia(String raw) {
        if (raw == null || raw.isBlank()) return "[]";
        JsonNode root;
        try {
            root = objectMapper.readTree(raw);
        } catch (JacksonException exception) {
            throw badRequest("媒体数据无效");
        }
        if (!root.isArray()) throw badRequest("媒体数据无效");
        if (root.size() > MAX_MEDIA_ITEMS) throw badRequest("一次最多 9 张图片或视频");

        ArrayNode output = objectMapper.createArrayNode();
        for (JsonNode node : root) {
            String type = node.path("type").asText("");
            switch (type) {
                case "image" -> output.addObject()
                        .put("type", "image")
                        .put("url", requireUrl(node, "url", STORED_IMAGE));
                case "video" -> {
                    ObjectNode item = output.addObject();
                    item.put("type", "video");
                    item.put("url", requireUrl(node, "url", STORED_MEDIA));
                    item.put("duration", clampDuration(node));
                }
                case "live" -> {
                    ObjectNode item = output.addObject();
                    item.put("type", "live");
                    item.put("url", requireUrl(node, "url", STORED_IMAGE));
                    item.put("videoUrl", requireUrl(node, "videoUrl", STORED_MEDIA));
                    item.put("duration", clampDuration(node));
                }
                default -> throw badRequest("媒体类型无效");
            }
        }
        return output.toString();
    }

    private String requireUrl(JsonNode node, String field, Pattern pattern) {
        String url = node.path(field).asText("");
        if (!pattern.matcher(url).matches()) throw badRequest("媒体地址无效");
        return url;
    }

    private double clampDuration(JsonNode node) {
        double duration = node.path("duration").asDouble(0);
        if (duration < 0) return 0;
        return Math.min(duration, 3600);
    }

    private ResponseStatusException badRequest(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    public record MomentInput(@Size(max = 2000) String content, @Size(max = 10000) String media) {}
}
