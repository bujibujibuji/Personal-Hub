package com.backend;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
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
 * 笔记 CRUD，外加：
 * - 按笔记本筛选（?bookId=）或只看未分类（?unfiled=true）；
 * - 移动笔记到别的笔记本（PUT /{id}/book，bookId 传 null 即移回未分类）；
 * - 导出：单篇（/{id}/export）、全部或未分类（/export），支持 md / html / txt。
 */
@RestController
@RequestMapping("/api/notes")
public class NoteController {
    private final NoteRepository repository;
    private final NoteBookRepository books;
    private final NoteExportService exporter;

    public NoteController(NoteRepository repository, NoteBookRepository books, NoteExportService exporter) {
        this.repository = repository;
        this.books = books;
        this.exporter = exporter;
    }

    @GetMapping
    public List<Note> list(@RequestParam(required = false) Long bookId,
                           @RequestParam(required = false) Boolean unfiled) {
        if (bookId != null) return repository.findByBookIdOrderByUpdatedAtDesc(bookId);
        if (Boolean.TRUE.equals(unfiled)) return repository.findByBookIdIsNullOrderByUpdatedAtDesc();
        return repository.findAllByOrderByUpdatedAtDesc();
    }

    @GetMapping("/{id}")
    public Note get(@PathVariable Long id) {
        return findNote(id);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public Note create(@Valid @RequestBody NoteInput input) {
        Note note = new Note();
        apply(note, input);
        // 新建时可直接归入某个笔记本；不传则进「未分类」。
        if (input.bookId() != null) {
            note.setBookId(requireBook(input.bookId()).getId());
        }
        return repository.save(note);
    }

    @PutMapping("/{id}")
    public Note update(@PathVariable Long id, @Valid @RequestBody NoteInput input) {
        Note note = findNote(id);
        apply(note, input);
        return repository.save(note);
    }

    /** 移动到别的笔记本：bookId 传 null 表示移回未分类。单独一个入口，避免「没传」和「传空」混淆。 */
    @PutMapping("/{id}/book")
    public Note moveBook(@PathVariable Long id, @RequestBody MoveInput input) {
        Note note = findNote(id);
        note.setBookId(input.bookId() == null ? null : requireBook(input.bookId()).getId());
        return repository.save(note);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable Long id) {
        Note note = findNote(id);
        repository.delete(note);
    }

    // ---------- 导出 ----------
    @GetMapping("/{id}/export")
    public ResponseEntity<byte[]> exportNote(@PathVariable Long id,
                                             @RequestParam(defaultValue = NoteExportService.FORMAT_MARKDOWN) String format,
                                             HttpServletRequest request) {
        Note note = findNote(id);
        return NoteExportService.toResponse(exporter.exportNote(note, format, NoteExportService.baseUrl(request)));
    }

    @GetMapping("/export")
    public ResponseEntity<byte[]> exportAll(@RequestParam(defaultValue = NoteExportService.FORMAT_MARKDOWN) String format,
                                            @RequestParam(required = false) Boolean unfiled,
                                            HttpServletRequest request) {
        boolean onlyUnfiled = Boolean.TRUE.equals(unfiled);
        List<Note> list = onlyUnfiled
                ? repository.findByBookIdIsNullOrderByUpdatedAtDesc()
                : repository.findAllByOrderByUpdatedAtDesc();
        String title = onlyUnfiled ? "未分类笔记" : "全部笔记";
        return NoteExportService.toResponse(exporter.exportCollection(title, list, format, NoteExportService.baseUrl(request)));
    }

    private Note findNote(Long id) {
        return repository.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "笔记不存在"));
    }

    private NoteBook requireBook(Long bookId) {
        return books.findById(bookId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "笔记本不存在"));
    }

    private void apply(Note note, NoteInput input) {
        note.setTitle(input.title().trim());
        note.setContent(input.content() == null ? "" : input.content());
        String requested = input.contentType();
        if (requested == null || requested.isBlank()) {
            // 旧客户端不传类型：新建时默认 markdown，编辑时保持原有类型不变。
            if (note.getContentType() == null || note.getContentType().isBlank()) {
                note.setContentType(TYPE_MARKDOWN);
            }
            return;
        }
        note.setContentType(TYPE_RICHTEXT.equals(requested) ? TYPE_RICHTEXT : TYPE_MARKDOWN);
    }

    private static final String TYPE_MARKDOWN = "markdown";
    private static final String TYPE_RICHTEXT = "richtext";

    /** bookId 只在新建时生效；编辑已有笔记的归属请走 /{id}/book。 */
    public record NoteInput(@NotBlank @Size(max = 255) String title, String content, String contentType, Long bookId) {}

    public record MoveInput(Long bookId) {}
}
