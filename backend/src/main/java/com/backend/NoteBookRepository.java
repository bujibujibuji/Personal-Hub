package com.backend;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface NoteBookRepository extends JpaRepository<NoteBook, Long> {
    List<NoteBook> findAllByOrderBySortOrderAscIdAsc();
}
