package com.backend;

import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface PlanNodeRepository extends JpaRepository<PlanNode, Long> {
    /** 某个计划本内的全部有效节点（平铺，前端自行组树）。 */
    List<PlanNode> findByBookIdAndDeletedAtIsNullOrderBySortOrderAscIdAsc(Long bookId);

    /** 一次取多个计划本的有效节点，用于列表页统计。 */
    List<PlanNode> findByBookIdInAndDeletedAtIsNull(Collection<Long> bookIds);

    /** 回收站列表（软删除的节点）。 */
    List<PlanNode> findByBookIdAndDeletedAtIsNotNullOrderByDeletedAtDesc(Long bookId);

    /** 某个计划本的全部节点（含回收站），删除整个计划本时使用。 */
    List<PlanNode> findByBookId(Long bookId);

    /** 删除整个计划本时按本清理节点。 */
    void deleteByBookId(Long bookId);

    /** 直接子节点，含回收站里的（彻底删除子树时要把子孙找全）。 */
    List<PlanNode> findByParentIdOrderByIdAsc(Long parentId);

    /** 直接子节点，仅有效节点。parentId 传 null 时查询顶层节点。 */
    List<PlanNode> findByParentIdAndDeletedAtIsNullOrderByIdAsc(Long parentId);

    /** 已完成的节点，用于打卡连击统计。 */
    List<PlanNode> findByBookIdAndDeletedAtIsNullAndCompletedAtIsNotNull(Long bookId);

    /** 本内搜索：标题或详细计划命中关键字。 */
    @Query("""
            select n from PlanNode n
            where n.bookId = :bookId and n.deletedAt is null
              and (lower(n.title) like lower(concat('%', :q, '%'))
                or lower(coalesce(n.note, '')) like lower(concat('%', :q, '%')))
            order by n.sortOrder asc, n.id asc
            """)
    List<PlanNode> searchInBook(@Param("bookId") Long bookId, @Param("q") String q);
}
