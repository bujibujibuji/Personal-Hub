package com.backend;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AttachmentRepository extends JpaRepository<Attachment, Long> {
    // 文件模式：文件库按上传时间倒序展示（笔记里的附件同表，也会出现在这里）。
    List<Attachment> findAllByOrderByCreatedAtDesc();
}
