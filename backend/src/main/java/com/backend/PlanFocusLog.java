package com.backend;

import jakarta.persistence.*;
import java.time.LocalDateTime;

/** 专注记录：番茄钟（自定义时长）每完成一次专注记一条，用于统计徽章与周报。 */
@Entity
@Table(name = "plan_focus_logs")
public class PlanFocusLog {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private Long nodeId;

    /** 冗余存储所属计划本，便于按本统计专注总时长。 */
    @Column(nullable = false)
    private Long bookId;

    /** 本次专注的分钟数（1~180）。 */
    @Column(nullable = false)
    private int minutes;

    @Column(nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @PrePersist
    void onCreate() {
        createdAt = LocalDateTime.now();
    }

    public Long getId() { return id; }
    public Long getNodeId() { return nodeId; }
    public void setNodeId(Long nodeId) { this.nodeId = nodeId; }
    public Long getBookId() { return bookId; }
    public void setBookId(Long bookId) { this.bookId = bookId; }
    public int getMinutes() { return minutes; }
    public void setMinutes(int minutes) { this.minutes = minutes; }
    public LocalDateTime getCreatedAt() { return createdAt; }
}
