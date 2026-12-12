package com.backend;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface NoteRepository extends JpaRepository<Note, Long> {
    List<Note> findAllByOrderByUpdatedAtDesc();

    List<Note> findByBookIdOrderByUpdatedAtDesc(Long bookId);

    List<Note> findByBookIdIsNullOrderByUpdatedAtDesc();

    Optional<Note> findFirstByBookIdOrderByUpdatedAtDesc(Long bookId);

    Optional<Note> findFirstByBookIdIsNullOrderByUpdatedAtDesc();

    long countByBookId(Long bookId);

    long countByBookIdIsNull();
}
