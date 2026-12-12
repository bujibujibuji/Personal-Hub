package com.backend;

import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PlanChecklistItemRepository extends JpaRepository<PlanChecklistItem, Long> {
    List<PlanChecklistItem> findByNodeIdOrderBySortOrderAscIdAsc(Long nodeId);

    List<PlanChecklistItem> findByNodeIdIn(Collection<Long> nodeIds);

    /** 删除节点（含子树）时连带清理清单。 */
    void deleteByNodeIdIn(Collection<Long> nodeIds);
}
