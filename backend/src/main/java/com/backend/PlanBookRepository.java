package com.backend;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PlanBookRepository extends JpaRepository<PlanBook, Long> {
    List<PlanBook> findAllByOrderBySortOrderAscIdAsc();
}
