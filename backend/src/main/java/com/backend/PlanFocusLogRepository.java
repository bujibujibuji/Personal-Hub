package com.backend;

import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface PlanFocusLogRepository extends JpaRepository<PlanFocusLog, Long> {
    long countByNodeId(Long nodeId);

    /** 某节点的累计专注分钟数。 */
    @Query("select coalesce(sum(f.minutes), 0) from PlanFocusLog f where f.nodeId = :nodeId")
    long sumMinutesByNode(@Param("nodeId") Long nodeId);

    /** 按计划本聚合专注分钟数：每行 [bookId, minutes]。 */
    @Query("select f.bookId, coalesce(sum(f.minutes), 0) from PlanFocusLog f where f.bookId in :bookIds group by f.bookId")
    List<Object[]> sumMinutesByBooks(@Param("bookIds") Collection<Long> bookIds);

    /** 按节点聚合专注次数：每行 [nodeId, count]。 */
    @Query("select f.nodeId, count(f) from PlanFocusLog f where f.nodeId in :nodeIds group by f.nodeId")
    List<Object[]> countByNodes(@Param("nodeIds") Collection<Long> nodeIds);

    /** 删除节点（含子树）或整个计划本时连带清理专注记录。 */
    void deleteByNodeIdIn(Collection<Long> nodeIds);

    void deleteByBookId(Long bookId);
}
