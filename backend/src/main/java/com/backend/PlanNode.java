package com.backend;

import jakarta.persistence.*;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 计划节点：邻接表存储的计划树，parentId 为空即计划本顶层节点（时间流上的父节点）。
 * 删除采用软删除（deletedAt），节点进入回收站，30 天后彻底清理。
 */
@Entity
@Table(name = "plan_nodes")
public class PlanNode {
    public static final String STATUS_TODO = "TODO";
    public static final String STATUS_DOING = "DOING";
    public static final String STATUS_DONE = "DONE";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** 所属计划本，冗余存储便于按本查询与统计。 */
    @Column(nullable = false)
    private Long bookId;

    /** 父节点 id，null 表示计划本顶层节点。 */
    @Column
    private Long parentId;

    @Column(nullable = false, length = 255)
    private String title = "";

    /** 详细计划 Markdown，图片以 /api/images/... 链接内嵌。 */
    @Column(columnDefinition = "TEXT")
    private String note;

    /** 状态：TODO 待开始 / DOING 进行中 / DONE 已完成。 */
    @Column(nullable = false, length = 10)
    private String status = STATUS_TODO;

    /** 计划开始日期，可空。 */
    private LocalDate startDate;

    /** 计划截止日期，可空；逾期时前端高亮提醒。 */
    private LocalDate dueDate;

    /** 同级排序，小的排在时间流上方。 */
    @Column(nullable = false)
    private int sortOrder;

    /** 标记完成的时间；改回未完成时清空。 */
    private LocalDateTime completedAt;

    /** 回收站：软删除时间，null 表示正常节点。 */
    private LocalDateTime deletedAt;

    @Column(nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(nullable = false)
    private LocalDateTime updatedAt;

    @PrePersist
    void onCreate() {
        createdAt = LocalDateTime.now();
        updatedAt = createdAt;
    }

    @PreUpdate
    void onUpdate() {
        updatedAt = LocalDateTime.now();
    }

    public Long getId() { return id; }
    public Long getBookId() { return bookId; }
    public void setBookId(Long bookId) { this.bookId = bookId; }
    public Long getParentId() { return parentId; }
    public void setParentId(Long parentId) { this.parentId = parentId; }
    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
    public String getNote() { return note; }
    public void setNote(String note) { this.note = note; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public LocalDate getStartDate() { return startDate; }
    public void setStartDate(LocalDate startDate) { this.startDate = startDate; }
    public LocalDate getDueDate() { return dueDate; }
    public void setDueDate(LocalDate dueDate) { this.dueDate = dueDate; }
    public int getSortOrder() { return sortOrder; }
    public void setSortOrder(int sortOrder) { this.sortOrder = sortOrder; }
    public LocalDateTime getCompletedAt() { return completedAt; }
    public void setCompletedAt(LocalDateTime completedAt) { this.completedAt = completedAt; }
    public LocalDateTime getDeletedAt() { return deletedAt; }
    public void setDeletedAt(LocalDateTime deletedAt) { this.deletedAt = deletedAt; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
}
