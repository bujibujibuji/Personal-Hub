package com.backend;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.ArrayDeque;
import java.util.Collections;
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
 * 计划节点：计划本内时间流树的增删改查、上移/下移、软删除/恢复/彻底删除、
 * 计划清单、专注记录与 AI 拆解。
 */
@RestController
@RequestMapping("/api/plans")
public class PlanController {
    private final PlanBookRepository books;
    private final PlanNodeRepository nodes;
    private final PlanChecklistItemRepository items;
    private final PlanFocusLogRepository focusLogs;
    private final AiBreakdownService aiBreakdownService;

    public PlanController(PlanBookRepository books,
                          PlanNodeRepository nodes,
                          PlanChecklistItemRepository items,
                          PlanFocusLogRepository focusLogs,
                          AiBreakdownService aiBreakdownService) {
        this.books = books;
        this.nodes = nodes;
        this.items = items;
        this.focusLogs = focusLogs;
        this.aiBreakdownService = aiBreakdownService;
    }

    // ---------- 查询 ----------
    @GetMapping("/book/{bookId}/nodes")
    public List<NodeView> listByBook(@PathVariable Long bookId) {
        return withStats(nodes.findByBookIdAndDeletedAtIsNullOrderBySortOrderAscIdAsc(bookId));
    }

    @GetMapping("/search")
    public List<NodeView> search(@RequestParam Long bookId, @RequestParam String q) {
        String keyword = q.trim();
        if (keyword.isEmpty()) return List.of();
        return withStats(nodes.searchInBook(bookId, keyword));
    }

    /** 节点详情：视图字段 + 清单 + 祖先路径（面包屑）+ 累计专注分钟。 */
    @GetMapping("/{id}")
    public NodeDetail detail(@PathVariable Long id) {
        PlanNode node = findActive(id);
        List<PlanChecklistItem> checklist = items.findByNodeIdOrderBySortOrderAscIdAsc(id);
        List<IdTitle> ancestors = new ArrayList<>();
        Set<Long> visited = new HashSet<>();
        Long cursor = node.getParentId();
        while (cursor != null && visited.add(cursor)) {
            PlanNode parent = nodes.findById(cursor).orElse(null);
            if (parent == null || parent.getDeletedAt() != null) break;
            ancestors.add(new IdTitle(parent.getId(), parent.getTitle()));
            cursor = parent.getParentId();
        }
        Collections.reverse(ancestors);
        return new NodeDetail(toView(node, checklist, focusLogs.countByNodeId(id)),
                checklist, ancestors, focusLogs.sumMinutesByNode(id));
    }

    // ---------- 创建 / 更新 ----------
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public NodeView create(@Valid @RequestBody NodeCreateInput input) {
        if (!books.existsById(input.bookId())) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "计划本不存在");
        }
        PlanNode node = new PlanNode();
        node.setBookId(input.bookId());
        node.setTitle(input.title().trim());
        node.setNote("");
        node.setStatus(PlanNode.STATUS_TODO);
        if (input.parentId() != null) {
            PlanNode parent = findActive(input.parentId());
            if (!parent.getBookId().equals(input.bookId())) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "父节点不属于该计划本");
            }
            node.setParentId(parent.getId());
        }
        List<PlanNode> siblings = nodes.findByParentIdAndDeletedAtIsNullOrderByIdAsc(input.parentId());
        node.setSortOrder(siblings.stream().mapToInt(PlanNode::getSortOrder).max().orElse(0) + 1);
        return toView(nodes.save(node), List.of(), 0L);
    }

    /** 部分更新：字段为 null 时保持不变；日期通过 clear 布尔值显式清除。 */
    @PutMapping("/{id}")
    public NodeView update(@PathVariable Long id, @Valid @RequestBody NodeInput input) {
        PlanNode node = findActive(id);
        if (input.title() != null) {
            String title = input.title().trim();
            if (title.isEmpty()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "标题不能为空");
            node.setTitle(title);
        }
        if (input.note() != null) node.setNote(input.note());
        if (input.status() != null) applyStatus(node, normalizeStatus(input.status()));
        if (input.sortOrder() != null) node.setSortOrder(input.sortOrder());
        if (Boolean.TRUE.equals(input.clearStartDate())) node.setStartDate(null);
        else if (input.startDate() != null) node.setStartDate(input.startDate());
        if (Boolean.TRUE.equals(input.clearDueDate())) node.setDueDate(null);
        else if (input.dueDate() != null) node.setDueDate(input.dueDate());
        return toView(nodes.save(node),
                items.findByNodeIdOrderBySortOrderAscIdAsc(id), focusLogs.countByNodeId(id));
    }

    /** 上移 / 下移：与相邻同级节点交换 sortOrder。 */
    @PostMapping("/{id}/move")
    @Transactional
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void move(@PathVariable Long id, @Valid @RequestBody MoveInput input) {
        PlanNode node = findActive(id);
        boolean up = "up".equalsIgnoreCase(input.direction());
        boolean down = "down".equalsIgnoreCase(input.direction());
        if (!up && !down) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "移动方向不支持");
        List<PlanNode> siblings = nodes.findByParentIdAndDeletedAtIsNullOrderByIdAsc(node.getParentId()).stream()
                .sorted(Comparator.comparingInt(PlanNode::getSortOrder).thenComparing(PlanNode::getId))
                .toList();
        int index = siblings.stream().map(PlanNode::getId).toList().indexOf(node.getId());
        if (index < 0) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "节点不存在");
        int target = up ? index - 1 : index + 1;
        if (target < 0 || target >= siblings.size()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, up ? "已经在最上面了" : "已经在最下面了");
        }
        PlanNode other = siblings.get(target);
        int original = node.getSortOrder();
        node.setSortOrder(other.getSortOrder());
        other.setSortOrder(original);
        nodes.save(node);
        nodes.save(other);
    }

    // ---------- 回收站：软删除 / 恢复 / 彻底删除 ----------
    @DeleteMapping("/{id}")
    @Transactional
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void softDelete(@PathVariable Long id) {
        List<PlanNode> subtree = collectActiveSubtree(findActive(id));
        LocalDateTime now = LocalDateTime.now();
        for (PlanNode node : subtree) {
            node.setDeletedAt(now);
        }
        nodes.saveAll(subtree);
    }

    @PostMapping("/{id}/restore")
    public NodeView restore(@PathVariable Long id) {
        PlanNode root = nodes.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "节点不存在"));
        if (root.getDeletedAt() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "该节点不在回收站中");
        }
        List<PlanNode> subtree = collectDeletedSubtree(root);
        // 祖先链上也都被删了的话，恢复到计划本顶层，避免出现“看不见的父节点”。
        boolean ancestorsDeleted = false;
        Long cursor = root.getParentId();
        while (cursor != null) {
            PlanNode parent = nodes.findById(cursor).orElse(null);
            if (parent == null || parent.getDeletedAt() != null) {
                ancestorsDeleted = true;
                break;
            }
            cursor = parent.getParentId();
        }
        if (ancestorsDeleted) root.setParentId(null);
        if (root.getParentId() == null) {
            root.setSortOrder(nodes.findByParentIdAndDeletedAtIsNullOrderByIdAsc(null).stream()
                    .filter(n -> n.getBookId().equals(root.getBookId()))
                    .mapToInt(PlanNode::getSortOrder).max().orElse(0) + 1);
        }
        for (PlanNode node : subtree) node.setDeletedAt(null);
        nodes.saveAll(subtree);
        return toView(root, items.findByNodeIdOrderBySortOrderAscIdAsc(id), focusLogs.countByNodeId(id));
    }

    @DeleteMapping("/{id}/purge")
    @Transactional
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void purge(@PathVariable Long id) {
        PlanNode root = nodes.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "节点不存在"));
        Set<Long> ids = new HashSet<>();
        Deque<Long> queue = new ArrayDeque<>(List.of(root.getId()));
        while (!queue.isEmpty()) {
            Long current = queue.poll();
            if (!ids.add(current)) continue;
            for (PlanNode child : nodes.findByParentIdOrderByIdAsc(current)) queue.add(child.getId());
        }
        items.deleteByNodeIdIn(ids);
        focusLogs.deleteByNodeIdIn(ids);
        nodes.deleteAllById(ids);
    }

    // ---------- 计划清单 ----------
    @PostMapping("/{id}/items")
    public PlanChecklistItem addItem(@PathVariable Long id, @Valid @RequestBody ItemInput input) {
        PlanNode node = findActive(id);
        List<PlanChecklistItem> existing = items.findByNodeIdOrderBySortOrderAscIdAsc(id);
        PlanChecklistItem item = new PlanChecklistItem();
        item.setNodeId(node.getId());
        item.setContent(input.content().trim());
        item.setDone(false);
        item.setSortOrder(existing.stream().mapToInt(PlanChecklistItem::getSortOrder).max().orElse(0) + 1);
        return items.save(item);
    }

    @PutMapping("/items/{itemId}")
    public PlanChecklistItem updateItem(@PathVariable Long itemId, @Valid @RequestBody ItemUpdateInput input) {
        PlanChecklistItem item = items.findById(itemId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "清单项不存在"));
        if (input.content() != null) {
            String content = input.content().trim();
            if (content.isEmpty()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "清单内容不能为空");
            item.setContent(content);
        }
        if (input.done() != null) item.setDone(input.done());
        return items.save(item);
    }

    @DeleteMapping("/items/{itemId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteItem(@PathVariable Long itemId) {
        PlanChecklistItem item = items.findById(itemId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "清单项不存在"));
        items.delete(item);
    }

    // ---------- 专注记录 ----------
    @PostMapping("/{id}/focus")
    public FocusSummary addFocus(@PathVariable Long id, @Valid @RequestBody FocusInput input) {
        PlanNode node = findActive(id);
        PlanFocusLog log = new PlanFocusLog();
        log.setNodeId(node.getId());
        log.setBookId(node.getBookId());
        log.setMinutes(input.minutes());
        focusLogs.save(log);
        return new FocusSummary(focusLogs.countByNodeId(id), focusLogs.sumMinutesByNode(id));
    }

    // ---------- AI 拆解 ----------
    /** 把当前节点交给 AI 拆成两层子任务，直接挂到节点下面。 */
    @PostMapping("/{id}/ai-breakdown")
    public List<NodeView> aiBreakdown(@PathVariable Long id, @Valid @RequestBody AiInput input) {
        PlanNode node = findActive(id);
        List<PlanNode> existingChildren = nodes.findByParentIdAndDeletedAtIsNullOrderByIdAsc(id);
        List<String> avoid = existingChildren.stream().map(PlanNode::getTitle).toList();
        int order = existingChildren.stream().mapToInt(PlanNode::getSortOrder).max().orElse(0) + 1;

        List<PlanNode> created = new ArrayList<>();
        for (AiBreakdownService.BreakdownNode generated : aiBreakdownService.breakdown(node.getTitle(), avoid, input.hint())) {
            PlanNode child = newPlanNode(node.getBookId(), node.getId(), generated.title().trim(), order++);
            created.add(nodes.save(child));
            int subOrder = 1;
            if (generated.children() != null) {
                for (String subTitle : generated.children()) {
                    String title = subTitle == null ? "" : subTitle.trim();
                    if (title.isEmpty()) continue;
                    created.add(nodes.save(newPlanNode(node.getBookId(), child.getId(), title, subOrder++)));
                }
            }
        }
        return created.stream().map(n -> toView(n, List.of(), 0L)).toList();
    }

    private PlanNode newPlanNode(Long bookId, Long parentId, String title, int sortOrder) {
        PlanNode node = new PlanNode();
        node.setBookId(bookId);
        node.setParentId(parentId);
        node.setTitle(title);
        node.setNote("");
        node.setStatus(PlanNode.STATUS_TODO);
        node.setSortOrder(sortOrder);
        return node;
    }

    // ---------- 内部方法 ----------
    private PlanNode findActive(Long id) {
        PlanNode node = nodes.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "节点不存在"));
        if (node.getDeletedAt() != null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "节点已在回收站中");
        }
        return node;
    }

    /** 当前节点连同有效（未删）子孙一起收集；软删除时整棵子树进回收站。 */
    private List<PlanNode> collectActiveSubtree(PlanNode root) {
        List<PlanNode> result = new ArrayList<>();
        Deque<Long> queue = new ArrayDeque<>(List.of(root.getId()));
        Set<Long> visited = new HashSet<>();
        while (!queue.isEmpty()) {
            Long current = queue.poll();
            if (!visited.add(current)) continue;
            for (PlanNode child : nodes.findByParentIdAndDeletedAtIsNullOrderByIdAsc(current)) {
                result.add(child);
                queue.add(child.getId());
            }
        }
        result.add(root);
        return result;
    }

    private List<PlanNode> collectDeletedSubtree(PlanNode root) {
        List<PlanNode> result = new ArrayList<>();
        result.add(root);
        Deque<Long> queue = new ArrayDeque<>(List.of(root.getId()));
        Set<Long> visited = new HashSet<>();
        while (!queue.isEmpty()) {
            Long current = queue.poll();
            if (!visited.add(current)) continue;
            for (PlanNode child : nodes.findByParentIdOrderByIdAsc(current)) {
                if (child.getDeletedAt() != null) {
                    result.add(child);
                    queue.add(child.getId());
                }
            }
        }
        return result;
    }

    private void applyStatus(PlanNode node, String status) {
        if (status.equals(node.getStatus())) return;
        node.setStatus(status);
        if (PlanNode.STATUS_DONE.equals(status)) {
            node.setCompletedAt(LocalDateTime.now());
        } else {
            node.setCompletedAt(null);
        }
    }

    private String normalizeStatus(String raw) {
        String status = raw == null ? "" : raw.trim().toUpperCase();
        if (!status.equals(PlanNode.STATUS_TODO) && !status.equals(PlanNode.STATUS_DOING)
                && !status.equals(PlanNode.STATUS_DONE)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "状态值不支持");
        }
        return status;
    }

    private List<NodeView> withStats(List<PlanNode> list) {
        if (list.isEmpty()) return List.of();
        List<Long> ids = list.stream().map(PlanNode::getId).toList();
        Map<Long, List<PlanChecklistItem>> itemsByNode = items.findByNodeIdIn(ids).stream()
                .collect(Collectors.groupingBy(PlanChecklistItem::getNodeId));
        Map<Long, Long> focusByNode = focusLogs.countByNodes(ids).stream()
                .collect(Collectors.toMap(row -> ((Number) row[0]).longValue(), row -> ((Number) row[1]).longValue()));
        return list.stream().map(node -> {
            List<PlanChecklistItem> nodeItems = itemsByNode.getOrDefault(node.getId(), List.of());
            long done = nodeItems.stream().filter(PlanChecklistItem::isDone).count();
            return new NodeView(node.getId(), node.getParentId(), node.getBookId(), node.getTitle(),
                    node.getNote(), node.getStatus(), node.getStartDate(), node.getDueDate(),
                    node.getSortOrder(), node.getCompletedAt(), node.getCreatedAt(), node.getUpdatedAt(),
                    done, nodeItems.size(), focusByNode.getOrDefault(node.getId(), 0L));
        }).toList();
    }

    private NodeView toView(PlanNode node, List<PlanChecklistItem> nodeItems, long focusCount) {
        long done = nodeItems.stream().filter(PlanChecklistItem::isDone).count();
        return new NodeView(node.getId(), node.getParentId(), node.getBookId(), node.getTitle(),
                node.getNote(), node.getStatus(), node.getStartDate(), node.getDueDate(),
                node.getSortOrder(), node.getCompletedAt(), node.getCreatedAt(), node.getUpdatedAt(),
                done, nodeItems.size(), focusCount);
    }

    // ---------- 请求与响应结构 ----------
    public record NodeCreateInput(@NotNull Long bookId, Long parentId, @NotBlank @Size(max = 255) String title) {}

    public record NodeInput(
            @Size(max = 255) String title,
            String note,
            @Size(max = 10) String status,
            LocalDate startDate,
            LocalDate dueDate,
            Boolean clearStartDate,
            Boolean clearDueDate,
            Integer sortOrder) {}

    public record MoveInput(@NotBlank @Size(max = 5) String direction) {}

    public record ItemInput(@NotBlank @Size(max = 255) String content) {}

    public record ItemUpdateInput(@Size(max = 255) String content, Boolean done) {}

    public record FocusInput(@NotNull @Min(1) @Max(180) Integer minutes) {}

    public record AiInput(@Size(max = 500) String hint) {}

    public record IdTitle(Long id, String title) {}

    /** 节点视图：实体字段 + 清单完成度 + 专注次数，前端直接使用。 */
    public record NodeView(
            Long id,
            Long parentId,
            Long bookId,
            String title,
            String note,
            String status,
            LocalDate startDate,
            LocalDate dueDate,
            int sortOrder,
            LocalDateTime completedAt,
            LocalDateTime createdAt,
            LocalDateTime updatedAt,
            long checklistDone,
            long checklistTotal,
            long focusCount) {}

    public record NodeDetail(NodeView node, List<PlanChecklistItem> checklist, List<IdTitle> ancestors, long focusMinutes) {}

    public record FocusSummary(long focusCount, long focusMinutes) {}
}
