package com.backend;

import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/**
 * 笔记导出：把单篇笔记或一组笔记（整本 / 未分类 / 全部）导出为 Markdown、HTML 或纯文本文件。
 *
 * 富文本备忘录存的是 HTML：导出 Markdown / 纯文本时做轻量转换（标题、加粗、列表等常见格式）；
 * Markdown 笔记导出 HTML 时做同样的轻量转换，保证导出的文件在任何设备上都能直接打开。
 * 正文里的站内相对地址（/api/... 的图片与附件链接）会按请求地址补全成绝对地址，
 * 这样导出的文件在别的设备上打开也能看到图片。
 */
@Service
public class NoteExportService {

    public static final String FORMAT_MARKDOWN = "md";
    public static final String FORMAT_HTML = "html";
    public static final String FORMAT_TEXT = "txt";

    private static final DateTimeFormatter EXPORT_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    private static final String CONTENT_TYPE_RICHTEXT = "richtext";

    private static final Pattern HEADING = Pattern.compile("^(#{1,6})\\s+(.*)$");
    private static final Pattern QUOTE_LINE = Pattern.compile("^>\\s?(.*)$");
    private static final Pattern UL_ITEM = Pattern.compile("^[-*+]\\s+(.+)$");
    private static final Pattern OL_ITEM = Pattern.compile("^\\d{1,9}[.)]\\s+(.+)$");
    private static final Pattern HR_LINE = Pattern.compile("(-{3,}|\\*{3,}|_{3,})");
    private static final Pattern CODE_SPAN = Pattern.compile("`([^`]+)`");

    /** HTML 实体还原：除 &amp; 外的常见命名实体；数字实体单独处理；&amp; 最后解，保证只解一层。 */
    private static final Map<String, String> NAMED_ENTITIES = Map.of(
            "&lt;", "<",
            "&gt;", ">",
            "&quot;", "\"",
            "&apos;", "'",
            "&nbsp;", " ");

    // ---------- 导出入口 ----------

    /** 单篇笔记导出。 */
    public ExportFile exportNote(Note note, String format, String baseUrl) {
        String normalized = normalizeFormat(format);
        String title = Optional.ofNullable(note.getTitle()).orElse("笔记");
        return switch (normalized) {
            case FORMAT_MARKDOWN -> new ExportFile(fileName(title, "md"), mediaType(normalized),
                    ("# " + title + "\n\n" + markdownBody(note, baseUrl) + "\n").getBytes(StandardCharsets.UTF_8));
            case FORMAT_HTML -> new ExportFile(fileName(title, "html"), mediaType(normalized),
                    htmlDocument(title, metaText(note.getUpdatedAt(), 1), noteHtmlBody(note, baseUrl))
                            .getBytes(StandardCharsets.UTF_8));
            default -> new ExportFile(fileName(title, "txt"), mediaType(normalized),
                    (title + "\n" + metaText(note.getUpdatedAt(), 1) + "\n\n" + textBody(note) + "\n")
                            .getBytes(StandardCharsets.UTF_8));
        };
    }

    /** 一组笔记（整本笔记本 / 未分类 / 全部）合并导出成一个文件。 */
    public ExportFile exportCollection(String title, List<Note> notes, String format, String baseUrl) {
        String normalized = normalizeFormat(format);
        LocalDateTime now = LocalDateTime.now();
        return switch (normalized) {
            case FORMAT_MARKDOWN -> new ExportFile(fileName(title, "md"), mediaType(normalized),
                    collectionMarkdown(title, notes, now, baseUrl).getBytes(StandardCharsets.UTF_8));
            case FORMAT_HTML -> new ExportFile(fileName(title, "html"), mediaType(normalized),
                    htmlDocument(title, metaText(now, notes.size()), collectionHtml(notes, baseUrl))
                            .getBytes(StandardCharsets.UTF_8));
            default -> new ExportFile(fileName(title, "txt"), mediaType(normalized),
                    collectionText(title, notes, now).getBytes(StandardCharsets.UTF_8));
        };
    }

    /** 导出内容的统一记录：文件名、类型与 UTF-8 字节。 */
    public record ExportFile(String fileName, MediaType mediaType, byte[] content) {}

    /** 统一的下载响应：附件式 Content-Disposition（UTF-8 文件名），与附件下载的表现保持一致。 */
    public static ResponseEntity<byte[]> toResponse(ExportFile file) {
        ContentDisposition disposition = ContentDisposition.attachment()
                .filename(file.fileName(), StandardCharsets.UTF_8)
                .build();
        return ResponseEntity.ok()
                .contentType(file.mediaType())
                .contentLength(file.content().length)
                .cacheControl(CacheControl.noStore())
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString())
                .body(file.content());
    }

    /** 站内相对地址按当前请求补全成绝对地址（html 的 src/href 与 markdown 的图片/链接）。 */
    public static String absolutize(String content, String baseUrl) {
        String value = content == null ? "" : content;
        if (value.isBlank() || baseUrl == null || baseUrl.isBlank()) return value;
        return value
                .replace("src=\"/api/", "src=\"" + baseUrl + "/api/")
                .replace("href=\"/api/", "href=\"" + baseUrl + "/api/")
                .replace("](/api/", "](" + baseUrl + "/api/");
    }

    /** 导出文件的绝对地址前缀（scheme + host + 端口），供正文里的相对链接补全。 */
    public static String baseUrl(HttpServletRequest request) {
        if (request == null) return "";
        String scheme = request.getScheme();
        int port = request.getServerPort();
        boolean defaultPort = ("http".equals(scheme) && port == 80) || ("https".equals(scheme) && port == 443);
        return scheme + "://" + request.getServerName() + (defaultPort ? "" : ":" + port);
    }

    // ---------- 单篇与合集的内容组装 ----------

    private String metaText(LocalDateTime time, int noteCount) {
        String now = LocalDateTime.now().format(EXPORT_TIME);
        if (noteCount > 1) return "共 " + noteCount + " 篇笔记 · 导出于 " + now;
        return "更新于 " + (time == null ? now : time.format(EXPORT_TIME));
    }

    private String collectionMarkdown(String title, List<Note> notes, LocalDateTime now, String baseUrl) {
        StringBuilder out = new StringBuilder();
        out.append("# ").append(title).append("\n\n");
        out.append("> 共 ").append(notes.size()).append(" 篇笔记 · 导出于 ").append(now.format(EXPORT_TIME))
                .append("\n\n");
        for (Note note : notes) {
            out.append("---\n\n");
            out.append("## ").append(Optional.ofNullable(note.getTitle()).orElse("笔记")).append("\n\n");
            out.append(markdownBody(note, baseUrl)).append("\n\n");
        }
        return out.toString();
    }

    private String collectionHtml(List<Note> notes, String baseUrl) {
        StringBuilder out = new StringBuilder();
        for (Note note : notes) {
            out.append("<h2>").append(escapeHtml(note.getTitle())).append("</h2>\n");
            out.append(noteHtmlBody(note, baseUrl)).append("\n");
            out.append("<hr>\n");
        }
        return out.toString();
    }

    private String collectionText(String title, List<Note> notes, LocalDateTime now) {
        StringBuilder out = new StringBuilder();
        out.append(title).append("\n");
        out.append("共 ").append(notes.size()).append(" 篇笔记 · 导出于 ").append(now.format(EXPORT_TIME)).append("\n\n");
        for (Note note : notes) {
            out.append("────────────────────\n\n");
            out.append(Optional.ofNullable(note.getTitle()).orElse("笔记")).append("\n");
            out.append(metaText(note.getUpdatedAt(), 1)).append("\n\n");
            out.append(textBody(note)).append("\n\n");
        }
        return out.toString();
    }

    // ---------- 笔记正文的三种形态 ----------

    /** Markdown 形态：markdown 原文；富文本备忘录转成轻量 Markdown。 */
    private String markdownBody(Note note, String baseUrl) {
        String content = Optional.ofNullable(note.getContent()).orElse("");
        if (isRichNote(note)) {
            if (isEmptyRichHtml(content)) return "";
            return htmlToMarkdown(absolutize(content, baseUrl));
        }
        return absolutize(content, baseUrl);
    }

    /** HTML 形态：富文本备忘录原样嵌入；markdown 笔记转成 HTML。 */
    private String noteHtmlBody(Note note, String baseUrl) {
        String content = Optional.ofNullable(note.getContent()).orElse("");
        if (isRichNote(note)) {
            if (isEmptyRichHtml(content)) return "<p>暂无正文</p>";
            return absolutize(content, baseUrl);
        }
        return markdownToHtml(content);
    }

    /** 纯文本形态：markdown 剥离语法标记；富文本备忘录剥离 HTML 标签。 */
    private String textBody(Note note) {
        String content = Optional.ofNullable(note.getContent()).orElse("");
        if (isRichNote(note)) {
            if (isEmptyRichHtml(content)) return "暂无正文";
            return markdownToText(htmlToMarkdown(content));
        }
        return markdownToText(content);
    }

    private boolean isRichNote(Note note) {
        return CONTENT_TYPE_RICHTEXT.equals(note.getContentType());
    }

    /** 富文本是否为空正文：剥掉所有标签后没有可读文字就算空。 */
    private boolean isEmptyRichHtml(String html) {
        String text = decodeEntities(html.replaceAll("(?s)<[^>]+>", " "));
        return text.trim().isEmpty();
    }

    // ---------- 格式与文件名 ----------

    private String normalizeFormat(String format) {
        String value = Optional.ofNullable(format).orElse("").trim().toLowerCase(Locale.ROOT);
        return switch (value) {
            case "md", "markdown" -> FORMAT_MARKDOWN;
            case "html" -> FORMAT_HTML;
            case "txt", "text" -> FORMAT_TEXT;
            default -> throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "不支持的导出格式，请使用 md、html 或 txt");
        };
    }

    private MediaType mediaType(String format) {
        return switch (format) {
            case FORMAT_MARKDOWN -> MediaType.parseMediaType("text/markdown;charset=UTF-8");
            case FORMAT_HTML -> MediaType.parseMediaType("text/html;charset=UTF-8");
            default -> MediaType.parseMediaType("text/plain;charset=UTF-8");
        };
    }

    /** 生成安全的下载文件名：去掉路径分隔符与系统保留字符，保留可读标题。 */
    private String fileName(String rawTitle, String extension) {
        String base = Optional.ofNullable(rawTitle).orElse("")
                .replaceAll("[\\\\/:*?\"<>|]", "_")
                .replaceAll("\\p{Cntrl}", "_")
                .trim();
        base = base.replaceAll("^[.\\s]+|[.\\s]+$", "");
        if (base.isBlank()) base = "笔记";
        if (base.length() > 60) base = base.substring(0, 60);
        return base + "." + extension;
    }

    private String escapeHtml(String value) {
        return Optional.ofNullable(value).orElse("")
                .replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;");
    }

    // ---------- HTML → Markdown / 纯文本（轻量转换） ----------

    /** 富文本 HTML 转轻量 Markdown：标题、加粗斜体、列表、引用、图片；链接保留文字。 */
    private String htmlToMarkdown(String html) {
        if (html == null || html.isBlank()) return "";
        String s = html;
        s = s.replaceAll("(?is)<(style|script)[^>]*>.*?</\\1>", "");
        s = s.replaceAll("(?i)<br\\s*/?>", "\n");
        for (int level = 1; level <= 6; level++) {
            String hashes = "#".repeat(level);
            s = s.replaceAll("(?i)<h" + level + "(\\s[^>]*)?>", "\n\n" + hashes + " ");
            s = s.replaceAll("(?i)</h" + level + ">", "\n\n");
        }
        s = s.replaceAll("(?i)<li(\\s[^>]*)?>", "\n- ");
        s = s.replaceAll("(?i)</li>", "\n");
        s = s.replaceAll("(?i)</(ul|ol)>", "\n\n");
        s = s.replaceAll("(?i)<blockquote(\\s[^>]*)?>", "\n> ");
        s = s.replaceAll("(?i)</blockquote>", "\n\n");
        s = s.replaceAll("(?i)</(p|div)>", "\n\n");
        s = s.replaceAll("(?i)<(strong|b)(\\s[^>]*)?>", "**");
        s = s.replaceAll("(?i)</(strong|b)>", "**");
        s = s.replaceAll("(?i)<(em|i)(\\s[^>]*)?>", "*");
        s = s.replaceAll("(?i)</(em|i)>", "*");
        s = s.replaceAll("(?i)<(s|strike|del)(\\s[^>]*)?>", "~~");
        s = s.replaceAll("(?i)</(s|strike|del)>", "~~");
        // 图片先于链接处理，避免 <a><img></a> 组合时误伤
        s = s.replaceAll("(?i)<img[^>]*src=\"([^\"]*)\"[^>]*>", "\n![图片]($1)\n");
        s = s.replaceAll("(?i)<img[^>]*src='([^']*)'[^>]*>", "\n![图片]($1)\n");
        s = s.replaceAll("(?is)<a\\s[^>]*href=\"([^\"]*)\"[^>]*>(.*?)</a>", "$2");
        s = s.replaceAll("(?is)<a\\s[^>]*href='([^']*)'[^>]*>(.*?)</a>", "$2");
        s = s.replaceAll("(?s)<[^>]+>", "");
        s = decodeEntities(s);
        s = s.replaceAll("[ \\t]+\n", "\n");
        s = s.replaceAll("\n{3,}", "\n\n");
        return s.trim();
    }

    // ---------- Markdown → 纯文本 / HTML（轻量转换） ----------

    /** Markdown 转纯文本：保留行结构，剥离语法标记与内嵌 HTML 标签。 */
    private String markdownToText(String markdown) {
        if (markdown == null || markdown.isBlank()) return "";
        List<String> lines = new ArrayList<>();
        boolean inFence = false;
        for (String line : markdown.split("\n", -1)) {
            String trimmed = line.trim();
            if (trimmed.startsWith("```") || trimmed.startsWith("~~~")) {
                inFence = !inFence;
                continue;
            }
            if (inFence) {
                lines.add(line);
                continue;
            }
            String s = trimmed;
            s = s.replaceFirst("^#{1,6}\\s+", "");
            s = s.replaceFirst("^>\\s?", "");
            s = s.replaceFirst("^[-*+]\\s+", "- ");
            lines.add(inlineText(s));
        }
        return String.join("\n", lines).replaceAll("\n{3,}", "\n\n").trim();
    }

    private String inlineText(String value) {
        String s = value;
        s = s.replaceAll("!\\[([^\\]]+)\\]\\([^)]*\\)", "$1"); // 带描述的图片 → 描述
        s = s.replaceAll("!\\[[^\\]]*\\]\\([^)]*\\)", "图片"); // 其余图片 → “图片”
        s = s.replaceAll("\\[([^\\]]+)\\]\\([^)]*\\)", "$1"); // 链接 → 文字
        s = s.replace("`", "");
        s = s.replaceAll("\\*\\*([^*]+)\\*\\*", "$1");
        s = s.replaceAll("\\*([^*]+)\\*", "$1");
        s = s.replaceAll("~~([^~]+)~~", "$1");
        s = s.replaceAll("<[^>]+>", "");
        return s;
    }

    /** 轻量 Markdown 转 HTML：标题、列表、引用、围栏代码、加粗斜体、链接图片，满足导出阅读需要。 */
    private String markdownToHtml(String markdown) {
        if (markdown == null || markdown.isBlank()) return "";
        RenderState state = new RenderState();
        // 先解析块级结构（引用的 > 等标记必须用原文判断），正文在各行内渲染时统一转义
        for (String rawLine : markdown.split("\n", -1)) {
            String trimmed = rawLine.trim();

            if (trimmed.startsWith("```") || trimmed.startsWith("~~~")) {
                if (!state.inFence) {
                    state.flushAll();
                    state.inFence = true;
                    state.fence.setLength(0);
                } else {
                    state.out.append("<pre><code>").append(state.fence).append("</code></pre>\n");
                    state.inFence = false;
                }
                continue;
            }
            if (state.inFence) {
                if (state.fence.length() > 0) state.fence.append('\n');
                state.fence.append(escapeHtml(rawLine));
                continue;
            }

            if (trimmed.isEmpty()) {
                state.flushAll();
                continue;
            }

            Matcher heading = HEADING.matcher(trimmed);
            if (heading.matches()) {
                state.flushAll();
                int level = heading.group(1).length();
                state.out.append("<h").append(level).append('>').append(renderInline(heading.group(2)))
                        .append("</h").append(level).append(">\n");
                continue;
            }

            if (HR_LINE.matcher(trimmed).matches()) {
                state.flushAll();
                state.out.append("<hr>\n");
                continue;
            }

            Matcher quote = QUOTE_LINE.matcher(trimmed);
            if (quote.matches()) {
                state.flushParagraph();
                state.flushList();
                if (state.quote.length() > 0) state.quote.append("<br>");
                state.quote.append(renderInline(quote.group(1)));
                continue;
            }

            String item = null;
            String tag = null;
            Matcher unordered = UL_ITEM.matcher(trimmed);
            Matcher ordered = OL_ITEM.matcher(trimmed);
            if (unordered.matches()) {
                item = unordered.group(1);
                tag = "ul";
            } else if (ordered.matches()) {
                item = ordered.group(1);
                tag = "ol";
            }
            if (tag != null) {
                state.flushParagraph();
                state.flushQuote();
                if (!tag.equals(state.listTag)) {
                    state.flushList();
                    state.listTag = tag;
                    state.out.append('<').append(tag).append(">\n");
                }
                state.out.append("<li>").append(renderInline(item)).append("</li>\n");
                continue;
            }

            state.flushList();
            state.flushQuote();
            if (state.paragraph.length() > 0) state.paragraph.append("<br>");
            state.paragraph.append(renderInline(trimmed));
        }
        if (state.inFence) state.out.append("<pre><code>").append(state.fence).append("</code></pre>\n");
        state.flushAll();
        return state.out.toString().trim();
    }

    /** markdownToHtml 的解析状态；每次调用新建一个，避免在单例服务里共享可变状态。 */
    private static final class RenderState {
        final StringBuilder out = new StringBuilder();
        final StringBuilder paragraph = new StringBuilder();
        final StringBuilder quote = new StringBuilder();
        final StringBuilder fence = new StringBuilder();
        boolean inFence = false;
        String listTag = null;

        void flushParagraph() {
            if (paragraph.length() > 0) {
                out.append("<p>").append(paragraph).append("</p>\n");
                paragraph.setLength(0);
            }
        }

        void flushQuote() {
            if (quote.length() > 0) {
                out.append("<blockquote><p>").append(quote).append("</p></blockquote>\n");
                quote.setLength(0);
            }
        }

        void flushList() {
            if (listTag != null) {
                out.append("</").append(listTag).append(">\n");
                listTag = null;
            }
        }

        void flushAll() {
            flushParagraph();
            flushQuote();
            flushList();
        }
    }

    /** 行内渲染：先转义，再处理图片、链接、加粗、斜体、删除线；代码片段先摘出，避免内部标记被误当作格式。 */
    private String renderInline(String rawText) {
        String escapedText = escapeHtml(rawText);
        List<String> codeSpans = new ArrayList<>();
        StringBuilder text = new StringBuilder();
        Matcher code = CODE_SPAN.matcher(escapedText);
        int last = 0;
        while (code.find()) {
            text.append(escapedText, last, code.start());
            text.append('\uE000').append(codeSpans.size()).append('\uE001');
            codeSpans.add(code.group(1));
            last = code.end();
        }
        text.append(escapedText, last, escapedText.length());
        String s = text.toString();
        s = s.replaceAll("!\\[([^\\]]*)\\]\\(([^)\\s]+)[^)]*\\)", "<img src=\"$2\" alt=\"$1\">");
        s = s.replaceAll("\\[([^\\]]+)\\]\\(([^)\\s]+)[^)]*\\)", "<a href=\"$2\" target=\"_blank\" rel=\"noreferrer\">$1</a>");
        s = s.replaceAll("\\*\\*(\\S[^*]*?)\\*\\*", "<strong>$1</strong>");
        s = s.replaceAll("\\*(\\S[^*]*?)\\*", "<em>$1</em>");
        s = s.replaceAll("~~(\\S[^~]*?)~~", "<del>$1</del>");
        for (int i = 0; i < codeSpans.size(); i++) {
            s = s.replace("\uE000" + i + "\uE001", "<code>" + codeSpans.get(i) + "</code>");
        }
        return s;
    }

    // ---------- 导出 HTML 的页面模板 ----------

    private String htmlDocument(String title, String meta, String bodyHtml) {
        return "<!DOCTYPE html>\n"
                + "<html lang=\"zh-CN\">\n<head>\n"
                + "<meta charset=\"UTF-8\">\n"
                + "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">\n"
                + "<title>" + escapeHtml(title) + "</title>\n"
                + "<style>\n"
                + "body{font-family:-apple-system,'PingFang SC','Microsoft YaHei',sans-serif;color:#252b30;"
                + "line-height:1.75;max-width:760px;margin:0 auto;padding:32px 20px;}\n"
                + "h1,h2,h3{line-height:1.4;}\n"
                + "img{max-width:100%;border-radius:8px;}\n"
                + "pre{background:#f4f7f4;padding:12px;border-radius:8px;overflow:auto;}\n"
                + "code{background:#f4f7f4;padding:2px 6px;border-radius:4px;}\n"
                + "pre code{background:none;padding:0;}\n"
                + "blockquote{margin:0 0 14px;padding:8px 14px;border-left:3px solid #86b7a3;color:#5a7565;background:#f4f7f4;}\n"
                + ".meta{color:#aebbb4;font-size:14px;}\n"
                + "hr{border:none;border-top:1px solid #e9eeea;margin:28px 0;}\n"
                + "</style>\n</head>\n<body>\n"
                + "<h1>" + escapeHtml(title) + "</h1>\n"
                + "<p class=\"meta\">" + escapeHtml(meta) + "</p>\n"
                + bodyHtml + "\n</body>\n</html>\n";
    }

    // ---------- 实体还原 ----------

    private String decodeEntities(String value) {
        String source = value == null ? "" : value;
        if (!source.contains("&")) return source;
        String result = source;
        for (Map.Entry<String, String> entry : NAMED_ENTITIES.entrySet()) {
            result = result.replace(entry.getKey(), entry.getValue());
        }
        result = replaceNumericEntities(result, "&#(\\d+);", 10);
        result = replaceNumericEntities(result, "&#x([0-9a-fA-F]+);", 16);
        // &amp; 最后还原：&amp;lt; 只解一层，得到字面的 "&lt;"
        return result.replace("&amp;", "&");
    }

    private String replaceNumericEntities(String value, String pattern, int radix) {
        Matcher matcher = Pattern.compile(pattern).matcher(value);
        StringBuilder out = new StringBuilder();
        while (matcher.find()) {
            String replacement;
            try {
                int codePoint = Integer.parseInt(matcher.group(1), radix);
                replacement = codePoint > 0 && codePoint <= Character.MAX_CODE_POINT
                        ? new String(Character.toChars(codePoint))
                        : matcher.group(0);
            } catch (IllegalArgumentException cause) {
                replacement = matcher.group(0);
            }
            matcher.appendReplacement(out, Matcher.quoteReplacement(replacement));
        }
        matcher.appendTail(out);
        return out.toString();
    }
}
