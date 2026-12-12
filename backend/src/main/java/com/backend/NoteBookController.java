package com.backend;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * 笔记本：笔记的最外层容器，管理方式与「计划本」一致。
 * 列表（含篇数与最近活动统计）、新建、重命名、删除，
 * 以及未分类统计与整本导出（md / html / txt）。
 * 删除笔记本只把笔记移回「未分类」，笔记本身不删，避免误操作丢数据。
 */
@RestController
@RequestMapping("/api/note-books")
public class NoteBookController {

    private final NoteBookRepository books;
    private final NoteRepository notes;
    private final NoteExportService exporter;

    public NoteBookController(NoteBookRepository books, NoteRepository notes, NoteExportService exporter) {
        this.books = books;
        this.notes = notes;
        this.exporter = exporter;
    }

    // ---------- 列表与统计 ----------
    @GetMapping
    public List<NoteBookSummary> list() {
        return books.findAllByOrderBySortOrderAscIdAsc().stream().map(this::summarize).toList();
    }

    /** 未分类（不属于任何笔记本）的统计，管理页顶部展示入口。 */
    @GetMapping("/unfiled")
    public UnfiledSummary unfiled() {
        return new UnfiledSummary(notes.countByBookIdIsNull(),
                notes.findFirstByBookIdIsNullOrderByUpdatedAtDesc().map(Note::getUpdatedAt).orElse(null));
    }

    @GetMapping("/{id}")
    public NoteBookSummary get(@PathVariable Long id) {
        return summarize(findBook(id));
    }

    // ---------- 新建 / 重命名 / 删除 ----------
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public NoteBook create(@Valid @RequestBody BookInput input) {
        NoteBook book = new NoteBook();
        book.setTitle(input.title().trim());
        book.setSortOrder(books.findAllByOrderBySortOrderAscIdAsc().stream()
                .mapToInt(NoteBook::getSortOrder).max().orElse(0) + 1);
        return books.save(book);
    }

    @PutMapping("/{id}")
    public NoteBook rename(@PathVariable Long id, @Valid @RequestBody BookInput input) {
        NoteBook book = findBook(id);
        book.setTitle(input.title().trim());
        return books.save(book);
    }

    /** 删除笔记本：里面的笔记移回「未分类」，笔记本身保留。 */
    @DeleteMapping("/{id}")
    @Transactional
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable Long id) {
        NoteBook book = findBook(id);
        List<Note> owned = notes.findByBookIdOrderByUpdatedAtDesc(id);
        owned.forEach(note -> note.setBookId(null));
        notes.saveAll(owned);
        books.delete(book);
    }

    // ---------- 导出 ----------
    @GetMapping("/{id}/export")
    public ResponseEntity<byte[]> export(@PathVariable Long id,
                                         @RequestParam(defaultValue = NoteExportService.FORMAT_MARKDOWN) String format,
                                         HttpServletRequest request) {
        NoteBook book = findBook(id);
        return NoteExportService.toResponse(exporter.exportCollection(
                book.getTitle(), notes.findByBookIdOrderByUpdatedAtDesc(id), format, NoteExportService.baseUrl(request)));
    }

    // ---------- 内部方法 ----------
    private NoteBook findBook(Long id) {
        return books.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "笔记本不存在"));
    }

    /** 笔记本概览：篇数与最近一篇笔记的更新时间。 */
    private NoteBookSummary summarize(NoteBook book) {
        long count = notes.countByBookId(book.getId());
        LocalDateTime lastActivityAt = notes.findFirstByBookIdOrderByUpdatedAtDesc(book.getId())
                .map(Note::getUpdatedAt)
                .orElse(book.getCreatedAt());
        return new NoteBookSummary(book.getId(), book.getTitle(), book.getSortOrder(),
                book.getCreatedAt(), book.getUpdatedAt(), count, lastActivityAt);
    }

    // ---------- 请求与响应结构 ----------
    public record BookInput(@NotBlank @Size(max = 255) String title) {}

    public record NoteBookSummary(
            Long id,
            String title,
            int sortOrder,
            LocalDateTime createdAt,
            LocalDateTime updatedAt,
            long noteCount,
            LocalDateTime lastActivityAt) {}

    public record UnfiledSummary(long noteCount, LocalDateTime lastActivityAt) {}
}
