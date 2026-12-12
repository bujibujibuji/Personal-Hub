package com.backend;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayDeque;
import java.util.Collection;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

/**
 * 计划本：列表（含完成足迹统计）、新建、重命名、删除（硬删除整本），
 * 以及回收站（查看 / 恢复入口的数据 / 清空，30 天过期懒清理）。
 */
@RestController
@RequestMapping("/api/plan-books")
public class PlanBookController {
    /** 回收站保留天数，过期条目在查看时顺带彻底清理。 */
    private static final int TRASH_RETENTION_DAYS = 30;

    private final PlanBookRepository books;
    private final PlanNodeRepository nodes;
    private final PlanChecklistItemRepository items;
    private final PlanFocusLogRepository focusLogs;

    public PlanBookController(PlanBookRepository books,
                              PlanNodeRepository nodes,
                              PlanChecklistItemRepository items,
                              PlanFocusLogRepository focusLogs) {
        this.books = books;
        this.nodes = nodes;
        this.items = items;
        this.focusLogs = focusLogs;
    }

    // ---------- 列表与统计 ----------
    @GetMapping
    public List<BookSummary> list() {
        return books.findAllByOrderBySortOrderAscIdAsc().stream().map(this::summarize).toList();
    }

    @GetMapping("/{id}")
    public BookSummary get(@PathVariable Long id) {
        return summarize(findBook(id));
    }

    // ---------- 新建 / 重命名 / 删除 ----------
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public PlanBook create(@Valid @RequestBody BookInput input) {
        PlanBook book = new PlanBook();
        book.setTitle(input.title().trim());
        book.setSortOrder(books.findAllByOrderBySortOrderAscIdAsc().stream()
                .mapToInt(PlanBook::getSortOrder).max().orElse(0) + 1);
        return books.save(book);
    }

    @PutMapping("/{id}")
    public PlanBook rename(@PathVariable Long id, @Valid @RequestBody BookInput input) {
        PlanBook book = findBook(id);
        book.setTitle(input.title().trim());
        return books.save(book);
    }

    @DeleteMapping("/{id}")
    @Transactional
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable Long id) {
        PlanBook book = findBook(id);
        List<Long> nodeIds = nodes.findByBookId(id).stream().map(PlanNode::getId).toList();
        if (!nodeIds.isEmpty()) items.deleteByNodeIdIn(nodeIds);
        focusLogs.deleteByBookId(id);
        nodes.deleteByBookId(id);
        books.delete(book);
    }

    // ---------- 回收站 ----------
    @GetMapping("/{id}/trash")
    @Transactional
    public List<TrashItem> trash(@PathVariable Long id) {
        PlanBook book = findBook(id);
        purgeExpired(book);
        List<PlanNode> deleted = nodes.findByBookIdAndDeletedAtIsNotNullOrderByDeletedAtDesc(id);
        // 一起被删的子孙也在回收站里，统计子树规模时按父子关系数出来。
        Map<Long, List<PlanNode>> childrenByParent = deleted.stream()
                .filter(n -> n.getParentId() != null)
                .collect(Collectors.groupingBy(PlanNode::getParentId));
        return deleted.stream()
                .map(n -> new TrashItem(n.getId(), n.getTitle(), n.getDeletedAt(), subtreeSize(n, childrenByParent)))
                .toList();
    }

    @PostMapping("/{id}/trash/empty")
    @Transactional
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void emptyTrash(@PathVariable Long id) {
        findBook(id);
        hardDeleteSubtrees(nodes.findByBookIdAndDeletedAtIsNotNullOrderByDeletedAtDesc(id));
    }

    // ---------- 内部方法 ----------
    private PlanBook findBook(Long id) {
        return books.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "计划本不存在"));
    }

    /** 计划本概览：节点完成度、本周完成、连续打卡、累计专注分钟、最近活动时间。 */
    private BookSummary summarize(PlanBook book) {
        List<PlanNode> list = nodes.findByBookIdAndDeletedAtIsNullOrderBySortOrderAscIdAsc(book.getId());
        long done = list.stream().filter(n -> PlanNode.STATUS_DONE.equals(n.getStatus())).count();
        long doing = list.stream().filter(n -> PlanNode.STATUS_DOING.equals(n.getStatus())).count();
        long todo = list.stream().filter(n -> PlanNode.STATUS_TODO.equals(n.getStatus())).count();
        LocalDateTime weekAgo = LocalDateTime.now().minusDays(7);
        long weekCompleted = list.stream()
                .filter(n -> n.getCompletedAt() != null && n.getCompletedAt().isAfter(weekAgo))
                .count();
        int streakDays = computeStreak(list, LocalDate.now());
        long focusMinutes = focusLogs.sumMinutesByBooks(List.of(book.getId())).stream()
                .filter(row -> book.getId().equals(((Number) row[0]).longValue()))
                .mapToLong(row -> ((Number) row[1]).longValue())
                .findFirst().orElse(0L);
        LocalDateTime lastActivityAt = list.stream()
                .map(PlanNode::getUpdatedAt)
                .max(Comparator.naturalOrder())
                .orElse(book.getCreatedAt());
        return new BookSummary(book.getId(), book.getTitle(), book.getSortOrder(), book.getCreatedAt(),
                book.getUpdatedAt(), list.size(), done, doing, todo, weekCompleted, streakDays,
                focusMinutes, lastActivityAt);
    }

    /** 连续打卡天数：从今天（或昨天）往回数有完成记录的连续日期。 */
    private int computeStreak(List<PlanNode> list, LocalDate today) {
        Set<LocalDate> days = list.stream()
                .filter(n -> n.getCompletedAt() != null)
                .map(n -> n.getCompletedAt().toLocalDate())
                .collect(Collectors.toSet());
        LocalDate cursor = days.contains(today) ? today : today.minusDays(1);
        int streak = 0;
        while (days.contains(cursor)) {
            streak++;
            cursor = cursor.minusDays(1);
        }
        return streak;
    }

    /** 查看回收站时顺带清理超过保留期的条目。 */
    private void purgeExpired(PlanBook book) {
        LocalDateTime deadline = LocalDateTime.now().minusDays(TRASH_RETENTION_DAYS);
        List<PlanNode> expired = nodes.findByBookIdAndDeletedAtIsNotNullOrderByDeletedAtDesc(book.getId()).stream()
                .filter(n -> n.getDeletedAt() != null && n.getDeletedAt().isBefore(deadline))
                .toList();
        if (!expired.isEmpty()) hardDeleteSubtrees(expired);
    }

    /** 彻底删除一批回收站节点（连同它们带着一起被删的子孙、清单和专注记录）。 */
    private void hardDeleteSubtrees(Collection<PlanNode> removed) {
        if (removed.isEmpty()) return;
        Set<Long> ids = collectSubtreeIds(removed);
        items.deleteByNodeIdIn(ids);
        focusLogs.deleteByNodeIdIn(ids);
        nodes.deleteAllById(ids);
    }

    private Set<Long> collectSubtreeIds(Collection<PlanNode> removed) {
        Set<Long> ids = new HashSet<>();
        Deque<Long> queue = removed.stream().map(PlanNode::getId)
                .collect(Collectors.toCollection(ArrayDeque::new));
        while (!queue.isEmpty()) {
            Long current = queue.poll();
            if (!ids.add(current)) continue;
            for (PlanNode child : nodes.findByParentIdOrderByIdAsc(current)) queue.add(child.getId());
        }
        return ids;
    }

    private long subtreeSize(PlanNode root, Map<Long, List<PlanNode>> childrenByParent) {
        long size = 1;
        for (PlanNode child : childrenByParent.getOrDefault(root.getId(), List.of())) {
            size += subtreeSize(child, childrenByParent);
        }
        return size;
    }

    // ---------- 请求与响应结构 ----------
    public record BookInput(@NotBlank @Size(max = 255) String title) {}

    public record BookSummary(
            Long id,
            String title,
            int sortOrder,
            LocalDateTime createdAt,
            LocalDateTime updatedAt,
            long total,
            long done,
            long doing,
            long todo,
            long weekCompleted,
            int streakDays,
            long focusMinutes,
            LocalDateTime lastActivityAt) {}

    public record TrashItem(Long id, String title, LocalDateTime deletedAt, long subtreeCount) {}
}
