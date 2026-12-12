package com.backend;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import java.time.LocalDateTime;

/**
 * 日常（类似私人朋友圈的动态）：文字 + 媒体，只能被登录的本人查看。
 * media 存 JSON 数组字符串，元素形如：
 *   {"type":"image","url":"/api/images/xxx.jpg"}
 *   {"type":"video","url":"/api/moments/media/xxx.mp4","duration":8.2}
 *   {"type":"live","url":"/api/images/xxx.jpg","videoUrl":"/api/moments/media/yyy.mov","duration":2.8}
 * live 为“实况”：封面照片 + 3 秒左右的配套小视频，点封面播放。
 */
@Entity
@Table(name = "moments")
public class Moment {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(columnDefinition = "TEXT")
    private String content;

    @Column(columnDefinition = "TEXT")
    private String media;

    @Column(nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @PrePersist
    void onCreate() {
        createdAt = LocalDateTime.now();
    }

    public Long getId() { return id; }
    public String getContent() { return content; }
    public void setContent(String content) { this.content = content; }
    public String getMedia() { return media; }
    public void setMedia(String media) { this.media = media; }
    public LocalDateTime getCreatedAt() { return createdAt; }
}
